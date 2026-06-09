from collections.abc import AsyncIterator
import json
import time
import uuid
from typing import Any

from app.core.config import Settings
from app.schemas.chat import ChatCompletionRequest
from app.services.errors import GatewayError
from app.services.openai_compatible_client import OpenAiCompatibleClient
from app.services.upstream_failover import failover_candidates, is_recoverable_stream_error, request_for_candidate, route_switch_event, trim_overlap
from app.services.upstream_routing import request_extra, require_request_api_key, require_request_v1_base_url


class LangChainChatClient:
    """LangChain adapter that preserves the gateway's OpenAI-compatible API.

    The adapter only owns model invocation and stream normalization. Java keeps
    business authorization, persistence, and complex MCP/image fallback logic.
    """

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self.local_client = OpenAiCompatibleClient(settings)

    async def list_models(self) -> dict[str, Any]:
        return await self.local_client.list_models()

    async def complete_chat(self, request: ChatCompletionRequest) -> dict[str, Any]:
        try:
            model = self._bound_model(request)
            message = await model.ainvoke(self._messages(request))
            return self._chat_completion_response(request, message)
        except GatewayError:
            raise
        except Exception as exception:
            raise GatewayError(self._langchain_error_message(exception)) from exception

    async def stream_chat_completion(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        completion_id = self._completion_id()
        created = int(time.time())
        candidates = failover_candidates(request)

        if candidates:
            partial_content = ""
            previous_upstream_id = str(candidates[0].get("upstream_id") or "")
            for attempt, candidate in enumerate(candidates):
                active_request = request_for_candidate(request, candidate, partial_content if attempt > 0 else "")
                if attempt > 0:
                    yield route_switch_event(
                        from_upstream_id=previous_upstream_id,
                        to_upstream_id=str(candidate.get("upstream_id") or ""),
                        attempt=attempt,
                        reason="upstream_stream_error",
                    )
                try:
                    first_retry_content = attempt > 0
                    async for event, content in self._stream_once(active_request, completion_id, created):
                        if first_retry_content and content:
                            content = trim_overlap(partial_content, content)
                            first_retry_content = False
                            if not content:
                                continue
                            event = self._chunk_sse(
                                completion_id=completion_id,
                                created=created,
                                model=request.model,
                                delta={"content": content},
                                finish_reason=None,
                            )
                        partial_content += content
                        yield event
                    return
                except Exception as exception:
                    previous_upstream_id = str(candidate.get("upstream_id") or previous_upstream_id)
                    if attempt >= len(candidates) - 1 or not is_recoverable_stream_error(exception):
                        yield self.local_client._error_sse(request, self._langchain_error_message(exception), "upstream_stream_error", "model_gateway_failed")
                        yield "data: [DONE]\n\n"
                        return
                    continue
            return

        try:
            async for event, _content in self._stream_once(request, completion_id, created):
                yield event
        except GatewayError:
            raise
        except Exception as exception:
            yield self.local_client._error_sse(request, self._langchain_error_message(exception), "upstream_stream_error", "model_gateway_failed")
            yield "data: [DONE]\n\n"

    async def _stream_once(
        self,
        request: ChatCompletionRequest,
        completion_id: str,
        created: int,
    ) -> AsyncIterator[tuple[str, str]]:
        tool_accumulator = _ToolCallAccumulator()
        model = self._bound_model(request)
        async for chunk in model.astream(self._messages(request)):
            content = self._content_text(getattr(chunk, "content", None))
            if content:
                yield (
                    self._chunk_sse(
                        completion_id=completion_id,
                        created=created,
                        model=request.model,
                        delta={"content": content},
                        finish_reason=None,
                    ),
                    content,
                )
            tool_accumulator.accept_chunk(chunk)

        tool_calls = tool_accumulator.tool_calls()
        if tool_calls:
            yield (
                self._chunk_sse(
                    completion_id=completion_id,
                    created=created,
                    model=request.model,
                    delta={"tool_calls": tool_calls},
                    finish_reason=None,
                ),
                "",
            )
            finish_reason = "tool_calls"
        else:
            finish_reason = "stop"

        yield (
            self._chunk_sse(
                completion_id=completion_id,
                created=created,
                model=request.model,
                delta={},
                finish_reason=finish_reason,
            ),
            "",
        )
        yield "data: [DONE]\n\n", ""

    def _bound_model(self, request: ChatCompletionRequest):
        try:
            from langchain_openai import ChatOpenAI
        except Exception as exception:
            raise GatewayError(
                "LangChain 引擎未安装或无法加载，请安装 langchain-openai 后重试",
                error_type="configuration_error",
                code="langchain_unavailable",
            ) from exception

        model = ChatOpenAI(**self._model_kwargs(request))
        tools = self._extra(request, "tools")
        if not tools:
            return model

        tool_choice = self._extra(request, "tool_choice")
        try:
            return model.bind_tools(tools, tool_choice=tool_choice)
        except TypeError:
            # Older LangChain releases may not accept tool_choice here; binding
            # tools alone still lets the model emit standard OpenAI tool calls.
            return model.bind_tools(tools)

    def _model_kwargs(self, request: ChatCompletionRequest) -> dict[str, Any]:
        kwargs: dict[str, Any] = {
            "model": request.model,
            "api_key": require_request_api_key(request),
            "base_url": require_request_v1_base_url(request),
            "timeout": self.settings.request_timeout_seconds,
        }
        for key in ("temperature", "max_tokens", "top_p", "presence_penalty", "frequency_penalty"):
            value = self._extra(request, key)
            if value is not None:
                kwargs[key] = value
        return kwargs

    def _messages(self, request: ChatCompletionRequest) -> list[dict[str, Any]]:
        messages: list[dict[str, Any]] = []
        for message in request.messages:
            if hasattr(message, "model_dump"):
                payload = message.model_dump(exclude_none=True)
            elif isinstance(message, dict):
                payload = {key: value for key, value in message.items() if value is not None}
            else:
                continue
            messages.append({key: payload[key] for key in ("role", "content", "name", "tool_call_id", "tool_calls") if key in payload})
        return self.local_client._messages_with_images(request, messages)

    def _chat_completion_response(self, request: ChatCompletionRequest, message: Any) -> dict[str, Any]:
        tool_calls = self._message_tool_calls(message)
        response_message: dict[str, Any] = {
            "role": "assistant",
            "content": "" if tool_calls else self._content_text(getattr(message, "content", None)),
        }
        if tool_calls:
            response_message["tool_calls"] = tool_calls

        choice = {
            "index": 0,
            "message": response_message,
            "finish_reason": "tool_calls" if tool_calls else self._finish_reason(message),
        }
        response: dict[str, Any] = {
            "id": self._completion_id(),
            "object": "chat.completion",
            "created": int(time.time()),
            "model": request.model,
            "choices": [choice],
        }

        usage = self._usage(message)
        if usage:
            response["usage"] = usage
        return response

    def _message_tool_calls(self, message: Any) -> list[dict[str, Any]]:
        additional_kwargs = getattr(message, "additional_kwargs", {}) or {}
        raw_tool_calls = additional_kwargs.get("tool_calls")
        if isinstance(raw_tool_calls, list) and raw_tool_calls:
            return [self._normalize_tool_call(item) for item in raw_tool_calls if isinstance(item, dict)]

        normalized = getattr(message, "tool_calls", None)
        if not isinstance(normalized, list):
            return []
        results = []
        for index, item in enumerate(normalized):
            if isinstance(item, dict):
                name = str(item.get("name") or "")
                arguments = item.get("args", {})
                call_id = str(item.get("id") or f"call_{uuid.uuid4().hex}")
            else:
                name = str(getattr(item, "name", "") or "")
                arguments = getattr(item, "args", {})
                call_id = str(getattr(item, "id", "") or f"call_{uuid.uuid4().hex}")
            if not name:
                continue
            results.append(self._openai_tool_call(call_id, name, arguments, index))
        return results

    def _normalize_tool_call(self, item: dict[str, Any]) -> dict[str, Any]:
        function = item.get("function") if isinstance(item.get("function"), dict) else {}
        name = str(function.get("name") or item.get("name") or "")
        arguments = function.get("arguments", item.get("args", {}))
        return self._openai_tool_call(str(item.get("id") or f"call_{uuid.uuid4().hex}"), name, arguments, item.get("index"))

    def _openai_tool_call(self, call_id: str, name: str, arguments: Any, index: Any = None) -> dict[str, Any]:
        tool_call: dict[str, Any] = {
            "id": call_id,
            "type": "function",
            "function": {
                "name": name,
                "arguments": arguments if isinstance(arguments, str) else json.dumps(arguments or {}, ensure_ascii=False),
            },
        }
        if index is not None:
            tool_call["index"] = index
        return tool_call

    def _chunk_sse(
        self,
        *,
        completion_id: str,
        created: int,
        model: str,
        delta: dict[str, Any],
        finish_reason: str | None,
    ) -> str:
        event = {
            "id": completion_id,
            "object": "chat.completion.chunk",
            "created": created,
            "model": model,
            "choices": [{"index": 0, "delta": delta, "finish_reason": finish_reason}],
        }
        return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

    def _extra(self, request: ChatCompletionRequest, key: str) -> Any:
        return request_extra(request, key)

    def _content_text(self, content: Any) -> str:
        if content is None:
            return ""
        if isinstance(content, str):
            return content
        if isinstance(content, list):
            text_parts = []
            for part in content:
                if isinstance(part, str):
                    text_parts.append(part)
                elif isinstance(part, dict) and part.get("text") is not None:
                    text_parts.append(str(part["text"]))
            return "".join(text_parts)
        return str(content)

    def _finish_reason(self, message: Any) -> str:
        response_metadata = getattr(message, "response_metadata", {}) or {}
        finish_reason = response_metadata.get("finish_reason")
        return str(finish_reason or "stop")

    def _usage(self, message: Any) -> dict[str, Any]:
        usage = getattr(message, "usage_metadata", None)
        if isinstance(usage, dict) and usage:
            return usage
        response_metadata = getattr(message, "response_metadata", {}) or {}
        token_usage = response_metadata.get("token_usage")
        return token_usage if isinstance(token_usage, dict) else {}

    def _langchain_error_message(self, exception: Exception) -> str:
        message = str(exception).strip()
        return message or exception.__class__.__name__

    def _completion_id(self) -> str:
        return f"chatcmpl-{uuid.uuid4().hex}"


class _ToolCallAccumulator:
    """Accumulates LangChain tool-call chunks and emits one OpenAI delta."""

    def __init__(self) -> None:
        self._calls: dict[int, dict[str, Any]] = {}

    def accept_chunk(self, chunk: Any) -> None:
        for raw_call in self._raw_tool_call_chunks(chunk):
            index = int(raw_call.get("index") or len(self._calls))
            call = self._calls.setdefault(
                index,
                {"index": index, "id": "", "type": "function", "function": {"name": "", "arguments": ""}},
            )
            if raw_call.get("id"):
                call["id"] = str(raw_call["id"])
            function = call["function"]
            raw_function = raw_call.get("function") if isinstance(raw_call.get("function"), dict) else {}
            name = raw_call.get("name") or raw_function.get("name")
            if name:
                function["name"] = str(name)
            args = raw_call.get("args", raw_function.get("arguments"))
            if args is not None:
                function["arguments"] += args if isinstance(args, str) else json.dumps(args, ensure_ascii=False)

    def tool_calls(self) -> list[dict[str, Any]]:
        results = []
        for index, call in sorted(self._calls.items()):
            function = call["function"]
            if not function.get("name"):
                continue
            if not call.get("id"):
                call["id"] = f"call_{uuid.uuid4().hex}"
            function["arguments"] = function.get("arguments") or "{}"
            results.append(call)
        return results

    def _raw_tool_call_chunks(self, chunk: Any) -> list[dict[str, Any]]:
        chunks = getattr(chunk, "tool_call_chunks", None)
        if isinstance(chunks, list) and chunks:
            return [item for item in chunks if isinstance(item, dict)]

        additional_kwargs = getattr(chunk, "additional_kwargs", {}) or {}
        raw_tool_calls = additional_kwargs.get("tool_calls")
        if isinstance(raw_tool_calls, list):
            return [item for item in raw_tool_calls if isinstance(item, dict)]
        return []
