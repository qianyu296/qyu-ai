import logging

from fastapi import APIRouter, Depends, HTTPException

from app.core.security import require_internal_token
from app.schemas.session_memory import (
    SessionMemoryIndexRequest,
    SessionMemoryPurgeRequest,
    SessionMemoryQueryRequest,
)
from app.services.llamaindex_session_memory_service import LlamaIndexSessionMemoryService

router = APIRouter(dependencies=[Depends(require_internal_token)])
logger = logging.getLogger(__name__)


@router.post("/session-memory/index")
async def index_session_memory(request: SessionMemoryIndexRequest) -> dict:
    """Index Java-authorized earlier chat turns for semantic memory recall."""

    try:
        return LlamaIndexSessionMemoryService().index(request)
    except Exception as exception:
        logger.exception(
            "Internal session memory index failed: chat_id=%s user_id=%s",
            request.chat_id,
            request.user_id,
        )
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_session_memory_error",
                    "code": "session_memory_index_failed",
                }
            },
        ) from exception


@router.post("/session-memory/query")
async def query_session_memory(request: SessionMemoryQueryRequest) -> dict:
    """Query semantically related earlier turns in one chat."""

    try:
        return LlamaIndexSessionMemoryService().query(request)
    except Exception as exception:
        logger.exception(
            "Internal session memory query failed: chat_id=%s user_id=%s",
            request.chat_id,
            request.user_id,
        )
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_session_memory_error",
                    "code": "session_memory_query_failed",
                }
            },
        ) from exception


@router.post("/session-memory/purge")
async def purge_session_memory(request: SessionMemoryPurgeRequest) -> dict:
    """Purge one chat's rebuildable semantic memory vectors."""

    try:
        return LlamaIndexSessionMemoryService().purge(request)
    except Exception as exception:
        logger.exception(
            "Internal session memory purge failed: chat_id=%s user_id=%s",
            request.chat_id,
            request.user_id,
        )
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_session_memory_error",
                    "code": "session_memory_purge_failed",
                }
            },
        ) from exception
