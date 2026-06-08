from fastapi import APIRouter, Depends

from app.core.config import get_settings
from app.core.security import require_internal_token
from app.schemas.context import ContextAssembleRequest
from app.services.context_orchestrator import ContextOrchestrator
from app.services.redis_cache import RedisMemoryCache

router = APIRouter(dependencies=[Depends(require_internal_token)])


@router.post("/context/assemble")
async def assemble_context(request: ContextAssembleRequest) -> dict:
    """Assemble runtime context for Java chat requests.

    This endpoint is intentionally internal. Java keeps authoritative history
    and permissions; Python owns the stage-4 runtime budget, memory, and RAG
    assembly policy.
    """

    return ContextOrchestrator().assemble(request)


@router.post("/context/cache/purge")
async def purge_context_cache(payload: dict) -> dict:
    """Purge rebuildable Redis memory cache for a chat.

    Java calls this after authoritative DB deletion. The cache result is
    observational only; Redis failure must not roll back Java-side deletion.
    """

    return RedisMemoryCache(get_settings()).purge_chat(
        chat_id=payload.get("chatId"),
        user_id=payload.get("userId"),
    )
