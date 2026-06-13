from __future__ import annotations

import hashlib
import re
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urlparse
from uuid import uuid4

import httpx
from qdrant_client import QdrantClient, models as qdrant_models

from app.schemas.rag import (
    RagDeleteFileRequest,
    RagEmbeddingTestRequest,
    RagIndexFileRequest,
    RagQueryRequest,
    RagRuntimeConfig,
)
from app.services.rag_runtime_resolver import RagRuntimeResolver

try:
    from llama_index.core import Document, StorageContext, VectorStoreIndex
    from llama_index.core.base.embeddings.base import BaseEmbedding
    from llama_index.core.embeddings import MockEmbedding
    from llama_index.core.node_parser import SentenceSplitter
    from llama_index.core.schema import TextNode
    from llama_index.core.vector_stores import MetadataFilter, MetadataFilters
    from llama_index.vector_stores.qdrant import QdrantVectorStore

    _LLAMAINDEX_RAG_IMPORT_ERROR: str | None = None
except Exception as exception:  # pragma: no cover
    Document = None  # type: ignore[assignment]
    BaseEmbedding = None  # type: ignore[assignment]
    StorageContext = None  # type: ignore[assignment]
    VectorStoreIndex = None  # type: ignore[assignment]
    MockEmbedding = None  # type: ignore[assignment]
    SentenceSplitter = None  # type: ignore[assignment]
    TextNode = None  # type: ignore[assignment]
    MetadataFilter = None  # type: ignore[assignment]
    MetadataFilters = None  # type: ignore[assignment]
    QdrantVectorStore = None  # type: ignore[assignment]
    _LLAMAINDEX_RAG_IMPORT_ERROR = str(exception)


class OpenAICompatibleEmbedding(BaseEmbedding):
    """Minimal LlamaIndex embedding adapter for OpenAI-compatible /embeddings APIs."""

    api_base: str
    api_key: str
    timeout_seconds: float = 60.0
    trust_env: bool = True

    @classmethod
    def class_name(cls) -> str:
        return "OpenAICompatibleEmbedding"

    def _get_query_embedding(self, query: str) -> list[float]:
        return self._request_embeddings([query])[0]

    async def _aget_query_embedding(self, query: str) -> list[float]:
        values = await self._arequest_embeddings([query])
        return values[0]

    def _get_text_embedding(self, text: str) -> list[float]:
        return self._request_embeddings([text])[0]

    def _get_text_embeddings(self, texts: list[str]) -> list[list[float]]:
        return self._request_embeddings(texts)

    async def _aget_text_embedding(self, text: str) -> list[float]:
        values = await self._arequest_embeddings([text])
        return values[0]

    async def _aget_text_embeddings(self, texts: list[str]) -> list[list[float]]:
        return await self._arequest_embeddings(texts)

    def _request_embeddings(self, inputs: list[str]) -> list[list[float]]:
        with httpx.Client(timeout=self.timeout_seconds, trust_env=self.trust_env) as client:
            response = client.post(
                self._embeddings_url(),
                headers=self._headers(),
                json={
                    "model": self.model_name,
                    "input": inputs,
                },
            )
            response.raise_for_status()
            payload = response.json()
        return self._parse_embeddings(payload, len(inputs))

    async def _arequest_embeddings(self, inputs: list[str]) -> list[list[float]]:
        async with httpx.AsyncClient(timeout=self.timeout_seconds, trust_env=self.trust_env) as client:
            response = await client.post(
                self._embeddings_url(),
                headers=self._headers(),
                json={
                    "model": self.model_name,
                    "input": inputs,
                },
            )
            response.raise_for_status()
            payload = response.json()
        return self._parse_embeddings(payload, len(inputs))

    def _embeddings_url(self) -> str:
        base = self.api_base.rstrip("/")
        return base + "/embeddings"

    def _headers(self) -> dict[str, str]:
        headers = {"Content-Type": "application/json"}
        if self.api_key:
            headers["Authorization"] = "Bearer " + self.api_key
        return headers

    def _parse_embeddings(self, payload: dict[str, Any], expected_count: int) -> list[list[float]]:
        data = payload.get("data")
        if not isinstance(data, list) or not data:
            raise ValueError("Embedding 响应缺少 data 数组")
        embeddings: list[list[float]] = []
        for item in data:
            if not isinstance(item, dict) or not isinstance(item.get("embedding"), list):
                raise ValueError("Embedding 响应缺少 embedding 向量")
            embeddings.append([float(value) for value in item["embedding"]])
        if len(embeddings) != expected_count:
            raise ValueError("Embedding 返回数量与输入数量不一致")
        return embeddings


