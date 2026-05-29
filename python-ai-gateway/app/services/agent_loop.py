import json
from typing import Any

from app.schemas.chat import ChatCompletionRequest
from app.services.openai_compatible_client import GatewayError
from app.services.tool_call_service import ToolCallService


class FunctionCallingAgentLoop:
    """Small custom function-calling loop for ordinary JSON tools."""

    def __init__(self, chat_client: Any, tool_call_service: ToolCallService, max_rounds: int) -> None:
        self.chat_client = chat_client
        self.tool_call_service = tool_call_service
        self.max_rounds = max_rounds

    async def complete(self, request: ChatCompletionRequest) -> dict[str, Any]:
        current = request
        response = await self.chat_client.complete_chat(current)

        for _ in range(self.max_rounds):
            tool_calls = self._tool_calls(response)
            if not tool_calls:
                return response

            current = await self._append_tool_results(current, response, tool_calls)
            response = await self.chat_client.complete_chat(current)
        return response

    async def _append_tool_results(
        self,
        request: ChatCompletionRequest,
        response: dict[str, Any],
        tool_calls: list[dict[str, Any]],
    ) -> ChatCompletionRequest:
        messages = [message.model_dump(exclude_none=True) for message in request.messages]
        messages.append(self._assistant_tool_call_message(response))

        for tool_call in tool_calls:
            name, arguments = self._function_call(tool_call)
            if not name:
                messages.append(self._tool_result_message(tool_call.get("id", ""), "unknown_tool", {"error": "missing function.name"}))
                continue
            result = await self.tool_call_service.call(name, arguments)
            messages.append(self._tool_result_message(str(tool_call.get("id") or ""), name, result))

        payload = request.model_dump(exclude_none=True)
        payload["messages"] = messages
        payload["stream"] = False
        return ChatCompletionRequest.model_validate(payload)

    def _tool_calls(self, response: dict[str, Any]) -> list[dict[str, Any]]:
        choices = response.get("choices")
        if not isinstance(choices, list) or not choices:
            return []
        message = choices[0].get("message") if isinstance(choices[0], dict) else None
        tool_calls = message.get("tool_calls") if isinstance(message, dict) else None
        return [item for item in tool_calls if isinstance(item, dict)] if isinstance(tool_calls, list) else []

    def _assistant_tool_call_message(self, response: dict[str, Any]) -> dict[str, Any]:
        choices = response.get("choices")
        if isinstance(choices, list) and choices and isinstance(choices[0], dict):
            message = choices[0].get("message")
            if isinstance(message, dict):
                return message
        return {"role": "assistant", "content": ""}

    def _function_call(self, tool_call: dict[str, Any]) -> tuple[str, dict[str, Any]]:
        function = tool_call.get("function")
        if not isinstance(function, dict):
            return "", {}
        name = str(function.get("name") or "")
        arguments = function.get("arguments", {})
        if isinstance(arguments, dict):
            return name, arguments
        if isinstance(arguments, str) and arguments.strip():
            try:
                parsed = json.loads(arguments)
            except json.JSONDecodeError as exception:
                raise GatewayError("工具参数不是合法 JSON", error_type="tool_argument_error", code="invalid_tool_arguments") from exception
            return name, parsed if isinstance(parsed, dict) else {"value": parsed}
        return name, {}

    def _tool_result_message(self, tool_call_id: str, tool_name: str, result: dict[str, Any]) -> dict[str, Any]:
        return {
            "role": "tool",
            "tool_call_id": tool_call_id,
            "name": tool_name,
            "content": json.dumps(result, ensure_ascii=False),
        }
