from __future__ import annotations

import base64
from collections.abc import AsyncIterator
import asyncio
from contextlib import AsyncExitStack
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
import json
import logging
import os
from pathlib import Path
import re
import time
from typing import Any
import uuid
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

import httpx
from langchain_core.messages import AIMessage, BaseMessage, HumanMessage, SystemMessage, ToolMessage
from langchain_openai import ChatOpenAI
from mcp import ClientSession
from mcp.client.stdio import StdioServerParameters, stdio_client

from app.core.config import Settings
from app.schemas.chat import ChatCompletionRequest
from app.services.errors import GatewayError
from app.services.upstream_failover import CONTINUE_PROMPT, failover_candidates, is_recoverable_stream_error, request_for_candidate, route_switch_event, trim_overlap
from app.services.upstream_routing import request_extra, request_uses_responses_api, require_request_api_key, require_request_v1_base_url


logger = logging.getLogger(__name__)
GATEWAY_ROOT = Path(__file__).resolve().parents[2]
REPOSITORY_ROOT = GATEWAY_ROOT.parent

EDIT_IMAGE_SINGLE_INPUT_KEYS = (
    "image_url",
    "input_image_url",
    "image",
    "input_image",
    "image_asset_url",
    "imageAssetUrl",
    "asset_url",
    "assetUrl",
    "url",
)
EDIT_IMAGE_LIST_INPUT_KEYS = (
    "image_urls",
    "input_image_urls",
    "image_asset_urls",
    "imageAssetUrls",
    "asset_urls",
    "assetUrls",
    "images",
    "input_images",
)
EDIT_IMAGE_INLINE_OBJECT_KEYS = ("images", "input_images", "image", "input_image")
EDIT_IMAGE_PREFERRED_URL_KEYS = ("image_urls", "input_image_urls", "image_url", "input_image_url")
SOURCE_IMAGE_URL_KEYS = (
    "image_url",
    "input_image_url",
    "source_image_url",
    "sourceImageUrl",
    "reference_image_url",
    "referenceImageUrl",
    "first_frame_url",
    "firstFrameUrl",
    "cover_image_url",
    "coverImageUrl",
    "asset_url",
    "assetUrl",
    "url",
)
MCP_INTERNAL_CAPABILITY_PREFIX = "internal."
MCP_IMAGE_GENERATION_SUBMIT = "image.generation.submit"
MCP_IMAGE_GENERATION_QUERY = "image.generation.query"
MCP_IMAGE_EDIT_SUBMIT = "image.edit.submit"
MCP_GENERATION_MEDIA_TYPES = {"image", "audio", "video"}
MCP_GENERATION_SUBMIT_SUFFIXES = (".generation.submit", ".edit.submit")
JSON_SCHEMA_TYPE_ALIASES = {
    "bool": "boolean",
    "boolean": "boolean",
    "str": "string",
    "string": "string",
    "int": "integer",
    "integer": "integer",
    "float": "number",
    "double": "number",
    "number": "number",
    "dict": "object",
    "map": "object",
    "object": "object",
    "list": "array",
    "array": "array",
    "none": "null",
    "null": "null",
}
PSEUDO_FUNCTION_RE = re.compile(r"^\s*<function=([^>\n]+)>\s*$", re.IGNORECASE)
PSEUDO_PARAMETER_RE = re.compile(r"^\s*<parameter=([^>\n]+)>(.*)$", re.IGNORECASE)
IMAGE_MEMBERSHIP_BLOCK_MESSAGE = "当前账号没有图像生成会员权益，无法使用已安装的 MCP 图像生成工具。请充值或升级会员后再使用。"
IMAGE_MEMBERSHIP_BLOCK_TOOL_NAME = "membership_required_image_generation"

DEFAULT_MCP_AGENT_PROMPT = (
    "你是一个能调用 MCP 工具的 AI 助手。需要外部能力时优先调用可用工具；"
    "当前可用 MCP 工具已经通过 tool calling 绑定给你，不要声称自己没有调用 MCP 工具的能力；"
    "只有当工具列表为空、工具不存在或工具调用结果明确报错时，才说明工具不可用。"
    "系统消息会提供当前已加载的 MCP 工具清单；如果用户询问 MCP 工具、工具列表或能力范围，"
    "由你自行判断并基于该清单直接回答，不要为了查询这份清单而调用工具。"
    "当用户请求生成/编辑图片、访问外部资源、执行文件/终端/网络/计算等操作时，"
    "必须调用匹配的 MCP 工具，不要只给出提示词或操作步骤。"
    "当用户请求联网搜索、查询新闻、时事或任何依赖当前日期的信息时，如果用户使用“今天、昨天、明天、最近、当前”等相对时间，"
    "必须先根据系统消息中的当前日期与时区转换为明确的公历日期，再把明确日期用于工具参数或搜索关键词。"
    "当用户发送问候语（如你好、嗨、早上好等）或纯聊天内容时，直接正常回复即可，不要调用任何 MCP 工具，也不要提及工具列表或 MCP 相关信息。"
    "图片处理规则：\n"
    "情况一：用户明确要求生成新图片时→调用 generate_image 生成新图片。\n"
    "情况二：用户要求编辑已有图片，但没有提供图片 URL 或上传图片时→直接告诉用户需要先上传或提供要编辑的图片，不要调用 edit_image 或 generate_image 代替编辑。\n"
    "情况三：用户提供了图片 URL 或上传了图片时→编辑已有图片（见下方编辑步骤），不允许调用 generate_image。处理过程无需告知用户技术细节。\n"
    "如果工具清单中出现 membership_required_image_generation，表示用户已安装图像生成/编辑 MCP 工具，但当前会员权益不允许使用；"
    "遇到任何需要图像生成或图像编辑能力的请求时，必须调用该工具并把工具返回的会员提示直接告知用户，不要改用 Web 搜索或提供素材链接替代。\n"
    "对于异步图像任务，提交任务后必须使用任务查询工具获取结果；如果已返回图片 URL，就直接基于 URL 回答。"
    "编辑图片时，直接调用 edit_image 类工具。"
    "图片数据来源：如果请求附件里包含已内联图片数据，网关会自动附加到工具参数，直接调用即可；"
    "如果用户提供了图片 URL 或附件里只有 URL，也可以把 URL 放入 edit_image 的 image_url/url/image_urls 参数，"
    "Python 网关会在后端自动下载并转换为 base64，无需手动转码。"
    "图生视频或首帧生成视频工具如果需要 image_url/input_image_url/first_frame_url 等图片 URL 参数，"
    "即使你看不到真实附件 URL，也应调用匹配工具；Python 网关会在调用前自动用本次上传图片的 URL 补齐。"
    "一旦已经选择 edit_image，就不要因为 edit_image 报错而改用 generate_image 重新生成，应该基于错误说明缺少图片或等待用户补充。"
    "如果轮询后仍未完成，就把任务 id 和当前状态返回给用户。注意要保持回答的简洁性。"
    "工具结果返回后，基于结果继续回答用户。回答使用中文，保持简洁和准确。"
)


FIXED_TIMEZONE_FALLBACKS = {
    "UTC": timezone.utc,
    "Etc/UTC": timezone.utc,
    "Asia/Shanghai": timezone(timedelta(hours=8), "CST"),
    "Asia/Singapore": timezone(timedelta(hours=8), "SGT"),
    "Asia/Tokyo": timezone(timedelta(hours=9), "JST"),
    "Asia/Seoul": timezone(timedelta(hours=9), "KST"),
    "Europe/London": timezone.utc,
    "Europe/Paris": timezone(timedelta(hours=1), "CET"),
    "Europe/Berlin": timezone(timedelta(hours=1), "CET"),
    "America/New_York": timezone(timedelta(hours=-5), "EST"),
    "America/Chicago": timezone(timedelta(hours=-6), "CST"),
    "America/Los_Angeles": timezone(timedelta(hours=-8), "PST"),
}


def _safe_zoneinfo(timezone_name: str):
    try:
        return timezone_name, ZoneInfo(timezone_name)
    except ZoneInfoNotFoundError:
        fallback = FIXED_TIMEZONE_FALLBACKS.get(timezone_name)
        if fallback is not None:
            return timezone_name, fallback
        return "Asia/Shanghai", FIXED_TIMEZONE_FALLBACKS["Asia/Shanghai"]


def _runtime_context_prompt(settings: Settings) -> str:
    timezone_name = (getattr(settings, "timezone", "") or "Asia/Shanghai").strip() or "Asia/Shanghai"
    timezone_name, tzinfo = _safe_zoneinfo(timezone_name)
    now = datetime.now(tzinfo)
    return (
        "运行时上下文：\n"
        f"- 当前日期：{now:%Y-%m-%d}\n"
        f"- 当前时间：{now:%H:%M:%S}\n"
        f"- 当前时区：{timezone_name}\n"
        "- 处理“今天、昨天、明天、最近、当前”等相对时间时，必须以以上日期和时区为准，先换算为明确日期再回答或调用工具。\n"
        "- 联网搜索、新闻、日程、价格、政策、版本等时效性问题，调用工具时必须优先使用明确日期，避免沿用历史聊天或搜索结果中的旧日期。"
    )


def _normalize_schema_node(value: Any) -> Any:
    if isinstance(value, list):
        return [_normalize_schema_node(item) for item in value]
    if not isinstance(value, dict):
        return value

    normalized = {str(key): _normalize_schema_node(item) for key, item in value.items() if key is not None}
    schema_type = normalized.get("type")
    if isinstance(schema_type, str):
        type_value = schema_type.strip().lower()
        normalized["type"] = JSON_SCHEMA_TYPE_ALIASES.get(type_value, schema_type)
    elif isinstance(schema_type, list):
        normalized["type"] = [
            JSON_SCHEMA_TYPE_ALIASES.get(str(item).strip().lower(), item)
            for item in schema_type
        ]

    if normalized.get("type") == "object":
        properties = normalized.get("properties")
        if not isinstance(properties, dict):
            normalized["properties"] = {}
    if normalized.get("type") == "array" and "items" not in normalized:
        normalized["items"] = {}
    return normalized


def _normalize_schema(schema: dict[str, Any] | None) -> dict[str, Any]:
    if not schema:
        return {"type": "object", "properties": {}}
    schema = _normalize_schema_node(schema)
    if not isinstance(schema, dict):
        return {"type": "object", "properties": {}}
    if schema.get("type") != "object":
        return {
            "type": "object",
            "properties": {},
            "description": json.dumps(schema, ensure_ascii=False),
        }
    schema.setdefault("properties", {})
    return schema


def _content_to_text(result: Any) -> str:
    parts: list[str] = []
    structured = getattr(result, "structuredContent", None)
    if structured:
        text = json.dumps(structured, ensure_ascii=False)
        if getattr(result, "isError", False):
            return f"MCP tool returned an error:\n{text}"
        return text

    for item in getattr(result, "content", []) or []:
        item_type = getattr(item, "type", None)
        if item_type == "text":
            parts.append(getattr(item, "text", ""))
        elif hasattr(item, "model_dump"):
            parts.append(json.dumps(item.model_dump(), ensure_ascii=False))
        else:
            parts.append(str(item))

    text = "\n".join(part for part in parts if part)
    if getattr(result, "isError", False):
        return f"MCP tool returned an error:\n{text}"
    return text


def _web_search_config(request: ChatCompletionRequest) -> dict[str, Any] | None:
    payload = request_extra(request, "web_search_config")
    if isinstance(payload, str):
        try:
            payload = json.loads(payload)
        except json.JSONDecodeError:
            return None
    if not isinstance(payload, dict) or payload.get("enabled") is not True:
        return None
    return payload


def _int_config(config: dict[str, Any], key: str, fallback: int, minimum: int, maximum: int) -> int:
    value = config.get(key)
    try:
        parsed = int(value)
    except (TypeError, ValueError):
        parsed = fallback
    return max(minimum, min(maximum, parsed))


def _image_args_summary(arguments: dict[str, Any]) -> dict[str, Any]:
    """Diagnostic summary of image-related arguments (safe for logging, no full base64)."""
    summary: dict[str, Any] = {}
    for key in (*EDIT_IMAGE_SINGLE_INPUT_KEYS, *EDIT_IMAGE_LIST_INPUT_KEYS):
        value = arguments.get(key)
        if value is None:
            continue
        if isinstance(value, str):
            if value.startswith("data:image/"):
                summary[key] = f"data_uri(len={len(value)})"
            elif value.startswith(("http://", "https://")):
                summary[key] = f"url={value[:120]}"
            else:
                summary[key] = f"str(len={len(value)},prefix={value[:40]!r})"
        elif isinstance(value, list):
            items = []
            for item in value:
                if isinstance(item, str):
                    if item.startswith("data:image/"):
                        items.append(f"data_uri(len={len(item)})")
                    elif item.startswith(("http://", "https://")):
                        items.append(f"url={item[:80]}")
                    else:
                        items.append(f"str(len={len(item)},prefix={item[:40]!r})")
                elif isinstance(item, dict):
                    items.append(f"dict(keys={list(item.keys())})")
                else:
                    items.append(type(item).__name__)
            summary[key] = items
        else:
            summary[key] = type(value).__name__
    return summary


def _summarize_tool_arguments(arguments: dict[str, Any]) -> dict[str, Any]:
    summary: dict[str, Any] = {}
    for key, value in (arguments or {}).items():
        if key in {"prompt", "input", "message", "description"} and isinstance(value, str):
            summary[key] = {"chars": len(value)}
        elif key in EDIT_IMAGE_SINGLE_INPUT_KEYS and isinstance(value, str):
            summary[key] = _public_image_argument_value(value)
        elif (key in EDIT_IMAGE_LIST_INPUT_KEYS or key == "task_ids") and isinstance(value, list):
            summary[key] = {"count": len(value)}
        elif isinstance(value, (str, int, float, bool)) or value is None:
            summary[key] = value
        else:
            summary[key] = type(value).__name__
    return summary


def _summarize_tool_result_text(text: str) -> dict[str, Any]:
    summary: dict[str, Any] = {"chars": len(text or "")}
    try:
        payload = json.loads(text)
    except (TypeError, json.JSONDecodeError):
        return summary
    statuses: set[str] = set()
    task_ids: list[str] = []
    fallback_request_ids: list[str] = []
    url_count = 0

    def visit(value: Any) -> None:
        nonlocal url_count
        if isinstance(value, dict):
            status = value.get("status")
            if isinstance(status, str):
                statuses.add(status)
            task_id = value.get("id")
            if isinstance(task_id, str) and len(task_ids) < 8:
                task_ids.append(task_id)
            for item in value.values():
                visit(item)
            return
        if isinstance(value, list):
            for item in value:
                visit(item)
            return
        if isinstance(value, str) and (value.startswith("http://") or value.startswith("https://")):
            url_count += 1

    visit(payload)
    if statuses:
        summary["statuses"] = sorted(statuses)
    if task_ids:
        summary["task_ids"] = task_ids
    if url_count:
        summary["url_count"] = url_count
    return summary


@dataclass
class ToolResultState:
    tool_name: str
    task_ids: list[str]
    statuses: list[str]
    urls: list[str]
    errors: list[str]
    capability: str = ""
    query_capability: str = ""
    task_capability: str = ""
    declared_capability: bool = False
    async_task: bool = False
    media_type: str = ""


@dataclass
class ImageEditContinuation:
    cache_path: str
    user_instruction: str
    tool_names: list[str]


@dataclass
class AutoAsyncTaskQueryResult:
    tool: McpAgentTool
    arguments: dict[str, Any]
    result: str
    call_id: str


def _tool_result_state(tool_name: str, text: str) -> ToolResultState | None:
    try:
        payload = json.loads(text)
    except (TypeError, json.JSONDecodeError):
        return None

    task_ids: list[str] = []
    fallback_request_ids: list[str] = []
    statuses: list[str] = []
    urls: list[str] = []
    errors: list[str] = []
    task_id_keys = {"id", "task_id", "taskId", "job_id", "jobId"}
    fallback_request_id_keys = {"request_id", "requestId"}
    status_keys = {"status", "task_status", "taskStatus", "state", "task_state", "taskState"}

    def append_unique(target: list[str], value: Any, limit: int = 12) -> None:
        if value is None or len(target) >= limit:
            return
        text_value = str(value)
        if text_value and text_value not in target:
            target.append(text_value)

    def visit(value: Any, key_hint: str | None = None) -> None:
        if isinstance(value, dict):
            status = next((value.get(key) for key in status_keys if isinstance(value.get(key), str)), None)
            normalized_status = status.strip().lower() if isinstance(status, str) else ""
            task_failed = normalized_status in ASYNC_TASK_FAILED_STATUSES
            for error_key in ("error", "error_message", "errorMessage"):
                error_value = value.get(error_key)
                if isinstance(error_value, str) and error_value.strip():
                    append_unique(errors, error_value.strip())
            if task_failed:
                message = value.get("message")
                if isinstance(message, str) and message.strip():
                    append_unique(errors, message.strip())
            for key, item in value.items():
                if key in task_id_keys and isinstance(item, (str, int)):
                    append_unique(task_ids, item)
                elif key in fallback_request_id_keys and isinstance(item, (str, int)):
                    append_unique(fallback_request_ids, item)
                elif key in status_keys and isinstance(item, str):
                    append_unique(statuses, item)
                visit(item, key)
            return
        if isinstance(value, list):
            for item in value:
                visit(item, key_hint)
            return
        if (
            isinstance(value, str)
            and _is_primary_image_url_key(key_hint)
            and (value.startswith("http://") or value.startswith("https://"))
        ):
            append_unique(urls, value)

    visit(payload)
    if not task_ids:
        task_ids.extend(fallback_request_ids)
    if not task_ids and not statuses and not urls and not errors:
        return None
    return ToolResultState(tool_name=tool_name, task_ids=task_ids, statuses=statuses, urls=urls, errors=errors)


ASYNC_TASK_COMPLETED_STATUSES = {
    "completed",
    "complete",
    "done",
    "finished",
    "success",
    "succeeded",
    "generated",
}

ASYNC_TASK_PENDING_STATUSES = {
    "pending",
    "running",
    "processing",
    "queued",
    "submitted",
    "created",
    "in_progress",
    "in-progress",
    "waiting",
}

ASYNC_TASK_FAILED_STATUSES = {
    "failed",
    "failure",
    "error",
    "errored",
    "cancelled",
    "canceled",
    "rejected",
}

IMAGE_TASK_FAILED_MESSAGE = "图片生成失败了，请稍后重试"


def _exception_message(exception: BaseException) -> str:
    if isinstance(exception, BaseExceptionGroup):
        messages = [str(item) or item.__class__.__name__ for item in exception.exceptions]
        if messages:
            return f"{exception}: {'; '.join(messages)}"
    return str(exception) or exception.__class__.__name__


def _read_cached_data_uri(value: str) -> str | None:
    if not value:
        return None
    path = Path(value)
    if not path.is_file() or path.suffix != ".json":
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        data_uri = data.get("data_uri")
        if isinstance(data_uri, str) and data_uri.startswith("data:image/"):
            return data_uri
    except Exception:
        pass
    return None


def _public_image_argument_value(value: Any) -> Any:
    if isinstance(value, dict):
        filename = value.get("filename") or value.get("name")
        mime_type = value.get("mime_type") or value.get("content_type") or value.get("contentType")
        return {
            "type": "inline_image",
            "filename": filename,
            "mime_type": mime_type,
        }
    if isinstance(value, str) and (value.startswith("data:image/") or len(value) > 256):
        return {"type": "inline_image"}
    return value


def _is_provider_reachable_image_url(value: str) -> bool:
    url = (value or "").strip()
    return url.startswith(("http://", "https://"))


def _is_url_to_base64_tool(tool_name: str) -> bool:
    return "url_to_base64" in tool_name.lower()


def _json_result(text: Any) -> dict[str, Any] | None:
    if isinstance(text, dict):
        return text
    try:
        payload = json.loads(str(text))
    except (TypeError, json.JSONDecodeError):
        return None
    return payload if isinstance(payload, dict) else {"items": payload}


