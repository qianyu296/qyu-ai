from typing import Any

from app.schemas.chat import ChatCompletionRequest
from app.services.errors import GatewayError


TRANSPORT_PARAM_KEYS = {
    "endpoint",
    "upstream_id",
    "upstreamId",
    "baseUrl",
    "base_url",
    "apiKey",
    "api_key",
    "baseModelId",
    "base_model_id",
    "background_tasks",
    "chat_id",
    "features",
    "files",
    "filter_ids",
    "folder_id",
    "id",
    "message_ids",
    "mcp_config",
    "model_item",
    "parent_id",
    "session_id",
    "skill_ids",
    "terminal_id",
    "tool_ids",
    "tool_servers",
    "user_message",
    "upstream_failover",
    "variables",
}

RESPONSES_ENDPOINT = "/responses"
CHAT_COMPLETIONS_ENDPOINT = "/chat/completions"


def request_extra(request: ChatCompletionRequest, key: str) -> Any:
    return getattr(request, key, None)


def first_request_text(request: ChatCompletionRequest | None, *keys: str) -> str:
    if request is None:
        return ""
    for key in keys:
        value = request_extra(request, key)
        if value is None:
            continue
        text = str(value).strip()
        if text:
            return text
    return ""


def require_request_api_key(request: ChatCompletionRequest) -> str:
    api_key = first_request_text(request, "api_key", "apiKey")
    if api_key:
        return api_key
    raise GatewayError(
        "缺少 Java 传入的上游 API Key，请在 Java 后端模型配置或默认上游中配置 api_key",
        status_code=400,
        error_type="configuration_error",
        code="request_upstream_api_key_missing",
    )


def require_request_v1_base_url(request: ChatCompletionRequest) -> str:
    base_url = normalize_v1_base_url(first_request_text(request, "base_url", "baseUrl"))
    if base_url:
        return base_url
    raise GatewayError(
        "缺少 Java 传入的上游 Base URL，请在 Java 后端模型配置或默认上游中配置 base_url",
        status_code=400,
        error_type="configuration_error",
        code="request_upstream_base_url_missing",
    )


def has_request_upstream(request: ChatCompletionRequest) -> bool:
    return bool(first_request_text(request, "base_url", "baseUrl") and first_request_text(request, "api_key", "apiKey"))


def request_endpoint(request: ChatCompletionRequest) -> str:
    endpoint = first_request_text(request, "endpoint").lower()
    if endpoint == "responses" or endpoint.endswith("/responses"):
        return RESPONSES_ENDPOINT
    return CHAT_COMPLETIONS_ENDPOINT


def request_uses_responses_api(request: ChatCompletionRequest) -> bool:
    return request_endpoint(request) == RESPONSES_ENDPOINT


def normalize_v1_base_url(raw_base_url: str) -> str:
    base_url = (raw_base_url or "").strip().rstrip("/")
    for suffix in ("/chat/completions", "/responses", "/models"):
        if base_url.lower().endswith(suffix):
            base_url = base_url[: -len(suffix)].rstrip("/")
            break
    if base_url and not base_url.lower().endswith("/v1"):
        base_url = f"{base_url}/v1"
    return base_url


def strip_transport_params(payload: dict[str, Any]) -> dict[str, Any]:
    return {key: value for key, value in payload.items() if key not in TRANSPORT_PARAM_KEYS}