class LlamaIndexRagService:
    """Python-side LlamaIndex runtime for chunking, indexing, and retrieval."""

    _client_cache: dict[str, QdrantClient] = {}
    _heading_pattern = re.compile(
        r"^\s*((第[一二三四五六七八九十0-9]+[章节部分])|([0-9]+(\.[0-9]+){0,4}\s+[^。\n]{2,80})|([一二三四五六七八九十]+[、.．]\s*[^。\n]{2,80}))"
    )
    _markdown_heading_pattern = re.compile(r"^\s*(#{1,6})\s+(.{1,120})\s*$")
    _table_start_marker = "[TABLE_START]"
    _table_end_marker = "[TABLE_END]"
    _toc_title_pattern = re.compile(r"^\s*(目录|目\s*录|contents?)\s*$", re.IGNORECASE)
    _toc_page_ref_pattern = re.compile(r"(.{2,80})(?:\.{2,}|…{2,}|\s{2,})\d{1,4}\s*$")
    _toc_numbered_page_ref_pattern = re.compile(r"^\s*[0-9]+(?:\.[0-9]+){0,5}\s+.{2,80}\s+\d{1,4}\s*$")
    _page_heading_pattern = re.compile(r"^Page\s+([0-9]{1,6})$", re.IGNORECASE)

    def __init__(self, runtime_resolver: RagRuntimeResolver | None = None) -> None:
        self.runtime_resolver = runtime_resolver or RagRuntimeResolver()

    def index_file(self, request: RagIndexFileRequest) -> dict[str, Any]:
        self._ensure_available()
        collection_name = self._resolve_collection_name(request.runtime)
        if not request.runtime.enabled:
            return {
                "status": "disabled",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "chunkCount": 0,
                "chunks": [],
            }

        text = request.extracted_text.strip()
        if not text:
            return {
                "status": "parsed",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "chunkCount": 0,
                "chunks": [],
            }

        splitter = SentenceSplitter(
            chunk_size=max(200, request.runtime.chunk_size),
            chunk_overlap=max(0, request.runtime.chunk_overlap),
        )
        base_metadata = {
            "knowledge_id": request.knowledge_id,
            "file_id": request.file_id,
            "filename": request.filename or "unknown",
            "content_type": request.content_type or "application/octet-stream",
            "file_content_type": request.content_type or "application/octet-stream",
            "mime_type": request.content_type or "application/octet-stream",
        }
        base_metadata.update(self._safe_metadata(request.metadata))
        nodes = self._build_nodes(text, splitter, base_metadata)
        if not nodes:
            return {
                "status": "parsed",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "chunkCount": 0,
                "chunks": [],
            }

        storage_context = StorageContext.from_defaults(vector_store=self._vector_store(request.runtime))
        VectorStoreIndex(
            nodes,
            storage_context=storage_context,
            embed_model=self._embed_model(request.runtime),
            show_progress=False,
        )
        return {
            "status": "indexed",
            "provider": "llamaindex_qdrant",
            "collectionName": collection_name,
            "chunkCount": len(nodes),
            "chunks": [self._chunk_payload(node) for node in nodes],
        }

    def delete_file(self, request: RagDeleteFileRequest) -> dict[str, Any]:
        self._ensure_available()
        collection_name = self._resolve_collection_name(request.runtime)
        client = self._qdrant_client(request.runtime)
        if not self._collection_exists(client, collection_name):
            return {
                "status": "deleted",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "deletedBy": "knowledge_id+file_id",
                "collectionMissing": True,
            }
        client.delete(
            collection_name=collection_name,
            points_selector=qdrant_models.FilterSelector(
                filter=self._qdrant_filter(
                    knowledge_ids=[request.knowledge_id],
                    file_ids=[request.file_id],
                )
            ),
            wait=True,
        )
        return {
            "status": "deleted",
            "provider": "llamaindex_qdrant",
            "collectionName": collection_name,
            "deletedBy": "knowledge_id+file_id",
        }

    def query(self, request: RagQueryRequest) -> dict[str, Any]:
        self._ensure_available()
        collection_name = self._resolve_collection_name(request.runtime)
        if not request.runtime.enabled:
            return {
                "status": "disabled",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "items": [],
            }
        if not request.query.strip():
            return {
                "status": "miss",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "items": [],
            }
        client = self._qdrant_client(request.runtime)
        if not self._collection_exists(client, collection_name):
            return {
                "status": "miss",
                "provider": "llamaindex_qdrant",
                "collectionName": collection_name,
                "items": [],
                "collectionMissing": True,
            }

        index = VectorStoreIndex.from_vector_store(
            self._vector_store(request.runtime, client=client),
            embed_model=self._embed_model(request.runtime),
        )
        items_by_ref: dict[str, dict[str, Any]] = {}
        for criteria in self._query_criteria(request.knowledge_ids, request.file_ids):
            retriever = index.as_retriever(
                similarity_top_k=max(1, request.top_k),
                filters=self._metadata_filters(
                    [criteria["knowledge_id"]] if criteria.get("knowledge_id") else [],
                    [criteria["file_id"]] if criteria.get("file_id") else [],
                ),
            )
            for node_with_score in retriever.retrieve(request.query.strip()):
                metadata = dict(node_with_score.node.metadata or {})
                score = float(node_with_score.score or 0.0)
                if request.score_threshold > 0 and score < request.score_threshold:
                    continue
                chunk_no = self._int_value(metadata.get("chunk_no"), default=0)
                item = {
                    "content": node_with_score.node.get_content(),
                    "score": score,
                    "embedding_ref": self._string_value(metadata.get("embedding_ref")) or self._string_value(node_with_score.node.node_id),
                    "knowledge_id": self._string_value(metadata.get("knowledge_id")),
                    "file_id": self._string_value(metadata.get("file_id")),
                    "filename": self._string_value(metadata.get("filename")),
                    "chunk_start": chunk_no,
                    "chunk_end": chunk_no,
                    "metadata": metadata,
                }
                existing = items_by_ref.get(item["embedding_ref"])
                if existing is None or float(existing.get("score") or 0.0) < score:
                    items_by_ref[item["embedding_ref"]] = item

        items = sorted(items_by_ref.values(), key=lambda item: float(item.get("score") or 0.0), reverse=True)
        if len(items) > request.top_k:
            items = items[: request.top_k]
        return {
            "status": "hit" if items else "miss",
            "provider": "llamaindex_qdrant",
            "collectionName": collection_name,
            "items": items,
        }

    def test_embedding_connection(self, request: RagEmbeddingTestRequest) -> dict[str, Any]:
        self._ensure_available()
        probe_text = request.sample_text.strip() or "Embedding connectivity probe"
        runtime = request.runtime
        try:
            resolved = self.runtime_resolver.resolve(runtime) if runtime.embedding_engine.strip().lower() == "openai" else None
            embed_model = self._embed_model(runtime)
            vector = embed_model.get_text_embedding(probe_text)
            return {
                "success": True,
                "message": "Embedding 连接测试成功",
                "sourceType": "python_runtime" if resolved is None else resolved.source_type,
                "resolvedBaseUrl": "" if resolved is None else resolved.base_url,
                "upstreamId": "" if resolved is None else resolved.upstream_id,
                "upstreamName": "" if resolved is None else resolved.upstream_name,
                "model": self.resolve_embedding_model(runtime) if resolved is None else resolved.model_name,
                "vectorDimension": len(vector or []),
            }
        except Exception as exception:
            return {
                "success": False,
                "message": str(exception),
                "sourceType": "python_runtime",
                "resolvedBaseUrl": "",
                "upstreamId": "",
                "upstreamName": "",
                "model": self.resolve_embedding_model(runtime),
                "vectorDimension": None,
            }

    def _build_nodes(
        self,
        text: str,
        splitter: SentenceSplitter,
        base_metadata: dict[str, Any],
    ) -> list[TextNode]:
        documents = self._structured_documents(text, base_metadata)
        parsed_nodes = splitter.get_nodes_from_documents(documents)
        built_nodes: list[TextNode] = []
        for chunk_no, parsed_node in enumerate(parsed_nodes):
            content = parsed_node.get_content().strip()
            if not content:
                continue
            embedding_ref = str(uuid4())
            chunk_id = "chunk_" + uuid4().hex
            metadata = dict(base_metadata)
            metadata.update(self._safe_metadata(dict(parsed_node.metadata or {})))
            metadata["chunk_no"] = chunk_no
            metadata["chunk_id"] = chunk_id
            metadata["embedding_ref"] = embedding_ref
            built_nodes.append(TextNode(id_=embedding_ref, text=content, metadata=metadata))
        nodes_by_parent: dict[str, list[TextNode]] = {}
        for node in built_nodes:
            parent_id = self._string_value(node.metadata.get("parent_id")) or (
                f"{self._string_value(base_metadata.get('knowledge_id'))}:{self._string_value(base_metadata.get('file_id'))}"
            )
            nodes_by_parent.setdefault(parent_id, []).append(node)
        for index, node in enumerate(built_nodes):
            parent_id = self._string_value(node.metadata.get("parent_id")) or (
                f"{self._string_value(base_metadata.get('knowledge_id'))}:{self._string_value(base_metadata.get('file_id'))}"
            )
            sibling_nodes = nodes_by_parent.get(parent_id, [node])
            sibling_index = sibling_nodes.index(node)
            previous_node = sibling_nodes[sibling_index - 1] if sibling_index > 0 else None
            next_node = sibling_nodes[sibling_index + 1] if sibling_index + 1 < len(sibling_nodes) else None
            current_section_title = (
                self._string_value(node.metadata.get("section_title"))
                or self._string_value(base_metadata.get("filename"))
                or "Document"
            )
            heading = self._extract_section_heading(node.get_content())
            if heading and not self._string_value(node.metadata.get("section_title")):
                current_section_title = heading
            node.metadata["parent_id"] = parent_id
            node.metadata["section_title"] = current_section_title
            node.metadata["chunk_total"] = len(built_nodes)
            node.metadata["parent_chunk_total"] = len(sibling_nodes)
            node.metadata["parent_child_index"] = sibling_index
            node.metadata["previous_embedding_ref"] = "" if previous_node is None else self._string_value(previous_node.metadata.get("embedding_ref"))
            node.metadata["next_embedding_ref"] = "" if next_node is None else self._string_value(next_node.metadata.get("embedding_ref"))
            node.metadata["section_context"] = self._section_context(sibling_nodes)
            node.metadata["context_window"] = "\n\n".join(
                text
                for text in [
                    "" if previous_node is None else previous_node.get_content().strip(),
                    node.get_content().strip(),
                    "" if next_node is None else next_node.get_content().strip(),
                ]
                if text
            )
        return built_nodes

    def _section_context(self, sibling_nodes: list[TextNode]) -> str:
        joined = "\n\n".join(node.get_content().strip() for node in sibling_nodes if node.get_content().strip())
        return joined[:2400].strip()

    def _structured_documents(self, text: str, base_metadata: dict[str, Any]) -> list[Document]:
        lines = text.splitlines()
        blocks: list[dict[str, Any]] = []
        buffer: list[str] = []
        heading_path: list[str] = []
        in_table = False
        table_lines: list[str] = []

        def flush_buffer() -> None:
            nonlocal buffer
            raw = "\n".join(buffer).strip()
            buffer = []
            if raw:
                blocks.append(self._structured_block(raw, heading_path, base_metadata, len(blocks), table=False))

        def flush_table() -> None:
            nonlocal table_lines
            raw = "\n".join(table_lines).strip()
            table_lines = []
            if raw:
                blocks.append(self._structured_block(raw, heading_path, base_metadata, len(blocks), table=True))

        for line in lines:
            stripped = line.strip()
            if stripped == self._table_start_marker:
                flush_buffer()
                in_table = True
                table_lines = [stripped]
                continue
            if in_table:
                table_lines.append(line)
                if stripped == self._table_end_marker:
                    in_table = False
                    flush_table()
                continue

            heading = self._parse_heading_line(line)
            if heading_path and self._toc_title_pattern.match(heading_path[-1]):
                if (
                    heading is None
                    or self._toc_page_ref_pattern.match(stripped)
                    or self._toc_numbered_page_ref_pattern.match(stripped)
                ):
                    buffer.append(line)
                    continue
            if heading is not None:
                flush_buffer()
                level, title = heading
                heading_path = heading_path[: max(0, level - 1)]
                heading_path.append(title)
                continue
            buffer.append(line)

        if in_table:
            flush_table()
        flush_buffer()
        if not blocks:
            return [Document(text=text, metadata=self._block_metadata(base_metadata, "body", [], 0))]
        return [Document(text=block["text"], metadata=block["metadata"]) for block in blocks]

    def _structured_block(
        self,
        raw: str,
        heading_path: list[str],
        base_metadata: dict[str, Any],
        block_no: int,
        *,
        table: bool,
    ) -> dict[str, Any]:
        clean_raw = self._strip_table_markers(raw) if table else raw
        content_type = "table" if table else self._classify_text_block(clean_raw, heading_path)
        metadata = self._block_metadata(base_metadata, content_type, heading_path, block_no)
        text = self._with_heading_context(clean_raw, heading_path, content_type)
        return {"text": text, "metadata": metadata}

    def _block_metadata(
        self,
        base_metadata: dict[str, Any],
        content_type: str,
        heading_path: list[str],
        block_no: int,
    ) -> dict[str, Any]:
        metadata = dict(base_metadata)
        section_title = heading_path[-1] if heading_path else (self._string_value(base_metadata.get("filename")) or "Document")
        section_hash = hashlib.sha1(" / ".join(heading_path or [section_title]).encode("utf-8")).hexdigest()[:12]
        metadata.update(
            {
                "content_type": content_type,
                "section_title": section_title,
                "heading_path": " > ".join(heading_path),
                "heading_depth": len(heading_path),
                "section_id": "section_" + section_hash,
                "parent_id": (
                    f"{self._string_value(base_metadata.get('knowledge_id'))}:"
                    f"{self._string_value(base_metadata.get('file_id'))}:"
                    f"section_{section_hash}"
                ),
                "block_no": block_no,
            }
        )
        page_match = self._page_heading_pattern.match(section_title)
        if page_match:
            metadata["page_number"] = int(page_match.group(1))
        return metadata

    def _with_heading_context(self, raw: str, heading_path: list[str], content_type: str) -> str:
        body = raw.strip()
        if not heading_path:
            return body
        prefix = " > ".join(heading_path)
        if content_type == "toc":
            return f"目录路径: {prefix}\n\n{body}"
        if content_type == "table":
            return f"标题路径: {prefix}\n\n{body}"
        return f"标题路径: {prefix}\n\n{body}"

    def _classify_text_block(self, raw: str, heading_path: list[str]) -> str:
        lines = [line.strip() for line in raw.splitlines() if line.strip()]
        if not lines:
            return "body"
        if heading_path and self._toc_title_pattern.match(heading_path[-1]):
            return "toc"
        toc_like_lines = sum(
            1
            for line in lines
            if self._toc_page_ref_pattern.match(line) or self._toc_numbered_page_ref_pattern.match(line)
        )
        if len(lines) >= 4 and toc_like_lines >= max(3, int(len(lines) * 0.5)):
            return "toc"
        list_like_lines = sum(1 for line in lines if self._looks_like_list_line(line))
        if len(lines) >= 3 and list_like_lines >= max(2, int(len(lines) * 0.7)):
            return "list"
        return "body"

    def _parse_heading_line(self, line: str) -> tuple[int, str] | None:
        text = line.strip()
        if not text or len(text) > 140:
            return None
        markdown_match = self._markdown_heading_pattern.match(text)
        if markdown_match:
            return len(markdown_match.group(1)), markdown_match.group(2).strip()
        match = self._heading_pattern.match(text)
        if not match:
            return None
        title = text
        level = 1
        number_match = re.match(r"^([0-9]+(?:\.[0-9]+){0,5})\s+", title)
        if number_match:
            level = min(6, number_match.group(1).count(".") + 1)
        elif re.match(r"^[一二三四五六七八九十]+[、.．]", title):
            level = 2
        return level, title

    def _looks_like_list_line(self, line: str) -> bool:
        return bool(
            re.match(r"^([-*+]|[0-9]+[.)、]|[一二三四五六七八九十]+[、.．])\s*\S+", line)
            or (len(line) <= 36 and not re.search(r"[。；;.!?！？]", line))
        )

    def _strip_table_markers(self, raw: str) -> str:
        return "\n".join(
            line
            for line in raw.splitlines()
            if line.strip() not in {self._table_start_marker, self._table_end_marker}
        ).strip()

    def _extract_section_heading(self, content: str) -> str:
        for line in content.splitlines()[:6]:
            text = line.strip()
            if not text or len(text) > 96:
                continue
            match = self._heading_pattern.match(text)
            if match:
                return text
        return ""

    def _chunk_payload(self, node: TextNode) -> dict[str, Any]:
        metadata = dict(node.metadata or {})
        return {
            "chunkId": self._string_value(metadata.get("chunk_id")),
            "chunkNo": self._int_value(metadata.get("chunk_no"), default=0),
            "content": node.get_content(),
            "embeddingRef": self._string_value(metadata.get("embedding_ref")) or self._string_value(node.node_id),
            "metadata": metadata,
        }

    def _metadata_filters(
        self,
        knowledge_ids: list[str],
        file_ids: list[str],
    ) -> MetadataFilters | None:
        filters: list[MetadataFilter] = []
        filters.extend(MetadataFilter(key="knowledge_id", value=value) for value in knowledge_ids if value)
        filters.extend(MetadataFilter(key="file_id", value=value) for value in file_ids if value)
        if not filters:
            return None
        return MetadataFilters(filters=filters)

    def _query_criteria(
        self,
        knowledge_ids: list[str],
        file_ids: list[str],
    ) -> list[dict[str, str]]:
        normalized_knowledge_ids = [value for value in knowledge_ids if value]
        normalized_file_ids = [value for value in file_ids if value]
        if not normalized_knowledge_ids and not normalized_file_ids:
            return [{}]
        if not normalized_knowledge_ids:
            return [{"file_id": file_id} for file_id in normalized_file_ids]
        if not normalized_file_ids:
            return [{"knowledge_id": knowledge_id} for knowledge_id in normalized_knowledge_ids]
        return [
            {"knowledge_id": knowledge_id, "file_id": file_id}
            for knowledge_id in normalized_knowledge_ids
            for file_id in normalized_file_ids
        ]

    def _qdrant_filter(
        self,
        knowledge_ids: list[str],
        file_ids: list[str],
    ) -> qdrant_models.Filter:
        must: list[qdrant_models.Condition] = []
        if knowledge_ids:
            must.append(
                qdrant_models.Filter(
                    should=[
                        qdrant_models.FieldCondition(
                            key="knowledge_id",
                            match=qdrant_models.MatchValue(value=value),
                        )
                        for value in knowledge_ids
                        if value
                    ]
                )
            )
        if file_ids:
            must.append(
                qdrant_models.Filter(
                    should=[
                        qdrant_models.FieldCondition(
                            key="file_id",
                            match=qdrant_models.MatchValue(value=value),
                        )
                        for value in file_ids
                        if value
                    ]
                )
            )
        return qdrant_models.Filter(must=must)

    def _vector_store(self, runtime: RagRuntimeConfig, *, client: QdrantClient | None = None) -> QdrantVectorStore:
        return QdrantVectorStore(
            client=client or self._qdrant_client(runtime),
            collection_name=self._resolve_collection_name(runtime),
        )

    def _qdrant_client(self, runtime: RagRuntimeConfig) -> QdrantClient:
        key = self._client_cache_key(runtime)
        cached = self._client_cache.get(key)
        if cached is not None:
            return cached

        url = runtime.qdrant_url.strip()
        if not url:
            raise ValueError("Qdrant URL 不能为空")
        if url in {":memory:", "memory", "memory://"}:
            client = QdrantClient(location=":memory:")
        elif url.startswith("file://"):
            parsed = urlparse(url)
            client = QdrantClient(path=Path(unquote(parsed.path.lstrip("/"))))
        else:
            # Local Qdrant access must bypass inherited proxy settings. In the
            # current desktop environment, generic httpx defaults can route
            # localhost traffic through a proxy chain and yield 502 responses.
            client = QdrantClient(
                url=url,
                api_key=runtime.qdrant_api_key or None,
                trust_env=False,
            )
        self._client_cache[key] = client
        return client

    def _collection_exists(self, client: QdrantClient, collection_name: str) -> bool:
        try:
            if hasattr(client, "collection_exists"):
                return bool(client.collection_exists(collection_name))
            client.get_collection(collection_name)
            return True
        except Exception:
            return False

    def _client_cache_key(self, runtime: RagRuntimeConfig) -> str:
        return "|".join(
            [
                runtime.qdrant_url.strip(),
                runtime.qdrant_api_key.strip(),
                self._resolve_collection_name(runtime),
            ]
        )

    def _embed_model(self, runtime: RagRuntimeConfig) -> Any:
        engine = runtime.embedding_engine.strip().lower()
        if engine == "mock":
            return MockEmbedding(embed_dim=128)
        if engine != "openai":
            raise ValueError(f"暂不支持的 embedding engine: {runtime.embedding_engine}")
        resolved = self.runtime_resolver.resolve(runtime)
        base_url = resolved.base_url
        parsed = urlparse(base_url)
        trust_env = parsed.hostname not in {"127.0.0.1", "localhost", "::1"}
        return OpenAICompatibleEmbedding(
            model_name=resolved.model_name,
            api_key=resolved.api_key,
            api_base=base_url,
            timeout_seconds=60.0,
            trust_env=trust_env,
        )

    def _resolve_collection_name(self, runtime: RagRuntimeConfig) -> str:
        base_name = runtime.collection_name.strip() or "rag_document_chunk"
        suffix = self._collection_model_suffix(self.resolve_embedding_model(runtime))
        if not suffix or base_name.endswith("_" + suffix):
            return base_name
        return base_name + "_" + suffix

    def resolve_embedding_model(self, runtime: RagRuntimeConfig) -> str:
        return self.runtime_resolver.resolve_model_name(runtime)

    def _collection_model_suffix(self, embedding_model: str) -> str:
        value = embedding_model.strip()
        if not value:
            return ""
        colon_index = value.find(":")
        if colon_index > 0:
            value = value[:colon_index]
        sanitized = []
        previous_underscore = False
        for char in value:
            if char.isalnum() or char in {"_", "-"}:
                sanitized.append(char)
                previous_underscore = False
            elif not previous_underscore:
                sanitized.append("_")
                previous_underscore = True
        return "".join(sanitized).strip("_-")

    def _safe_metadata(self, metadata: dict[str, Any]) -> dict[str, Any]:
        safe: dict[str, Any] = {}
        for key, value in (metadata or {}).items():
            text_key = self._string_value(key)
            if not text_key or value is None:
                continue
            if isinstance(value, (str, int, float, bool)):
                safe[text_key] = value
            else:
                safe[text_key] = str(value)
        return safe

    def _ensure_available(self) -> None:
        if _LLAMAINDEX_RAG_IMPORT_ERROR:
            raise RuntimeError(f"LlamaIndex RAG 依赖不可用: {_LLAMAINDEX_RAG_IMPORT_ERROR}")

    def _int_value(self, value: Any, *, default: int) -> int:
        try:
            return int(str(value).strip())
        except (TypeError, ValueError):
            return default

    def _string_value(self, value: Any) -> str:
        return "" if value is None else str(value).strip()