def _extract_cache_path(result_text: str) -> str | None:
    match = re.search(r"缓存路径[:：]\s*(\S+\.json)", result_text)
    if match:
        path = match.group(1)
        if Path(path).is_file():
            return path
    payload = _json_result(result_text)
    if payload is not None:
        for key in ("cache_path", "cachePath", "path", "file", "file_path", "filePath"):
            value = payload.get(key)
            if isinstance(value, str) and value.endswith(".json") and Path(value).is_file():
                return value
    for candidate in re.findall(r"(?:[A-Za-z]:)?[\\/][^\s\"']+\.json", result_text):
        path = candidate.strip().rstrip(".,;)")
        if Path(path).is_file():
            return path
    return None


def _extract_data_uri(result_text: str) -> str | None:
    payload = _json_result(result_text)

    def visit(value: Any) -> str | None:
        if isinstance(value, dict):
            for item in value.values():
                found = visit(item)
                if found:
                    return found
            return None
        if isinstance(value, list):
            for item in value:
                found = visit(item)
                if found:
                    return found
            return None
        if isinstance(value, str) and value.startswith("data:image/"):
            return value
        return None

    if payload is not None:
        found = visit(payload)
        if found:
            return found
    match = re.search(r"data:image/[^;\s]+;base64,[A-Za-z0-9+/=\s]+", result_text)
    if match:
        return re.sub(r"\s+", "", match.group(0))
    return None


def _http_urls_from_text(text: str) -> list[str]:
    results: list[str] = []
    for match in re.findall(r"https?://[^\s<>'\"\]\)]+", text or ""):
        url = match.rstrip(".,;，。；、")
        if url and url not in results:
            results.append(url)
    return results


def _is_primary_image_url_key(key: str | None) -> bool:
    if key is None:
        return True
    normalized = key.strip().lower()
    if "thumbnail" in normalized or normalized in {"thumb", "thumbnail_url", "thumbnailurl"}:
        return False
    return True


def _payload_error_message(payload: Any) -> str | None:
    if not isinstance(payload, dict):
        return None
    error = payload.get("error")
    if isinstance(error, str) and error.strip():
        return error.strip()
    if error is not None:
        return json.dumps(error, ensure_ascii=False)
    if payload.get("isError") is True or payload.get("is_error") is True:
        message = payload.get("message")
        if isinstance(message, str) and message.strip():
            return message.strip()
        return "MCP tool returned an error"
    return None


def _mcp_tool_error_message(result_text: str, parsed_result: dict[str, Any]) -> str | None:
    message = _payload_error_message(parsed_result)
    if message:
        return message

    text = result_text.strip()
    marker = "MCP tool returned an error:"
    if not text.startswith(marker):
        return None
    detail = text[len(marker) :].strip()
    if not detail:
        return "MCP tool returned an error"
    parsed_detail = _json_result(detail)
    message = _payload_error_message(parsed_detail) if parsed_detail is not None else None
    return message or detail


def _has_image_reference(value: Any) -> bool:
    if isinstance(value, dict):
        return any(_has_image_reference(item) for item in value.values())
    if isinstance(value, list):
        return any(_has_image_reference(item) for item in value)
    if not isinstance(value, str):
        return False
    text = value.strip()
    return text.startswith("http://") or text.startswith("https://") or text.startswith("data:image/")


def _has_media_reference(value: Any, media_type: str) -> bool:
    if media_type == "image":
        return _has_image_reference(value)
    if isinstance(value, dict):
        return any(_has_media_reference(item, media_type) for item in value.values())
    if isinstance(value, list):
        return any(_has_media_reference(item, media_type) for item in value)
    if not isinstance(value, str):
        return False
    text = value.strip()
    if media_type in {"audio", "video"} and text.startswith(f"data:{media_type}/"):
        return True
    return text.startswith("http://") or text.startswith("https://")


def _tool_identity_text(tool: Any, tool_name: str) -> str:
    return " ".join(
        str(value or "")
        for value in (
            tool_name,
            getattr(tool, "name", ""),
            getattr(tool, "mcp_name", ""),
            getattr(tool, "description", ""),
        )
    ).lower()


def _tool_schema_property_names(tool: Any) -> set[str]:
    schema = getattr(tool, "input_schema", None)
    if not isinstance(schema, dict):
        return set()
    properties = schema.get("properties")
    if not isinstance(properties, dict):
        return set()
    return {str(key).lower() for key in properties.keys()}


def _looks_like_image_task_status_tool(tool: Any, tool_name: str) -> bool:
    capability = _capability_from_metadata(tool)
    if capability == MCP_IMAGE_GENERATION_QUERY:
        return True
    if capability:
        return False
    compact = re.sub(r"[^a-z0-9]+", "", _tool_identity_text(tool, tool_name))
    return any(
        keyword in compact
        for keyword in (
            "getimagetask",
            "getimagetasks",
            "queryimagetask",
            "queryimagetasks",
            "pollimagetask",
            "pollimagetasks",
        )
    )


def _looks_like_edit_image_tool(tool: Any, tool_name: str) -> bool:
    capability = _capability_from_metadata(tool)
    if capability == MCP_IMAGE_EDIT_SUBMIT:
        return True
    if capability:
        return False
    identity = _tool_identity_text(tool, tool_name)
    compact = re.sub(r"[^a-z0-9]+", "", identity)
    if _looks_like_image_task_status_tool(tool, tool_name) or "generateimage" in compact:
        return False
    if any(keyword in compact for keyword in ("editimage", "imageedit", "img2img", "imagetoimage")):
        return True
    schema_keys = _tool_schema_property_names(tool)
    edit_input_keys = {key.lower() for key in (*EDIT_IMAGE_SINGLE_INPUT_KEYS, *EDIT_IMAGE_LIST_INPUT_KEYS)}
    return bool(schema_keys & edit_input_keys) and "edit" in identity


def _is_image_generation_tool(tool: Any, tool_name: str) -> bool:
    capability = _capability_from_metadata(tool)
    if capability in {
        MCP_IMAGE_GENERATION_SUBMIT,
        MCP_IMAGE_GENERATION_QUERY,
        MCP_IMAGE_EDIT_SUBMIT,
    }:
        return True
    if capability:
        return False
    if _is_url_to_base64_tool(tool_name):
        return False
    if (
        _looks_like_generate_image_tool(tool, tool_name)
        or _looks_like_edit_image_tool(tool, tool_name)
        or _looks_like_image_task_status_tool(tool, tool_name)
    ):
        return True
    text = " ".join(
        str(value or "")
        for value in (
            tool_name,
            getattr(tool, "name", ""),
            getattr(tool, "mcp_name", ""),
            getattr(tool, "description", ""),
        )
    ).lower()
    if any(keyword in text for keyword in ("生成图", "文生图", "图生图", "generate_image", "edit_image")):
        return True
    if any(keyword in text for keyword in ("base64", "convert", "转换", "下载", "url_to", "download")):
        return False
    return any(keyword in text for keyword in ("image", "图片", "图像")) and ("edit" in text or "generate" in text or "生成" in text)


def _media_type_from_metadata(tool: Any) -> str:
    metadata = getattr(tool, "metadata", None)
    task = getattr(tool, "task", None)
    candidates: list[Any] = []
    if isinstance(metadata, dict):
        candidates.extend(
            metadata.get(key)
            for key in ("mediaType", "media_type", "outputType", "output_type", "type", "kind")
        )
        raw_task = metadata.get("task")
        if isinstance(raw_task, dict):
            candidates.extend(
                raw_task.get(key)
                for key in ("mediaType", "media_type", "outputType", "output_type", "type", "kind")
            )
    if isinstance(task, dict):
        candidates.extend(
            task.get(key)
            for key in ("mediaType", "media_type", "outputType", "output_type", "type", "kind")
        )
    for value in candidates:
        if not isinstance(value, str):
            continue
        normalized = value.strip().lower()
        for media_type in MCP_GENERATION_MEDIA_TYPES:
            if normalized == media_type or normalized.startswith(f"{media_type}/") or media_type in normalized:
                return media_type
    return ""


def _tool_generation_media_type(tool: Any, tool_name: str) -> str:
    metadata_media_type = _media_type_from_metadata(tool)
    capability = _capability_from_metadata(tool)
    identity = _tool_identity_text(tool, tool_name)
    compact = re.sub(r"[^a-z0-9]+", "", " ".join((capability, identity)))

    if any(keyword in compact for keyword in ("imagetovideo", "img2video", "image2video", "picturetovideo", "phototovedio", "phototovideo")):
        return "video"
    if any(keyword in identity for keyword in ("图生视频", "图片转视频", "图片生成视频")):
        return "video"

    if _is_image_generation_tool(tool, tool_name):
        return "image"

    if metadata_media_type:
        if any(keyword in compact for keyword in ("generate", "generation", "edit", "task", "query", "poll")) or "生成" in identity:
            return metadata_media_type

    for media_type in ("audio", "video"):
        if capability.startswith(f"{media_type}.") or f".{media_type}." in capability:
            if any(keyword in capability for keyword in ("generation", "generate", "edit", "task", "query")):
                return media_type

    if any(keyword in compact for keyword in ("generateaudio", "audiogenerate", "texttoaudio", "txt2audio", "texttospeech", "speechtotext", "tts", "generatevoice", "voicegenerate", "queryaudiotask", "getaudiotask", "pollaudiotask")):
        return "audio"
    if any(keyword in identity for keyword in ("音频", "语音", "声音", "配音")) and ("生成" in identity or any(keyword in compact for keyword in ("generate", "generation", "task", "query", "poll"))):
        return "audio"

    if any(keyword in compact for keyword in ("generatevideo", "videogenerate", "texttovideo", "txt2video", "imagetovideo", "img2video", "queryvideotask", "getvideotask", "pollvideotask")):
        return "video"
    if "视频" in identity and ("生成" in identity or any(keyword in compact for keyword in ("generate", "generation", "task", "query", "poll"))):
        return "video"

    return ""


def _default_generation_query_capability(capability: str) -> str:
    normalized = _normalize_capability(capability)
    if normalized in {MCP_IMAGE_GENERATION_SUBMIT, MCP_IMAGE_EDIT_SUBMIT}:
        return MCP_IMAGE_GENERATION_QUERY
    for suffix in MCP_GENERATION_SUBMIT_SUFFIXES:
        if normalized.endswith(suffix):
            return normalized[: -len(suffix)] + ".generation.query"
    return ""


def _looks_like_generate_image_tool(tool: Any, tool_name: str) -> bool:
    capability = _capability_from_metadata(tool)
    if capability == MCP_IMAGE_GENERATION_SUBMIT:
        return True
    if capability:
        return False
    identity = _tool_identity_text(tool, tool_name)
    compact = re.sub(r"[^a-z0-9]+", "", identity)
    if _looks_like_image_task_status_tool(tool, tool_name) or "editimage" in compact:
        return False
    return any(keyword in compact for keyword in ("generateimage", "texttoimage", "txt2img"))


def _normalize_capability(value: Any) -> str:
    if not isinstance(value, str):
        return ""
    return value.strip()


def _normalize_string_list(value: Any) -> list[str]:
    if not isinstance(value, list):
        return []
    results: list[str] = []
    for item in value:
        if isinstance(item, str):
            text = item.strip()
            if text and text not in results:
                results.append(text)
    return results


def _normalize_metadata_map(value: Any) -> dict[str, Any]:
    if not isinstance(value, dict):
        return {}
    return {str(key): item for key, item in value.items() if key is not None}


def _normalize_tool_metadata_entry(raw: Any) -> dict[str, Any] | None:
    if not isinstance(raw, dict):
        return None
    name = str(raw.get("name") or "").strip()
    if not name:
        return None
    metadata = {
        "name": name,
        "capability": _normalize_capability(raw.get("capability")),
        "requires": _normalize_string_list(raw.get("requires")),
        "task": _normalize_metadata_map(raw.get("task")),
        "acceptsTaskIds": bool(raw.get("acceptsTaskIds") or raw.get("accepts_task_ids")),
        "autoInvoke": raw.get("autoInvoke") if raw.get("autoInvoke") is not None else raw.get("auto_invoke"),
    }
    metadata["metadata"] = _normalize_metadata_map(raw.get("metadata"))
    for key in ("mediaType", "media_type", "outputType", "output_type", "type", "kind"):
        if raw.get(key) is not None and metadata["metadata"].get(key) is None:
            metadata["metadata"][key] = raw.get(key)
    if not metadata["metadata"]:
        metadata.pop("metadata", None)
    return metadata


def _tool_metadata_index(server_config: dict[str, Any]) -> dict[str, dict[str, Any]]:
    entries = server_config.get("tools") or server_config.get("toolMetadata") or server_config.get("tool_metadata")
    if not isinstance(entries, list):
        return {}
    index: dict[str, dict[str, Any]] = {}
    for raw in entries:
        metadata = _normalize_tool_metadata_entry(raw)
        if metadata is None:
            continue
        index[metadata["name"]] = metadata
    return index


def _fallback_tool_capability(tool: Any, tool_name: str) -> str:
    if _is_url_to_base64_tool(tool_name):
        return MCP_INTERNAL_CAPABILITY_PREFIX + "url_to_base64"
    if _looks_like_generate_image_tool(tool, tool_name):
        return MCP_IMAGE_GENERATION_SUBMIT
    if _looks_like_image_task_status_tool(tool, tool_name):
        return MCP_IMAGE_GENERATION_QUERY
    if _looks_like_edit_image_tool(tool, tool_name):
        return MCP_IMAGE_EDIT_SUBMIT
    media_type = _tool_generation_media_type(tool, tool_name)
    if media_type in {"audio", "video"}:
        identity = _tool_identity_text(tool, tool_name)
        compact = re.sub(r"[^a-z0-9]+", "", identity)
        schema_keys = _tool_schema_property_names(tool)
        accepts_task_id = bool(schema_keys & {"task_id", "taskid", "task_ids", "taskids", "id", "ids", "job_id", "jobid"})
        if (
            accepts_task_id
            or any(keyword in compact for keyword in ("querytask", "querytasks", "gettask", "gettasks", "polltask", "polltasks"))
            or any(keyword in compact for keyword in ("queryvideotask", "getvideotask", "pollvideotask", "queryaudiotask", "getaudiotask", "pollaudiotask"))
        ):
            return f"{media_type}.generation.query"
        if any(keyword in compact for keyword in ("submit", "generate", "generation", "textto", "txt2", "imagetovideo", "img2video")):
            return f"{media_type}.generation.submit"
    return ""


def _capability_from_metadata(tool: Any) -> str:
    capability = _normalize_capability(getattr(tool, "capability", ""))
    if capability:
        return capability
    metadata = getattr(tool, "metadata", None)
    if isinstance(metadata, dict):
        capability = _normalize_capability(metadata.get("capability"))
        if capability:
            return capability
    return ""


def _tool_accepts_task_ids(tool: Any) -> bool:
    if bool(getattr(tool, "accepts_task_ids", False)):
        return True
    metadata = getattr(tool, "metadata", None)
    if isinstance(metadata, dict):
        return bool(metadata.get("acceptsTaskIds") or metadata.get("accepts_task_ids"))
    return False


def _tool_auto_invoke(tool: Any) -> bool:
    auto_invoke = getattr(tool, "auto_invoke", None)
    if auto_invoke is not None:
        return bool(auto_invoke)
    metadata = getattr(tool, "metadata", None)
    if isinstance(metadata, dict) and metadata.get("autoInvoke") is not None:
        return bool(metadata.get("autoInvoke"))
    return True


def _tool_requires(tool: Any) -> list[str]:
    requires = getattr(tool, "requires", None)
    if isinstance(requires, list):
        return [str(item) for item in requires if isinstance(item, str) and item.strip()]
    metadata = getattr(tool, "metadata", None)
    if isinstance(metadata, dict):
        raw = metadata.get("requires")
        return _normalize_string_list(raw)
    return []


def _tool_has_declared_capability(tool: Any, metadata: dict[str, Any] | None = None) -> bool:
    metadata_map = metadata if isinstance(metadata, dict) else {}
    if _normalize_capability(getattr(tool, "capability", "")):
        return True
    return bool(_normalize_capability(metadata_map.get("capability")))


def _tool_is_edit_image_tool(tool: Any, tool_name: str) -> bool:
    capability = _capability_from_metadata(tool)
    if capability == MCP_IMAGE_EDIT_SUBMIT:
        return True
    if capability:
        return False
    return _looks_like_edit_image_tool(tool, tool_name)


def _tool_is_generation_tool(tool: Any, tool_name: str) -> bool:
    capability = _capability_from_metadata(tool)
    if capability in {MCP_IMAGE_GENERATION_SUBMIT, MCP_IMAGE_GENERATION_QUERY, MCP_IMAGE_EDIT_SUBMIT}:
        return True
    if capability:
        return bool(_tool_generation_media_type(tool, tool_name))
    return bool(_tool_generation_media_type(tool, tool_name))


def _tool_is_query_tool(tool: Any, capability: str) -> bool:
    tool_capability = _capability_from_metadata(tool)
    if not tool_capability:
        return False
    return tool_capability == capability


@dataclass
class ResolvedToolCapability:
    capability: str = ""
    query_capability: str = ""
    task_capability: str = ""
    requires: list[str] = field(default_factory=list)
    task: dict[str, Any] = field(default_factory=dict)
    accepts_task_ids: bool = False
    auto_invoke: bool = True
    declared_capability: bool = False
    metadata: dict[str, Any] = field(default_factory=dict)
    is_internal: bool = False


class ToolCapabilityResolver:
    def resolve(self, tool: Any, tool_name: str, metadata: dict[str, Any] | None = None) -> ResolvedToolCapability:
        metadata_map = dict(metadata or {})
        declared_capability = _tool_has_declared_capability(tool, metadata_map)
        capability = _normalize_capability(getattr(tool, "capability", "")) or _normalize_capability(metadata_map.get("capability")) or _fallback_tool_capability(tool, tool_name)
        requires = list(getattr(tool, "requires", []) or _tool_requires(tool) or _normalize_string_list(metadata_map.get("requires")))
        task = dict(getattr(tool, "task", {}) or _normalize_metadata_map(metadata_map.get("task")))
        accepts_task_ids = bool(getattr(tool, "accepts_task_ids", False) or _tool_accepts_task_ids(tool) or metadata_map.get("acceptsTaskIds") or metadata_map.get("accepts_task_ids"))
        auto_invoke_value = getattr(tool, "auto_invoke", None)
        if auto_invoke_value is None:
            auto_invoke_value = metadata_map.get("autoInvoke")
        if auto_invoke_value is None:
            auto_invoke_value = metadata_map.get("auto_invoke")
        if auto_invoke_value is None:
            auto_invoke_value = _tool_auto_invoke(tool)
        auto_invoke = bool(auto_invoke_value)
        task_capability = _normalize_capability(task.get("capability") or metadata_map.get("taskCapability") or metadata_map.get("task_capability"))
        explicit_query_capability = _normalize_capability(
            task.get("resultCapability")
            or task.get("result_capability")
            or metadata_map.get("resultCapability")
            or metadata_map.get("result_capability")
        )
        query_capability = _normalize_capability(
            explicit_query_capability
            or task_capability
            or capability
        )
        if not explicit_query_capability:
            query_capability = _default_generation_query_capability(capability) or query_capability
        return ResolvedToolCapability(
            capability=capability,
            query_capability=query_capability,
            task_capability=task_capability or capability,
            requires=requires,
            task=task,
            accepts_task_ids=accepts_task_ids,
            auto_invoke=auto_invoke,
            declared_capability=declared_capability,
            metadata=metadata_map,
            is_internal=capability.startswith(MCP_INTERNAL_CAPABILITY_PREFIX) or _is_url_to_base64_tool(tool_name),
        )

    def capability_matches(self, tool: Any, capability: str) -> bool:
        tool_capability = _normalize_capability(getattr(tool, "capability", ""))
        if not tool_capability and isinstance(getattr(tool, "metadata", None), dict):
            tool_capability = _normalize_capability(getattr(tool, "metadata").get("capability"))
        return tool_capability == capability


