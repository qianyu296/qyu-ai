from collections.abc import AsyncIterator
import json
import time
import uuid
from typing import Any

import httpx

from app.core.config import Settings
from app.schemas.chat import ChatCompletionRequest
from app.services.errors import GatewayError
from app.services.upstream_routing import request_endpoint, request_uses_responses_api, require_request_api_key, require_request_v1_base_url, strip_transport_params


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
        try:
            payload = self._payload(request, stream=True)
            url = self._v1_url(request, request_endpoint(request))
            headers = self._headers(request, accept="text/event-stream")
        except GatewayError as error:
            yield self._error_sse(request, error.message, error.error_type, error.code)
            yield "data: [DONE]\n\n"
            return

        async with httpx.AsyncClient(timeout=None) as client:
            async with client.stream(
                "POST",
                url,
                headers=headers,
                json=payload,
            ) as response:
                if response.status_code >= 400:
                    body = await response.aread()
                    message = body.decode("utf-8", errors="replace") or f"HTTP {response.status_code}"
                    yield self._error_sse(request, message, "upstream_stream_error", "model_gateway_failed")
                    yield "data: [DONE]\n\n"
                    return

                async for line in response.aiter_lines():
                    if not line:
                        yield "\n"
                    elif line.startswith("data:"):
                        if request_uses_responses_api(request):
                            async for event in self._responses_stream_line_to_chat_sse(request, line):
                                yield event
                        else:
                            yield f"{line}\n\n"

    def _payload(self, request: ChatCompletionRequest, *, stream: bool) -> dict[str, Any]:
        payload = strip_transport_params(request.model_dump(exclude_none=True))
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
            results.append({"role": role, "content": message.get("content") or ""})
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
