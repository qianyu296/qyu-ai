from typing import Any

import httpx

from app.core.config import Settings
from app.services.openai_compatible_client import GatewayError


class ToolCallService:
    """Executes model-selected tools through Java's internal boundary."""

    def __init__(self, settings: Settings) -> None:
        self.settings = settings

    async def call(self, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        if not self.settings.java_tool_execution_enabled:
            raise GatewayError(
                "Python 工具循环未配置 Java 内部工具执行端点",
                error_type="configuration_error",
                code="tool_executor_unavailable",
            )

        async with httpx.AsyncClient(timeout=self.settings.request_timeout_seconds) as client:
            response = await client.post(
                self._url("/api/internal/tools/call"),
                headers={
                    "Authorization": f"Bearer {self.settings.java_internal_token}",
                    "Content-Type": "application/json",
                    "Accept": "application/json",
                    "X-Model-Gateway-Source": "python-ai-gateway",
                },
                json={"name": name, "arguments": arguments or {}},
            )
        if response.status_code >= 400:
            raise GatewayError(f"Java 工具执行失败: HTTP {response.status_code}")

        payload = response.json()
        if isinstance(payload, dict) and payload.get("success") is False:
            message = payload.get("message") or "Java 工具执行失败"
            raise GatewayError(str(message), error_type="tool_execution_error", code="tool_call_failed")
        result = payload.get("result") if isinstance(payload, dict) else None
        return result if isinstance(result, dict) else {"result": result}

    def _url(self, path: str) -> str:
        return f"{self.settings.java_internal_base_url.rstrip('/')}{path}"
