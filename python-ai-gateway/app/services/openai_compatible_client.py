from collections.abc import AsyncIterator
import json
import time
import uuid
from typing import Any

import httpx

from app.core.config import Settings
from app.schemas.chat import ChatCompletionRequest
from app.services.errors import GatewayError
from app.services.upstream_failover import failover_candidates, is_recoverable_status, is_recoverable_stream_error, request_for_candidate, route_switch_event, trim_overlap
from app.services.upstream_routing import request_endpoint, request_extra, request_uses_responses_api, require_request_api_key, require_request_v1_base_url, strip_transport_params


class _RecoverableStreamError(Exception):
    def __init__(self, message: str, error_type: str, code: str) -> None:
        super().__init__(message)
        self.message = message
        self.error_type = error_type
        self.code = code


class OpenAiCompatibleClient:
    """Small async client for one OpenAI-compatible upstream.

    The gateway owns model protocol details; Java only forwards ordinary chat
    requests and keeps business data, permissions, and persistence on its side.
    """

    def __init__(self, settings: Settings) -> None:
        self.settings = settings

    async def list_models(self) -> dict[str, Any]:
        return {
            "object": "list",
            "data": [
                {
                    "id": self.settings.default_model,
                    "object": "model",
                    "owned_by": "java-configured-upstream",
                }
            ],
        }

    async def complete_chat(self, request: ChatCompletionRequest) -> dict[str, Any]:
        payload = self._payload(request, stream=False)
        async with httpx.AsyncClient(timeout=self.settings.request_timeout_seconds) as client:
            response = await client.post(
                self._v1_url(request, request_endpoint(request)),
                headers=self._headers(request, accept="application/json"),
                json=payload,
            )
        if response.status_code >= 400:
            raise GatewayError(self._upstream_error_message(response))
        payload = response.json()
        return self._responses_to_chat_completion(payload, request) if request_uses_responses_api(request) else payload

    async def stream_chat_completion(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        candidates = failover_candidates(request)
        if candidates:
            partial_content = ""
            previous_upstream_id = str(candidates[0].get("upstream_id") or "")
            for attempt, candidate in enumerate(candidates):
                active_request = request_for_candidate(request, candidate, partial_content) if attempt > 0 else request_for_candidate(request, candidate, "")
                if attempt > 0:
                    yield route_switch_event(
                        from_upstream_id=previous_upstream_id,
                        to_upstream_id=str(candidate.get("upstream_id") or ""),
                        attempt=attempt,
                        reason="upstream_stream_error",
                    )
                try:
                    first_retry_content = attempt > 0
                    async for event in self._stream_chat_completion_once(active_request):
                        content = self._sse_content_delta(event)
                        if first_retry_content and content:
                            trimmed = trim_overlap(partial_content, content)
                            first_retry_content = False
                            if not trimmed:
                                continue
                            event = self._replace_sse_content_delta(event, trimmed)
                            content = trimmed
                        partial_content += content
                        yield event
                    return
                except _RecoverableStreamError as exception:
                    previous_upstream_id = str(candidate.get("upstream_id") or previous_upstream_id)
                    if attempt >= len(candidates) - 1:
                        yield self._error_sse(active_request, exception.message, exception.error_type, exception.code)
                        yield "data: [DONE]\n\n"
                        return
                    continue
            return

        try:
            async for event in self._stream_chat_completion_once(request):
                yield event
        except _RecoverableStreamError as exception:
            yield self._error_sse(request, exception.message, exception.error_type, exception.code)
            yield "data: [DONE]\n\n"

    async def _stream_chat_completion_once(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        try:
            payload = self._payload(request, stream=True)
            url = self._v1_url(request, request_endpoint(request))
            headers = self._headers(request, accept="text/event-stream")
        except GatewayError as error:
            yield self._error_sse(request, error.message, error.error_type, error.code)
            yield "data: [DONE]\n\n"
            return

        try:
            async with httpx.AsyncClient(timeout=self.settings.request_timeout_seconds) as client:
                async with client.stream(
                    "POST",
                    url,
                    headers=headers,
                    json=payload,
                ) as response:
                    if response.status_code >= 400:
                        body = await response.aread()
                        message = body.decode("utf-8", errors="replace") or f"HTTP {response.status_code}"
                        if is_recoverable_status(response.status_code):
                            raise _RecoverableStreamError(message, "upstream_stream_error", "model_gateway_failed")
                        yield self._error_sse(request, message, "upstream_stream_error", "model_gateway_failed")
                        yield "data: [DONE]\n\n"
                        return

                    saw_done = False
                    async for line in response.aiter_lines():
                        if not line:
                            yield "\n"
                        elif line.startswith("data:"):
                            if line[len("data:"):].strip() == "[DONE]":
                                saw_done = True
                            if request_uses_responses_api(request):
                                async for event in self._responses_stream_line_to_chat_sse(request, line):
                                    yield event
                            else:
                                yield f"{line}\n\n"
                    if not saw_done:
                        raise _RecoverableStreamError("上游模型流式响应中断，未收到完成标记", "upstream_stream_error", "model_gateway_failed")
        except httpx.TimeoutException:
            raise _RecoverableStreamError("上游模型流式响应超时", "upstream_stream_timeout", "model_gateway_timeout")
        except httpx.HTTPError as exception:
            if is_recoverable_stream_error(exception):
                raise _RecoverableStreamError(str(exception) or "上游模型流式连接失败", "upstream_stream_error", "model_gateway_failed")
            yield self._error_sse(request, str(exception) or "上游模型流式连接失败", "upstream_stream_error", "model_gateway_failed")
            yield "data: [DONE]\n\n"

    def _sse_content_delta(self, event: str) -> str:
        raw = self._sse_json_payload(event)
        if not isinstance(raw, dict):
            return ""
        choices = raw.get("choices")
        if not isinstance(choices, list) or not choices:
            return ""
        choice = choices[0]
        if not isinstance(choice, dict):
            return ""
        delta = choice.get("delta")
        if not isinstance(delta, dict):
            return ""
        content = delta.get("content")
        return content if isinstance(content, str) else ""

    def _replace_sse_content_delta(self, event: str, content: str) -> str:
        raw = self._sse_json_payload(event)
        if not isinstance(raw, dict):
            return event
        choices = raw.get("choices")
        if not isinstance(choices, list) or not choices or not isinstance(choices[0], dict):
            return event
        delta = choices[0].get("delta")
        if not isinstance(delta, dict):
            return event
        delta["content"] = content
        return f"data: {json.dumps(raw, ensure_ascii=False)}\n\n"

    def _sse_json_payload(self, event: str) -> Any:
        for line in event.splitlines():
            if not line.startswith("data:"):
                continue
            data = line[len("data:"):].strip()
            if not data or data == "[DONE]":
                return None
            try:
                return json.loads(data)
            except json.JSONDecodeError:
                return None
        return None

    def _payload(self, request: ChatCompletionRequest, *, stream: bool) -> dict[str, Any]:
        payload = strip_transport_params(request.model_dump(exclude_none=True))
        payload["messages"] = self._messages_with_images(request, payload.get("messages", []))
        payload["stream"] = stream
        if request_uses_responses_api(request):
            messages = payload.pop("messages", [])
            payload["input"] = self._responses_input(messages)
            tools = payload.get("tools")
            if tools is not None:
                payload["tools"] = self._responses_tools(tools)
            max_tokens = payload.pop("max_tokens", None)
            if max_tokens is not None:
                payload["max_output_tokens"] = max_tokens
            reasoning_effort = payload.pop("reasoning_effort", None)
            if reasoning_effort is not None:
                payload["reasoning"] = {"effort": reasoning_effort}
        return payload

    def _messages_with_images(self, request: ChatCompletionRequest, messages: Any) -> list[Any]:
        if not isinstance(messages, list):
            messages = []
        images = self._request_image_content_parts(request, responses=False)
        if not images:
            return messages

        results = [dict(item) if isinstance(item, dict) else item for item in messages]
        for index in range(len(results) - 1, -1, -1):
            message = results[index]
            if not isinstance(message, dict) or message.get("role") != "user":
                continue
            text_parts = self._chat_content_parts(message.get("content"))
            message["content"] = [*text_parts, *images]
            return results
        results.append({"role": "user", "content": images})
        return results

    def _chat_content_parts(self, content: Any) -> list[dict[str, Any]]:
        if isinstance(content, list):
            return content
        if content is None:
            return []
        text = str(content)
        return [{"type": "text", "text": text}] if text else []

    def _request_image_content_parts(self, request: ChatCompletionRequest, *, responses: bool) -> list[dict[str, Any]]:
        files = request_extra(request, "files")
        if not isinstance(files, list):
            return []
        parts: list[dict[str, Any]] = []
        for item in files:
            if not isinstance(item, dict):
                continue
            data_url = str(item.get("data_url") or item.get("dataUrl") or "")
            if not data_url.startswith("data:image/"):
                continue
            if responses:
                parts.append({"type": "input_image", "image_url": data_url})
            else:
                parts.append({"type": "image_url", "image_url": {"url": data_url}})
        return parts

    def _headers(self, request: ChatCompletionRequest | None = None, *, accept: str) -> dict[str, str]:
        api_key = require_request_api_key(request)
        return {
            "Accept": accept,
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        }

    def _v1_url(self, request: ChatCompletionRequest, path: str) -> str:
        return f"{require_request_v1_base_url(request)}{path}"

    def _responses_input(self, messages: list[Any]) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        for message in messages or []:
            if hasattr(message, "model_dump"):
                message = message.model_dump(exclude_none=True)
            if not isinstance(message, dict):
                continue
            role = str(message.get("role") or "user")
            if role == "tool":
                call_id = str(message.get("tool_call_id") or "")
                if call_id:
                    results.append({"type": "function_call_output", "call_id": call_id, "output": str(message.get("content") or "")})
                continue
            tool_calls = message.get("tool_calls")
            if role == "assistant" and isinstance(tool_calls, list) and tool_calls:
                results.extend(self._responses_function_calls(tool_calls))
                continue
            content = message.get("content") or ""
            if isinstance(content, list):
                converted_content = []
                for part in content:
                    if isinstance(part, dict) and part.get("type") == "image_url":
                        image_url = part.get("image_url")
                        url = image_url.get("url") if isinstance(image_url, dict) else image_url
                        if url:
                            converted_content.append({"type": "input_image", "image_url": url})
                    elif isinstance(part, dict) and part.get("type") == "text":
                        converted_content.append({"type": "input_text", "text": str(part.get("text") or "")})
                    else:
                        converted_content.append(part)
                content = converted_content
            results.append({"role": role, "content": content})
        return results

    def _responses_function_calls(self, tool_calls: list[Any]) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        for tool_call in tool_calls:
            if not isinstance(tool_call, dict):
                continue
            function = tool_call.get("function")
            if not isinstance(function, dict):
                continue
            name = str(function.get("name") or "")
            if not name:
                continue
            arguments = function.get("arguments", "{}")
            results.append(
                {
                    "type": "function_call",
                    "call_id": str(tool_call.get("id") or f"call_{uuid.uuid4().hex}"),
                    "name": name,
                    "arguments": arguments if isinstance(arguments, str) else json.dumps(arguments or {}, ensure_ascii=False),
                }
            )
        return results

    def _responses_tools(self, tools: Any) -> Any:
        if not isinstance(tools, list):
            return tools
        results: list[dict[str, Any]] = []
        for tool in tools:
            if not isinstance(tool, dict):
                continue
            function = tool.get("function")
            if tool.get("type") == "function" and isinstance(function, dict):
                results.append(
                    {
                        "type": "function",
                        "name": function.get("name"),
                        "description": function.get("description", ""),
                        "parameters": function.get("parameters") or {"type": "object", "properties": {}},
                    }
                )
            else:
                results.append(tool)
        return results

    async def _responses_stream_line_to_chat_sse(self, request: ChatCompletionRequest, line: str) -> AsyncIterator[str]:
        data = line[len("data:") :].strip()
        if data == "[DONE]":
            yield "data: [DONE]\n\n"
            return
        try:
            event = json.loads(data)
        except json.JSONDecodeError:
            return
        event_type = str(event.get("type") or "")
        if event_type == "response.output_text.delta" and event.get("delta") is not None:
            yield self._chunk_sse(
                completion_id=str(event.get("response_id") or event.get("id") or self._completion_id()),
                created=int(time.time()),
                model=request.model,
                content=str(event.get("delta")),
                finish_reason=None,
            )
        elif event_type == "response.completed":
            response = event.get("response") if isinstance(event.get("response"), dict) else {}
            text = self._responses_output_text(response)
            if text:
                yield self._chunk_sse(
                    completion_id=str(response.get("id") or event.get("id") or self._completion_id()),
                    created=int(time.time()),
                    model=request.model,
                    content=text,
                    finish_reason=None,
                )
            yield self._chunk_sse(
                completion_id=str(response.get("id") or event.get("id") or self._completion_id()),
                created=int(time.time()),
                model=request.model,
                content="",
                finish_reason="stop",
            )

    def _responses_to_chat_completion(self, response: dict[str, Any], request: ChatCompletionRequest) -> dict[str, Any]:
        tool_calls = self._responses_tool_calls(response)
        message: dict[str, Any] = {"role": "assistant", "content": "" if tool_calls else self._responses_output_text(response)}
        if tool_calls:
            message["tool_calls"] = tool_calls
        return {
            "id": str(response.get("id") or f"resp-{uuid.uuid4().hex}"),
            "object": "chat.completion",
            "created": int(time.time()),
            "model": str(response.get("model") or request.model),
            "choices": [
                {
                    "index": 0,
                    "message": message,
                    "finish_reason": "tool_calls" if tool_calls else str(response.get("status") or "stop"),
                }
            ],
            **({"usage": response["usage"]} if response.get("usage") is not None else {}),
        }

    def _responses_tool_calls(self, response: dict[str, Any]) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        output = response.get("output")
        if not isinstance(output, list):
            return results
        for item in output:
            if not isinstance(item, dict) or item.get("type") != "function_call":
                continue
            name = str(item.get("name") or "")
            if not name:
                continue
            arguments = item.get("arguments", "{}")
            results.append(
                {
                    "id": str(item.get("call_id") or item.get("id") or f"call_{uuid.uuid4().hex}"),
                    "type": "function",
                    "function": {
                        "name": name,
                        "arguments": arguments if isinstance(arguments, str) else json.dumps(arguments or {}, ensure_ascii=False),
                    },
                }
            )
        return results

    def _responses_output_text(self, response: dict[str, Any]) -> str:
        output_text = response.get("output_text")
        if output_text is not None:
            return str(output_text)
        output = response.get("output")
        if not isinstance(output, list):
            return ""
        parts: list[str] = []
        for item in output:
            if not isinstance(item, dict):
                continue
            content = item.get("content")
            if not isinstance(content, list):
                continue
            for part in content:
                if isinstance(part, dict) and part.get("text") is not None:
                    parts.append(str(part["text"]))
        return "".join(parts)

    def _local_completion(self, request: ChatCompletionRequest) -> dict[str, Any]:
        content = self._local_text(request)
        return {
            "id": self._completion_id(),
            "object": "chat.completion",
            "created": int(time.time()),
            "model": request.model,
            "choices": [
                {
                    "index": 0,
                    "message": {"role": "assistant", "content": content},
                    "finish_reason": "stop",
                }
            ],
        }

    async def _local_stream(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        completion_id = self._completion_id()
        created = int(time.time())
        text = self._local_text(request)
        for index in range(0, len(text), 6):
            yield self._chunk_sse(
                completion_id=completion_id,
                created=created,
                model=request.model,
                content=text[index : index + 6],
                finish_reason=None,
            )
        yield self._chunk_sse(
            completion_id=completion_id,
            created=created,
            model=request.model,
            content="",
            finish_reason="stop",
        )
        yield "data: [DONE]\n\n"

    def _chunk_sse(
        self,
        *,
        completion_id: str,
        created: int,
        model: str,
        content: str,
        finish_reason: str | None,
    ) -> str:
        delta = {} if finish_reason else {"content": content}
        event = {
            "id": completion_id,
            "object": "chat.completion.chunk",
            "created": created,
            "model": model,
            "choices": [{"index": 0, "delta": delta, "finish_reason": finish_reason}],
        }
        return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

    def _error_sse(self, request: ChatCompletionRequest, message: str, error_type: str, code: str) -> str:
        event = {
            "id": self._completion_id(),
            "object": "chat.completion.chunk",
            "created": int(time.time()),
            "model": request.model,
            "error": {
                "message": message,
                "type": error_type,
                "code": code,
            },
        }
        return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

    def _local_text(self, request: ChatCompletionRequest) -> str:
        last_user_content = ""
        for message in reversed(request.messages):
            if message.role == "user" and isinstance(message.content, str):
                last_user_content = message.content
                break
        if not last_user_content:
            last_user_content = "空消息"
        return (
            "Python AI 网关已接收到请求，但当前未配置 OpenAI-compatible 上游。"
            f"模型为 {request.model}，最后一条用户消息为：{last_user_content}"
        )

    def _upstream_error_message(self, response: httpx.Response) -> str:
        try:
            payload = response.json()
        except Exception:
            return f"上游模型调用失败: HTTP {response.status_code}"
        error = payload.get("error") if isinstance(payload, dict) else None
        if isinstance(error, dict) and error.get("message"):
            return str(error["message"])
        return f"上游模型调用失败: HTTP {response.status_code}"

    def _completion_id(self) -> str:
        return f"chatcmpl-{uuid.uuid4().hex}"
