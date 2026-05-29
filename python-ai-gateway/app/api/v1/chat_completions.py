from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse, StreamingResponse

from app.core.config import get_settings
from app.core.security import require_internal_token
from app.schemas.chat import ChatCompletionRequest
from app.services.openai_compatible_client import GatewayError, OpenAiCompatibleClient

router = APIRouter(dependencies=[Depends(require_internal_token)])


@router.post("/chat/completions")
async def create_chat_completion(request: ChatCompletionRequest):
    """Create a non-streaming or streaming OpenAI-compatible chat completion."""
    client = OpenAiCompatibleClient(get_settings())
    try:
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
