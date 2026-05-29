import logging

from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse, StreamingResponse

from app.core.config import get_settings
from app.core.security import require_internal_token
from app.schemas.chat import ChatCompletionRequest
from app.services.agent_loop import FunctionCallingAgentLoop
from app.services.client_factory import create_chat_client
from app.services.mcp_agent import LangChainMcpAgent
from app.services.openai_compatible_client import GatewayError
from app.services.tool_call_service import ToolCallService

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
                "Routing chat completion to LangChain MCP Agent: model=%s stream=%s mcp_config=%s",
                request.model,
                request.stream,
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
        if settings.java_tool_execution_enabled and _has_tools(request):
            loop = FunctionCallingAgentLoop(client, ToolCallService(settings), settings.max_tool_rounds)
            return await loop.complete(request)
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


def _has_tools(request: ChatCompletionRequest) -> bool:
    return bool(getattr(request, "tools", None))