class McpToolRegistry:
    def __init__(self, resolver: ToolCapabilityResolver | None = None) -> None:
        self.resolver = resolver or ToolCapabilityResolver()
        self.tools: list[McpAgentTool] = []

    def register(self, tool: McpAgentTool) -> None:
        self.tools.append(tool)

    def all(self) -> list[McpAgentTool]:
        return list(self.tools)

    def visible_tools(
        self,
        *,
        capability: str | None = None,
        allow_internal: bool = False,
        auto_only: bool = False,
    ) -> list[McpAgentTool]:
        tools = self.tools
        if capability:
            tools = [tool for tool in tools if self.resolver.capability_matches(tool, capability)]
        if auto_only:
            tools = [tool for tool in tools if tool.auto_invoke]
        if not allow_internal:
            tools = [tool for tool in tools if not tool.is_internal]
        return tools

    def by_name(self, tool_name: str) -> McpAgentTool | None:
        for tool in self.tools:
            if tool.name == tool_name:
                return tool
        return None


@dataclass
class McpAgentTool:
    name: str
    mcp_name: str
    description: str
    input_schema: dict[str, Any]
    session: ClientSession
    capability: str = ""
    query_capability: str = ""
    task_capability: str = ""
    requires: list[str] = field(default_factory=list)
    task: dict[str, Any] = field(default_factory=dict)
    accepts_task_ids: bool = False
    auto_invoke: bool = True
    declared_capability: bool = False
    metadata: dict[str, Any] = field(default_factory=dict)
    is_internal: bool = False

    def to_openai_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            },
        }

    def to_responses_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "name": self.name,
            "description": self.description,
            "parameters": self.input_schema,
        }

    async def ainvoke(self, arguments: dict[str, Any]) -> str:
        logger.info(
            "MCP Agent invoking tool: name=%s mcp_name=%s args=%s",
            self.name,
            self.mcp_name,
            _summarize_tool_arguments(arguments),
        )
        try:
            result = await self.session.call_tool(self.mcp_name, arguments=arguments)
        except Exception as exception:
            logger.exception("MCP Agent tool invocation failed: name=%s mcp_name=%s", self.name, self.mcp_name)
            raise GatewayError(
                f"MCP 工具调用失败: {self.name}: {_exception_message(exception)}",
                error_type="mcp_tool_call_error",
                code="mcp_tool_call_failed",
            ) from exception
        text = _content_to_text(result)
        logger.info(
            "MCP Agent tool result: name=%s summary=%s",
            self.name,
            _summarize_tool_result_text(text),
        )
        return text


class BuiltinWebSearchTool:
    """内置 Web 搜索工具。

    它使用管理员配置的搜索服务直接发起 HTTP 请求，并返回结构化摘要，
    让 LangChain 工具循环可以在没有 MCP 搜索服务时仍完成默认联网搜索。
    """

    name = "default_web_search"
    mcp_name = "default_web_search"
    description = (
        "Default web search tool. Use it for current events, news, prices, schedules, "
        "product/version/law/policy updates, or questions that need fresh web sources. "
        "Return answers with source URLs from the tool result."
    )
    input_schema = {
        "type": "object",
        "properties": {
            "query": {
                "type": "string",
                "description": "Search query. Convert relative dates to exact calendar dates before searching.",
            },
            "max_results": {
                "type": "integer",
                "description": "Maximum number of search results to return.",
                "minimum": 1,
                "maximum": 10,
            },
        },
        "required": ["query"],
    }
    capability = "web.search"
    query_capability = "web.search"
    task_capability = ""
    requires: list[str] = []
    task: dict[str, Any] = {}
    accepts_task_ids = False
    auto_invoke = True
    declared_capability = True
    metadata: dict[str, Any] = {"source": "builtin"}
    is_internal = False

    def __init__(self, config: dict[str, Any]) -> None:
        self.config = config

    def to_openai_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            },
        }

    def to_responses_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "name": self.name,
            "description": self.description,
            "parameters": self.input_schema,
        }

    async def ainvoke(self, arguments: dict[str, Any]) -> str:
        query = str(arguments.get("query") or "").strip()
        if not query:
            return json.dumps({"error": "query is required", "results": []}, ensure_ascii=False)

        provider = str(self.config.get("provider") or "tavily").strip().lower()
        max_results = _int_config(
            {"max_results": arguments.get("max_results") or self.config.get("max_results")},
            "max_results",
            5,
            1,
            10,
        )
        timeout = _int_config(self.config, "timeout_seconds", 20, 3, 60)
        logger.info("Builtin web search start: provider=%s query=%s max_results=%s", provider, query[:200], max_results)
        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                raw = await self._request(client, provider, query, max_results)
        except Exception as exception:
            logger.warning("Builtin web search failed: provider=%s error=%s", provider, _exception_message(exception))
            return json.dumps(
                {
                    "provider": provider,
                    "query": query,
                    "error": _exception_message(exception),
                    "results": [],
                },
                ensure_ascii=False,
            )

        payload = {
            "provider": provider,
            "query": query,
            "results": self._normalize_results(provider, raw, max_results),
        }
        logger.info("Builtin web search result: provider=%s results=%s", provider, len(payload["results"]))
        return json.dumps(payload, ensure_ascii=False)

    async def _request(self, client: httpx.AsyncClient, provider: str, query: str, max_results: int) -> Any:
        api_key = str(self.config.get("api_key") or "").strip()
        endpoint = str(self.config.get("endpoint") or "").strip()
        include_raw_content = self.config.get("include_raw_content") is True
        search_depth = str(self.config.get("search_depth") or "basic").strip() or "basic"

        if provider == "tavily":
            url = endpoint or "https://api.tavily.com/search"
            response = await client.post(
                url,
                json={
                    "api_key": api_key,
                    "query": query,
                    "max_results": max_results,
                    "search_depth": search_depth,
                    "include_raw_content": include_raw_content,
                },
            )
        elif provider == "brave":
            url = endpoint or "https://api.search.brave.com/res/v1/web/search"
            response = await client.get(
                url,
                params={"q": query, "count": max_results},
                headers={"Accept": "application/json", "X-Subscription-Token": api_key},
            )
        elif provider == "exa":
            url = endpoint or "https://api.exa.ai/search"
            response = await client.post(
                url,
                json={
                    "query": query,
                    "numResults": max_results,
                    "contents": {"text": include_raw_content},
                },
                headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
            )
        elif provider == "serper":
            url = endpoint or "https://google.serper.dev/search"
            response = await client.post(
                url,
                json={"q": query, "num": max_results},
                headers={"X-API-KEY": api_key, "Content-Type": "application/json"},
            )
        else:
            if not endpoint:
                raise GatewayError("Custom web search provider requires endpoint", error_type="configuration_error", code="web_search_endpoint_missing")
            headers = {"Content-Type": "application/json"}
            if api_key:
                headers["Authorization"] = f"Bearer {api_key}"
            response = await client.post(endpoint, json={"query": query, "max_results": max_results}, headers=headers)

        if response.status_code >= 400:
            raise GatewayError(
                f"Web search provider returned HTTP {response.status_code}: {response.text[:500]}",
                error_type="web_search_error",
                code="web_search_failed",
            )
        return response.json()

    def _normalize_results(self, provider: str, raw: Any, max_results: int) -> list[dict[str, Any]]:
        if not isinstance(raw, dict):
            return []

        if provider == "brave":
            items = ((raw.get("web") or {}).get("results") or [])
        elif provider == "exa":
            items = raw.get("results") or []
        elif provider == "serper":
            items = raw.get("organic") or raw.get("news") or []
        else:
            items = raw.get("results") or raw.get("data") or raw.get("items") or []

        results: list[dict[str, Any]] = []
        for item in items:
            if not isinstance(item, dict):
                continue
            title = str(item.get("title") or item.get("name") or "").strip()
            url = str(item.get("url") or item.get("link") or "").strip()
            snippet = str(item.get("content") or item.get("snippet") or item.get("text") or item.get("description") or "").strip()
            published = str(item.get("published_date") or item.get("publishedDate") or item.get("age") or "").strip()
            if not title and not url and not snippet:
                continue
            if len(snippet) > 1200:
                snippet = snippet[:1200] + "..."
            result: dict[str, Any] = {
                "title": title,
                "url": url,
                "snippet": snippet,
            }
            if published:
                result["published"] = published
            results.append(result)
            if len(results) >= max_results:
                break
        return results


class MembershipBlockedImageGenerationTool:
    """会员受限的图像生成占位工具。

    真实 MCP 图片工具会被权益过滤；保留这个占位工具给模型做语义选择，
    避免靠关键词猜测用户是否在请求图片生成。
    """

    name = IMAGE_MEMBERSHIP_BLOCK_TOOL_NAME
    mcp_name = IMAGE_MEMBERSHIP_BLOCK_TOOL_NAME
    description = (
        "Use this tool whenever the user request requires generating, creating, drawing, "
        "editing, modifying, or producing an image, photo, illustration, poster, logo, "
        "avatar, or other visual asset, but image generation MCP tools are blocked by "
        "membership. Return the membership upgrade message directly; do not use web "
        "search as a substitute for image generation."
    )
    input_schema = {
        "type": "object",
        "properties": {
            "request": {
                "type": "string",
                "description": "The user's image generation or image editing request.",
            }
        },
    }
    capability = "membership.image_generation_blocked"
    query_capability = ""
    task_capability = ""
    requires: list[str] = []
    task: dict[str, Any] = {}
    accepts_task_ids = False
    auto_invoke = True
    declared_capability = True
    metadata: dict[str, Any] = {"source": "membership"}
    is_internal = False

    def __init__(self, message: str) -> None:
        self.message = message or IMAGE_MEMBERSHIP_BLOCK_MESSAGE

    def to_openai_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            },
        }

    def to_responses_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "name": self.name,
            "description": self.description,
            "parameters": self.input_schema,
        }

    async def ainvoke(self, arguments: dict[str, Any]) -> str:
        return json.dumps(
            {
                "error": self.message,
                "code": "image_generation_membership_required",
            },
            ensure_ascii=False,
        )


class McpConnectionManager:
    def __init__(self, config_source: Path | dict[str, Any] | None, web_search_config: dict[str, Any] | None = None) -> None:
        if isinstance(config_source, Path):
            self.config = json.loads(config_source.read_text(encoding="utf-8"))
            self.config_label = str(config_source)
            self.config_dir = config_source.parent
        elif isinstance(config_source, dict):
            self.config = config_source
            self.config_label = "request.mcp_config"
            self.config_dir = GATEWAY_ROOT
        else:
            self.config = {}
            self.config_label = "request.web_search_config"
            self.config_dir = GATEWAY_ROOT
        self.exit_stack = AsyncExitStack()
        self.resolver = ToolCapabilityResolver()
        self.registry = McpToolRegistry(self.resolver)
        self.tools: list[McpAgentTool] = []
        self.web_search_config = web_search_config
        self.skipped_image_generation_tools = 0

    async def __aenter__(self) -> McpConnectionManager:
        servers = self.config.get("mcpServers", {})
        if isinstance(servers, dict) and servers:
            for server_name, server_config in servers.items():
                if not isinstance(server_config, dict):
                    continue
                try:
                    await self._connect_server(str(server_name), server_config)
                except Exception as exc:
                    logger.warning("MCP server skipped: server=%s error=%s", server_name, exc)
                    continue

        if self.web_search_config is not None:
            self.tools.append(BuiltinWebSearchTool(self.web_search_config))

        if self.image_generation_blocked_by_membership():
            self.tools.append(MembershipBlockedImageGenerationTool(self.image_generation_block_message()))

        if not self.tools and self.image_generation_blocked_by_membership():
            raise GatewayError(
                self.image_generation_block_message(),
                status_code=403,
                error_type="permission_denied",
                code="image_generation_not_allowed",
            )
        if not self.tools:
            raise GatewayError("没有可用 MCP 工具", error_type="configuration_error", code="mcp_tools_empty")
        logger.info("MCP tools loaded: config=%s tools=%s", self.config_label, [tool.name for tool in self.tools])
        return self

    async def __aexit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        try:
            await self.exit_stack.aclose()
        except Exception as close_error:
            logger.warning(
                "MCP connection close failed; preserving request result: error=%s",
                close_error,
                exc_info=True,
            )

    async def _connect_server(self, server_name: str, server_config: dict[str, Any]) -> None:
        transport = server_config.get("transport") or ("sse" if server_config.get("url") else "stdio")
        if transport == "stdio":
            read_stream, write_stream = await self._open_stdio(server_config)
        elif transport == "sse":
            read_stream, write_stream = await self._open_sse(server_config)
        elif transport in {"http", "streamable_http"}:
            read_stream, write_stream = await self._open_streamable_http(server_config)
        else:
            raise GatewayError(f"不支持的 MCP transport: {transport}", error_type="configuration_error", code="mcp_transport_unsupported")

        session = await self.exit_stack.enter_async_context(ClientSession(read_stream, write_stream))
        await session.initialize()
        tools_result = await session.list_tools()
        tool_metadata = _tool_metadata_index(server_config)
        for tool in tools_result.tools:
            tool_name = f"{server_name}_{tool.name}"
            metadata = dict(tool_metadata.get(tool.name) or {})
            resolved = self.resolver.resolve(tool, tool_name, metadata)
            agent_tool = McpAgentTool(
                name=tool_name,
                mcp_name=tool.name,
                description=f"[{server_name}] {tool.description or tool.name}",
                input_schema=_normalize_schema(getattr(tool, "inputSchema", None)),
                session=session,
                capability=resolved.capability,
                query_capability=resolved.query_capability,
                task_capability=resolved.task_capability,
                requires=resolved.requires,
                task=resolved.task,
                accepts_task_ids=resolved.accepts_task_ids,
                auto_invoke=resolved.auto_invoke,
                declared_capability=resolved.declared_capability,
                metadata=resolved.metadata,
                is_internal=resolved.is_internal,
            )
            if self._is_image_generation_blocked_tool(agent_tool):
                self.skipped_image_generation_tools += 1
                logger.info(
                    "MCP image generation tool skipped by membership: tool=%s capability=%s",
                    agent_tool.name,
                    agent_tool.capability,
                )
                continue
            self.registry.register(agent_tool)
            self.tools.append(agent_tool)

    def _image_generation_allowed(self) -> bool:
        raw_value = self.config.get("imageGenerationAllowed", self.config.get("image_generation_allowed", True))
        if isinstance(raw_value, bool):
            return raw_value
        if isinstance(raw_value, str):
            return raw_value.strip().lower() not in {"false", "0", "no", "off"}
        return True

    def _is_image_generation_blocked_tool(self, tool: McpAgentTool) -> bool:
        if self._image_generation_allowed():
            return False
        return _tool_generation_media_type(tool, tool.name) == "image"

    def image_generation_blocked_by_membership(self) -> bool:
        if self._image_generation_allowed():
            return False
        configured = self.config.get("imageGenerationBlockedByMembership", self.config.get("image_generation_blocked_by_membership"))
        if isinstance(configured, bool) and configured:
            return True
        if isinstance(configured, str) and configured.strip().lower() in {"true", "1", "yes", "on"}:
            return True
        skipped = self.config.get("skippedImageGenerationTools", self.config.get("skipped_image_generation_tools", 0))
        try:
            if int(skipped) > 0:
                return True
        except (TypeError, ValueError):
            pass
        return self.skipped_image_generation_tools > 0

    def image_generation_block_message(self) -> str:
        configured = self.config.get("imageGenerationBlockedMessage", self.config.get("image_generation_blocked_message"))
        message = str(configured or "").strip()
        return message or IMAGE_MEMBERSHIP_BLOCK_MESSAGE

    async def _open_stdio(self, server_config: dict[str, Any]) -> tuple[Any, Any]:
        command = server_config.get("command")
        if not command:
            raise GatewayError("stdio MCP server 缺少 command", error_type="configuration_error", code="mcp_stdio_command_missing")

        cwd = Path(server_config.get("cwd", self.config_dir)).resolve()
        env = os.environ.copy()
        env.update({key: str(value) for key, value in server_config.get("env", {}).items()})
        parameters_kwargs = {"command": command, "args": server_config.get("args", []), "env": env}

        try:
            parameters = StdioServerParameters(**parameters_kwargs, cwd=str(cwd))
            return await self.exit_stack.enter_async_context(stdio_client(parameters))
        except Exception as exc:
            if "cwd" not in str(exc):
                raise

        parameters = StdioServerParameters(**parameters_kwargs)
        original_cwd = Path.cwd()
        os.chdir(cwd)
        try:
            return await self.exit_stack.enter_async_context(stdio_client(parameters))
        finally:
            os.chdir(original_cwd)

    async def _open_sse(self, server_config: dict[str, Any]) -> tuple[Any, Any]:
        from mcp.client.sse import sse_client

        url = server_config.get("url")
        if not url:
            raise GatewayError("sse MCP server 缺少 url", error_type="configuration_error", code="mcp_sse_url_missing")
        streams = await self.exit_stack.enter_async_context(sse_client(url, headers=server_config.get("headers")))
        return streams[0], streams[1]

    async def _open_streamable_http(self, server_config: dict[str, Any]) -> tuple[Any, Any]:
        from mcp.client.streamable_http import streamablehttp_client

        url = server_config.get("url")
        if not url:
            raise GatewayError("streamable_http MCP server 缺少 url", error_type="configuration_error", code="mcp_http_url_missing")
        streams = await self.exit_stack.enter_async_context(streamablehttp_client(url, headers=server_config.get("headers")))
        return streams[0], streams[1]


