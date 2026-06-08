import logging
import json

from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse, StreamingResponse

from app.core.config import get_settings
from app.core.security import require_internal_token
from app.schemas.chat import ChatCompletionRequest
from app.services.client_factory import create_chat_client
from app.services.errors import GatewayError
from app.services.mcp_agent import LangChainMcpAgent

router = APIRouter(dependencies=[Depends(require_internal_token)])
logger = logging.getLogger(__name__)


def _request_has_inline_mcp_servers(request: ChatCompletionRequest) -> bool:
    payload = getattr(request, "mcp_config", None)
    if payload is None:
        return False
    if isinstance(payload, str):
        try:
            payload = json.loads(payload)
        except json.JSONDecodeError:
            return True
    if not isinstance(payload, dict):
        return True
    servers = payload.get("mcpServers")
    return isinstance(servers, dict) and bool(servers)


def _request_has_enabled_web_search(request: ChatCompletionRequest) -> bool:
    payload = getattr(request, "web_search_config", None)
    if isinstance(payload, str):
        try:
            payload = json.loads(payload)
        except json.JSONDecodeError:
            return False
    if not isinstance(payload, dict):
        return False
    return payload.get("enabled") is True


def _should_route_to_mcp_agent(request: ChatCompletionRequest) -> bool:
    settings = get_settings()
    if settings.engine != "langchain":
        return False
    if _request_has_enabled_web_search(request):
        return True
    if not settings.mcp_agent_enabled:
        return False
    if getattr(request, "mcp_config", None) is not None:
        return _request_has_inline_mcp_servers(request)
    return True


@router.post("/chat/completions")
async def create_chat_completion(request: ChatCompletionRequest):
    """Create a non-streaming or streaming OpenAI-compatible chat completion."""
    settings = get_settings()
    client = create_chat_client(settings)
    try:
        if _should_route_to_mcp_agent(request):
            logger.info(
                "Routing chat completion to LangChain MCP Agent: model=%s stream=%s request_mcp_config=%s default_mcp_config=%s",
                request.model,
                request.stream,
                bool(getattr(request, "mcp_config", None)),
                settings.mcp_config_path,
            )
            agent = LangChainMcpAgent(settings)
            if request.stream:
                return StreamingResponse(
                    agent.stream_chat_completion(request),
                    media_type="text/event-stream",
                )
            return await agent.complete_chat(request)
        if settings.mcp_agent_enabled and settings.engine == "langchain" and getattr(request, "mcp_config", None) is not None:
            logger.info(
                "Routing chat completion without MCP Agent because request mcp_config has no mcpServers: model=%s stream=%s",
                request.model,
                request.stream,
            )
        if request.stream:
            return StreamingResponse(
                client.stream_chat_completion(request),
                media_type="text/event-stream",
            )
        return await client.complete_chat(request)
    except GatewayError as error:
        return JSONResponse(
            status_code=error.status_code,
            content={
                "error": {
                    "message": error.message,
                    "type": error.error_type,
                    "code": error.code,
                }
            },
        )


@router.get("/mcp-agent/status")
async def mcp_agent_status():
    """Expose MCP Agent runtime state so Java/UI can verify the active process."""
    settings = get_settings()
    return await LangChainMcpAgent(settings).status()
