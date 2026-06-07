from __future__ import annotations

from hashlib import sha256
from typing import Any
from uuid import NAMESPACE_URL, uuid5

from qdrant_client import models as qdrant_models

from app.schemas.session_memory import (
    SessionMemoryIndexItem,
    SessionMemoryIndexRequest,
    SessionMemoryPurgeRequest,
    SessionMemoryQueryRequest,
)
from app.services.llamaindex_rag_service import LlamaIndexRagService

try:
    from llama_index.core import StorageContext, VectorStoreIndex
    from llama_index.core.schema import TextNode
    from llama_index.core.vector_stores import MetadataFilter, MetadataFilters

    _LLAMAINDEX_SESSION_MEMORY_IMPORT_ERROR: str | None = None
except Exception as exception:  # pragma: no cover
    StorageContext = None  # type: ignore[assignment]
    VectorStoreIndex = None  # type: ignore[assignment]
    TextNode = None  # type: ignore[assignment]
    MetadataFilter = None  # type: ignore[assignment]
    MetadataFilters = None  # type: ignore[assignment]
    _LLAMAINDEX_SESSION_MEMORY_IMPORT_ERROR = str(exception)


class LlamaIndexSessionMemoryService:
    """Python-side session-memory runtime built on LlamaIndex + Qdrant."""

    memory_type = "chat_session_message"
    provider = "llamaindex_qdrant_session_memory"

    def __init__(self, rag_service: LlamaIndexRagService | None = None) -> None:
        self.rag_service = rag_service or LlamaIndexRagService()

    def index(self, request: SessionMemoryIndexRequest) -> dict[str, Any]:
        self._ensure_available()
        collection_name = self.rag_service._resolve_collection_name(request.runtime)
        if not request.runtime.enabled:
            return {
                "status": "disabled",
                "provider": self.provider,
                "collectionName": collection_name,
                "indexedCount": 0,
                "items": [],
            }

        nodes: list[TextNode] = []
        items: list[dict[str, Any]] = []
        for message in request.messages:
            node = self._build_node(request, message)
            if node is None:
                continue
            nodes.append(node)
            metadata = dict(node.metadata or {})
            items.append(
                {
                    "messageId": self._string_value(metadata.get("message_id")),
                    "embeddingRef": self._string_value(metadata.get("embedding_ref")),
                    "contentHash": self._string_value(metadata.get("content_hash")),
                    "role": self._string_value(metadata.get("role")),
                    "messageTs": self._int_value(metadata.get("message_ts")),
                    "vectorDimension": None,
                    "metadata": metadata,
                }
            )

        if not nodes:
            return {
                "status": "skipped",
                "provider": self.provider,
                "collectionName": collection_name,
                "indexedCount": 0,
                "items": [],
            }

        storage_context = StorageContext.from_defaults(vector_store=self.rag_service._vector_store(request.runtime))
        VectorStoreIndex(
            nodes,
            storage_context=storage_context,
            embed_model=self.rag_service._embed_model(request.runtime),
            show_progress=False,
        )
        return {
            "status": "indexed",
            "provider": self.provider,
            "collectionName": collection_name,
            "indexedCount": len(nodes),
            "items": items,
        }

    def query(self, request: SessionMemoryQueryRequest) -> dict[str, Any]:
        self._ensure_available()
        collection_name = self.rag_service._resolve_collection_name(request.runtime)
        if not request.runtime.enabled:
            return {
                "status": "disabled",
                "provider": self.provider,
                "collectionName": collection_name,
                "scoreThreshold": request.score_threshold,
                "candidates": [],
            }
        if not request.query.strip():
            return {
                "status": "miss",
                "provider": self.provider,
                "collectionName": collection_name,
                "scoreThreshold": request.score_threshold,
                "candidates": [],
            }

        client = self.rag_service._qdrant_client(request.runtime)
        if not self.rag_service._collection_exists(client, collection_name):
            return {
                "status": "miss",
                "provider": self.provider,
                "collectionName": collection_name,
                "scoreThreshold": request.score_threshold,
                "collectionMissing": True,
                "candidates": [],
            }

        index = VectorStoreIndex.from_vector_store(
            self.rag_service._vector_store(request.runtime, client=client),
            embed_model=self.rag_service._embed_model(request.runtime),
        )
        excluded_ids = {value for value in request.excluded_message_ids if value}
        retriever = index.as_retriever(
            similarity_top_k=max(1, request.top_k * 2),
            filters=self._metadata_filters(request.user_id, request.chat_id),
        )
        candidates: list[dict[str, Any]] = []
        source_index = 1
        for node_with_score in retriever.retrieve(request.query.strip()):
            metadata = dict(node_with_score.node.metadata or {})
            message_id = self._string_value(metadata.get("message_id"))
            if not message_id or message_id in excluded_ids:
                continue
            score = float(node_with_score.score or 0.0)
            if request.score_threshold > 0 and score < request.score_threshold:
                continue
            candidates.append(
                {
                    "source_id": f"SM{source_index}",
                    "type": self.memory_type,
                    "chat_id": request.chat_id,
                    "message_id": message_id,
                    "role": self._string_value(metadata.get("role")),
                    "timestamp": self._int_value(metadata.get("message_ts")),
                    "score": score,
                    "content": node_with_score.node.get_content(),
                    "metadata": {
                        "embedding_ref": self._string_value(metadata.get("embedding_ref")) or self._string_value(node_with_score.node.node_id),
                        "semantic_memory": True,
                        "collection": collection_name,
                    },
                }
            )
            source_index += 1
            if len(candidates) >= request.top_k:
                break

        return {
            "status": "hit" if candidates else "miss",
            "provider": self.provider,
            "collectionName": collection_name,
            "scoreThreshold": request.score_threshold,
            "candidates": candidates,
        }

    def purge(self, request: SessionMemoryPurgeRequest) -> dict[str, Any]:
        self._ensure_available()
        collection_name = self.rag_service._resolve_collection_name(request.runtime)
        client = self.rag_service._qdrant_client(request.runtime)
        if not self.rag_service._collection_exists(client, collection_name):
            return {
                "status": "deleted",
                "provider": self.provider,
                "collectionName": collection_name,
                "collectionMissing": True,
            }

        client.delete(
            collection_name=collection_name,
            points_selector=qdrant_models.FilterSelector(
                filter=self._qdrant_filter(request.user_id, request.chat_id)
            ),
            wait=True,
        )
        return {
            "status": "deleted",
            "provider": self.provider,
            "collectionName": collection_name,
        }

    def _build_node(
        self,
        request: SessionMemoryIndexRequest,
        message: SessionMemoryIndexItem,
    ) -> TextNode | None:
        content = message.content.strip()
        role = message.role.strip()
        message_id = message.message_id.strip()
        if not content or not role or role == "tool" or not message_id:
            return None
        content_hash = message.content_hash.strip() or self._content_hash(content)
        embedding_ref = message.embedding_ref.strip() or self._embedding_ref(
            request.user_id,
            request.chat_id,
            message_id,
            content_hash,
        )
        metadata = {
            "memory_type": self.memory_type,
            "user_id": request.user_id,
            "chat_id": request.chat_id,
            "message_id": message_id,
            "role": role,
            "message_ts": message.message_ts,
            "content_hash": content_hash,
            "embedding_ref": embedding_ref,
            "embedding_model": self.rag_service.resolve_embedding_model(request.runtime),
        }
        metadata.update(self.rag_service._safe_metadata(message.metadata))
        return TextNode(id_=self._point_id(embedding_ref), text=content, metadata=metadata)

    def _metadata_filters(self, user_id: str, chat_id: str) -> MetadataFilters:
        return MetadataFilters(
            filters=[
                MetadataFilter(key="memory_type", value=self.memory_type),
                MetadataFilter(key="user_id", value=user_id),
                MetadataFilter(key="chat_id", value=chat_id),
            ]
        )

    def _qdrant_filter(self, user_id: str, chat_id: str) -> qdrant_models.Filter:
        return qdrant_models.Filter(
            must=[
                qdrant_models.FieldCondition(
                    key="memory_type",
                    match=qdrant_models.MatchValue(value=self.memory_type),
                ),
                qdrant_models.FieldCondition(
                    key="user_id",
                    match=qdrant_models.MatchValue(value=user_id),
                ),
                qdrant_models.FieldCondition(
                    key="chat_id",
                    match=qdrant_models.MatchValue(value=chat_id),
                ),
            ]
        )

    def _embedding_ref(self, user_id: str, chat_id: str, message_id: str, content_hash: str) -> str:
        value = f"{user_id}:{chat_id}:{message_id}:{content_hash}"
        return "session_msg:" + sha256(value.encode("utf-8")).hexdigest()[:32]

    def _point_id(self, embedding_ref: str) -> str:
        return str(uuid5(NAMESPACE_URL, "qyu-ai-session-memory:" + embedding_ref))

    def _content_hash(self, content: str) -> str:
        return sha256(content.strip().encode("utf-8")).hexdigest()

    def _ensure_available(self) -> None:
        self.rag_service._ensure_available()
        if _LLAMAINDEX_SESSION_MEMORY_IMPORT_ERROR:
            raise RuntimeError(
                "LlamaIndex session memory 依赖不可用: "
                + _LLAMAINDEX_SESSION_MEMORY_IMPORT_ERROR
            )

    def _string_value(self, value: Any) -> str:
        return "" if value is None else str(value).strip()

    def _int_value(self, value: Any) -> int | None:
        try:
            return int(str(value).strip())
        except (TypeError, ValueError):
            return None