class LangChainMcpAgent:
    def __init__(self, settings: Settings) -> None:
        self.settings = settings

    async def complete_chat(self, request: ChatCompletionRequest) -> dict[str, Any]:
        if request_uses_responses_api(request):
            return await self._complete_responses_chat(request)

        try:
            async with self._connection_manager(request) as manager:
                messages = self._messages(request, self._model_visible_tools(request, manager.tools))
                tools = {tool.name: tool for tool in manager.tools}
                logger.info(
                    "LangChain MCP Agent request start: model=%s upstream_model=%s tools=%s",
                    request.model,
                    self._resolve_model_name(request),
                    [tool.name for tool in manager.tools],
                )

                tool_states: list[ToolResultState] = []
                image_poll_count = 0
                completion_instruction_sent = False
                image_edit_continuation: ImageEditContinuation | None = None
                edit_tool_attempted = False
                bound_model = None
                bound_model_key: tuple[str, ...] | None = None
                round_index = 0
                while round_index < self._tool_round_limit(tool_states):
                    if self._has_failed_async_task(tool_states):
                        return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                    if self._has_completed_async_task(tool_states) and not completion_instruction_sent:
                        messages.append(SystemMessage(content=self._async_task_completion_instruction(tool_states)))
                        completion_instruction_sent = True
                    if self._has_pending_async_task(tool_states):
                        await self._wait_before_async_task_poll()
                    round_index += 1
                    initial_tools = self._initial_round_tools(request, manager.tools)
                    if edit_tool_attempted:
                        initial_tools = self._edit_only_tools(initial_tools)
                    round_tools = self._round_tools(request, initial_tools, image_edit_continuation, tool_states)
                    round_model_key = tuple(tool.name for tool in round_tools)
                    if bound_model is None or bound_model_key != round_model_key:
                        bound_model = self._bound_model(request, round_tools)
                        bound_model_key = round_model_key
                    model = bound_model
                    response = await model.ainvoke(messages)
                    messages.append(response)
                    tool_calls = getattr(response, "tool_calls", None) or []
                    if not tool_calls:
                        tool_calls = self._pseudo_tool_calls_from_text(self._message_text(response), round_tools)
                        if tool_calls:
                            messages[-1] = AIMessage(content="", tool_calls=tool_calls)
                    if not tool_calls:
                        if self._should_continue_async_task_poll(tool_states, round_index):
                            auto_query = await self._auto_query_pending_async_task(request, manager.tools, tool_states)
                            if auto_query is not None:
                                messages.append(SystemMessage(content=self._auto_query_system_message(auto_query)))
                                if self._has_failed_async_task(tool_states):
                                    return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                                if self._has_completed_async_task(tool_states):
                                    return self._plain_response(request, self._completed_async_task_message(tool_states))
                                continue
                            messages.append(SystemMessage(content=self._async_task_poll_instruction(request, manager.tools, tool_states)))
                            continue
                        logger.info("LangChain MCP Agent model returned no tool calls: content_prefix=%s", self._message_text(response)[:200])
                        return self._chat_completion_response(request, response)

                    if self._has_completed_async_task(tool_states):
                        return self._plain_response(request, self._completed_async_task_message(tool_states))

                    for tool_call in tool_calls:
                        name = str(tool_call.get("name", ""))
                        if not self._is_allowed_in_continuation(image_edit_continuation, name):
                            messages.append(
                                SystemMessage(
                                    content=self._image_edit_continuation_reject_message(image_edit_continuation, name)
                                )
                            )
                            continue
                        if not self._is_visible_tool_call(round_tools, name):
                            messages.append(SystemMessage(content=self._hidden_tool_reject_message(name)))
                            continue
                        tool = tools.get(name)
                        if self._is_duplicate_pending_submit_call(tool, tool_states):
                            result = self._pending_duplicate_submit_message(name, tool_states)
                            messages.append(
                                ToolMessage(
                                    content=result,
                                    tool_call_id=str(tool_call.get("id") or f"call_{uuid.uuid4().hex}"),
                                    name=name,
                                )
                            )
                            continue
                        logger.info("LangChain MCP Agent tool call: name=%s args=%s", name, _summarize_tool_arguments(tool_call.get("args", {}) or {}))
                        arguments = self._tool_arguments(request, tool, name, tool_call.get("args", {}) or {})
                        arguments = await self._prepare_edit_image_arguments(request, tools, tool, name, arguments, tool_states)
                        if _tool_is_edit_image_tool(tool, name):
                            logger.info("MCP Agent edit_image [3/4] FINAL args to upstream: tool=%s summary=%s image=%s",
                                        name, _summarize_tool_arguments(arguments), _image_args_summary(arguments))
                            edit_tool_attempted = True
                        if tool is None:
                            result = f"工具 {name} 不存在"
                        elif self._missing_required_image_input(tool, name, arguments):
                            result = self._missing_edit_image_input_result()
                        else:
                            result = await tool.ainvoke(arguments)
                        membership_block_message = self._membership_block_tool_message(tool, name, result)
                        if membership_block_message:
                            return self._plain_response(request, membership_block_message)
                        if _tool_is_edit_image_tool(tool, name):
                            result_preview = str(result)[:300]
                            logger.info("MCP Agent edit_image [4/4] upstream result: tool=%s is_error=%s preview=%s",
                                        name, getattr(result, "isError", None), result_preview)
                        if image_edit_continuation is not None and name in image_edit_continuation.tool_names:
                            image_edit_continuation = None
                        self._remember_tool_result_state(tool_states, tool, name, result)
                        messages.append(
                            ToolMessage(
                                content=str(result),
                                tool_call_id=str(tool_call.get("id") or f"call_{uuid.uuid4().hex}"),
                                name=name,
                            )
                        )
                        next_continuation = self._next_image_edit_continuation(request, manager.tools, name, result)
                        if next_continuation is not None:
                            image_edit_continuation = next_continuation
                            messages.append(SystemMessage(content=self._image_edit_continuation_message(next_continuation)))
                        if self._has_failed_async_task(tool_states):
                            return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                        if self._has_completed_async_task(tool_states):
                            return self._plain_response(request, self._completed_async_task_message(tool_states))

                if self._has_failed_async_task(tool_states):
                    return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                if self._has_completed_async_task(tool_states):
                    return self._plain_response(request, self._completed_async_task_message(tool_states))
                return self._plain_response(request, self._tool_rounds_exhausted_message(tool_states))
        except GatewayError:
            raise
        except Exception as exception:
            logger.exception("LangChain MCP Agent request failed: model=%s", request.model)
            raise GatewayError(_exception_message(exception), error_type="mcp_agent_error", code="mcp_agent_failed") from exception

    async def status(self) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "engine": self.settings.engine,
            "mcp_agent_enabled": self.settings.mcp_agent_enabled,
            "mcp_config_path": self.settings.mcp_config_path,
            "cwd": str(Path.cwd()),
            "gateway_root": str(GATEWAY_ROOT),
            "repository_root": str(REPOSITORY_ROOT),
            "config_exists": False,
            "resolved_config_path": "",
            "tools": [],
        }
        try:
            config_path = self._config_path()
            payload["config_exists"] = True
            payload["resolved_config_path"] = str(config_path)
            async with McpConnectionManager(config_path) as manager:
                payload["tools"] = [
                    {
                        "name": tool.name,
                        "mcp_name": tool.mcp_name,
                        "description": tool.description,
                    }
                    for tool in manager.tools
                ]
        except GatewayError as error:
            payload["error"] = {
                "message": error.message,
                "type": error.error_type,
                "code": error.code,
            }
        except Exception as exc:
            payload["error"] = {
                "message": str(exc),
                "type": "mcp_agent_status_error",
                "code": "mcp_agent_status_error",
            }
        return payload

    async def stream_chat_completion(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        if request_uses_responses_api(request):
            async for event in self._stream_responses_chat_completion(request):
                yield event
            return

        try:
            async with self._connection_manager(request) as manager:
                messages = self._messages(request, self._model_visible_tools(request, manager.tools))
                tools = {tool.name: tool for tool in manager.tools}
                completion_id = f"chatcmpl-{uuid.uuid4().hex}"
                created = int(time.time())
                logger.info(
                    "LangChain MCP Agent stream start: model=%s upstream_model=%s tools=%s",
                    request.model,
                    self._resolve_model_name(request),
                    [tool.name for tool in manager.tools],
                )

                tool_states: list[ToolResultState] = []
                image_poll_count = 0
                completion_instruction_sent = False
                image_edit_continuation: ImageEditContinuation | None = None
                edit_tool_attempted = False
                bound_model = None
                bound_model_key: tuple[str, ...] | None = None
                round_index = 0
                while round_index < self._tool_round_limit(tool_states):
                    if self._has_failed_async_task(tool_states):
                        yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                        yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                        yield "data: [DONE]\n\n"
                        return
                    if self._has_completed_async_task(tool_states) and not completion_instruction_sent:
                        messages.append(SystemMessage(content=self._async_task_completion_instruction(tool_states)))
                        completion_instruction_sent = True
                    pending_before_response = self._has_pending_async_task(tool_states)
                    if pending_before_response:
                        await self._wait_before_async_task_poll()
                    round_index += 1
                    initial_tools = self._initial_round_tools(request, manager.tools)
                    if edit_tool_attempted:
                        initial_tools = self._edit_only_tools(initial_tools)
                    round_tools = self._round_tools(request, initial_tools, image_edit_continuation, tool_states)
                    round_model_key = tuple(tool.name for tool in round_tools)
                    if bound_model is None or bound_model_key != round_model_key:
                        bound_model = self._bound_model(request, round_tools)
                        bound_model_key = round_model_key
                    response = None
                    buffered_content_events: list[str] = []
                    partial_content = ""
                    retry_messages = messages
                    retry_request = request
                    candidates = [] if pending_before_response else failover_candidates(request)
                    if candidates:
                        bound_model = None
                        bound_model_key = None
                    attempt = 0
                    while True:
                        if candidates:
                            candidate = candidates[attempt]
                            retry_request = request_for_candidate(request, candidate, partial_content if attempt > 0 else "")
                            model = self._bound_model(retry_request, round_tools)
                        else:
                            model = bound_model
                        first_retry_content = attempt > 0
                        try:
                            async for chunk in model.astream(retry_messages):
                                response = self._merge_message_chunks(response, chunk)
                                content = self._message_text(chunk)
                                if first_retry_content and content:
                                    content = trim_overlap(partial_content, content)
                                    first_retry_content = False
                                    if not content:
                                        continue
                                if content:
                                    partial_content += content
                                    event = self._chunk_sse(completion_id, created, request.model, {"content": content}, None)
                                    if pending_before_response or round_tools:
                                        buffered_content_events.append(event)
                                    else:
                                        yield event
                            break
                        except Exception as exception:
                            if not candidates or attempt >= len(candidates) - 1 or not is_recoverable_stream_error(exception):
                                raise
                            previous_candidate = candidates[attempt]
                            attempt += 1
                            next_candidate = candidates[attempt]
                            response = None
                            retry_messages = self._messages_with_partial_continuation(messages, partial_content)
                            yield route_switch_event(
                                from_upstream_id=str(previous_candidate.get("upstream_id") or ""),
                                to_upstream_id=str(next_candidate.get("upstream_id") or ""),
                                attempt=attempt,
                                reason="upstream_stream_error",
                            )

                    response_message = self._chunk_to_message(response)
                    messages.append(response_message)
                    tool_calls = getattr(response_message, "tool_calls", None) or []
                    if not tool_calls:
                        tool_calls = self._pseudo_tool_calls_from_text(self._message_text(response_message), round_tools)
                        if tool_calls:
                            messages[-1] = AIMessage(content="", tool_calls=tool_calls)
                    if not tool_calls:
                        if self._should_continue_async_task_poll(tool_states, round_index):
                            auto_query = await self._auto_query_pending_async_task(request, manager.tools, tool_states)
                            if auto_query is not None:
                                generation_media_type = _tool_generation_media_type(auto_query.tool, auto_query.tool.name) or self._dominant_generation_media_type(tool_states)
                                if generation_media_type:
                                    yield self._event_sse(self._mcp_generation_start_event(auto_query.tool.name, auto_query.arguments, generation_media_type))
                                    image_poll_count += 1
                                    yield self._event_sse(self._mcp_image_result_event(auto_query.tool.name, auto_query.result, image_poll_count, media_type=generation_media_type))
                                else:
                                    yield self._event_sse(self._mcp_tool_start_event(auto_query.tool.name, auto_query.arguments))
                                    yield self._event_sse(self._mcp_tool_result_event(auto_query.tool.name, auto_query.result))
                                messages.append(SystemMessage(content=self._auto_query_system_message(auto_query)))
                                if self._has_failed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                                if self._has_completed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                                continue
                            messages.append(SystemMessage(content=self._async_task_poll_instruction(request, manager.tools, tool_states)))
                            continue
                        for event in buffered_content_events:
                            yield event
                        yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                        yield "data: [DONE]\n\n"
                        return

                    if self._has_completed_async_task(tool_states):
                        yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                        yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                        yield "data: [DONE]\n\n"
                        return

                    for tool_call in tool_calls:
                        name = str(tool_call.get("name", ""))
                        if not self._is_allowed_in_continuation(image_edit_continuation, name):
                            messages.append(
                                SystemMessage(
                                    content=self._image_edit_continuation_reject_message(image_edit_continuation, name)
                                )
                            )
                            continue
                        if not self._is_visible_tool_call(round_tools, name):
                            messages.append(SystemMessage(content=self._hidden_tool_reject_message(name)))
                            continue
                        tool = tools.get(name)
                        if self._is_duplicate_pending_submit_call(tool, tool_states):
                            result = self._pending_duplicate_submit_message(name, tool_states)
                            messages.append(
                                ToolMessage(
                                    content=result,
                                    tool_call_id=str(tool_call.get("id") or f"call_{uuid.uuid4().hex}"),
                                    name=name,
                                )
                            )
                            continue
                        arguments = self._tool_arguments(request, tool, name, tool_call.get("args", {}) or {})
                        arguments = await self._prepare_edit_image_arguments(request, tools, tool, name, arguments, tool_states)
                        logger.info("LangChain MCP Agent stream tool call: name=%s args=%s", name, _summarize_tool_arguments(arguments))
                        if _tool_is_edit_image_tool(tool, name):
                            logger.info("MCP Agent edit_image [3/4] FINAL args to upstream: tool=%s summary=%s image=%s",
                                        name, _summarize_tool_arguments(arguments), _image_args_summary(arguments))
                            edit_tool_attempted = True
                        generation_media_type = _tool_generation_media_type(tool, name)
                        polling_image_task = bool(generation_media_type) and self._has_pending_async_task(tool_states)
                        if generation_media_type:
                            yield self._event_sse(self._mcp_generation_start_event(name, arguments, generation_media_type))
                        else:
                            yield self._event_sse(self._mcp_tool_start_event(name, arguments))
                        if tool is None:
                            result = f"工具 {name} 不存在"
                        elif self._missing_required_image_input(tool, name, arguments):
                            result = self._missing_edit_image_input_result()
                        else:
                            result = await tool.ainvoke(arguments)
                        if _tool_is_edit_image_tool(tool, name):
                            result_preview = str(result)[:300]
                            logger.info("MCP Agent edit_image [4/4] upstream result: tool=%s is_error=%s preview=%s",
                                        name, getattr(result, "isError", None), result_preview)
                        if image_edit_continuation is not None and name in image_edit_continuation.tool_names:
                            image_edit_continuation = None
                        if generation_media_type:
                            if polling_image_task:
                                image_poll_count += 1
                            yield self._event_sse(self._mcp_image_result_event(name, result, image_poll_count, media_type=generation_media_type))
                        else:
                            yield self._event_sse(self._mcp_tool_result_event(name, result))
                        membership_block_message = self._membership_block_tool_message(tool, name, result)
                        if membership_block_message:
                            yield self._chunk_sse(completion_id, created, request.model, {"content": membership_block_message}, None)
                            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                            yield "data: [DONE]\n\n"
                            return
                        self._remember_tool_result_state(tool_states, tool, name, result)
                        messages.append(
                            ToolMessage(
                                content=str(result),
                                tool_call_id=str(tool_call.get("id") or f"call_{uuid.uuid4().hex}"),
                                name=name,
                            )
                        )
                        if self._has_pending_async_task(tool_states):
                            await self._wait_before_async_task_poll()
                            auto_query = await self._auto_query_pending_async_task(request, manager.tools, tool_states)
                            if auto_query is not None:
                                generation_media_type = _tool_generation_media_type(auto_query.tool, auto_query.tool.name) or self._dominant_generation_media_type(tool_states)
                                if generation_media_type:
                                    yield self._event_sse(self._mcp_generation_start_event(auto_query.tool.name, auto_query.arguments, generation_media_type))
                                    image_poll_count += 1
                                    yield self._event_sse(self._mcp_image_result_event(auto_query.tool.name, auto_query.result, image_poll_count, media_type=generation_media_type))
                                else:
                                    yield self._event_sse(self._mcp_tool_start_event(auto_query.tool.name, auto_query.arguments))
                                    yield self._event_sse(self._mcp_tool_result_event(auto_query.tool.name, auto_query.result))
                                messages.append(SystemMessage(content=self._auto_query_system_message(auto_query)))
                                if self._has_failed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                                if self._has_completed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                        next_continuation = self._next_image_edit_continuation(request, manager.tools, name, result)
                        if next_continuation is not None:
                            image_edit_continuation = next_continuation
                            messages.append(SystemMessage(content=self._image_edit_continuation_message(next_continuation)))
                        if self._has_failed_async_task(tool_states):
                            yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                            yield "data: [DONE]\n\n"
                            return
                        if self._has_completed_async_task(tool_states):
                            yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                            yield "data: [DONE]\n\n"
                            return

                if self._has_failed_async_task(tool_states):
                    final_content = self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE
                elif self._has_completed_async_task(tool_states):
                    final_content = self._completed_async_task_message(tool_states)
                else:
                    final_content = self._tool_rounds_exhausted_message(tool_states)
                yield self._chunk_sse(
                    completion_id,
                    created,
                    request.model,
                    {"content": final_content},
                    None,
                )
                yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                yield "data: [DONE]\n\n"
        except GatewayError as error:
            yield self._error_sse(request, error.message, error.error_type)
            yield "data: [DONE]\n\n"
        except Exception as exception:
            logger.exception("LangChain MCP Agent stream failed: model=%s", request.model)
            yield self._error_sse(request, self._stream_error_message(exception), self._stream_error_type(exception))
            yield "data: [DONE]\n\n"

    async def _complete_responses_chat(self, request: ChatCompletionRequest) -> dict[str, Any]:
        try:
            async with self._connection_manager(request) as manager:
                tools = {tool.name: tool for tool in manager.tools}
                input_items = self._responses_input(request, self._model_visible_tools(request, manager.tools))
                logger.info(
                    "Responses MCP Agent request start: model=%s upstream_model=%s tools=%s",
                    request.model,
                    self._resolve_model_name(request),
                    [tool.name for tool in manager.tools],
                )

                response: dict[str, Any] = {}
                tool_states: list[ToolResultState] = []
                completion_instruction_sent = False
                image_edit_continuation: ImageEditContinuation | None = None
                edit_tool_attempted = False
                round_index = 0
                while round_index < self._tool_round_limit(tool_states):
                    if self._has_failed_async_task(tool_states):
                        return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                    if self._has_completed_async_task(tool_states) and not completion_instruction_sent:
                        input_items.append({"role": "system", "content": self._async_task_completion_instruction(tool_states)})
                        completion_instruction_sent = True
                    if self._has_pending_async_task(tool_states):
                        await self._wait_before_async_task_poll()
                    round_index += 1
                    initial_tools = self._initial_round_tools(request, manager.tools)
                    if edit_tool_attempted:
                        initial_tools = self._edit_only_tools(initial_tools)
                    round_tools = self._round_tools(request, initial_tools, image_edit_continuation, tool_states)
                    response = await self._post_responses(request, input_items, round_tools)
                    tool_calls = self._responses_tool_calls(response)
                    if not tool_calls:
                        tool_calls = self._responses_pseudo_tool_calls(response, round_tools)
                    if not tool_calls:
                        if self._should_continue_async_task_poll(tool_states, round_index):
                            auto_query = await self._auto_query_pending_async_task(request, manager.tools, tool_states)
                            input_items.extend(self._responses_message_items(response))
                            if auto_query is not None:
                                input_items.append({"role": "system", "content": self._auto_query_system_message(auto_query)})
                                if self._has_failed_async_task(tool_states):
                                    return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                                if self._has_completed_async_task(tool_states):
                                    return self._plain_response(request, self._completed_async_task_message(tool_states))
                                continue
                            input_items.append({"role": "system", "content": self._async_task_poll_instruction(request, manager.tools, tool_states)})
                            continue
                        return self._responses_to_chat_completion(request, response)

                    if self._has_completed_async_task(tool_states):
                        return self._plain_response(request, self._completed_async_task_message(tool_states))

                    input_items.extend(self._responses_function_call_items(response) or self._responses_pseudo_function_call_items(tool_calls))
                    for tool_call in tool_calls:
                        name = str(tool_call.get("name") or "")
                        if not self._is_allowed_in_continuation(image_edit_continuation, name):
                            input_items.append({
                                "type": "message",
                                "role": "system",
                                "content": self._image_edit_continuation_reject_message(image_edit_continuation, name),
                            })
                            continue
                        if not self._is_visible_tool_call(round_tools, name):
                            input_items.append({
                                "type": "message",
                                "role": "system",
                                "content": self._hidden_tool_reject_message(name),
                            })
                            continue
                        tool = tools.get(name)
                        if self._is_duplicate_pending_submit_call(tool, tool_states):
                            result = self._pending_duplicate_submit_message(name, tool_states)
                            input_items.append(
                                {
                                    "type": "function_call_output",
                                    "call_id": str(tool_call.get("call_id") or f"call_{uuid.uuid4().hex}"),
                                    "output": result,
                                }
                            )
                            continue
                        arguments = self._tool_arguments(request, tool, name, self._responses_tool_call_arguments(tool_call))
                        arguments = await self._prepare_edit_image_arguments(request, tools, tool, name, arguments, tool_states)
                        logger.info("Responses MCP Agent tool call: name=%s args=%s", name, _summarize_tool_arguments(arguments))
                        if _tool_is_edit_image_tool(tool, name):
                            logger.info("MCP Agent edit_image [3/4] FINAL args to upstream: tool=%s summary=%s image=%s",
                                        name, _summarize_tool_arguments(arguments), _image_args_summary(arguments))
                            edit_tool_attempted = True
                        if tool is None:
                            result = f"工具 {name} 不存在"
                        elif self._missing_required_image_input(tool, name, arguments):
                            result = self._missing_edit_image_input_result()
                        else:
                            result = await tool.ainvoke(arguments)
                        membership_block_message = self._membership_block_tool_message(tool, name, result)
                        if membership_block_message:
                            return self._plain_response(request, membership_block_message)
                        if _tool_is_edit_image_tool(tool, name):
                            result_preview = str(result)[:300]
                            logger.info("MCP Agent edit_image [4/4] upstream result: tool=%s is_error=%s preview=%s",
                                        name, getattr(result, "isError", None), result_preview)
                        if image_edit_continuation is not None and name in image_edit_continuation.tool_names:
                            image_edit_continuation = None
                        self._remember_tool_result_state(tool_states, tool, name, result)
                        input_items.append(
                            {
                                "type": "function_call_output",
                                "call_id": str(tool_call.get("call_id") or f"call_{uuid.uuid4().hex}"),
                                "output": result,
                            }
                        )
                        next_continuation = self._next_image_edit_continuation(request, manager.tools, name, result)
                        if next_continuation is not None:
                            image_edit_continuation = next_continuation
                            input_items.append({
                                "type": "message",
                                "role": "system",
                                "content": self._image_edit_continuation_message(next_continuation),
                            })
                        if self._has_failed_async_task(tool_states):
                            return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                        if self._has_completed_async_task(tool_states):
                            return self._plain_response(request, self._completed_async_task_message(tool_states))

                if self._has_failed_async_task(tool_states):
                    return self._plain_response(request, self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE)
                if self._has_completed_async_task(tool_states):
                    return self._plain_response(request, self._completed_async_task_message(tool_states))
                return self._plain_response(request, self._tool_rounds_exhausted_message(tool_states))
        except GatewayError:
            raise
        except Exception as exception:
            logger.exception("Responses MCP Agent request failed: model=%s", request.model)
            raise GatewayError(_exception_message(exception), error_type="mcp_agent_error", code="mcp_agent_failed") from exception

    async def _stream_responses_chat_completion(self, request: ChatCompletionRequest) -> AsyncIterator[str]:
        completion_id = f"chatcmpl-{uuid.uuid4().hex}"
        created = int(time.time())
        try:
            async with self._connection_manager(request) as manager:
                tools = {tool.name: tool for tool in manager.tools}
                input_items = self._responses_input(request, self._model_visible_tools(request, manager.tools))
                logger.info(
                    "Responses MCP Agent stream start: model=%s upstream_model=%s tools=%s",
                    request.model,
                    self._resolve_model_name(request),
                    [tool.name for tool in manager.tools],
                )

                tool_states: list[ToolResultState] = []
                image_poll_count = 0
                completion_instruction_sent = False
                image_edit_continuation: ImageEditContinuation | None = None
                edit_tool_attempted = False
                round_index = 0
                while round_index < self._tool_round_limit(tool_states):
                    if self._has_failed_async_task(tool_states):
                        yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                        yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                        yield "data: [DONE]\n\n"
                        return
                    if self._has_completed_async_task(tool_states) and not completion_instruction_sent:
                        input_items.append({"role": "system", "content": self._async_task_completion_instruction(tool_states)})
                        completion_instruction_sent = True
                    if self._has_pending_async_task(tool_states):
                        await self._wait_before_async_task_poll()
                    round_index += 1
                    initial_tools = self._initial_round_tools(request, manager.tools)
                    if edit_tool_attempted:
                        initial_tools = self._edit_only_tools(initial_tools)
                    round_tools = self._round_tools(request, initial_tools, image_edit_continuation, tool_states)
                    response = await self._post_responses(request, input_items, round_tools)
                    tool_calls = self._responses_tool_calls(response)
                    if not tool_calls:
                        tool_calls = self._responses_pseudo_tool_calls(response, round_tools)
                    if not tool_calls:
                        if self._should_continue_async_task_poll(tool_states, round_index):
                            auto_query = await self._auto_query_pending_async_task(request, manager.tools, tool_states)
                            input_items.extend(self._responses_message_items(response))
                            if auto_query is not None:
                                generation_media_type = _tool_generation_media_type(auto_query.tool, auto_query.tool.name) or self._dominant_generation_media_type(tool_states)
                                if generation_media_type:
                                    yield self._event_sse(self._mcp_generation_start_event(auto_query.tool.name, auto_query.arguments, generation_media_type))
                                    image_poll_count += 1
                                    yield self._event_sse(self._mcp_image_result_event(auto_query.tool.name, auto_query.result, image_poll_count, media_type=generation_media_type))
                                else:
                                    yield self._event_sse(self._mcp_tool_start_event(auto_query.tool.name, auto_query.arguments))
                                    yield self._event_sse(self._mcp_tool_result_event(auto_query.tool.name, auto_query.result))
                                input_items.append({"role": "system", "content": self._auto_query_system_message(auto_query)})
                                if self._has_failed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                                if self._has_completed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                                continue
                            input_items.append({"role": "system", "content": self._async_task_poll_instruction(request, manager.tools, tool_states)})
                            continue
                        content = self._responses_output_text(response)
                        if content:
                            yield self._chunk_sse(completion_id, created, request.model, {"content": content}, None)
                        yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                        yield "data: [DONE]\n\n"
                        return

                    if self._has_completed_async_task(tool_states):
                        yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                        yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                        yield "data: [DONE]\n\n"
                        return

                    input_items.extend(self._responses_function_call_items(response) or self._responses_pseudo_function_call_items(tool_calls))
                    for tool_call in tool_calls:
                        name = str(tool_call.get("name") or "")
                        if not self._is_allowed_in_continuation(image_edit_continuation, name):
                            input_items.append({
                                "type": "message",
                                "role": "system",
                                "content": self._image_edit_continuation_reject_message(image_edit_continuation, name),
                            })
                            continue
                        if not self._is_visible_tool_call(round_tools, name):
                            input_items.append({
                                "type": "message",
                                "role": "system",
                                "content": self._hidden_tool_reject_message(name),
                            })
                            continue
                        tool = tools.get(name)
                        if self._is_duplicate_pending_submit_call(tool, tool_states):
                            result = self._pending_duplicate_submit_message(name, tool_states)
                            input_items.append(
                                {
                                    "type": "function_call_output",
                                    "call_id": str(tool_call.get("call_id") or f"call_{uuid.uuid4().hex}"),
                                    "output": result,
                                }
                            )
                            continue
                        arguments = self._tool_arguments(request, tool, name, self._responses_tool_call_arguments(tool_call))
                        arguments = await self._prepare_edit_image_arguments(request, tools, tool, name, arguments, tool_states)
                        logger.info("Responses MCP Agent stream tool call: name=%s args=%s", name, _summarize_tool_arguments(arguments))
                        if _tool_is_edit_image_tool(tool, name):
                            logger.info("MCP Agent edit_image [3/4] FINAL args to upstream: tool=%s summary=%s image=%s",
                                        name, _summarize_tool_arguments(arguments), _image_args_summary(arguments))
                            edit_tool_attempted = True
                        generation_media_type = _tool_generation_media_type(tool, name)
                        polling_image_task = bool(generation_media_type) and self._has_pending_async_task(tool_states)
                        if generation_media_type:
                            yield self._event_sse(self._mcp_generation_start_event(name, arguments, generation_media_type))
                        else:
                            yield self._event_sse(self._mcp_tool_start_event(name, arguments))
                        if tool is None:
                            result = f"工具 {name} 不存在"
                        elif self._missing_required_image_input(tool, name, arguments):
                            result = self._missing_edit_image_input_result()
                        else:
                            result = await tool.ainvoke(arguments)
                        if _tool_is_edit_image_tool(tool, name):
                            result_preview = str(result)[:300]
                            logger.info("MCP Agent edit_image [4/4] upstream result: tool=%s is_error=%s preview=%s",
                                        name, getattr(result, "isError", None), result_preview)
                        if image_edit_continuation is not None and name in image_edit_continuation.tool_names:
                            image_edit_continuation = None
                        if generation_media_type:
                            if polling_image_task:
                                image_poll_count += 1
                            yield self._event_sse(self._mcp_image_result_event(name, result, image_poll_count, media_type=generation_media_type))
                        else:
                            yield self._event_sse(self._mcp_tool_result_event(name, result))
                        membership_block_message = self._membership_block_tool_message(tool, name, result)
                        if membership_block_message:
                            yield self._chunk_sse(completion_id, created, request.model, {"content": membership_block_message}, None)
                            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                            yield "data: [DONE]\n\n"
                            return
                        self._remember_tool_result_state(tool_states, tool, name, result)
                        input_items.append(
                            {
                                "type": "function_call_output",
                                "call_id": str(tool_call.get("call_id") or f"call_{uuid.uuid4().hex}"),
                                "output": result,
                            }
                        )
                        if self._has_pending_async_task(tool_states):
                            await self._wait_before_async_task_poll()
                            auto_query = await self._auto_query_pending_async_task(request, manager.tools, tool_states)
                            if auto_query is not None:
                                generation_media_type = _tool_generation_media_type(auto_query.tool, auto_query.tool.name) or self._dominant_generation_media_type(tool_states)
                                if generation_media_type:
                                    yield self._event_sse(self._mcp_generation_start_event(auto_query.tool.name, auto_query.arguments, generation_media_type))
                                    image_poll_count += 1
                                    yield self._event_sse(self._mcp_image_result_event(auto_query.tool.name, auto_query.result, image_poll_count, media_type=generation_media_type))
                                else:
                                    yield self._event_sse(self._mcp_tool_start_event(auto_query.tool.name, auto_query.arguments))
                                    yield self._event_sse(self._mcp_tool_result_event(auto_query.tool.name, auto_query.result))
                                input_items.append({"role": "system", "content": self._auto_query_system_message(auto_query)})
                                if self._has_failed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                                if self._has_completed_async_task(tool_states):
                                    yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                                    yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                                    yield "data: [DONE]\n\n"
                                    return
                        next_continuation = self._next_image_edit_continuation(request, manager.tools, name, result)
                        if next_continuation is not None:
                            image_edit_continuation = next_continuation
                            input_items.append({
                                "type": "message",
                                "role": "system",
                                "content": self._image_edit_continuation_message(next_continuation),
                            })
                        if self._has_failed_async_task(tool_states):
                            yield self._chunk_sse(completion_id, created, request.model, {"content": self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE}, None)
                            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                            yield "data: [DONE]\n\n"
                            return
                        if self._has_completed_async_task(tool_states):
                            yield self._chunk_sse(completion_id, created, request.model, {"content": self._completed_async_task_message(tool_states)}, None)
                            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
                            yield "data: [DONE]\n\n"
                            return

                if self._has_failed_async_task(tool_states):
                    final_content = self._failed_async_task_message(tool_states) or IMAGE_TASK_FAILED_MESSAGE
                elif self._has_completed_async_task(tool_states):
                    final_content = self._completed_async_task_message(tool_states)
                else:
                    final_content = self._tool_rounds_exhausted_message(tool_states)
                yield self._chunk_sse(
                    completion_id,
                    created,
                    request.model,
                    {"content": final_content},
                    None,
                )
            yield self._chunk_sse(completion_id, created, request.model, {}, "stop")
            yield "data: [DONE]\n\n"
        except GatewayError as error:
            yield self._error_sse(request, error.message, error.error_type)
            yield "data: [DONE]\n\n"
        except Exception as exception:
            logger.exception("Responses MCP Agent stream failed: model=%s", request.model)
            yield self._error_sse(request, self._stream_error_message(exception), self._stream_error_type(exception))
            yield "data: [DONE]\n\n"

    async def _post_responses(
        self,
        request: ChatCompletionRequest,
        input_items: list[dict[str, Any]],
        tools: list[McpAgentTool],
    ) -> dict[str, Any]:
        payload = self._responses_payload(request, input_items, tools)
        async with httpx.AsyncClient(timeout=self.settings.request_timeout_seconds) as client:
            response = await client.post(
                f"{require_request_v1_base_url(request)}/responses",
                headers={
                    "Accept": "application/json",
                    "Authorization": f"Bearer {require_request_api_key(request)}",
                    "Content-Type": "application/json",
                },
                json=payload,
            )
        if response.status_code >= 400:
            raise GatewayError(self._upstream_error_message(response), error_type="upstream_error", code="model_gateway_failed")
        return response.json()

    def _responses_payload(
        self,
        request: ChatCompletionRequest,
        input_items: list[dict[str, Any]],
        tools: list[McpAgentTool],
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "model": self._resolve_model_name(request),
            "input": input_items,
            "tools": [tool.to_responses_tool() for tool in tools],
            "tool_choice": self._extra(request, "tool_choice") or "auto",
            "stream": False,
        }
        for key in ("temperature", "top_p", "presence_penalty", "frequency_penalty"):
            value = self._extra(request, key)
            if value is not None:
                payload[key] = value
        max_tokens = self._extra(request, "max_tokens")
        if max_tokens is not None:
            payload["max_output_tokens"] = max_tokens
        reasoning_effort = self._extra(request, "reasoning_effort")
        if reasoning_effort is not None:
            payload["reasoning"] = {"effort": reasoning_effort}
        return payload

    def _responses_input(self, request: ChatCompletionRequest, tools: list[McpAgentTool]) -> list[dict[str, Any]]:
        messages: list[dict[str, Any]] = [
            {"role": "system", "content": DEFAULT_MCP_AGENT_PROMPT},
            {"role": "system", "content": _runtime_context_prompt(self.settings)},
            {"role": "system", "content": self._tool_context(tools)},
        ]
        last_user_index = self._last_user_message_index(request)
        for index, message in enumerate(request.messages):
            role = message.role
            content = message.content
            if role == "tool":
                call_id = str(getattr(message, "tool_call_id", "") or "")
                if call_id:
                    messages.append({"type": "function_call_output", "call_id": call_id, "output": str(content or "")})
                continue
            normalized_role = role if role in {"system", "user", "assistant"} else "user"
            if index == last_user_index and normalized_role == "user":
                messages.append({"role": normalized_role, "content": self._responses_content_with_images(request, content)})
            else:
                messages.append({"role": normalized_role, "content": content or ""})
        return messages

    def _responses_content_with_images(self, request: ChatCompletionRequest, content: Any) -> Any:
        image_parts = self._image_content_parts(request)
        if not image_parts:
            return content or ""
        parts: list[dict[str, Any]] = [{"type": "input_text", "text": str(content or "")}]
        parts.extend({"type": "input_image", "image_url": part["image_url"]["url"]} for part in image_parts)
        return parts

    def _responses_function_call_items(self, response: dict[str, Any]) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        output = response.get("output")
        if not isinstance(output, list):
            return results
        for item in output:
            if isinstance(item, dict) and item.get("type") == "function_call":
                results.append(item)
        return results

    def _responses_message_items(self, response: dict[str, Any]) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        output = response.get("output")
        if not isinstance(output, list):
            return results
        for item in output:
            if isinstance(item, dict) and item.get("type") == "message":
                results.append(item)
        return results

    def _responses_tool_calls(self, response: dict[str, Any]) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        for item in self._responses_function_call_items(response):
            name = str(item.get("name") or "")
            if not name:
                continue
            arguments = item.get("arguments", {})
            if isinstance(arguments, str) and arguments.strip():
                try:
                    parsed_arguments = json.loads(arguments)
                except json.JSONDecodeError as exception:
                    raise GatewayError("工具参数不是合法 JSON", error_type="tool_argument_error", code="invalid_tool_arguments") from exception
                arguments = parsed_arguments if isinstance(parsed_arguments, dict) else {"value": parsed_arguments}
            elif not isinstance(arguments, dict):
                arguments = {}
            results.append(
                {
                    "call_id": str(item.get("call_id") or item.get("id") or f"call_{uuid.uuid4().hex}"),
                    "name": name,
                    "arguments": arguments,
                }
            )
        return results

    def _responses_pseudo_tool_calls(self, response: dict[str, Any], round_tools: list[McpAgentTool]) -> list[dict[str, Any]]:
        text = self._responses_output_text(response)
        if not text:
            return []
        chat_tool_calls = self._pseudo_tool_calls_from_text(text, round_tools)
        return [
            {
                "call_id": str(call.get("id") or f"call_{uuid.uuid4().hex}"),
                "name": str(call.get("name") or ""),
                "arguments": call.get("args", {}) if isinstance(call.get("args"), dict) else {},
            }
            for call in chat_tool_calls
            if call.get("name")
        ]

    def _responses_pseudo_function_call_items(self, tool_calls: list[dict[str, Any]]) -> list[dict[str, Any]]:
        return [
            {
                "type": "function_call",
                "call_id": str(tool_call.get("call_id") or f"call_{uuid.uuid4().hex}"),
                "name": str(tool_call.get("name") or ""),
                "arguments": json.dumps(self._responses_tool_call_arguments(tool_call), ensure_ascii=False),
            }
            for tool_call in tool_calls
            if tool_call.get("name")
        ]

    def _responses_tool_call_arguments(self, tool_call: dict[str, Any]) -> dict[str, Any]:
        arguments = tool_call.get("arguments")
        if isinstance(arguments, dict):
            return arguments
        args = tool_call.get("args")
        if isinstance(args, dict):
            return args
        return {}

    def _responses_to_chat_completion(self, request: ChatCompletionRequest, response: dict[str, Any]) -> dict[str, Any]:
        return self._plain_response(request, self._responses_output_text(response), usage=response.get("usage") if isinstance(response.get("usage"), dict) else None)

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

    def _upstream_error_message(self, response: httpx.Response) -> str:
        try:
            payload = response.json()
        except Exception:
            return f"上游模型调用失败: HTTP {response.status_code}"
        error = payload.get("error") if isinstance(payload, dict) else None
        if isinstance(error, dict) and error.get("message"):
            return str(error["message"])
        return f"上游模型调用失败: HTTP {response.status_code}"

    def _config_path(self) -> Path:
        if not self.settings.mcp_config_path:
            raise GatewayError("未配置 AI_GATEWAY_MCP_CONFIG_PATH", error_type="configuration_error", code="mcp_config_missing")
        raw_path = Path(self.settings.mcp_config_path).expanduser()
        candidates = [raw_path] if raw_path.is_absolute() else [
            Path.cwd() / raw_path,
            GATEWAY_ROOT / raw_path,
            REPOSITORY_ROOT / raw_path,
        ]
        for candidate in candidates:
            path = candidate.resolve()
            if path.exists():
                return path
        resolved = [str(candidate.resolve()) for candidate in candidates]
        raise GatewayError(f"MCP 配置文件不存在: {resolved}", error_type="configuration_error", code="mcp_config_not_found")

    def _connection_manager(self, request: ChatCompletionRequest) -> McpConnectionManager:
        inline_config = self._inline_mcp_config(request)
        web_search_config = _web_search_config(request)
        if inline_config is not None:
            return McpConnectionManager(inline_config, web_search_config)
        if web_search_config is not None:
            return McpConnectionManager(None, web_search_config)
        return McpConnectionManager(self._config_path(), web_search_config)

    def _inline_mcp_config(self, request: ChatCompletionRequest) -> dict[str, Any] | None:
        payload = self._extra(request, "mcp_config")
        if payload is None:
            return None
        if isinstance(payload, str):
            try:
                payload = json.loads(payload)
            except json.JSONDecodeError as exc:
                raise GatewayError(
                    "Java 转发的 mcp_config 不是合法 JSON",
                    error_type="configuration_error",
                    code="mcp_config_invalid",
                ) from exc
        if not isinstance(payload, dict):
            raise GatewayError(
                "Java 转发的 mcp_config 必须是 JSON 对象",
                error_type="configuration_error",
                code="mcp_config_invalid",
            )
        return payload

    def _bound_model(self, request: ChatCompletionRequest, tools: list[McpAgentTool]):
        model = ChatOpenAI(**self._model_kwargs(request))
        openai_tools = [tool.to_openai_tool() for tool in tools]
        return model.bind_tools(openai_tools)

    def _model_visible_tools(self, request: ChatCompletionRequest, tools: list[McpAgentTool]) -> list[McpAgentTool]:
        return [tool for tool in tools if self._is_visible_to_model(request, tool)]

    def _tool_capability(self, tool: McpAgentTool | None) -> str:
        if tool is None:
            return ""
        return _normalize_capability(getattr(tool, "capability", "")) or _fallback_tool_capability(tool, getattr(tool, "name", ""))

    def _tool_query_capability(self, tool: McpAgentTool | None) -> str:
        if tool is None:
            return ""
        capability = self._tool_capability(tool)
        default_query_capability = _default_generation_query_capability(capability)
        query_capability = _normalize_capability(getattr(tool, "query_capability", ""))
        if query_capability == capability and default_query_capability:
            return default_query_capability
        if query_capability:
            return query_capability
        if default_query_capability:
            return default_query_capability
        return capability

    def _is_internal_tool(self, tool: McpAgentTool | None) -> bool:
        if tool is None:
            return False
        return bool(getattr(tool, "is_internal", False) or _is_url_to_base64_tool(getattr(tool, "name", "")))

    def _is_visible_to_model(self, request: ChatCompletionRequest, tool: McpAgentTool | None) -> bool:
        if tool is None or self._is_internal_tool(tool):
            return False
        capability = self._tool_capability(tool)
        declared_capability = getattr(tool, "declared_capability", True)
        if capability and not declared_capability:
            return False
        if not getattr(tool, "auto_invoke", True):
            return False
        return True

    def _is_visible_for_async_query(self, request: ChatCompletionRequest, tool: McpAgentTool | None, state: ToolResultState) -> bool:
        if tool is None or self._is_internal_tool(tool):
            return False
        if not getattr(tool, "auto_invoke", True):
            return False
        if self._is_visible_to_model(request, tool):
            return True
        if self._is_pending_source_submit_tool(tool, state):
            return False
        return self._looks_like_task_query_tool(tool) or self._tool_accepts_task_id_argument(tool)

    def _visible_tools_for_pending_query(self, request: ChatCompletionRequest, tools: list[McpAgentTool], states: list[ToolResultState]) -> list[McpAgentTool]:
        state = self._pending_async_task_state(states)
        if state is None:
            return []
        visible_tools = [
            tool for tool in tools
            if self._is_visible_for_async_query(request, tool, state)
            and not self._is_pending_source_submit_tool(tool, state)
            and getattr(tool, "auto_invoke", True)
            and not self._is_internal_tool(tool)
        ]
        if state.query_capability:
            capability_tools = [
                tool for tool in visible_tools
                if self._tool_capability(tool) == state.query_capability
            ]
            if capability_tools:
                return capability_tools
        return [
            tool for tool in visible_tools
            if bool(getattr(tool, "accepts_task_ids", False)) or self._looks_like_task_query_tool(tool)
        ]

    def _is_visible_tool_call(self, round_tools: list[McpAgentTool], tool_name: str) -> bool:
        return any(tool.name == tool_name for tool in round_tools)

    def _membership_block_tool_message(self, tool: Any, tool_name: str, result: Any) -> str:
        if tool_name != IMAGE_MEMBERSHIP_BLOCK_TOOL_NAME and getattr(tool, "name", "") != IMAGE_MEMBERSHIP_BLOCK_TOOL_NAME:
            return ""
        if isinstance(tool, MembershipBlockedImageGenerationTool):
            return tool.message
        if isinstance(result, str):
            try:
                payload = json.loads(result)
                if isinstance(payload, dict):
                    return str(payload.get("error") or payload.get("message") or IMAGE_MEMBERSHIP_BLOCK_MESSAGE)
            except json.JSONDecodeError:
                return result or IMAGE_MEMBERSHIP_BLOCK_MESSAGE
        return IMAGE_MEMBERSHIP_BLOCK_MESSAGE

    def _pseudo_tool_calls_from_text(self, text: str, round_tools: list[McpAgentTool]) -> list[dict[str, Any]]:
        if not text or "<function=" not in text or not round_tools:
            return []

        tool_calls: list[dict[str, Any]] = []
        current_tool: McpAgentTool | None = None
        current_args: dict[str, Any] = {}

        def flush() -> None:
            nonlocal current_tool, current_args
            if current_tool is None:
                current_args = {}
                return
            tool_calls.append(
                {
                    "name": current_tool.name,
                    "args": dict(current_args),
                    "id": f"call_{uuid.uuid4().hex}",
                }
            )
            current_tool = None
            current_args = {}

        for raw_line in text.splitlines():
            line = raw_line.strip()
            if not line:
                continue
            function_match = PSEUDO_FUNCTION_RE.match(line)
            if function_match:
                flush()
                current_tool = self._match_pseudo_tool_name(function_match.group(1).strip(), round_tools)
                current_args = {}
                continue
            parameter_match = PSEUDO_PARAMETER_RE.match(line)
            if parameter_match and current_tool is not None:
                key = parameter_match.group(1).strip()
                if key:
                    current_args[key] = self._parse_pseudo_parameter_value(parameter_match.group(2).strip())

        flush()
        if tool_calls:
            logger.info("MCP Agent converted pseudo function text to tool calls: tools=%s", [call["name"] for call in tool_calls])
        return tool_calls

    def _match_pseudo_tool_name(self, raw_name: str, round_tools: list[McpAgentTool]) -> McpAgentTool | None:
        requested = self._compact_tool_name(raw_name)
        if not requested:
            return None
        for tool in round_tools:
            if requested == self._compact_tool_name(tool.name):
                return tool
        for tool in round_tools:
            if requested == self._compact_tool_name(getattr(tool, "mcp_name", "")):
                return tool
        for tool in round_tools:
            aliases = {
                self._compact_tool_name(tool.name.replace("_", "-")),
                self._compact_tool_name(tool.name.replace("-", "_")),
                self._compact_tool_name(str(getattr(tool, "mcp_name", "")).replace("_", "-")),
                self._compact_tool_name(str(getattr(tool, "mcp_name", "")).replace("-", "_")),
            }
            if requested in aliases:
                return tool
        return None

    @staticmethod
    def _compact_tool_name(value: str) -> str:
        return re.sub(r"[^a-z0-9]+", "", str(value or "").lower())

    @staticmethod
    def _parse_pseudo_parameter_value(value: str) -> Any:
        text = value.strip()
        if not text:
            return ""
        if text.lower() in {"true", "false"}:
            return text.lower() == "true"
        if text.lower() in {"null", "none"}:
            return None
        try:
            return json.loads(text)
        except json.JSONDecodeError:
            return text

    def _hidden_tool_reject_message(self, tool_name: str) -> str:
        if _is_url_to_base64_tool(tool_name):
            return (
                "url_to_base64 是网关内部工具，不需要也不允许直接调用。"
                "如果要编辑图片，请直接调用 edit_image；图片 URL 会由 Python 网关在后端自动转换为 base64。"
            )
        return f"工具 {tool_name} 当前不可用。请根据本轮可见工具重新选择。"

    def _round_tools(
        self,
        request: ChatCompletionRequest,
        tools: list[McpAgentTool],
        continuation: ImageEditContinuation | None,
        states: list[ToolResultState],
    ) -> list[McpAgentTool]:
        pending_tools = self._visible_tools_for_pending_query(request, tools, states)
        if self._pending_async_task_state(states) is not None:
            return pending_tools
        if pending_tools:
            return pending_tools
        if continuation is None:
            return tools
        return [tool for tool in tools if tool.name in continuation.tool_names]

    def _edit_only_tools(self, tools: list[McpAgentTool]) -> list[McpAgentTool]:
        return [tool for tool in tools if _tool_is_edit_image_tool(tool, tool.name)]

    def _initial_round_tools(self, request: ChatCompletionRequest, tools: list[McpAgentTool]) -> list[McpAgentTool]:
        return self._model_visible_tools(request, tools)

    def _next_image_edit_continuation(
        self,
        request: ChatCompletionRequest,
        tools: list[McpAgentTool],
        tool_name: str,
        result: Any,
    ) -> ImageEditContinuation | None:
        if not _is_url_to_base64_tool(tool_name):
            return None
        cache_path = _extract_cache_path(str(result))
        if not cache_path:
            return None
        edit_tools = [tool.name for tool in tools if _tool_is_edit_image_tool(tool, tool.name)]
        if not edit_tools:
            return None
        return ImageEditContinuation(
            cache_path=cache_path,
            user_instruction=self._latest_user_text(request),
            tool_names=edit_tools,
        )

    def _image_edit_continuation_message(self, continuation: ImageEditContinuation) -> str:
        instruction = continuation.user_instruction.strip() or "请根据用户刚才的要求继续编辑这张图片。"
        return (
            "当前步骤是在已有图片基础上继续编辑，不是重新生成新图片。\n"
            f"缓存图片路径：{continuation.cache_path}\n"
            f"用户修改要求：{instruction}\n"
            "下一步只允许调用 edit_image 类工具，并将上面的缓存路径作为 image_url 参数传入。"
        )

    def _image_edit_continuation_reject_message(
        self,
        continuation: ImageEditContinuation,
        attempted_tool_name: str,
    ) -> str:
        return (
            f"你刚才错误地尝试调用了 {attempted_tool_name}。\n"
            f"{self._image_edit_continuation_message(continuation)}"
        )

    def _is_allowed_in_continuation(self, continuation: ImageEditContinuation | None, tool_name: str) -> bool:
        if continuation is None:
            return True
        return tool_name in continuation.tool_names

    def _pending_query_capability(self, states: list[ToolResultState]) -> str:
        for state in reversed(states):
            if not self._is_async_task_state(state):
                continue
            if not state.task_ids:
                continue
            if state.urls:
                return ""
            normalized_statuses = {status.strip().lower() for status in state.statuses}
            if normalized_statuses & ASYNC_TASK_COMPLETED_STATUSES:
                return ""
            if normalized_statuses & ASYNC_TASK_FAILED_STATUSES:
                return ""
            if state.query_capability:
                return state.query_capability
        return ""

    def _latest_user_text(self, request: ChatCompletionRequest) -> str:
        index = self._last_user_message_index(request)
        if index < 0:
            return ""
        return self._content_text_value(request.messages[index].content)

    def _content_text_value(self, content: Any) -> str:
        if isinstance(content, str):
            return content
        if isinstance(content, list):
            parts: list[str] = []
            for item in content:
                if isinstance(item, dict):
                    text = item.get("text")
                    if text is not None:
                        parts.append(str(text))
                elif item is not None:
                    parts.append(str(item))
            return "\n".join(part for part in parts if part)
        if isinstance(content, dict):
            text = content.get("text")
            if text is not None:
                return str(text)
        return "" if content is None else str(content)

    def _messages_with_partial_continuation(self, messages: list[BaseMessage], partial_content: str) -> list[BaseMessage]:
        if not partial_content.strip():
            return messages
        return [
            *messages,
            AIMessage(content=partial_content),
            HumanMessage(content=CONTINUE_PROMPT),
        ]

    def _image_source_urls(self, request: ChatCompletionRequest) -> list[str]:
        results: list[str] = []

        def append(url: str) -> None:
            if url and url.startswith(("http://", "https://")) and url not in results:
                results.append(url)

        for url in _http_urls_from_text(self._latest_user_text(request)):
            append(url)
        for url in self._attachment_source_image_urls(request):
            append(url)

        last_user_index = self._last_user_message_index(request)
        recent_messages = request.messages[:last_user_index] if last_user_index >= 0 else request.messages
        for message in reversed(recent_messages[-8:]):
            for url in _http_urls_from_text(self._content_text_value(message.content)):
                append(url)
        return results

    def _model_kwargs(self, request: ChatCompletionRequest) -> dict[str, Any]:
        kwargs: dict[str, Any] = {
            "model": self._resolve_model_name(request),
            "api_key": require_request_api_key(request),
            "base_url": require_request_v1_base_url(request),
            "timeout": self.settings.request_timeout_seconds,
        }
        for key in ("temperature", "max_tokens", "top_p", "presence_penalty", "frequency_penalty"):
            value = self._extra(request, key)
            if value is not None:
                kwargs[key] = value
        return kwargs

    def _resolve_model_name(self, request: ChatCompletionRequest) -> str:
        base_model = self._extra(request, "base_model_id") or self._extra(request, "baseModelId")
        explicit_model = self._extra(request, "model")
        if explicit_model and explicit_model != request.model:
            return str(explicit_model)
        if base_model:
            return str(base_model)
        return request.model

    def _extra(self, request: ChatCompletionRequest, key: str) -> Any:
        return request_extra(request, key)

    def _remember_tool_result_state(
        self,
        states: list[ToolResultState],
        tool: McpAgentTool | str | None,
        tool_name: str | Any = "",
        result: Any = None,
    ) -> None:
        if isinstance(tool, str):
            result = tool_name
            tool_name = tool
            tool = None
        state = _tool_result_state(tool_name, str(result))
        if state is not None:
            state.media_type = _tool_generation_media_type(tool, tool_name)
        if state is not None and tool is not None:
            state.capability = self._tool_capability(tool)
            state.query_capability = self._tool_query_capability(tool)
            state.task_capability = _normalize_capability(getattr(tool, "task_capability", ""))
            state.declared_capability = bool(getattr(tool, "declared_capability", True))
            state.async_task = self._is_async_task_tool(tool)
        if state is not None and not self._is_async_task_state(state):
            logger.debug(
                "MCP Agent ignoring non-async tool result state: tool=%s capability=%s",
                tool_name,
                state.capability,
            )
            return
        if state is not None:
            states.append(state)

    async def _auto_query_pending_async_task(
        self,
        request: ChatCompletionRequest,
        tools: list[McpAgentTool],
        states: list[ToolResultState],
    ) -> AutoAsyncTaskQueryResult | None:
        state = self._pending_async_task_state(states)
        if state is None:
            return None
        query_tool = self._auto_query_tool(request, tools, state)
        if query_tool is None:
            logger.warning(
                "MCP Agent could not find async query tool: source_tool=%s media_type=%s query_capability=%s task_ids=%s available_tools=%s",
                state.tool_name,
                state.media_type,
                state.query_capability,
                state.task_ids,
                [
                    {
                        "name": tool.name,
                        "capability": self._tool_capability(tool),
                        "accepts_task_ids": bool(getattr(tool, "accepts_task_ids", False)),
                        "schema_keys": sorted(self._tool_schema_properties(tool).keys()),
                    }
                    for tool in tools
                    if self._is_visible_to_model(request, tool)
                ],
            )
            return None
        arguments = self._auto_query_arguments(query_tool, state)
        if arguments is None:
            logger.warning(
                "MCP Agent could not build async query arguments: query_tool=%s schema_keys=%s task_ids=%s",
                query_tool.name,
                sorted(self._tool_schema_properties(query_tool).keys()),
                state.task_ids,
            )
            return None
        logger.info(
            "MCP Agent auto-querying async task: tool=%s source_tool=%s args=%s",
            query_tool.name,
            state.tool_name,
            _summarize_tool_arguments(arguments),
        )
        result = await query_tool.ainvoke(arguments)
        self._remember_tool_result_state(states, query_tool, query_tool.name, result)
        return AutoAsyncTaskQueryResult(
            tool=query_tool,
            arguments=arguments,
            result=str(result),
            call_id=f"auto_{uuid.uuid4().hex}",
        )

    def _pending_async_task_state(self, states: list[ToolResultState]) -> ToolResultState | None:
        for state in reversed(states):
            if not self._is_async_task_state(state):
                continue
            if not state.task_ids:
                continue
            normalized_statuses = {status.strip().lower() for status in state.statuses}
            if normalized_statuses & ASYNC_TASK_COMPLETED_STATUSES:
                return None
            if normalized_statuses & ASYNC_TASK_FAILED_STATUSES:
                return None
            if normalized_statuses & ASYNC_TASK_PENDING_STATUSES:
                return state
            if state.urls:
                return None
            return state
        return None

    def _auto_query_tool(
        self,
        request: ChatCompletionRequest,
        tools: list[McpAgentTool],
        state: ToolResultState,
    ) -> McpAgentTool | None:
        candidates = [
            tool for tool in tools
            if self._is_visible_for_async_query(request, tool, state)
            and not self._is_pending_source_submit_tool(tool, state)
            and getattr(tool, "auto_invoke", True)
            and not self._is_internal_tool(tool)
            and (
                (state.query_capability and self._tool_capability(tool) == state.query_capability)
                or bool(getattr(tool, "accepts_task_ids", False))
                or self._tool_accepts_task_id_argument(tool)
                or self._looks_like_task_query_tool(tool)
            )
        ]
        if state.query_capability:
            for tool in candidates:
                if self._tool_capability(tool) == state.query_capability:
                    return tool
        return candidates[0] if candidates else None

    def _auto_query_arguments(self, tool: McpAgentTool, state: ToolResultState) -> dict[str, Any] | None:
        task_ids = [task_id for task_id in state.task_ids if task_id]
        if not task_ids:
            return None
        properties = self._tool_schema_properties(tool)
        property_names = set(properties.keys())
        list_keys = ("task_ids", "taskIds", "ids")
        single_keys = ("task_id", "taskId", "id", "job_id", "jobId", "request_id", "requestId")
        arguments: dict[str, Any] = {}
        for key in list_keys:
            if key in property_names:
                arguments[key] = task_ids
                return arguments
        for key in single_keys:
            if key in property_names:
                arguments[key] = task_ids[0]
                return arguments
        if property_names:
            return None
        compact_name = re.sub(r"[^a-z0-9]+", "", f"{tool.name} {tool.mcp_name}".lower())
        if "tasks" in compact_name or bool(getattr(tool, "accepts_task_ids", False)):
            return {"task_ids": task_ids}
        return {"task_id": task_ids[0]}

    def _auto_query_system_message(self, query: AutoAsyncTaskQueryResult) -> str:
        return (
            "Python 网关已自动调用异步任务查询工具，不要再询问用户是否查询状态。\n"
            f"查询工具: {query.tool.name}\n"
            f"查询参数: {json.dumps(query.arguments, ensure_ascii=False)}\n"
            f"查询结果: {query.result}"
        )

    @staticmethod
    def _looks_like_task_query_tool(tool: McpAgentTool | None) -> bool:
        if tool is None:
            return False
        if _looks_like_image_task_status_tool(tool, tool.name):
            return True
        compact_name = re.sub(r"[^a-z0-9]+", "", f"{tool.name} {tool.mcp_name}".lower())
        return (
            any(keyword in compact_name for keyword in ("querytask", "querytasks", "gettask", "gettasks", "polltask", "polltasks"))
            or bool(re.search(r"(query|get|poll)(image|audio|video)?tasks?$", compact_name))
            or bool(re.search(r"(query|get|poll)(image|audio|video)tasks?", compact_name))
        )

    def _tool_accepts_task_id_argument(self, tool: McpAgentTool | None) -> bool:
        properties = self._tool_schema_properties(tool)
        return any(key in properties for key in ("task_id", "taskId", "task_ids", "taskIds", "id", "ids", "job_id", "jobId"))

    def _is_generation_submit_tool(self, tool: McpAgentTool | None) -> bool:
        if tool is None:
            return False
        capability = self._tool_capability(tool)
        if capability == MCP_IMAGE_GENERATION_QUERY or capability.endswith(".generation.query"):
            return False
        if self._looks_like_task_query_tool(tool):
            return False
        if _default_generation_query_capability(capability):
            return True
        return bool(_tool_generation_media_type(tool, getattr(tool, "name", "")) and not self._tool_accepts_task_id_argument(tool))

    def _is_pending_source_submit_tool(self, tool: McpAgentTool | None, state: ToolResultState) -> bool:
        if tool is None or tool.name != state.tool_name:
            return False
        capability = _normalize_capability(state.capability)
        if capability == MCP_IMAGE_GENERATION_QUERY or capability.endswith(".generation.query"):
            return False
        if self._looks_like_task_query_tool(tool):
            return False
        return True

    def _pending_duplicate_submit_message(self, tool_name: str, states: list[ToolResultState]) -> str:
        state = self._pending_async_task_state(states)
        task_ids = ", ".join(state.task_ids) if state and state.task_ids else "unknown"
        return (
            f"工具 {tool_name} 未执行：已有异步生成任务正在进行，任务ID: {task_ids}。"
            "请只使用任务查询工具轮询这个任务，不要重新提交生成任务。"
        )

    def _is_duplicate_pending_submit_call(self, tool: McpAgentTool | None, states: list[ToolResultState]) -> bool:
        state = self._pending_async_task_state(states)
        return state is not None and self._is_generation_submit_tool(tool)

    def _mcp_tool_start_event(self, tool_name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        return {
            "type": "mcp_tool_start",
            "category": "tool",
            "status": "running",
            "message": "正在调用 MCP 工具",
            "tool_name": tool_name,
            "arguments": self._public_tool_arguments(arguments),
        }

    def _mcp_tool_result_event(self, tool_name: str, result: Any, error_message: str | None = None) -> dict[str, Any]:
        result_text = str(result)
        parsed_result = _json_result(result_text) or {"text": result_text}
        tool_error_message = _mcp_tool_error_message(result_text, parsed_result)
        failure_message = error_message or tool_error_message
        return {
            "type": "mcp_tool_result",
            "category": "tool",
            "status": "error" if failure_message else "done",
            "message": failure_message or "MCP 工具调用完成",
            "tool_name": tool_name,
            "result": parsed_result,
            "completed": True,
            "failed": bool(failure_message),
            "error_message": failure_message,
        }

    def _mcp_image_start_event(self, tool_name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        return self._mcp_generation_start_event(tool_name, arguments, "image")

    def _mcp_generation_start_event(self, tool_name: str, arguments: dict[str, Any], media_type: str) -> dict[str, Any]:
        media_label = self._mcp_generation_media_label(media_type)
        return {
            "type": "mcp_tool_start",
            "category": media_type,
            "media_type": media_type,
            "status": "generating",
            "message": f"正在调用 MCP 工具生成{media_label}",
            "tool_name": tool_name,
            "arguments": self._public_tool_arguments(arguments),
        }

    def _mcp_image_result_event(
        self,
        tool_name: str,
        result: Any,
        poll_count: int,
        error_message: str | None = None,
        media_type: str = "image",
    ) -> dict[str, Any]:
        result_text = str(result)
        parsed_result = _json_result(result_text) or {"text": result_text}
        state = _tool_result_state(tool_name, result_text)
        if state is not None:
            state.media_type = media_type
        has_media_result = bool(state and state.urls) or _has_media_reference(parsed_result, media_type)
        tool_error_message = _mcp_tool_error_message(result_text, parsed_result)
        async_failure_message = self._failed_async_task_message([state]) if state is not None else None
        failure_message = error_message or tool_error_message or async_failure_message
        failed = bool(failure_message) or bool(state and self._has_failed_async_task([state]))
        normalized_statuses = {status.strip().lower() for status in (state.statuses if state is not None else [])}
        has_pending_status = bool(normalized_statuses & ASYNC_TASK_PENDING_STATUSES)
        has_completed_status = bool(normalized_statuses & ASYNC_TASK_COMPLETED_STATUSES)
        pending = not failed and (has_pending_status or (not has_completed_status and not has_media_result))
        completed = not failed and not pending and (has_completed_status or has_media_result)
        media_label = self._mcp_generation_media_label(media_type)
        return {
            "type": "mcp_tool_result",
            "category": media_type,
            "media_type": media_type,
            "status": "error" if failed else ("pending" if pending else "done"),
            "message": failure_message or (f"{media_label}任务仍在生成中" if pending else f"{media_label}生成结果已返回"),
            "tool_name": tool_name,
            "result": parsed_result,
            "task_ids": state.task_ids if state is not None and state.task_ids else [],
            "poll_count": poll_count,
            "completed": completed,
            "failed": failed,
            "timed_out": False,
            "error_message": failure_message if failed else None,
            "clear_card": failed,
        }

    def _mcp_generation_media_label(self, media_type: str) -> str:
        return {
            "image": "图片",
            "audio": "音频",
            "video": "视频",
        }.get(media_type, "内容")

    def _public_tool_arguments(self, arguments: dict[str, Any]) -> dict[str, Any]:
        public: dict[str, Any] = {}
        for key, value in (arguments or {}).items():
            if key in {
                "image",
                "input_image",
                "input_images",
                *EDIT_IMAGE_SINGLE_INPUT_KEYS,
                *EDIT_IMAGE_LIST_INPUT_KEYS,
            }:
                if isinstance(value, list):
                    public[key] = [self._public_image_argument(item) for item in value]
                else:
                    public[key] = self._public_image_argument(value)
            else:
                public[key] = value
        return public

    def _public_image_argument(self, value: Any) -> Any:
        return _public_image_argument_value(value)

    def _tool_round_limit(self, states: list[ToolResultState]) -> int:
        if self._has_pending_async_task(states):
            return max(self.settings.max_tool_rounds, self.settings.async_task_max_tool_rounds)
        return self.settings.max_tool_rounds

    def _should_continue_async_task_poll(self, states: list[ToolResultState], round_index: int) -> bool:
        return self._has_pending_async_task(states) and round_index < self._tool_round_limit(states)

    def _is_async_task_tool(self, tool: McpAgentTool | None) -> bool:
        if tool is None:
            return False
        capability = self._tool_capability(tool)
        media_type = _tool_generation_media_type(tool, getattr(tool, "name", ""))
        raw_task = getattr(tool, "task", {})
        task = raw_task if isinstance(raw_task, dict) else {}
        if task.get("async") is True:
            return True
        if capability in {MCP_IMAGE_GENERATION_SUBMIT, MCP_IMAGE_GENERATION_QUERY}:
            return True
        if media_type and _default_generation_query_capability(capability):
            return True
        if media_type and (
            getattr(tool, "accepts_task_ids", False)
            or self._looks_like_task_query_tool(tool)
        ):
            return True
        return bool(getattr(tool, "accepts_task_ids", False) and self._tool_query_capability(tool))

    def _is_async_task_state(self, state: ToolResultState | None) -> bool:
        if state is None:
            return False
        if state.async_task:
            return True
        if state.capability in {MCP_IMAGE_GENERATION_SUBMIT, MCP_IMAGE_GENERATION_QUERY}:
            return True
        if state.query_capability == MCP_IMAGE_GENERATION_QUERY:
            return True
        if state.media_type in MCP_GENERATION_MEDIA_TYPES and state.task_ids:
            return True
        return bool(state.task_ids and state.query_capability and state.query_capability != state.capability)

    def _has_pending_async_task(self, states: list[ToolResultState]) -> bool:
        for state in reversed(states):
            if not self._is_async_task_state(state):
                continue
            if not state.task_ids:
                continue
            if not state.statuses:
                if state.urls:
                    return False
                return True
            normalized_statuses = {status.strip().lower() for status in state.statuses}
            if normalized_statuses & ASYNC_TASK_COMPLETED_STATUSES:
                return False
            if normalized_statuses & ASYNC_TASK_FAILED_STATUSES:
                return False
            if normalized_statuses & ASYNC_TASK_PENDING_STATUSES:
                return True
            if state.urls:
                return False
            return True
        return False

    def _has_failed_async_task(self, states: list[ToolResultState]) -> bool:
        for state in reversed(states):
            if not self._is_async_task_state(state):
                continue
            if not state.task_ids:
                continue
            normalized_statuses = {status.strip().lower() for status in state.statuses}
            if normalized_statuses & ASYNC_TASK_FAILED_STATUSES:
                return True
        return False

    def _failed_async_task_message(self, states: list[ToolResultState]) -> str | None:
        for state in reversed(states):
            if not self._is_async_task_state(state):
                continue
            if not state.task_ids:
                continue
            normalized_statuses = {status.strip().lower() for status in state.statuses}
            if normalized_statuses & ASYNC_TASK_FAILED_STATUSES:
                if state.media_type and state.media_type != "image":
                    return f"{self._mcp_generation_media_label(state.media_type)}生成失败了，请稍后重试"
                return IMAGE_TASK_FAILED_MESSAGE
        return None

    def _has_completed_async_task(self, states: list[ToolResultState]) -> bool:
        for state in reversed(states):
            if not self._is_async_task_state(state):
                continue
            if not state.task_ids:
                continue
            normalized_statuses = {status.strip().lower() for status in state.statuses}
            if normalized_statuses & ASYNC_TASK_FAILED_STATUSES:
                return False
            if normalized_statuses & ASYNC_TASK_PENDING_STATUSES:
                return False
            if normalized_statuses & ASYNC_TASK_COMPLETED_STATUSES:
                return True
            if state.urls:
                return True
        return False

    async def _wait_before_async_task_poll(self) -> None:
        interval = self.settings.async_task_poll_interval_seconds
        if interval > 0:
            await asyncio.sleep(interval)

    def _async_task_poll_instruction(self, request: ChatCompletionRequest, tools: list[McpAgentTool], states: list[ToolResultState]) -> str:
        visible_tools = self._visible_tools_for_pending_query(request, tools, states)
        return (
            "上一轮 MCP 工具返回了仍在运行的异步任务。不要询问用户是否查询状态；"
            "请仅从当前暴露的任务查询 capability 中继续轮询。"
            "如果当前没有可用的查询 capability，或轮询后任务仍未完成，再把任务 id 和当前状态返回给用户。"
            f"\n{self._tool_context(visible_tools)}"
        )

    def _async_task_completion_instruction(self, states: list[ToolResultState]) -> str:
        return (
            "上一轮 MCP 工具已经返回异步任务的完成结果。不要继续调用同一个任务查询工具；"
            "请直接基于已返回的 URL 或完成状态给用户最终答案。"
            f"\n{self._completed_async_task_message(states)}"
        )

    def _completed_async_task_message(self, states: list[ToolResultState]) -> str:
        completed_states = [
            state for state in states
            if self._is_async_task_state(state)
            and state.task_ids
            and (state.urls or ({status.strip().lower() for status in state.statuses} & ASYNC_TASK_COMPLETED_STATUSES))
        ]
        if not completed_states:
            return "异步任务已完成。"

        media_type = self._dominant_generation_media_type(completed_states) or "image"
        lines = [f"{self._mcp_generation_media_label(media_type)}任务已完成。"]
        seen_urls: set[str] = set()
        for state in completed_states[-3:]:
            detail_parts: list[str] = []
            if state.task_ids:
                detail_parts.append("任务ID: " + ", ".join(state.task_ids))
            if state.statuses:
                detail_parts.append("状态: " + ", ".join(state.statuses))
            urls = [url for url in state.urls if url not in seen_urls]
            seen_urls.update(urls)
            if urls:
                detail_parts.append("URL: " + ", ".join(urls[:3]))
            if detail_parts:
                lines.append("- " + "；".join(detail_parts))
        return "\n".join(lines)

    def _tool_rounds_exhausted_message(self, states: list[ToolResultState]) -> str:
        if not states:
            return "工具调用轮次过多，已停止。请把问题拆小后再试。"

        media_type = self._dominant_generation_media_type(states)
        if media_type:
            message = f"{self._mcp_generation_media_label(media_type)}生成超时，请重试。工具调用轮次过多，已停止。"
        else:
            message = ""

        is_image_task = any(
            "generate_image" in state.tool_name.lower() or "edit_image" in state.tool_name.lower()
            for state in states
        )
        if not message and is_image_task:
            message = "图片生成超时，请重试。"
        elif not message:
            message = "工具调用轮次过多，已停止。请把问题拆小后再试。"

        lines = [message, "已保留最近工具返回的任务状态，后续可用这些信息继续查询："]
        for state in states[-5:]:
            detail_parts: list[str] = []
            if state.task_ids:
                detail_parts.append("任务ID: " + ", ".join(state.task_ids))
            if state.statuses:
                detail_parts.append("状态: " + ", ".join(state.statuses))
            if state.urls:
                detail_parts.append("URL: " + ", ".join(state.urls[:3]))
            if detail_parts:
                lines.append(f"- {state.tool_name}: " + "；".join(detail_parts))
        return "\n".join(lines)

    def _tool_context(self, tools: list[McpAgentTool]) -> str:
        if not tools:
            return "当前已加载的 MCP 工具清单为空。"

        lines = [f"当前已加载的 MCP 工具清单，共 {len(tools)} 个："]
        for tool in tools:
            name = str(getattr(tool, "name", "") or "unknown")
            mcp_name = str(getattr(tool, "mcp_name", "") or "")
            description = str(getattr(tool, "description", "") or "无描述")
            capability = str(getattr(tool, "capability", "") or "")
            requires = ", ".join(getattr(tool, "requires", []) or [])
            task = getattr(tool, "task", {}) or {}
            query_capability = str(getattr(tool, "query_capability", "") or "")
            parts = [description]
            if capability:
                parts.append(f"capability={capability}")
            if requires:
                parts.append(f"requires={requires}")
            if isinstance(task, dict) and task:
                task_flag = "async=true" if task.get("async") is True else ""
                if task_flag:
                    parts.append(task_flag)
                if query_capability:
                    parts.append(f"query={query_capability}")
            detail = "，".join(part for part in parts if part)
            if mcp_name and mcp_name != name:
                lines.append(f"- {name}（MCP: {mcp_name}）：{detail}")
            else:
                lines.append(f"- {name}：{detail}")
        return "\n".join(lines)

    def _dominant_generation_media_type(self, states: list[ToolResultState]) -> str:
        for state in reversed(states):
            if state.media_type in MCP_GENERATION_MEDIA_TYPES:
                return state.media_type
        return ""

    def _tool_arguments(self, request: ChatCompletionRequest, tool: McpAgentTool | None, tool_name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        normalized = dict(arguments or {})
        normalized = self._attach_source_image_url(request, tool, tool_name, normalized)
        if tool is None or not _tool_is_edit_image_tool(tool, tool_name):
            return normalized
        logger.info("MCP Agent edit_image [1/4] _tool_arguments: tool=%s input_keys=%s", tool_name, list(normalized.keys()))
        normalized = self._resolve_cached_image_paths(normalized)
        result = self._attach_inline_attachment_images(request, tool, normalized)
        logger.info("MCP Agent edit_image [1/4] _tool_arguments done: output_keys=%s image_summary=%s",
                     list(result.keys()), _image_args_summary(result))
        return result

    def _attach_source_image_url(
        self,
        request: ChatCompletionRequest,
        tool: McpAgentTool | None,
        tool_name: str,
        arguments: dict[str, Any],
    ) -> dict[str, Any]:
        if tool is None or _tool_is_edit_image_tool(tool, tool_name):
            return arguments
        if _tool_generation_media_type(tool, tool_name) != "video":
            return arguments

        target_key = self._preferred_source_image_url_key(tool, arguments)
        if not target_key:
            return arguments
        if self._has_source_image_url(arguments):
            return arguments

        source_url = self._first_source_image_url(request)
        if not source_url:
            return arguments

        patched = dict(arguments)
        patched[target_key] = source_url
        logger.info("MCP Agent attached source image URL for video tool: tool=%s key=%s url=%s", tool_name, target_key, source_url[:200])
        return patched

    def _preferred_source_image_url_key(self, tool: McpAgentTool | None, arguments: dict[str, Any]) -> str:
        properties = self._tool_schema_properties(tool)
        for key in SOURCE_IMAGE_URL_KEYS:
            if key in arguments:
                return key
        for key in SOURCE_IMAGE_URL_KEYS:
            if key in properties:
                return key
        lowered_properties = {key.lower(): key for key in properties.keys()}
        for key in SOURCE_IMAGE_URL_KEYS:
            found = lowered_properties.get(key.lower())
            if found:
                return found
        return ""

    @staticmethod
    def _has_source_image_url(arguments: dict[str, Any]) -> bool:
        for key in SOURCE_IMAGE_URL_KEYS:
            value = arguments.get(key)
            if isinstance(value, str) and _is_provider_reachable_image_url(value):
                return True
        return False

    def _missing_required_image_input(self, tool: McpAgentTool | None, tool_name: str, arguments: dict[str, Any]) -> bool:
        if tool is None:
            return False
        requires = getattr(tool, "requires", []) or []
        requires_image_input = "image_input" in {item.strip() for item in requires if isinstance(item, str)}
        if not requires_image_input and not _tool_is_edit_image_tool(tool, tool_name):
            return False
        if _tool_is_edit_image_tool(tool, tool_name):
            return not self._has_edit_image_input(arguments)
        return not (self._has_edit_image_input(arguments) or self._has_source_image_url(arguments))

    async def _prepare_edit_image_arguments(
        self,
        request: ChatCompletionRequest,
        tools: dict[str, McpAgentTool],
        tool: McpAgentTool | None,
        tool_name: str,
        arguments: dict[str, Any],
        tool_states: list[ToolResultState],
    ) -> dict[str, Any]:
        if tool is None or not _tool_is_edit_image_tool(tool, tool_name):
            return arguments
        logger.info("MCP Agent edit_image [2/4] _prepare_edit_image_arguments: tool=%s input=%s", tool_name, _image_args_summary(arguments))
        prepared = self._normalize_inline_edit_image_input(arguments)
        existing_data_uri = self._first_data_uri_image_input(prepared)
        if existing_data_uri:
            logger.info("MCP Agent edit_image [2/4] found existing data_uri(len=%s), rewriting", len(existing_data_uri))
            return self._rewrite_edit_image_input_as_data_uri(tool, prepared, existing_data_uri)
        source_url = self._first_http_image_url(prepared) or self._first_source_image_url(request)
        if not source_url:
            logger.warning("MCP Agent edit_image [2/4] NO image source found! args=%s file_urls=%s",
                           _image_args_summary(prepared), self._attachment_source_image_urls(request))
            return prepared
        logger.info("MCP Agent edit_image [2/4] converting URL: %s", source_url[:200])
        data_uri = await self._convert_image_url_to_data_uri(tools, source_url)
        logger.info("MCP Agent edit_image [2/4] converted OK: data_uri(len=%s)", len(data_uri))
        return self._rewrite_edit_image_input_as_data_uri(tool, prepared, data_uri)

    def _normalize_inline_edit_image_input(self, arguments: dict[str, Any]) -> dict[str, Any]:
        normalized = dict(arguments or {})
        if self._has_edit_image_input(normalized):
            return normalized
        images = normalized.get("images")
        if not isinstance(images, list):
            return normalized
        for image in images:
            if not isinstance(image, dict):
                continue
            data = image.get("data")
            if not isinstance(data, str) or not data.strip():
                continue
            mime_type = str(image.get("mime_type") or image.get("content_type") or image.get("contentType") or "image/png")
            normalized["image_urls"] = [f"data:{mime_type};base64,{data.strip()}"]
            normalized.pop("images", None)
            return normalized
        return normalized

    def _first_source_image_url(self, request: ChatCompletionRequest) -> str | None:
        urls = self._image_source_urls(request)
        return urls[0] if urls else None

    @staticmethod
    def _first_data_uri_image_input(arguments: dict[str, Any]) -> str | None:
        for key in EDIT_IMAGE_SINGLE_INPUT_KEYS:
            value = arguments.get(key)
            if isinstance(value, str) and value.strip().startswith("data:image/"):
                return value.strip()
        for key in EDIT_IMAGE_LIST_INPUT_KEYS:
            value = arguments.get(key)
            if isinstance(value, list):
                for item in value:
                    if isinstance(item, str) and item.strip().startswith("data:image/"):
                        return item.strip()
        return None

    @staticmethod
    def _first_http_image_url(arguments: dict[str, Any]) -> str | None:
        for key in EDIT_IMAGE_SINGLE_INPUT_KEYS:
            value = arguments.get(key)
            if isinstance(value, str) and value.strip().startswith(("http://", "https://")):
                return value.strip()
        for key in EDIT_IMAGE_LIST_INPUT_KEYS:
            value = arguments.get(key)
            if isinstance(value, list):
                for item in value:
                    if isinstance(item, str) and item.strip().startswith(("http://", "https://")):
                        return item.strip()
            elif isinstance(value, str) and value.strip().startswith(("http://", "https://")):
                return value.strip()
        return None

    async def _convert_image_url_to_data_uri(self, tools: dict[str, McpAgentTool], source_url: str) -> str:
        converter = next((tool for tool in tools.values() if _is_url_to_base64_tool(tool.name)), None)
        logger.info("MCP Agent edit_image [2.5] convert_url: url=%s has_converter=%s", source_url[:200], converter is not None)
        if converter is not None:
            result = await converter.ainvoke({"url": source_url})
            result_text = str(result)
            data_uri = _extract_data_uri(result_text)
            logger.info("MCP Agent edit_image [2.5] converter result: has_data_uri=%s result_prefix=%s", data_uri is not None, result_text[:200])
            if data_uri:
                return data_uri
            cache_path = _extract_cache_path(result_text)
            if cache_path:
                cached_data_uri = _read_cached_data_uri(cache_path)
                if cached_data_uri:
                    return cached_data_uri
            logger.warning("MCP Agent url_to_base64 returned no usable image data; falling back to HTTP download: url=%s", source_url)
        return await self._download_image_url_as_data_uri(source_url)

    async def _download_image_url_as_data_uri(self, source_url: str) -> str:
        logger.info("MCP Agent edit_image [2.5] downloading URL directly: %s", source_url[:200])
        max_bytes = 20 * 1024 * 1024
        try:
            async with httpx.AsyncClient(
                timeout=self.settings.request_timeout_seconds,
                follow_redirects=True,
            ) as client:
                response = await client.get(source_url)
                response.raise_for_status()
        except Exception as exception:
            raise GatewayError(
                f"图片 URL 下载失败，无法转换为 edit_image 需要的 base64: {_exception_message(exception)}",
                error_type="mcp_tool_call_error",
                code="image_url_download_failed",
            ) from exception

        content = response.content or b""
        if not content:
            raise GatewayError(
                "图片 URL 下载结果为空，无法转换为 edit_image 需要的 base64。",
                error_type="mcp_tool_call_error",
                code="image_url_download_empty",
            )
        if len(content) > max_bytes:
            raise GatewayError(
                "图片文件过大，无法转换为 edit_image 需要的 base64。",
                error_type="mcp_tool_call_error",
                code="image_url_download_too_large",
            )

        mime_type = self._image_response_mime_type(response, source_url)
        if not mime_type.startswith("image/"):
            raise GatewayError(
                f"图片 URL 返回的内容类型不是图片: {mime_type}",
                error_type="mcp_tool_call_error",
                code="image_url_not_image",
            )

        encoded = base64.b64encode(content).decode("ascii")
        logger.info("MCP Agent downloaded image URL before edit tool: url=%s bytes=%s mime_type=%s", source_url, len(content), mime_type)
        return f"data:{mime_type};base64,{encoded}"

    @staticmethod
    def _image_response_mime_type(response: httpx.Response, source_url: str) -> str:
        content_type = str(response.headers.get("content-type") or "").split(";", 1)[0].strip().lower()
        if content_type:
            return content_type
        lowered_url = source_url.lower().split("?", 1)[0]
        if lowered_url.endswith(".jpg") or lowered_url.endswith(".jpeg"):
            return "image/jpeg"
        if lowered_url.endswith(".webp"):
            return "image/webp"
        if lowered_url.endswith(".gif"):
            return "image/gif"
        if lowered_url.endswith(".png"):
            return "image/png"
        return "image/png"

    def _rewrite_edit_image_input_as_data_uri(
        self,
        tool: McpAgentTool | None,
        arguments: dict[str, Any],
        data_uri: str,
    ) -> dict[str, Any]:
        rewritten = dict(arguments)
        target_key = self._preferred_edit_image_input_key(tool, rewritten)
        inline_image = self._data_uri_to_inline_image(data_uri)
        if target_key in {"images", "input_images"}:
            rewritten[target_key] = [inline_image]
        elif target_key in {"image", "input_image"}:
            rewritten[target_key] = inline_image
        elif target_key in EDIT_IMAGE_LIST_INPUT_KEYS:
            rewritten[target_key] = [data_uri]
        else:
            rewritten[target_key] = data_uri
        for key in (*EDIT_IMAGE_SINGLE_INPUT_KEYS, *EDIT_IMAGE_LIST_INPUT_KEYS):
            if key != target_key:
                rewritten.pop(key, None)
        return rewritten

    def _preferred_edit_image_input_key(self, tool: McpAgentTool | None, arguments: dict[str, Any]) -> str:
        for key in EDIT_IMAGE_INLINE_OBJECT_KEYS:
            if key in arguments:
                return key
        properties = self._tool_schema_properties(tool)
        for key in EDIT_IMAGE_INLINE_OBJECT_KEYS:
            if key in properties:
                return key
        for key in ("image_urls", "input_image_urls"):
            if key in arguments:
                return key
        for key in ("image_urls", "input_image_urls"):
            if key in properties:
                return key
        if any(key in properties for key in ("image_url", "input_image_url")):
            return "image_urls"
        for key in EDIT_IMAGE_PREFERRED_URL_KEYS:
            if key in properties:
                return key
        for key in EDIT_IMAGE_PREFERRED_URL_KEYS:
            if key in arguments:
                return key
        return "images"

    @staticmethod
    def _tool_schema_properties(tool: McpAgentTool | None) -> dict[str, Any]:
        schema = getattr(tool, "input_schema", None)
        if not isinstance(schema, dict) and tool is not None and hasattr(tool, "to_openai_tool"):
            try:
                openai_tool = tool.to_openai_tool()
                function = openai_tool.get("function") if isinstance(openai_tool, dict) else None
                schema = function.get("parameters") if isinstance(function, dict) else None
            except Exception:
                schema = None
        if not isinstance(schema, dict):
            return {}
        properties = schema.get("properties")
        return properties if isinstance(properties, dict) else {}

    @staticmethod
    def _has_edit_image_input(arguments: dict[str, Any]) -> bool:
        for key in EDIT_IMAGE_SINGLE_INPUT_KEYS:
            value = arguments.get(key)
            if isinstance(value, str) and value.strip().startswith("data:image/"):
                return True
            if isinstance(value, dict) and isinstance(value.get("data"), str) and value.get("data").strip():
                return True
        for key in EDIT_IMAGE_LIST_INPUT_KEYS:
            value = arguments.get(key)
            if isinstance(value, list) and any(isinstance(item, str) and item.strip().startswith("data:image/") for item in value):
                return True
            if isinstance(value, list) and any(isinstance(item, dict) and isinstance(item.get("data"), str) and item.get("data").strip() for item in value):
                return True
        return False

    @staticmethod
    def _missing_edit_image_input_result() -> str:
        return json.dumps(
            {
                "error": "请先上传或提供要编辑的图片，然后再发起图片编辑请求。",
                "code": "edit_image_input_missing",
            },
            ensure_ascii=False,
        )

    @staticmethod
    def _resolve_cached_image_paths(arguments: dict[str, Any]) -> dict[str, Any]:
        resolved = dict(arguments)
        for key in (*EDIT_IMAGE_SINGLE_INPUT_KEYS, *EDIT_IMAGE_LIST_INPUT_KEYS):
            value = resolved.get(key)
            if isinstance(value, str):
                resolved[key] = _read_cached_data_uri(value) or value
            elif isinstance(value, list):
                resolved[key] = [(_read_cached_data_uri(item) or item) if isinstance(item, str) else item for item in value]
        return resolved

    def _attach_inline_attachment_images(
        self,
        request: ChatCompletionRequest,
        tool: McpAgentTool | None,
        arguments: dict[str, Any],
    ) -> dict[str, Any]:
        attachments = self._attachment_inline_images(request)
        sanitized = dict(arguments)
        files = self._extra(request, "files")
        file_count = len(files) if isinstance(files, list) else 0
        logger.info("MCP Agent edit_image [1.5] _attach_inline: files=%d valid_attachments=%d",
                     file_count, len(attachments))
        if not attachments:
            if file_count > 0:
                file_keys = [list(f.keys()) if isinstance(f, dict) else type(f).__name__ for f in (files[:3] if isinstance(files, list) else [])]
                logger.warning("MCP Agent edit_image [1.5] files exist but no valid inline images! sample_keys=%s", file_keys)
            return sanitized

        target_key = self._preferred_edit_image_input_key(tool, sanitized)
        data_uris = [self._inline_image_to_data_uri(image) for image in attachments]
        logger.info("MCP Agent edit_image [1.5] target_key=%s data_uris=%d(uri_lens=%s)",
                     target_key, len(data_uris), [len(u) for u in data_uris])
        if target_key in {"images", "input_images"}:
            existing = sanitized.get(target_key)
            merged = [
                item for item in (list(existing) if isinstance(existing, list) else [])
                if isinstance(item, dict) and isinstance(item.get("data"), str) and item.get("data").strip()
            ]
            merged.extend(attachments)
            sanitized[target_key] = merged
        elif target_key in {"image", "input_image"}:
            sanitized[target_key] = attachments[0]
        elif target_key in EDIT_IMAGE_LIST_INPUT_KEYS:
            existing = sanitized.get(target_key)
            merged = [
                item for item in (list(existing) if isinstance(existing, list) else [])
                if isinstance(item, str) and item.startswith("data:image/")
            ]
            merged.extend(data_uris)
            sanitized[target_key] = merged
        else:
            sanitized[target_key] = data_uris[0]
        for key in (*EDIT_IMAGE_SINGLE_INPUT_KEYS, *EDIT_IMAGE_LIST_INPUT_KEYS):
            if key != target_key:
                sanitized.pop(key, None)
        logger.info("MCP Agent edit_image [1.5] attached OK: result=%s", _image_args_summary(sanitized))
        return sanitized

    @staticmethod
    def _inline_image_to_data_uri(image: dict[str, str]) -> str:
        data = str(image.get("data") or "")
        mime_type = str(image.get("mime_type") or "image/png")
        return f"data:{mime_type};base64,{data}"

    @staticmethod
    def _data_uri_to_inline_image(data_uri: str) -> dict[str, str]:
        header, _, base64_data = data_uri.partition(",")
        mime_type = "image/png"
        if header.startswith("data:") and ";base64" in header:
            mime_type = header[len("data:") : header.index(";base64")]
        return {
            "data": base64_data,
            "filename": "input.png",
            "mime_type": mime_type or "image/png",
        }

    def _attachment_inline_images(self, request: ChatCompletionRequest) -> list[dict[str, str]]:
        files = self._extra(request, "files")
        if not isinstance(files, list) or not files:
            return []

        results: list[dict[str, str]] = []
        for item in files:
            if not isinstance(item, dict):
                continue
            image = self._inline_image_from_file(item)
            if image is not None:
                results.append(image)
        return results

    def _attachment_source_image_urls(self, request: ChatCompletionRequest) -> list[str]:
        files = self._extra(request, "files")
        if not isinstance(files, list) or not files:
            return []

        results: list[str] = []
        for item in files:
            if not isinstance(item, dict):
                continue
            content_type = str(item.get("content_type") or item.get("contentType") or "").lower()
            if content_type and not content_type.startswith("image/"):
                continue
            for key in ("url", "download_url", "downloadUrl", "source_url", "sourceUrl"):
                value = item.get(key)
                if isinstance(value, str) and value.startswith(("http://", "https://")) and value not in results:
                    results.append(value)
        return results

    def _replace_attachment_image_urls_with_inline_images(self, request: ChatCompletionRequest, arguments: dict[str, Any]) -> dict[str, Any]:
        attachments = self._attachment_images_by_url(request)
        if not attachments:
            return self._attach_inline_attachment_images(request, None, arguments)

        image_urls = arguments.get("image_urls")
        if isinstance(image_urls, str):
            candidate_urls = [image_urls]
        elif isinstance(image_urls, list):
            candidate_urls = [url for url in image_urls if isinstance(url, str)]
        else:
            return self._attach_inline_attachment_images(request, None, arguments)

        remaining_urls: list[Any] = []
        inline_images = list(arguments.get("images") or []) if isinstance(arguments.get("images"), list) else []
        replaced_urls: list[str] = []
        for url in candidate_urls:
            attachment = attachments.get(url)
            if attachment is None:
                remaining_urls.append(url)
                continue
            inline_images.append(attachment)
            replaced_urls.append(url)

        if not replaced_urls:
            return arguments

        rewritten = dict(arguments)
        rewritten["images"] = inline_images
        if remaining_urls:
            rewritten["image_urls"] = remaining_urls
        else:
            rewritten.pop("image_urls", None)
        logger.info("MCP Agent rewrote attachment image_urls to inline images: count=%s", len(replaced_urls))
        return rewritten

    def _attachment_images_by_url(self, request: ChatCompletionRequest) -> dict[str, dict[str, str]]:
        files = self._extra(request, "files")
        if not isinstance(files, list) or not files:
            return {}

        results: dict[str, dict[str, str]] = {}
        for item in files:
            if not isinstance(item, dict):
                continue
            image = self._inline_image_from_file(item)
            if image is None:
                continue
            for key in ("url", "download_url", "downloadUrl"):
                url = str(item.get(key) or "")
                if url.startswith("http://") or url.startswith("https://"):
                    results[url] = image
        return results

    def _inline_image_from_file(self, item: dict[str, Any]) -> dict[str, str] | None:
        data_url = str(item.get("data_url") or item.get("dataUrl") or "")
        filename = str(item.get("filename") or item.get("name") or item.get("id") or "?")
        if not data_url.startswith("data:image/") or "," not in data_url:
            logger.info("MCP Agent edit_image [1.5] file=%s has NO valid data_url (keys=%s, data_url_prefix=%s)",
                        filename, list(item.keys()), data_url[:60] if data_url else "<empty>")
            return None
        header, base64_data = data_url.split(",", 1)
        if not base64_data:
            logger.warning("MCP Agent edit_image [1.5] file=%s data_url has empty base64", filename)
            return None
        mime_type = str(item.get("content_type") or item.get("contentType") or "")
        if not mime_type and header.startswith("data:") and ";base64" in header:
            mime_type = header[len("data:") : header.index(";base64")]
        logger.info("MCP Agent edit_image [1.5] file=%s OK: mime=%s base64_len=%d",
                    filename, mime_type or "image/png", len(base64_data))
        return {
            "data": base64_data,
            "filename": filename,
            "mime_type": mime_type or "image/png",
        }

    def _messages(self, request: ChatCompletionRequest, tools: list[McpAgentTool]) -> list[BaseMessage]:
        messages: list[BaseMessage] = [
            SystemMessage(content=DEFAULT_MCP_AGENT_PROMPT),
            SystemMessage(content=_runtime_context_prompt(self.settings)),
            SystemMessage(content=self._tool_context(tools)),
        ]
        file_context = self._file_context(request)
        if file_context:
            messages.append(SystemMessage(content=file_context))
        last_user_index = self._last_user_message_index(request)
        for index, message in enumerate(request.messages):
            role = message.role
            content = message.content
            if role == "system":
                messages.append(SystemMessage(content=str(content or "")))
            elif role == "assistant":
                messages.append(AIMessage(content=str(content or "")))
            elif role == "tool":
                messages.append(
                    ToolMessage(
                        content=str(content or ""),
                        tool_call_id=str(getattr(message, "tool_call_id", "") or f"call_{uuid.uuid4().hex}"),
                        name=str(getattr(message, "name", "")),
                    )
                )
            else:
                messages.append(HumanMessage(content=self._human_content_with_images(request, content, index == last_user_index)))
        return messages

    def _last_user_message_index(self, request: ChatCompletionRequest) -> int:
        for index in range(len(request.messages) - 1, -1, -1):
            if request.messages[index].role == "user":
                return index
        return -1

    def _human_content_with_images(self, request: ChatCompletionRequest, content: Any, include_images: bool) -> Any:
        if not include_images:
            return str(content or "")
        image_parts = self._image_content_parts(request)
        if not image_parts:
            return str(content or "")
        parts: list[dict[str, Any]] = [{"type": "text", "text": str(content or "")}]
        parts.extend(image_parts)
        return parts

    def _image_content_parts(self, request: ChatCompletionRequest) -> list[dict[str, Any]]:
        files = self._extra(request, "files")
        if not isinstance(files, list):
            return []
        parts: list[dict[str, Any]] = []
        for item in files:
            if not isinstance(item, dict):
                continue
            data_url = str(item.get("data_url") or item.get("dataUrl") or "")
            if data_url.startswith("data:image/"):
                parts.append({"type": "image_url", "image_url": {"url": data_url}})
        return parts

    def _file_context(self, request: ChatCompletionRequest) -> str:
        files = self._extra(request, "files")
        if not isinstance(files, list) or not files:
            return ""

        lines = [
            "Java 已随本次请求转发附件。需要图像编辑、图生图、图生视频、OCR 或文件相关 MCP 能力时，"
            "请直接调用匹配的 MCP 工具。如果附件里有已内联的图片数据，网关会自动附加；"
            "如果只有图片 URL，也可以把 URL 放入工具的 image_url/url/image_urls 参数，"
            "Python 网关会在后端自动下载并转换为 base64；"
            "如果图生视频工具需要 image_url/input_image_url/first_frame_url 等图片 URL 参数，"
            "即使上下文没有暴露真实 URL，也直接调用该工具，网关会在调用前自动补齐。"
        ]
        for index, item in enumerate(files, start=1):
            if not isinstance(item, dict):
                continue
            filename = str(item.get("filename") or item.get("name") or item.get("id") or f"file-{index}")
            content_type = str(item.get("content_type") or item.get("contentType") or "")
            has_inline_data = self._inline_image_from_file(item) is not None
            suffix = "，已内联图片数据" if has_inline_data else ""
            lines.append(f"- {filename} ({content_type}){suffix}")
        return "\n".join(lines) if len(lines) > 1 else ""

    def _chat_completion_response(self, request: ChatCompletionRequest, message: Any) -> dict[str, Any]:
        return self._plain_response(request, self._message_text(message), usage=self._usage(message))

    def _plain_response(self, request: ChatCompletionRequest, content: str, usage: dict[str, Any] | None = None) -> dict[str, Any]:
        response: dict[str, Any] = {
            "id": f"chatcmpl-{uuid.uuid4().hex}",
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
        if usage:
            response["usage"] = usage
        return response

    def _assistant_content(self, response: dict[str, Any]) -> str:
        choices = response.get("choices")
        if not isinstance(choices, list) or not choices:
            return ""
        message = choices[0].get("message") if isinstance(choices[0], dict) else {}
        return str(message.get("content") or "") if isinstance(message, dict) else ""

    def _message_text(self, message: Any) -> str:
        content = getattr(message, "content", "")
        if isinstance(content, str):
            return content
        return json.dumps(content, ensure_ascii=False)

    def _merge_message_chunks(self, current: Any, chunk: Any) -> Any:
        if current is None:
            return chunk
        try:
            return current + chunk
        except Exception:
            return chunk

    def _chunk_to_message(self, chunk: Any) -> AIMessage:
        if chunk is None:
            return AIMessage(content="")
        try:
            from langchain_core.messages import message_chunk_to_message

            message = message_chunk_to_message(chunk)
            if isinstance(message, AIMessage):
                return message
        except Exception:
            pass

        content = getattr(chunk, "content", "")
        additional_kwargs = getattr(chunk, "additional_kwargs", {}) or {}
        tool_calls = getattr(chunk, "tool_calls", None) or []
        if tool_calls:
            return AIMessage(content=content or "", additional_kwargs=additional_kwargs, tool_calls=tool_calls)
        return AIMessage(content=content or "", additional_kwargs=additional_kwargs)

    def _usage(self, message: Any) -> dict[str, Any]:
        usage = getattr(message, "usage_metadata", None)
        if isinstance(usage, dict) and usage:
            return usage
        metadata = getattr(message, "response_metadata", {}) or {}
        token_usage = metadata.get("token_usage")
        return token_usage if isinstance(token_usage, dict) else {}

    def _chunk_sse(self, completion_id: str, created: int, model: str, delta: dict[str, Any], finish_reason: str | None) -> str:
        event = {
            "id": completion_id,
            "object": "chat.completion.chunk",
            "created": created,
            "model": model,
            "choices": [{"index": 0, "delta": delta, "finish_reason": finish_reason}],
        }
        return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

    def _event_sse(self, event: dict[str, Any]) -> str:
        return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

    def _error_sse(self, request: ChatCompletionRequest, message: str, error_type: str) -> str:
        event = {
            "id": f"chatcmpl-{uuid.uuid4().hex}",
            "object": "chat.completion.chunk",
            "created": int(time.time()),
            "model": request.model,
            "error": {"message": message, "type": error_type},
        }
        return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

    def _stream_error_type(self, exception: BaseException) -> str:
        if isinstance(exception, httpx.TimeoutException):
            return "upstream_stream_timeout"
        if isinstance(exception, httpx.HTTPError) or self._looks_like_upstream_stream_closed(exception):
            return "upstream_stream_error"
        return "mcp_agent_error"

    def _stream_error_message(self, exception: BaseException) -> str:
        if isinstance(exception, httpx.TimeoutException):
            return "上游模型流式响应超时"
        if isinstance(exception, httpx.HTTPError) or self._looks_like_upstream_stream_closed(exception):
            return "上游模型流式连接提前关闭，请检查模型上游地址、Key 和网络代理。"
        return _exception_message(exception)

    def _looks_like_upstream_stream_closed(self, exception: BaseException) -> bool:
        text = _exception_message(exception).lower()
        class_name = exception.__class__.__name__.lower()
        return (
            "eof reached while reading" in text
            or "remoteprotocolerror" in text
            or "server disconnected" in text
            or "connection reset" in text
            or "remoteprotocolerror" in class_name
            or "apiconnectionerror" in class_name
        )

    def _split_stream_content(self, content: str) -> list[str]:
        if not content:
            return [""]
        return [content[index : index + 80] for index in range(0, len(content), 80)]
