from collections.abc import AsyncIterator
import json
import time
import uuid
from typing import Any

import httpx

from app.core.config import Settings
from app.schemas.chat import ChatCompletionRequest
from app.services.errors import GatewayError
from app.services.upstream_routing import require_request_api_key, require_request_v1_base_url, strip_transport_params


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
                self._v1_url(request, "/chat/completions"),
                headers=self._headers(request, accept="application/json"),
                json=payload,
            )
        if response.status_code >= 400:
            raise GatewayError(self._upstream_error_message(response))
        return response.json()

    async def stream_chat_completion(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        try:
            payload = self._payload(request, stream=True)
            url = self._v1_url(request, "/chat/completions")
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
                        yield f"{line}\n\n"

    def _payload(self, request: ChatCompletionRequest, *, stream: bool) -> dict[str, Any]:
        payload = strip_transport_params(request.model_dump(exclude_none=True))
        payload["stream"] = stream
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
