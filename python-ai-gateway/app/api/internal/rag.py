import logging

from fastapi import APIRouter, Depends, HTTPException

from app.core.security import require_internal_token
from app.schemas.rag import RagDeleteFileRequest, RagEmbeddingTestRequest, RagIndexFileRequest, RagQueryRequest
from app.services.llamaindex_rag_service import LlamaIndexRagService

router = APIRouter(dependencies=[Depends(require_internal_token)])
logger = logging.getLogger(__name__)


@router.post("/rag/index-file")
async def index_rag_file(request: RagIndexFileRequest) -> dict:
    """Chunk, embed, and index one Java-authorized knowledge file."""
    try:
        return LlamaIndexRagService().index_file(request)
    except Exception as exception:
        logger.exception("Internal RAG index-file failed: knowledge_id=%s file_id=%s", request.knowledge_id, request.file_id)
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_rag_error",
                    "code": "rag_index_failed",
                }
            },
        ) from exception


@router.post("/rag/delete-file")
async def delete_rag_file(request: RagDeleteFileRequest) -> dict:
    """Delete one file's vectors from the configured Qdrant collection."""
    try:
        return LlamaIndexRagService().delete_file(request)
    except Exception as exception:
        logger.exception("Internal RAG delete-file failed: knowledge_id=%s file_id=%s", request.knowledge_id, request.file_id)
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_rag_error",
                    "code": "rag_delete_failed",
                }
            },
        ) from exception


@router.post("/rag/query")
async def query_rag(request: RagQueryRequest) -> dict:
    """Run basic vector retrieval with knowledge_id/file_id filters and no rerank."""
    try:
        return LlamaIndexRagService().query(request)
    except Exception as exception:
        logger.exception("Internal RAG query failed: knowledge_ids=%s file_ids=%s", request.knowledge_ids, request.file_ids)
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_rag_error",
                    "code": "rag_query_failed",
                }
            },
        ) from exception


@router.post("/rag/embedding-test")
async def test_rag_embedding(request: RagEmbeddingTestRequest) -> dict:
    """Test embedding connectivity using Python-side runtime resolution."""
    try:
        return LlamaIndexRagService().test_embedding_connection(request)
    except Exception as exception:
        logger.exception("Internal RAG embedding-test failed")
        raise HTTPException(
            status_code=500,
            detail={
                "error": {
                    "message": str(exception),
                    "type": "internal_rag_error",
                    "code": "rag_embedding_test_failed",
                }
            },
        ) from exception
