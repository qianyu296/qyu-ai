from __future__ import annotations

from typing import Any
import json

import httpx

from app.schemas.chat import ChatCompletionRequest
from app.services.upstream_routing import request_extra


CONTINUE_PROMPT = "上一条回复因上游连接中断。请从刚才 assistant 内容的最后一个字符之后继续，不要重复任何已经输出过的内容，不要重新开始。"


def failover_candidates(request: ChatCompletionRequest) -> list[dict[str, Any]]:
    config = request_extra(request, "upstream_failover")
    if not isinstance(config, dict) or config.get("enabled") is not True:
        return []
    raw_candidates = config.get("candidates")
    if not isinstance(raw_candidates, list):
        return []
    candidates: list[dict[str, Any]] = []
    for item in raw_candidates:
        if not isinstance(item, dict):
            continue
        if item.get("base_url") and item.get("api_key") and item.get("model"):
            candidates.append(dict(item))
    max_attempts = _positive_int(config.get("max_attempts"), 2)
    return candidates[: max_attempts + 1]


def request_for_candidate(
    request: ChatCompletionRequest,
    candidate: dict[str, Any],
    partial_content: str,
) -> ChatCompletionRequest:
    update = {
        "model": str(candidate.get("model") or request.model),
        "base_url": candidate.get("base_url"),
        "api_key": candidate.get("api_key"),
        "upstream_id": candidate.get("upstream_id"),
    }
    if candidate.get("endpoint"):
        update["endpoint"] = candidate.get("endpoint")
    if partial_content.strip():
        update["messages"] = _messages_with_partial(request, partial_content)
    return request.model_copy(update=update)


def route_switch_event(
    *,
    from_upstream_id: str,
    to_upstream_id: str,
    attempt: int,
    reason: str,
) -> str:
    payload = {
        "type": "stream_route_switch",
        "from_upstream_id": from_upstream_id,
        "to_upstream_id": to_upstream_id,
        "attempt": attempt,
        "reason": reason,
    }
    return f"data: {json.dumps(payload, ensure_ascii=False)}\n\n"


def is_recoverable_stream_error(exception: BaseException) -> bool:
    if isinstance(exception, (httpx.TimeoutException, httpx.ConnectError, httpx.ReadError, httpx.RemoteProtocolError)):
        return True
    status_code = getattr(exception, "status_code", None)
    if isinstance(status_code, int) and is_recoverable_status(status_code):
        return True
    response = getattr(exception, "response", None)
    response_status = getattr(response, "status_code", None)
    if isinstance(response_status, int) and is_recoverable_status(response_status):
        return True
    text = f"{exception.__class__.__name__} {exception}".lower()
    return any(marker in text for marker in (
        "401",
        "403",
        "408",
        "429",
        "500",
        "502",
        "503",
        "504",
        "connection reset",
        "server disconnected",
        "remote protocol",
        "eof",
        "timeout",
        "temporarily unavailable",
    ))


def is_recoverable_status(status_code: int) -> bool:
    return status_code in {401, 403, 408, 429, 500, 502, 503, 504}


def trim_overlap(partial_content: str, continuation: str, *, max_overlap: int = 400, min_overlap: int = 20) -> str:
    if not partial_content or not continuation:
        return continuation
    left = partial_content[-max_overlap:]
    right = continuation[:max_overlap]
    upper = min(len(left), len(right), max_overlap)
    for size in range(upper, min_overlap - 1, -1):
        if left[-size:] == right[:size]:
            return continuation[size:]
    return continuation


def _messages_with_partial(request: ChatCompletionRequest, partial_content: str) -> list[dict[str, Any]]:
    messages: list[dict[str, Any]] = []
    for message in request.messages:
        if hasattr(message, "model_dump"):
            messages.append(message.model_dump(exclude_none=True))
        elif isinstance(message, dict):
            messages.append(dict(message))
    messages.append({"role": "assistant", "content": partial_content})
    messages.append({"role": "user", "content": CONTINUE_PROMPT})
    return messages


def _positive_int(value: Any, fallback: int) -> int:
    try:
        parsed = int(value)
    except (TypeError, ValueError):
        return fallback
    return parsed if parsed > 0 else fallback
