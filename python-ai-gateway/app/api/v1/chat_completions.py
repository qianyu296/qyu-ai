import logging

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


@router.post("/chat/completions")
async def create_chat_completion(request: ChatCompletionRequest):
    """Create a non-streaming or streaming OpenAI-compatible chat completion."""
    settings = get_settings()
    client = create_chat_client(settings)
    try:
        if settings.mcp_agent_enabled and settings.engine == "langchain":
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
