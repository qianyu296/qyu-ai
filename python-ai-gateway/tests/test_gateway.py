import asyncio
import json
from uuid import UUID

import pytest
from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import app


@pytest.fixture(autouse=True)
def isolated_gateway_env(monkeypatch: pytest.MonkeyPatch):
    """Keep local .env credentials from changing deterministic gateway tests."""

    for key in (
        "AI_GATEWAY_ENGINE",
        "AI_GATEWAY_INTERNAL_TOKEN",
        "AI_GATEWAY_MCP_AGENT_ENABLED",
        "AI_GATEWAY_MCP_CONFIG_PATH",
        "AI_GATEWAY_MAX_TOOL_ROUNDS",
        "AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS",
        "AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS",
        "AI_GATEWAY_REDIS_URL",
        "AI_GATEWAY_REDIS_PASSWORD",
        "AI_GATEWAY_REDIS_KEY_PREFIX",
        "AI_GATEWAY_REDIS_MEMORY_TTL_SECONDS",
        "AI_GATEWAY_COMPRESSION_MODEL",
        "AI_GATEWAY_COMPRESSION_BASE_URL",
        "AI_GATEWAY_COMPRESSION_API_KEY",
    ):
        monkeypatch.delenv(key, raising=False)
    get_settings.cache_clear()
    yield
    get_settings.cache_clear()


def test_health_probe() -> None:
    client = TestClient(app)

    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "service": "python-ai-gateway"}


def test_internal_rag_index_query_delete_round_trip() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "chunkSize": 40,
        "chunkOverlap": 5,
        "collectionName": "rag_gateway_test_round_trip",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    index_response = client.post(
        "/internal/rag/index-file",
        json={
            "userId": "user_1",
            "knowledgeId": "kb_alpha",
            "fileId": "file_alpha",
            "filename": "alpha.md",
            "contentType": "text/markdown",
            "extractedText": "Redis 缓存清理通过 internal context cache purge 完成。 " * 8,
            "runtime": runtime,
        },
    )

    index_payload = index_response.json()
    assert index_response.status_code == 200
    assert index_payload["status"] == "indexed"
    assert index_payload["chunkCount"] > 0
    assert index_payload["chunks"][0]["metadata"]["knowledge_id"] == "kb_alpha"
    assert index_payload["chunks"][0]["metadata"]["file_id"] == "file_alpha"

    query_response = client.post(
        "/internal/rag/query",
        json={
            "userId": "user_1",
            "query": "Redis 缓存如何清理？",
            "knowledgeIds": ["kb_alpha"],
            "topK": 8,
            "runtime": runtime,
        },
    )

    query_payload = query_response.json()
    assert query_response.status_code == 200
    assert query_payload["status"] == "hit"
    assert query_payload["items"]
    assert all(item["knowledge_id"] == "kb_alpha" for item in query_payload["items"])
    assert all(item["file_id"] == "file_alpha" for item in query_payload["items"])

    delete_response = client.post(
        "/internal/rag/delete-file",
        json={
            "userId": "user_1",
            "knowledgeId": "kb_alpha",
            "fileId": "file_alpha",
            "runtime": runtime,
        },
    )

    delete_payload = delete_response.json()
    assert delete_response.status_code == 200
    assert delete_payload["status"] == "deleted"

    empty_response = client.post(
        "/internal/rag/query",
        json={
            "userId": "user_1",
            "query": "Redis 缓存如何清理？",
            "knowledgeIds": ["kb_alpha"],
            "topK": 8,
            "runtime": runtime,
        },
    )

    empty_payload = empty_response.json()
    assert empty_response.status_code == 200
    assert empty_payload["status"] == "miss"
    assert empty_payload["items"] == []


def test_internal_rag_query_supports_knowledge_and_file_filters() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "chunkSize": 48,
        "chunkOverlap": 6,
        "collectionName": "rag_gateway_test_filters",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    client.post(
        "/internal/rag/index-file",
        json={
            "userId": "user_1",
            "knowledgeId": "kb_alpha",
            "fileId": "file_alpha",
            "filename": "alpha.md",
            "contentType": "text/markdown",
            "extractedText": "Alpha 文档介绍 Redis memory meta 与缓存清理。 " * 6,
            "runtime": runtime,
        },
    )
    client.post(
        "/internal/rag/index-file",
        json={
            "userId": "user_1",
            "knowledgeId": "kb_beta",
            "fileId": "file_beta",
            "filename": "beta.md",
            "contentType": "text/markdown",
            "extractedText": "Beta 文档介绍 Python AI Gateway 和向量检索。 " * 6,
            "runtime": runtime,
        },
    )

    knowledge_filtered = client.post(
        "/internal/rag/query",
        json={
            "query": "向量检索",
            "knowledgeIds": ["kb_beta"],
            "topK": 10,
            "runtime": runtime,
        },
    ).json()
    assert knowledge_filtered["status"] == "hit"
    assert knowledge_filtered["items"]
    assert {item["knowledge_id"] for item in knowledge_filtered["items"]} == {"kb_beta"}

    file_filtered = client.post(
        "/internal/rag/query",
        json={
            "query": "缓存清理",
            "knowledgeIds": ["kb_alpha", "kb_beta"],
            "fileIds": ["file_alpha"],
            "topK": 10,
            "runtime": runtime,
        },
    ).json()
    assert file_filtered["status"] == "hit"
    assert file_filtered["items"]
    assert {item["file_id"] for item in file_filtered["items"]} == {"file_alpha"}


def test_internal_rag_index_adds_structure_aware_chunk_metadata() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "chunkSize": 80,
        "chunkOverlap": 0,
        "collectionName": "rag_gateway_test_structured_chunks",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    extracted_text = """
# Contents
1 Requirements 1
2 Design 5
3 Testing 9

# 1 Requirements
This section describes core business goals and constraints.

[TABLE_START]
| Role | Use case |
| --- | --- |
| Admin | Create record |
[TABLE_END]

## 1.1 Feature List
- Create record
- Update record
- Search record

# Page 12
PDF page scoped paragraph.
""".strip()

    response = client.post(
        "/internal/rag/index-file",
        json={
            "userId": "user_1",
            "knowledgeId": "kb_structured",
            "fileId": "file_structured",
            "filename": "structured.md",
            "contentType": "text/markdown",
            "extractedText": extracted_text,
            "runtime": runtime,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["status"] == "indexed"

    chunks = payload["chunks"]
    content_types = {chunk["metadata"]["content_type"] for chunk in chunks}
    assert {"toc", "body", "table", "list"}.issubset(content_types)

    table_chunk = next(chunk for chunk in chunks if chunk["metadata"]["content_type"] == "table")
    assert table_chunk["metadata"]["section_title"] == "1 Requirements"
    assert table_chunk["metadata"]["heading_path"] == "1 Requirements"
    assert table_chunk["metadata"]["parent_id"].endswith(table_chunk["metadata"]["section_id"])
    assert table_chunk["metadata"]["parent_chunk_total"] >= 2
    assert "This section describes core business goals" in table_chunk["metadata"]["section_context"]
    assert "[TABLE_START]" not in table_chunk["content"]
    assert "| Admin | Create record |" in table_chunk["content"]

    page_chunk = next(chunk for chunk in chunks if chunk["metadata"].get("page_number") == 12)
    assert page_chunk["metadata"]["section_title"] == "Page 12"


def test_internal_rag_query_returns_miss_when_collection_missing() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "chunkSize": 40,
        "chunkOverlap": 5,
        "collectionName": "rag_missing_collection_query",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    response = client.post(
        "/internal/rag/query",
        json={
            "query": "还没有任何索引",
            "knowledgeIds": ["kb_missing"],
            "topK": 4,
            "runtime": runtime,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["status"] == "miss"
    assert payload["items"] == []
    assert payload["collectionMissing"] is True


def test_internal_rag_delete_is_idempotent_when_collection_missing() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "chunkSize": 40,
        "chunkOverlap": 5,
        "collectionName": "rag_missing_collection_delete",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    response = client.post(
        "/internal/rag/delete-file",
        json={
            "userId": "user_1",
            "knowledgeId": "kb_missing",
            "fileId": "file_missing",
            "runtime": runtime,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["status"] == "deleted"
    assert payload["collectionMissing"] is True


def test_internal_rag_embedding_test_with_mock_engine() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "collectionName": "rag_embedding_test",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    response = client.post(
        "/internal/rag/embedding-test",
        json={
            "userId": "user_1",
            "sampleText": "diagnostics probe",
            "runtime": runtime,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["success"] is True
    assert payload["message"] == "Embedding 连接测试成功"
    assert payload["model"] == "mock-embedding"
    assert payload["vectorDimension"] == 128


def test_internal_session_memory_index_query_purge_round_trip() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "collectionName": "session_memory_gateway_round_trip",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    index_response = client.post(
        "/internal/session-memory/index",
        json={
            "userId": "user_1",
            "chatId": "chat_alpha",
            "messages": [
                {
                    "messageId": "m1",
                    "role": "user",
                    "content": "我们把 Redis 清理逻辑放在 nightly job 里。",
                    "messageTs": 1717000001,
                },
                {
                    "messageId": "m2",
                    "role": "assistant",
                    "content": "好的，session memory 也要在 purge 时一起删除。",
                    "messageTs": 1717000002,
                },
            ],
            "runtime": runtime,
        },
    )

    index_payload = index_response.json()
    assert index_response.status_code == 200
    assert index_payload["status"] == "indexed"
    assert index_payload["indexedCount"] == 2
    assert index_payload["items"][0]["messageId"] == "m1"

    query_response = client.post(
        "/internal/session-memory/query",
        json={
            "userId": "user_1",
            "chatId": "chat_alpha",
            "query": "Redis 清理逻辑在哪里做？",
            "topK": 4,
            "runtime": runtime,
        },
    )

    query_payload = query_response.json()
    assert query_response.status_code == 200
    assert query_payload["status"] == "hit"
    assert query_payload["candidates"]
    assert query_payload["candidates"][0]["type"] == "chat_session_message"
    assert query_payload["candidates"][0]["chat_id"] == "chat_alpha"

    purge_response = client.post(
        "/internal/session-memory/purge",
        json={
            "userId": "user_1",
            "chatId": "chat_alpha",
            "runtime": runtime,
        },
    )

    purge_payload = purge_response.json()
    assert purge_response.status_code == 200
    assert purge_payload["status"] == "deleted"

    empty_response = client.post(
        "/internal/session-memory/query",
        json={
            "userId": "user_1",
            "chatId": "chat_alpha",
            "query": "Redis 清理逻辑在哪里做？",
            "topK": 4,
            "runtime": runtime,
        },
    )

    empty_payload = empty_response.json()
    assert empty_response.status_code == 200
    assert empty_payload["status"] == "miss"
    assert empty_payload["candidates"] == []


def test_internal_session_memory_query_respects_excluded_message_ids() -> None:
    client = TestClient(app)
    runtime = {
        "provider": "qdrant",
        "enabled": True,
        "collectionName": "session_memory_gateway_excluded",
        "embeddingEngine": "mock",
        "embeddingModel": "mock-embedding",
        "qdrantUrl": ":memory:",
        "qdrantApiKey": "",
    }

    client.post(
        "/internal/session-memory/index",
        json={
            "userId": "user_1",
            "chatId": "chat_beta",
            "messages": [
                {
                    "messageId": "m10",
                    "role": "user",
                    "content": "知识库检索的 topK 现在默认是 4。",
                    "messageTs": 1717000101,
                },
                {
                    "messageId": "m11",
                    "role": "assistant",
                    "content": "如果当前轮已经带了这条消息，就不能重复注入。",
                    "messageTs": 1717000102,
                },
            ],
            "runtime": runtime,
        },
    )

    response = client.post(
        "/internal/session-memory/query",
        json={
            "userId": "user_1",
            "chatId": "chat_beta",
            "query": "topK 默认是多少？",
            "topK": 4,
            "excludedMessageIds": ["m10"],
            "runtime": runtime,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert all(item["message_id"] != "m10" for item in payload["candidates"])


def test_session_memory_uses_qdrant_compatible_point_id() -> None:
    from app.schemas.session_memory import SessionMemoryIndexRequest
    from app.services.llamaindex_session_memory_service import LlamaIndexSessionMemoryService

    request = SessionMemoryIndexRequest.model_validate(
        {
            "userId": "user_1",
            "chatId": "chat_alpha",
            "messages": [
                {
                    "messageId": "m1",
                    "role": "user",
                    "content": "需要写入真实 Qdrant 的会话记忆。",
                    "messageTs": 1717000001,
                    "embeddingRef": "session_msg:123",
                }
            ],
            "runtime": {
                "provider": "qdrant",
                "enabled": True,
                "collectionName": "session_memory_gateway_point_id",
                "embeddingEngine": "mock",
                "embeddingModel": "mock-embedding",
                "qdrantUrl": ":memory:",
                "qdrantApiKey": "",
            },
        }
    )

    node = LlamaIndexSessionMemoryService()._build_node(request, request.messages[0])

    assert node is not None
    assert node.metadata["embedding_ref"] == "session_msg:123"
    assert node.node_id != "session_msg:123"
    assert str(UUID(node.node_id)) == node.node_id


def test_chat_completion_requires_java_supplied_upstream() -> None:
    client = TestClient(app)

    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "你好"}],
            "stream": False,
        },
    )

    payload = response.json()
    assert response.status_code == 400
    assert payload["error"]["code"] == "request_upstream_base_url_missing"


def test_settings_load_async_task_polling_options(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS", "50")
    monkeypatch.setenv("AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS", "5")
    get_settings.cache_clear()

    settings = get_settings()

    assert settings.async_task_max_tool_rounds == 50
    assert settings.async_task_poll_interval_seconds == 5


def test_settings_default_mcp_config_path() -> None:
    settings = get_settings()

    assert settings.mcp_config_path == "mcp_config.json"


def test_internal_context_assemble_keeps_small_session_uncompressed() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedOutputTokens": 2048,
            "reservedToolTokens": 2048,
            "reservedRagTokens": 1024,
            "reservedSystemTokens": 512,
            "currentInput": {"role": "user", "content": "继续"},
            "historyPage": {
                "messages": [
                    {"id": "m1", "role": "user", "content": "你好"},
                    {"id": "m2", "role": "assistant", "content": "你好，有什么可以帮你？"},
                ]
            },
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["compressed"] is False
    assert payload["memoryPatch"] is None
    assert payload["contextStatus"]["memoryAlgorithm"] == "llamaindex_memory_v1"
    assert payload["contextStatus"]["memoryStatus"] in {"active", "llamaindex_unavailable", "llamaindex_probe_failed"}
    assert payload["contextStatus"]["memoryCache"]["status"] == "disabled"
    assert [message["content"] for message in payload["messages"]][-1] == "继续"


def test_internal_context_assemble_reports_compression_metrics() -> None:
    client = TestClient(app)
    long_history = [
        {"id": f"m{i}", "role": "user" if i % 2 else "assistant", "content": "长内容" * 200}
        for i in range(12)
    ]

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 1800,
            "reservedOutputTokens": 300,
            "reservedToolTokens": 100,
            "reservedRagTokens": 100,
            "reservedSystemTokens": 100,
            "compressionThresholdTokens": 900,
            "currentInput": {"role": "user", "content": "总结一下"},
            "historyPage": {"messages": long_history},
            "existingMemory": {"summary": "既有摘要", "coveredMessageIds": ["old_1"]},
        },
    )

    payload = response.json()
    status = payload["contextStatus"]
    assert response.status_code == 200
    assert status["compressed"] is True
    assert status["memoryAlgorithm"] == "llamaindex_memory_v1"
    assert status["memoryProvider"] in {"llamaindex_memory", "deterministic_fallback"}
    assert status["rawHistoryTokensAfter"] < status["rawHistoryTokensBefore"]
    assert status["compressedTokens"] > 0
    assert "old_1" in payload["memoryPatch"]["coveredMessageIds"]
    assert payload["memoryPatch"]["lastSummarizedMessageId"].startswith("m")
    assert payload["memoryPatch"]["algorithm"] == "llamaindex_memory_v1"


def test_internal_context_assemble_requests_more_history_when_budget_allows() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 64000,
            "reservedOutputTokens": 2048,
            "reservedToolTokens": 1024,
            "reservedRagTokens": 1024,
            "reservedSystemTokens": 512,
            "currentInput": {"role": "user", "content": "继续分析"},
            "historyPage": {
                "limit": 80,
                "hasMoreBefore": True,
                "messages": [
                    {"id": "m10", "role": "user", "content": "前一页最后的问题"},
                    {"id": "m11", "role": "assistant", "content": "前一页最后的回答"},
                ],
            },
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["historyPageRequest"]["needMore"] is True
    assert payload["historyPageRequest"]["anchorMessageId"] == "m10"
    assert payload["historyPageRequest"]["reason"] == "budget_available"
    assert payload["contextStatus"]["historyPageNeedMore"] is True


def test_internal_context_assemble_injects_authorized_rag_candidates() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedOutputTokens": 2048,
            "reservedToolTokens": 1024,
            "reservedRagTokens": 2048,
            "reservedSystemTokens": 512,
            "currentInput": {"role": "user", "content": "项目结论是什么？"},
            "historyPage": {"messages": [{"id": "m1", "role": "user", "content": "看知识库"}]},
            "knowledge": {
                "enabled": True,
                "query": "项目结论是什么？",
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "file_id": "file_1",
                        "filename": "report.md",
                        "chunk_start": 1,
                        "chunk_end": 2,
                        "score": 0.91,
                        "embedding_ref": "emb_1",
                        "content": "项目结论：建议采用 FastAPI AI Gateway 承接上下文编排。",
                    }
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["knowledgeContext"]["status"] == "hit"
    assert payload["knowledgeContext"]["citations"][0]["source_id"] == "S1"
    assert payload["contextStatus"]["ragTokens"] > 0
    assert payload["contextStatus"]["ragStatus"] in {"active", "llamaindex_unavailable", "llamaindex_probe_failed"}
    assert any(
        message["role"] == "system" and "Knowledge context" in str(message["content"]) and "[S1]" in str(message["content"])
        for message in payload["messages"]
    )


def test_internal_context_assemble_rewrites_rag_query_from_recent_history() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "它的迁移结论是什么？"},
            "historyPage": {
                "messages": [
                    {"id": "m1", "role": "user", "content": "我们讨论 FastAPI AI Gateway 阶段4 RAG 运行时"},
                    {"id": "m2", "role": "assistant", "content": "阶段4包含 query rewrite 与 rerank。"},
                ]
            },
            "knowledge": {
                "enabled": True,
                "query": "它的迁移结论是什么？",
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "filename": "rag.md",
                        "score": 0.9,
                        "content": "FastAPI AI Gateway 阶段4的迁移结论是由 Python 统一处理 RAG 运行时。",
                    }
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["queryRewriteStatus"] == "deterministic_context_rewrite"
    assert "FastAPI AI Gateway" in payload["contextStatus"]["rewrittenQuery"]
    assert payload["knowledgeContext"]["query_rewrite_status"] == "deterministic_context_rewrite"
    assert payload["knowledgeContext"]["rewritten_query"] == payload["contextStatus"]["rewrittenQuery"]
    assert payload["ragQueryRequest"]["needQuery"] is True
    assert payload["ragQueryRequest"]["query"] == payload["contextStatus"]["rewrittenQuery"]
    assert payload["contextStatus"]["ragRetrievalStatus"] == "requested"


def test_internal_context_assemble_does_not_repeat_rewritten_rag_retrieval() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "它的迁移结论是什么？"},
            "historyPage": {
                "messages": [
                    {"id": "m1", "role": "user", "content": "我们讨论 FastAPI AI Gateway 阶段4 RAG 运行时"},
                ]
            },
            "knowledge": {
                "enabled": True,
                "query": "它的迁移结论是什么？",
                "retrievalQuery": "它的迁移结论是什么？\nRecent context: 我们讨论 FastAPI AI Gateway 阶段4 RAG 运行时",
                "rewriteRetrievalApplied": True,
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "filename": "rag.md",
                        "score": 0.9,
                        "content": "FastAPI AI Gateway 阶段4的迁移结论是由 Python 统一处理 RAG 运行时。",
                    }
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["ragQueryRequest"]["needQuery"] is False
    assert payload["contextStatus"]["ragRetrievalStatus"] == "applied"
    assert payload["contextStatus"]["retrievalQuery"] == payload["knowledgeContext"]["rewritten_query"]


def test_internal_context_assemble_reranks_matching_candidate_over_slightly_higher_score() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "Redis 记忆缓存如何清理？"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "Redis 记忆缓存如何清理？",
                "collectionIds": ["kb_1"],
                "topK": 2,
                "candidates": [
                    {
                        "source_id": "S_high",
                        "knowledge_id": "kb_1",
                        "filename": "general.md",
                        "score": 0.92,
                        "content": "普通聊天请求通过 Python 网关转发到上游模型。",
                    },
                    {
                        "source_id": "S_match",
                        "knowledge_id": "kb_1",
                        "filename": "redis.md",
                        "score": 0.86,
                        "content": "Redis 记忆缓存通过 internal context cache purge 接口按 chatId 清理。",
                    },
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["rerankStatus"] == "active"
    assert payload["contextStatus"]["rerankProvider"] == "deterministic_lexical"
    assert payload["knowledgeContext"]["items"][0]["source_id"] == "S_match"
    assert payload["knowledgeContext"]["items"][0]["rerank_score"] > payload["knowledgeContext"]["items"][1]["rerank_score"]


def test_internal_context_assemble_uses_http_reranker(monkeypatch: pytest.MonkeyPatch) -> None:
    client = TestClient(app)

    class FakeResponse:
        def raise_for_status(self) -> None:
            return None

        def json(self) -> dict:
            return {
                "results": [
                    {"index": 0, "relevance_score": 0.1},
                    {"index": 1, "relevance_score": 0.95},
                ]
            }

    class FakeClient:
        def __init__(self, *args, **kwargs) -> None:
            self.requests = []

        def __enter__(self):
            return self

        def __exit__(self, exc_type, exc, tb) -> None:
            return None

        def post(self, url, headers, json):
            assert url == "http://reranker.local/rerank"
            assert headers["Authorization"] == "Bearer rerank-key"
            assert json["model"] == "bge-reranker-base"
            assert len(json["documents"]) == 2
            results = []
            for index, document in enumerate(json["documents"]):
                score = 0.95 if "Redis cache purge" in document else 0.1
                results.append({"index": index, "relevance_score": score})

            class DynamicResponse:
                def raise_for_status(self) -> None:
                    return None

                def json(self) -> dict:
                    return {"results": results}

            return DynamicResponse()

    monkeypatch.setattr("app.services.rag_adapter.httpx.Client", FakeClient)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "Redis cache purge"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "Redis cache purge",
                "collectionIds": ["kb_1"],
                "topK": 2,
                "rerankingProvider": "http",
                "rerankingModel": "bge-reranker-base",
                "rerankingBaseUrl": "http://reranker.local",
                "rerankingApiKey": "rerank-key",
                "candidates": [
                    {
                        "source_id": "S_vector_high",
                        "knowledge_id": "kb_1",
                        "filename": "general.md",
                        "score": 0.95,
                        "content": "General gateway routing details.",
                    },
                    {
                        "source_id": "S_rerank_high",
                        "knowledge_id": "kb_1",
                        "filename": "redis.md",
                        "score": 0.80,
                        "content": "Redis cache purge deletes memory metadata.",
                    },
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["rerankStatus"] == "active"
    assert payload["contextStatus"]["rerankProvider"] == "http_reranker"
    assert payload["knowledgeContext"]["items"][0]["source_id"] == "S_rerank_high"
    assert payload["knowledgeContext"]["items"][0]["external_rerank_score"] == 0.95
    assert payload["knowledgeContext"]["items"][0]["rerank_model"] == "bge-reranker-base"


def test_internal_context_assemble_filters_rag_with_llamaindex_similarity_postprocessor() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "Redis 缓存如何清理？"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "Redis 缓存如何清理？",
                "collectionIds": ["kb_1"],
                "topK": 4,
                "rerankSimilarityCutoff": 0.55,
                "candidates": [
                    {
                        "source_id": "S_cache",
                        "knowledge_id": "kb_1",
                        "filename": "redis.md",
                        "score": 0.9,
                        "content": "Redis 缓存清理通过 /internal/context/cache/purge 删除 summary 和 memory_meta。",
                    },
                    {
                        "source_id": "S_general",
                        "knowledge_id": "kb_1",
                        "filename": "general.md",
                        "score": 0.93,
                        "content": "普通聊天请求会通过 FastAPI AI Gateway 转发给上游模型。",
                    },
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["rerankProvider"] == "llamaindex_similarity+deterministic_lexical"
    assert payload["contextStatus"]["selectedRagItems"] == 1
    assert payload["knowledgeContext"]["items"][0]["source_id"] == "S_cache"
    assert payload["knowledgeContext"]["items"][0]["similarity_cutoff"] == 0.55
    assert "S_general" not in {item["source_id"] for item in payload["knowledgeContext"]["items"]}


def test_internal_context_assemble_uses_llamaindex_summary_retriever_boundary() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "Redis 缓存如何清理？"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "Redis 缓存如何清理？",
                "collectionIds": ["kb_1"],
                "topK": 4,
                "retrieverTopK": 2,
                "candidates": [
                    {
                        "source_id": "S_cache",
                        "knowledge_id": "kb_1",
                        "filename": "redis.md",
                        "score": 0.9,
                        "content": "Redis 缓存清理通过 /internal/context/cache/purge 删除派生摘要。",
                    },
                    {
                        "source_id": "S_memory",
                        "knowledge_id": "kb_1",
                        "filename": "memory.md",
                        "score": 0.88,
                        "content": "memory_meta 保存 coveredMessageIds 和 lastSummarizedMessageId。",
                    },
                    {
                        "source_id": "S_general",
                        "knowledge_id": "kb_1",
                        "filename": "general.md",
                        "score": 0.86,
                        "content": "普通聊天请求通过 Python 网关转发。",
                    },
                ],
            },
        },
    )

    payload = response.json()
    item_ids = {item["source_id"] for item in payload["knowledgeContext"]["items"]}
    assert response.status_code == 200
    assert payload["contextStatus"]["ragRetrieverProvider"] == "llamaindex_summary"
    assert payload["contextStatus"]["ragRetrieverStatus"] == "active"
    assert payload["contextStatus"]["ragRetrieverItems"] == 2
    assert payload["knowledgeContext"]["retriever_provider"] == "llamaindex_summary"
    assert payload["knowledgeContext"]["retriever_items"] == 2
    assert item_ids <= {"S_cache", "S_memory"}
    assert all(item["retriever_provider"] == "llamaindex_summary" for item in payload["knowledgeContext"]["items"])


def test_internal_context_assemble_handles_empty_rag_query_without_blocking_candidates() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": ""},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "",
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "filename": "fallback.md",
                        "score": 0.8,
                        "content": "即使 query rewrite 无可用输入，Java 已授权候选仍可按原始分数注入。",
                    }
                ],
            },
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["knowledgeContext"]["status"] == "hit"
    assert payload["contextStatus"]["queryRewriteStatus"] == "empty"
    assert payload["contextStatus"]["selectedRagItems"] == 1
    assert any("Knowledge context" in str(message.get("content")) for message in payload["messages"])


def test_internal_context_assemble_truncates_first_rag_item_to_budget() -> None:
    client = TestClient(app)
    long_content = "预算裁剪内容" * 800

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedOutputTokens": 2048,
            "reservedToolTokens": 1024,
            "reservedRagTokens": 512,
            "reservedSystemTokens": 512,
            "currentInput": {"role": "user", "content": "说明预算裁剪"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "说明预算裁剪",
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "filename": "budget.md",
                        "score": 0.9,
                        "content": long_content,
                    }
                ],
            },
        },
    )

    payload = response.json()
    rag_message = next(message for message in payload["messages"] if message["role"] == "system" and "Knowledge context" in str(message["content"]))
    assert response.status_code == 200
    assert payload["contextStatus"]["ragTokens"] <= 512
    assert payload["contextStatus"]["ragBudgetStatus"] == "truncated"
    assert payload["contextStatus"]["ragTruncatedItems"] == 1
    assert payload["knowledgeContext"]["items"][0]["truncated"] is True
    assert "[truncated to fit RAG budget]" in rag_message["content"]
    assert long_content not in rag_message["content"]


def test_internal_context_assemble_keeps_final_budget_with_history_and_rag() -> None:
    client = TestClient(app)
    long_history = [
        {"id": f"m{i}", "role": "user" if i % 2 else "assistant", "content": "历史内容" * 90}
        for i in range(18)
    ]

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 2200,
            "reservedOutputTokens": 300,
            "reservedToolTokens": 100,
            "reservedRagTokens": 420,
            "reservedSystemTokens": 100,
            "currentInput": {"role": "user", "content": "结合知识库回答"},
            "historyPage": {"messages": long_history},
            "knowledge": {
                "enabled": True,
                "query": "结合知识库回答",
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "filename": "answer.md",
                        "score": 0.95,
                        "content": "知识库结论：RAG 必须和历史窗口共享最终上下文预算。",
                    }
                ],
            },
        },
    )

    payload = response.json()
    status = payload["contextStatus"]
    assert response.status_code == 200
    assert status["usedTokens"] <= status["budgetTokens"]
    assert status["nonRagBudgetTokens"] == status["budgetTokens"] - 420
    assert status["nonRagUsedTokens"] <= status["nonRagBudgetTokens"]
    assert status["ragBudgetTokens"] > 0
    assert status["ragTokens"] <= status["ragBudgetTokens"]
    assert payload["knowledgeContext"]["status"] == "hit"


def test_internal_context_assemble_truncates_large_existing_summary_to_budget() -> None:
    client = TestClient(app)
    large_summary = "历史摘要很长" * 900

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 1800,
            "reservedOutputTokens": 300,
            "reservedToolTokens": 100,
            "reservedRagTokens": 300,
            "reservedSystemTokens": 100,
            "currentInput": {"role": "user", "content": "继续"},
            "historyPage": {"messages": [{"id": "m1", "role": "user", "content": "最近问题"}]},
            "existingMemory": {"summary": large_summary, "coveredMessageIds": ["old_1"]},
        },
    )

    payload = response.json()
    summary_message = next(message for message in payload["messages"] if message.get("metadata", {}).get("source") == "conversation_summary_memory")
    status = payload["contextStatus"]
    assert response.status_code == 200
    assert status["usedTokens"] <= status["budgetTokens"]
    assert status["nonRagUsedTokens"] <= status["nonRagBudgetTokens"]
    assert status["memoryBudgetStatus"] == "truncated"
    assert status["memoryTruncated"] is True
    assert status["summaryTokens"] <= status["nonRagBudgetTokens"]
    assert "[summary truncated to fit context budget]" in summary_message["content"]
    assert large_summary not in summary_message["content"]


def test_internal_context_assemble_auto_merges_adjacent_rag_chunks() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedRagTokens": 2048,
            "currentInput": {"role": "user", "content": "分步骤说明迁移"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "分步骤说明迁移",
                "collectionIds": ["kb_1"],
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "file_id": "file_1",
                        "filename": "plan.md",
                        "chunk_start": 1,
                        "chunk_end": 1,
                        "score": 0.91,
                        "embedding_ref": "emb_1",
                        "content": "第一步：Java 继续负责权限和候选检索。",
                    },
                    {
                        "source_id": "S2",
                        "knowledge_id": "kb_1",
                        "file_id": "file_1",
                        "filename": "plan.md",
                        "chunk_start": 2,
                        "chunk_end": 2,
                        "score": 0.89,
                        "embedding_ref": "emb_2",
                        "content": "第二步：Python 负责 RAG 重排和上下文预算。",
                    },
                ],
            },
        },
    )

    payload = response.json()
    rag_message = next(message for message in payload["messages"] if message["role"] == "system" and "Knowledge context" in str(message["content"]))
    item = payload["knowledgeContext"]["items"][0]
    assert response.status_code == 200
    assert payload["contextStatus"]["postprocessStatus"] == "merged"
    assert payload["contextStatus"]["mergedRagItems"] == 1
    assert payload["knowledgeContext"]["result_count"] == 1
    assert item["chunk_start"] == 1
    assert item["chunk_end"] == 2
    assert item["postprocessed"] == "auto_merged_adjacent"
    assert item["merged_embedding_refs"] == ["emb_1", "emb_2"]
    assert "chunks=1-2" in rag_message["content"]
    assert "第一步" in rag_message["content"]
    assert "第二步" in rag_message["content"]


def test_internal_context_assemble_applies_metadata_window_postprocessor() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_1",
            "userId": "user_1",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "reservedOutputTokens": 2048,
            "reservedToolTokens": 1024,
            "reservedRagTokens": 2048,
            "reservedSystemTokens": 512,
            "currentInput": {"role": "user", "content": "解释第二句的上下文"},
            "historyPage": {"messages": []},
            "knowledge": {
                "enabled": True,
                "query": "解释第二句的上下文",
                "collectionIds": ["kb_1"],
                "metadataWindowKey": "window",
                "candidates": [
                    {
                        "source_id": "S1",
                        "knowledge_id": "kb_1",
                        "file_id": "file_1",
                        "filename": "sentence.md",
                        "chunk_start": 2,
                        "chunk_end": 2,
                        "score": 0.91,
                        "content": "第二句",
                        "metadata": {
                            "window": "第一句提供背景。第二句给出结论。第三句补充限制。",
                        },
                    }
                ],
            },
        },
    )

    payload = response.json()
    rag_message = next(message for message in payload["messages"] if message["role"] == "system" and "Knowledge context" in str(message["content"]))
    item = payload["knowledgeContext"]["items"][0]
    assert response.status_code == 200
    assert payload["contextStatus"]["postprocessProvider"] == "llamaindex_metadata_replacement+deterministic_auto_merge"
    assert payload["contextStatus"]["postprocessStatus"] == "window_expanded"
    assert payload["contextStatus"]["windowExpandedRagItems"] == 1
    assert payload["knowledgeContext"]["window_expanded_items"] == 1
    assert item["postprocessed"] == "metadata_replacement_window"
    assert item["metadata_window_key"] == "window"
    assert "第一句提供背景" in rag_message["content"]
    assert "第三句补充限制" in rag_message["content"]


def test_internal_context_assemble_uses_redis_summary_cache(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_GATEWAY_REDIS_URL", "redis://localhost:6379/0")
    get_settings.cache_clear()

    from app.services import context_orchestrator
    from app.services.redis_cache import RedisRecentWindowState

    class FakeRedisState:
        provider = "redis"
        status = "hit"
        hit = True
        reads = 1
        writes = 0
        rebuilds = 0
        error = None
        summary = "Redis 中的会话摘要"
        memory_meta = {"coveredMessageIds": ["m0"]}

    class FakeWriteState:
        provider = "redis"
        status = "skipped"
        hit = False
        reads = 0
        writes = 0
        rebuilds = 0
        error = None
        summary = ""
        memory_meta = None

    class FakeRedisCache:
        def __init__(self, settings):
            self.settings = settings

        def read(self, *, chat_id, user_id):
            return FakeRedisState()

        def write(self, *, chat_id, user_id, memory_patch):
            return FakeWriteState()

        def read_recent(self, *, chat_id, user_id):
            return RedisRecentWindowState(provider="redis", status="miss", hit=False, reads=1)

        def write_recent(self, *, chat_id, user_id, messages):
            return RedisRecentWindowState(provider="redis", status="write_ok", hit=True, writes=1)

    monkeypatch.setattr(context_orchestrator, "RedisMemoryCache", FakeRedisCache)

    client = TestClient(app)
    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_redis",
            "userId": "user_redis",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "currentInput": {"role": "user", "content": "继续"},
            "historyPage": {
                "messages": [
                    {"id": "m0", "role": "assistant", "content": "这条已经被 Redis 摘要覆盖"},
                    {"id": "m1", "role": "user", "content": "上文"},
                ]
            },
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["memoryCache"]["provider"] == "redis"
    assert payload["contextStatus"]["memoryCache"]["hit"] is True
    assert "m0" in payload["contextStatus"]["coveredMessageIds"]
    assert any("Redis 中的会话摘要" in str(message.get("content")) for message in payload["messages"])
    assert all("这条已经被 Redis 摘要覆盖" not in str(message.get("content")) for message in payload["messages"])


def test_internal_context_assemble_uses_redis_recent_window_cache(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_GATEWAY_REDIS_URL", "redis://localhost:6379/0")
    get_settings.cache_clear()

    from app.services import context_orchestrator
    from app.services.redis_cache import RedisMemoryState, RedisRecentWindowState

    writes = []

    class FakeRedisCache:
        def __init__(self, settings):
            self.settings = settings

        def read(self, *, chat_id, user_id):
            return RedisMemoryState(provider="redis", status="miss", hit=False, reads=1)

        def write(self, *, chat_id, user_id, memory_patch):
            return RedisMemoryState(provider="redis", status="skipped", hit=False)

        def read_recent(self, *, chat_id, user_id):
            return RedisRecentWindowState(
                provider="redis",
                status="hit",
                hit=True,
                reads=1,
                messages=[
                    {"id": "m0", "role": "user", "content": "缓存中的较早问题"},
                    {"id": "m1", "role": "assistant", "content": "缓存中的回答"},
                ],
            )

        def write_recent(self, *, chat_id, user_id, messages):
            writes.append([message.get("id") for message in messages])
            return RedisRecentWindowState(provider="redis", status="write_ok", hit=True, writes=1)

    monkeypatch.setattr(context_orchestrator, "RedisMemoryCache", FakeRedisCache)

    client = TestClient(app)
    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_recent",
            "userId": "user_recent",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "currentInput": {"role": "user", "content": "继续"},
            "historyPage": {
                "messages": [
                    {"id": "m1", "role": "assistant", "content": "Java 当前页里的重复回答"},
                    {"id": "m2", "role": "user", "content": "Java 当前页里的最新问题"},
                ]
            },
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    contents = [str(message.get("content")) for message in payload["messages"]]
    assert response.status_code == 200
    assert payload["contextStatus"]["recentWindowCache"]["hit"] is True
    assert payload["contextStatus"]["recentWindowCache"]["message_count"] == 2
    assert "缓存中的回答" not in contents
    assert "Java 当前页里的重复回答" in contents
    assert "Java 当前页里的最新问题" in contents
    assert writes == [["m0", "m1", "m2"]]


def test_internal_context_assemble_ignores_redis_cache_for_other_user(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.services import redis_cache

    class FakeRedis:
        def get(self, key):
            if key.endswith(":summary"):
                return "其它用户的 Redis 摘要"
            if key.endswith(":memory_meta"):
                return json.dumps({"user_id": "other_user", "coveredMessageIds": ["m0"]})
            return None

    monkeypatch.setenv("AI_GATEWAY_REDIS_URL", "redis://localhost:6379/0")
    monkeypatch.setattr(redis_cache.RedisMemoryCache, "_client", lambda self: FakeRedis())
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_shared",
            "userId": "current_user",
            "model": "gpt-test",
            "contextWindowTokens": 32000,
            "currentInput": {"role": "user", "content": "继续"},
            "historyPage": {
                "messages": [
                    {"id": "m0", "role": "assistant", "content": "当前用户这条历史不能被其它用户缓存覆盖"},
                    {"id": "m1", "role": "user", "content": "上文"},
                ]
            },
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["memoryCache"]["status"] == "user_mismatch"
    assert payload["contextStatus"]["memoryCache"]["hit"] is False
    assert "m0" not in payload["contextStatus"]["coveredMessageIds"]
    assert all("其它用户的 Redis 摘要" not in str(message.get("content")) for message in payload["messages"])
    assert any("当前用户这条历史不能被其它用户缓存覆盖" in str(message.get("content")) for message in payload["messages"])


def test_redis_memory_cache_writes_user_scoped_keys(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import Settings
    from app.services.redis_cache import RedisMemoryCache

    written = {}

    class FakeRedis:
        def setex(self, key, ttl, value):
            written[key] = {"ttl": ttl, "value": value}

    monkeypatch.setattr(RedisMemoryCache, "_client", lambda self: FakeRedis())

    cache = RedisMemoryCache(
        Settings(
            redis_url="redis://localhost:6379/0",
            redis_key_prefix="test-prefix",
            redis_memory_ttl_seconds=120,
        )
    )
    state = cache.write(
        chat_id="chat_1",
        user_id="user_1",
        memory_patch={
            "summary": "用户级摘要",
            "coveredMessageIds": ["m1"],
            "lastSummarizedMessageId": "m1",
            "algorithm": "llamaindex_memory_v1",
            "updatedAt": 1780000000,
        },
    )

    assert state.status == "write_ok"
    assert sorted(written) == [
        "test-prefix:user:user_1:chat:chat_1:memory_meta",
        "test-prefix:user:user_1:chat:chat_1:summary",
    ]
    assert written["test-prefix:user:user_1:chat:chat_1:summary"]["ttl"] == 120
    assert written["test-prefix:user:user_1:chat:chat_1:summary"]["value"] == "用户级摘要"
    meta = json.loads(written["test-prefix:user:user_1:chat:chat_1:memory_meta"]["value"])
    assert meta["user_id"] == "user_1"
    assert meta["chat_id"] == "chat_1"
    assert meta["coveredMessageIds"] == ["m1"]


def test_redis_memory_cache_reads_legacy_key_when_user_matches(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import Settings
    from app.services.redis_cache import RedisMemoryCache

    class FakeRedis:
        def get(self, key):
            if key == "test-prefix:chat:chat_1:summary":
                return "旧 key 摘要"
            if key == "test-prefix:chat:chat_1:memory_meta":
                return json.dumps({"user_id": "user_1", "coveredMessageIds": ["m_old"]})
            return None

    monkeypatch.setattr(RedisMemoryCache, "_client", lambda self: FakeRedis())

    state = RedisMemoryCache(
        Settings(redis_url="redis://localhost:6379/0", redis_key_prefix="test-prefix")
    ).read(chat_id="chat_1", user_id="user_1")

    assert state.status == "hit"
    assert state.hit is True
    assert state.summary == "旧 key 摘要"
    assert state.memory_meta == {"user_id": "user_1", "coveredMessageIds": ["m_old"]}


def test_redis_memory_cache_rejects_unverified_legacy_key(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import Settings
    from app.services.redis_cache import RedisMemoryCache

    class FakeRedis:
        def get(self, key):
            if key == "test-prefix:chat:chat_1:summary":
                return "没有用户元数据的旧 key 摘要"
            return None

    monkeypatch.setattr(RedisMemoryCache, "_client", lambda self: FakeRedis())

    state = RedisMemoryCache(
        Settings(redis_url="redis://localhost:6379/0", redis_key_prefix="test-prefix")
    ).read(chat_id="chat_1", user_id="user_1")

    assert state.status == "legacy_unverified"
    assert state.hit is False
    assert state.summary == ""


def test_redis_memory_cache_passes_configured_password(monkeypatch: pytest.MonkeyPatch) -> None:
    import builtins

    from app.core.config import Settings
    from app.services.redis_cache import RedisMemoryCache

    captured = {}

    class FakeRedisModule:
        class Redis:
            @staticmethod
            def from_url(url, **kwargs):
                captured["url"] = url
                captured["kwargs"] = kwargs

                class FakeRedis:
                    def get(self, key):
                        return None

                return FakeRedis()

    real_import = __import__

    def fake_import(name, *args, **kwargs):
        if name == "redis":
            return FakeRedisModule
        return real_import(name, *args, **kwargs)

    monkeypatch.setattr(builtins, "__import__", fake_import)

    state = RedisMemoryCache(
        Settings(
            redis_url="redis://localhost:6379/0",
            redis_password="secret-pass",
            redis_key_prefix="test-prefix",
        )
    ).read(chat_id="chat_1", user_id="user_1")

    assert state.status == "miss"
    assert captured["url"] == "redis://localhost:6379/0"
    assert captured["kwargs"]["password"] == "secret-pass"


def test_internal_context_cache_purge_returns_disabled_without_redis() -> None:
    client = TestClient(app)

    response = client.post(
        "/internal/context/cache/purge",
        json={"chatId": "chat_1", "userId": "user_1", "reason": "chat_deleted"},
    )

    assert response.status_code == 200
    assert response.json() == {"provider": "disabled", "status": "disabled", "deletedKeys": 0}


def test_internal_context_cache_purge_deletes_redis_keys(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.services import redis_cache

    deleted_keys = []

    class FakeRedis:
        def delete(self, *keys):
            deleted_keys.extend(keys)
            return len(keys)

    monkeypatch.setenv("AI_GATEWAY_REDIS_URL", "redis://localhost:6379/0")
    monkeypatch.setenv("AI_GATEWAY_REDIS_KEY_PREFIX", "test-prefix")
    monkeypatch.setattr(redis_cache.RedisMemoryCache, "_client", lambda self: FakeRedis())
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.post(
        "/internal/context/cache/purge",
        json={"chatId": "chat_1", "userId": "user_1", "reason": "chat_deleted"},
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["status"] == "purged"
    assert payload["deletedKeys"] == 5
    assert deleted_keys == [
        "test-prefix:user:user_1:chat:chat_1:summary",
        "test-prefix:user:user_1:chat:chat_1:memory_meta",
        "test-prefix:user:user_1:chat:chat_1:recent",
        "test-prefix:chat:chat_1:summary",
        "test-prefix:chat:chat_1:memory_meta",
    ]


def test_langchain_mcp_agent_includes_java_forwarded_files_in_message_context() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图改成真人风"}],
            "files": [
                {
                    "id": "file-1",
                    "filename": "input.png",
                    "content_type": "image/png",
                    "url": "https://aiimage.example.com/uploads/input.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    messages = agent._messages(request, [])
    context = "\n".join(str(getattr(message, "content", "")) for message in messages[:-1])
    assert "运行时上下文" in context
    assert "当前日期" in context
    assert "Asia/Shanghai" in context

    assert "Java 已随本次请求转发附件" in context
    assert "input.png" in context
    assert "已内联图片数据" in context
    assert "https://aiimage.example.com/uploads/input.png" not in context
    assert "data:image/png;base64,abc" not in context

    human_message = messages[-1]
    assert getattr(human_message, "content") == [
        {"type": "text", "text": "把这张图改成真人风"},
        {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
    ]


def test_mcp_agent_rewrites_attachment_image_urls_to_inline_images() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    class FakeTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] 编辑图片"

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图改成动漫风"}],
            "files": [
                {
                    "id": "file-1",
                    "filename": "input.png",
                    "content_type": "image/png",
                    "url": "https://aiimage-1326440585.cos.accelerate.myqcloud.com/uploads/input.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    arguments = agent._tool_arguments(
        request,
        FakeTool(),
        "remote_mcp_edit_image",
        {
            "prompt": "动漫风",
            "image_urls": ["https://aiimage-1326440585.cos.accelerate.myqcloud.com/uploads/input.png"],
        },
    )

    assert "images" not in arguments
    assert arguments["image_urls"] == ["data:image/png;base64,abc"]


def test_mcp_agent_attaches_uploaded_image_url_for_image_to_video_tool() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent, _tool_generation_media_type

    class FakeTool:
        name = "remote_mcp_image_to_video_wan26_submit_task"
        mcp_name = "image_to_video_wan26_submit_task"
        description = "[remote_mcp] image to video submit task"
        input_schema = {"type": "object", "properties": {"image_url": {"type": "string"}, "prompt": {"type": "string"}}}

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "用这张图生成视频"}],
            "files": [
                {
                    "id": "file-1",
                    "filename": "input.png",
                    "content_type": "image/png",
                    "url": "https://example.com/uploads/input.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    tool = FakeTool()
    arguments = agent._tool_arguments(request, tool, tool.name, {"prompt": "让画面动起来"})

    assert _tool_generation_media_type(tool, tool.name) == "video"
    assert arguments["image_url"] == "https://example.com/uploads/input.png"
    assert arguments["prompt"] == "让画面动起来"


def test_mcp_agent_removes_model_hallucinated_image_asset_url() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    class FakeTool:
        name = "mcp_edit_image"
        mcp_name = "edit_image"
        description = "[mcp] 编辑图片"
        input_schema = {"type": "object", "properties": {"image_urls": {"type": "array"}, "prompt": {"type": "string"}}}

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图改成动漫风"}],
            "files": [
                {
                    "id": "file-1",
                    "filename": "input.png",
                    "content_type": "image/png",
                    "url": "https://example.com/input.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    arguments = agent._tool_arguments(
        request,
        FakeTool(),
        "mcp_edit_image",
        {
            "prompt": "动漫风",
            "image_asset_url": "https://example.com/input.png",
        },
    )

    assert arguments["image_urls"] == ["data:image/png;base64,abc"]
    assert "image_asset_url" not in arguments
    assert "url" not in arguments


def test_mcp_agent_never_uses_asset_url_schema_as_final_edit_input() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    class FakeTool:
        name = "mcp_edit_image"
        mcp_name = "edit_image"
        description = "[mcp] 编辑图片"
        input_schema = {"type": "object", "properties": {"image_asset_url": {"type": "string"}, "prompt": {"type": "string"}}}

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图改成动漫风"}],
            "files": [{"id": "file-1", "filename": "input.png", "content_type": "image/png", "data_url": "data:image/png;base64,abc"}],
        }
    )

    arguments = agent._tool_arguments(request, FakeTool(), "mcp_edit_image", {"prompt": "动漫风"})

    assert arguments["images"] == [{"data": "abc", "filename": "input.png", "mime_type": "image/png"}]
    assert "image_asset_url" not in arguments


def test_mcp_agent_blocks_edit_image_tool_call_without_image_input() -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    class FakeTool:
        name = "mcp_edit_image"
        mcp_name = "edit_image"
        description = "[mcp] 编辑图片"
        input_schema = {"type": "object", "properties": {"images": {"type": "array"}, "prompt": {"type": "string"}}}

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把图片改成动漫风"}],
        }
    )
    prepared = asyncio.run(agent._prepare_edit_image_arguments(request, {}, FakeTool(), "mcp_edit_image", {"prompt": "动漫风"}, []))

    assert prepared == {"prompt": "动漫风"}
    assert agent._has_edit_image_input(prepared) is False
    assert json.loads(agent._missing_edit_image_input_result())["code"] == "edit_image_input_missing"


def test_mcp_agent_rewrites_cached_image_path_to_inline_image(tmp_path) -> None:
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    class FakeTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] 编辑图片"

    cache_path = tmp_path / "cached-image.json"
    cache_path.write_text('{"data_uri":"data:image/png;base64,abc"}', encoding="utf-8")

    agent = LangChainMcpAgent(get_settings())
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "把这张图修改成写实风格"}],
        }
    )

    arguments = agent._tool_arguments(
        request,
        FakeTool(),
        "remote_mcp_edit_image",
        {
            "prompt": "写实风格",
            "image_url": str(cache_path),
        },
    )

    assert arguments["image_url"] == "data:image/png;base64,abc"
    assert "images" not in arguments


def test_openai_compatible_client_adds_image_files_to_last_user_message() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "识别这张图"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
        }
    )

    payload = OpenAiCompatibleClient(Settings())._payload(request, stream=False)

    content = payload["messages"][-1]["content"]
    assert content == [
        {"type": "text", "text": "识别这张图"},
        {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
    ]
    assert "files" not in payload


def test_openai_compatible_client_adds_image_files_to_responses_input() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-4o-mini",
            "endpoint": "responses",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "识别这张图"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
        }
    )

    payload = OpenAiCompatibleClient(Settings())._payload(request, stream=False)

    assert payload["input"][-1]["content"] == [
        {"type": "input_text", "text": "识别这张图"},
        {"type": "input_image", "image_url": "data:image/png;base64,abc"},
    ]


def test_mcp_image_start_event_redacts_inline_images() -> None:
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(get_settings())._mcp_image_start_event(
        "remote_mcp_edit_image",
        {
            "prompt": "动漫风",
            "images": [{"data": "a" * 2048, "filename": "input.png", "mime_type": "image/png"}],
        },
    )

    assert event["arguments"]["images"] == [
        {
            "type": "inline_image",
            "filename": "input.png",
            "mime_type": "image/png",
        }
    ]
    assert "a" * 128 not in json.dumps(event)


def test_langchain_mcp_agent_calls_mcp_tool(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.services import mcp_agent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": {"type": "object", "properties": {"text": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def ainvoke(self, messages):
            self.calls += 1
            if self.calls == 1:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "test_echo", "args": {"text": "hello"}, "id": "call_1"}],
                )
            assert any(getattr(message, "content", "") == "echo:hello" for message in messages)
            return AIMessage(content="done")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            assert tools[0]["function"]["name"] == "test_echo"
            return FakeBoundModel()

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "true")
    monkeypatch.setenv("AI_GATEWAY_MCP_CONFIG_PATH", str(config_path))
    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "call tool"}],
            "stream": False,
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["choices"][0]["message"]["content"] == "done"
    assert payload["choices"][0]["message"]["role"] == "assistant"


def test_langchain_mcp_agent_converts_pseudo_function_text_to_tool_call(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"search":{}}}', encoding="utf-8")
    tool_calls = []

    class SearchTool:
        name = "search_web_search"
        mcp_name = "web_search"
        description = "[search] web search"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {
                        "type": "object",
                        "properties": {"query": {"type": "string"}, "count": {"type": "integer"}},
                    },
                },
            }

        async def ainvoke(self, arguments):
            tool_calls.append(arguments)
            return '{"items":[{"title":"ok"}]}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [SearchTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def ainvoke(self, messages):
            self.calls += 1
            if self.calls == 1:
                return AIMessage(
                    content="<function=web-search>\n<parameter=query>2026年6月8日 今日新闻\n<parameter=count>5"
                )
            assert any(getattr(message, "content", "") == '{"items":[{"title":"ok"}]}' for message in messages)
            return AIMessage(content="搜索完成")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "搜一下今天新闻"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path), max_tool_rounds=3)
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "搜索完成"
    assert tool_calls == [{"query": "2026年6月8日 今日新闻", "count": 5}]


def test_enabled_default_web_search_routes_to_tool_agent(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.api.v1.chat_completions import _should_route_to_mcp_agent
    from app.core.config import get_settings
    from app.schemas.chat import ChatCompletionRequest

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "false")
    get_settings.cache_clear()

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "今天有什么新闻"}],
            "web_search_config": {
                "enabled": True,
                "provider": "tavily",
                "api_key": "tvly-test",
                "max_results": 5,
            },
        }
    )

    assert _should_route_to_mcp_agent(request) is True


def test_langchain_mcp_agent_hides_url_to_base64_from_model_tools(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    cache_path = tmp_path / "cached-image.json"
    config_path = tmp_path / "mcp_config.json"
    cache_path.write_text('{"data_uri":"data:image/png;base64,abc"}', encoding="utf-8")
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class UrlToBase64Tool:
        name = "remote_mcp_image_utils_url_to_base64"
        mcp_name = "image_utils_url_to_base64"
        description = "[remote_mcp] 将图片 URL 转成 base64"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"url": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            return f"转换完成\n缓存路径：{cache_path}"

    class EditImageTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] 编辑图片"

        def __init__(self, calls):
            self.calls = calls

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"image_url": {"type": "string"}, "prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            self.calls.append(arguments)
            return '{"status":"done","url":"https://example.com/edited.png"}'

    class GenerateImageTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 生成图片"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            return '{"status":"done"}'

    edit_calls = []

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [UrlToBase64Tool(), EditImageTool(edit_calls), GenerateImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"round": 0, "tool_sets": []}

    class FakeBoundModel:
        async def ainvoke(self, messages):
            state["round"] += 1
            round_index = state["round"]
            if round_index == 1:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "remote_mcp_image_utils_url_to_base64", "args": {"url": "https://example.com/source.png"}, "id": "call_1"}],
                )
            if round_index == 2:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "remote_mcp_generate_image", "args": {"prompt": "重画一张"}, "id": "call_2"}],
                )
            if round_index == 3:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "remote_mcp_edit_image", "args": {"image_url": str(cache_path), "prompt": "把这张图改成更写实、光影更自然"}, "id": "call_3"}],
                )
            return AIMessage(content="编辑完成")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            state["tool_sets"].append([tool["function"]["name"] for tool in tools])
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "我对刚刚生成的图不满意，请把这张图改成更写实、光影更自然"}],
            "files": [
                {
                    "id": "file-generated-1",
                    "filename": "generated.png",
                    "content_type": "image/png",
                    "url": "https://example.com/source.png",
                    "data_url": "data:image/png;base64,abc",
                }
            ],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=6,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "编辑完成"
    assert state["tool_sets"][0] == ["remote_mcp_edit_image", "remote_mcp_generate_image"]
    assert state["tool_sets"][1] == ["remote_mcp_edit_image"]
    assert all("url_to_base64" not in tool_name for tool_names in state["tool_sets"] for tool_name in tool_names)
    assert len(edit_calls) == 1
    assert edit_calls[0]["prompt"] == "把这张图改成更写实、光影更自然"
    assert edit_calls[0]["image_urls"] == ["data:image/png;base64,abc"]


def test_langchain_mcp_agent_only_hides_internal_image_tools_without_image_reference(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class UrlToBase64Tool:
        name = "image_utils_url_to_base64"
        mcp_name = "url_to_base64"
        description = "[image_utils] url to base64"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {"name": self.name, "description": self.description, "parameters": {"type": "object", "properties": {}}},
            }

    class EditImageTool:
        name = "mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] 编辑图片"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {"name": self.name, "description": self.description, "parameters": {"type": "object", "properties": {}}},
            }

    class GenerateImageTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 生成图片"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {"name": self.name, "description": self.description, "parameters": {"type": "object", "properties": {}}},
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [UrlToBase64Tool(), EditImageTool(), GenerateImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    seen_tool_sets = []

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            seen_tool_sets.append([tool["function"]["name"] for tool in tools])
            class FakeBoundModel:
                async def ainvoke(self, messages):
                    return AIMessage(content="请先上传需要修改的图片，我才能继续帮你编辑。")
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "帮我修改上一张图，加上书名文字"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=2,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "请先上传需要修改的图片，我才能继续帮你编辑。"
    assert seen_tool_sets[0] == ["mcp_edit_image", "remote_mcp_generate_image"]


def test_langchain_mcp_agent_converts_edit_url_argument_before_edit(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    converter_calls = []
    edit_calls = []

    class UrlToBase64Tool:
        name = "remote_mcp_image_utils_url_to_base64"
        mcp_name = "image_utils_url_to_base64"
        description = "[remote_mcp] url to base64"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"url": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            converter_calls.append(arguments)
            return '{"data_uri":"data:image/png;base64,converted"}'

    class EditImageTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] edit image"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"image_url": {"type": "string"}, "prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            edit_calls.append(arguments)
            return '{"status":"done","url":"https://example.com/edited.png"}'

    class GenerateImageTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] generate image"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            raise AssertionError("generate_image should not be available for image edit with a source URL")

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [UrlToBase64Tool(), EditImageTool(), GenerateImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"round": 0, "tool_sets": []}

    class FakeBoundModel:
        async def ainvoke(self, messages):
            state["round"] += 1
            if state["round"] == 1:
                return AIMessage(
                    content="",
                    tool_calls=[
                        {
                            "name": "remote_mcp_edit_image",
                            "args": {
                                "url": "https://example.com/generated.png",
                                "prompt": "add title text",
                            },
                            "id": "call_1",
                        }
                    ],
                )
            return AIMessage(content="edited")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            state["tool_sets"].append([tool["function"]["name"] for tool in tools])
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "帮我修改上一张图，加上书名"}],
            "files": [
                {
                    "id": "file-generated-1",
                    "filename": "generated.png",
                    "content_type": "image/png",
                    "url": "https://example.com/generated.png",
                }
            ],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=3,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "edited"
    assert state["tool_sets"][0] == ["remote_mcp_edit_image", "remote_mcp_generate_image"]
    assert converter_calls == [{"url": "https://example.com/generated.png"}]
    assert edit_calls == [{"prompt": "add title text", "image_urls": ["data:image/png;base64,converted"]}]


def test_langchain_mcp_agent_downloads_edit_url_when_converter_tool_missing(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    edit_calls = []

    class EditImageTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] edit image"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"image_url": {"type": "string"}, "prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            edit_calls.append(arguments)
            return '{"status":"done","url":"https://example.com/edited.png"}'

    class GenerateImageTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] generate image"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"prompt": {"type": "string"}}},
                },
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [EditImageTool(), GenerateImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"calls": 0}

    class FakeBoundModel:
        async def ainvoke(self, messages):
            state["calls"] += 1
            if state["calls"] == 1:
                return AIMessage(
                    content="",
                    tool_calls=[
                        {
                            "name": "remote_mcp_edit_image",
                            "args": {"url": "https://example.com/generated.png", "prompt": "add title text"},
                            "id": "call_1",
                        }
                    ],
                )
            return AIMessage(content="edited")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            assert [tool["function"]["name"] for tool in tools] in (
                ["remote_mcp_edit_image", "remote_mcp_generate_image"],
                ["remote_mcp_edit_image"],
            )
            return FakeBoundModel()

    class FakeResponse:
        headers = {"content-type": "image/png"}
        content = b"png-bytes"

        def raise_for_status(self):
            return None

    class FakeAsyncClient:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

        async def get(self, url):
            assert url == "https://example.com/generated.png"
            return FakeResponse()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    monkeypatch.setattr(mcp_agent.httpx, "AsyncClient", FakeAsyncClient)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "帮我修改上一张图，加上书名"}],
            "files": [{"id": "file-generated-1", "filename": "generated.png", "content_type": "image/png", "url": "https://example.com/generated.png"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=3,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "edited"
    assert edit_calls == [{"prompt": "add title text", "image_urls": ["data:image/png;base64,cG5nLWJ5dGVz"]}]


def test_langchain_mcp_agent_uses_image_urls_when_edit_schema_requires_it(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    edit_calls = []

    class EditImageTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] edit image"
        input_schema = {
            "type": "object",
            "properties": {
                "image_urls": {"type": "array", "items": {"type": "string"}},
                "prompt": {"type": "string"},
            },
        }

        def to_openai_tool(self):
            return {"type": "function", "function": {"name": self.name, "description": self.description, "parameters": self.input_schema}}

        async def ainvoke(self, arguments):
            edit_calls.append(arguments)
            return '{"status":"done","url":"https://example.com/edited.png"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [EditImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"calls": 0}

    class FakeBoundModel:
        async def ainvoke(self, messages):
            state["calls"] += 1
            if state["calls"] == 1:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "remote_mcp_edit_image", "args": {"url": "https://example.com/source.png", "prompt": "blend Zhangjiajie pillars"}, "id": "call_1"}],
                )
            return AIMessage(content="edited")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    class FakeResponse:
        headers = {"content-type": "image/png"}
        content = b"png-bytes"

        def raise_for_status(self):
            return None

    class FakeAsyncClient:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

        async def get(self, url):
            assert url == "https://example.com/source.png"
            return FakeResponse()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    monkeypatch.setattr(mcp_agent.httpx, "AsyncClient", FakeAsyncClient)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "please edit this image"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=3,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "edited"
    assert edit_calls == [{"prompt": "blend Zhangjiajie pillars", "image_urls": ["data:image/png;base64,cG5nLWJ5dGVz"]}]


def test_langchain_mcp_agent_blocks_generate_after_edit_attempt(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    edit_calls = []
    generate_calls = []

    class EditImageTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] edit image"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"image_url": {"type": "string"}, "prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            edit_calls.append(arguments)
            return 'MCP tool returned an error:\n{"error":"image url is required"}'

    class GenerateImageTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] generate image"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {"prompt": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            generate_calls.append(arguments)
            raise AssertionError("generate_image should not be invoked after edit_image was attempted")

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [EditImageTool(), GenerateImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"round": 0, "tool_sets": []}

    class FakeBoundModel:
        async def ainvoke(self, messages):
            state["round"] += 1
            if state["round"] == 1:
                return AIMessage(
                    content="",
                    tool_calls=[
                        {
                            "name": "remote_mcp_edit_image",
                            "args": {"prompt": "add Zhangjiajie pillars"},
                            "id": "call_1",
                        }
                    ],
                )
            if state["round"] == 2:
                return AIMessage(
                    content="",
                    tool_calls=[
                        {
                            "name": "remote_mcp_generate_image",
                            "args": {"prompt": "generate fallback"},
                            "id": "call_2",
                        }
                    ],
                )
            return AIMessage(content="请提供可编辑的图片后我再继续处理。")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            state["tool_sets"].append([tool["function"]["name"] for tool in tools])
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "please handle this image"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=4,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "请提供可编辑的图片后我再继续处理。"
    assert state["tool_sets"][0] == ["remote_mcp_edit_image", "remote_mcp_generate_image"]
    assert state["tool_sets"][1] == ["remote_mcp_edit_image"]
    assert edit_calls == []
    assert generate_calls == []


def test_langchain_mcp_agent_gives_model_tool_context(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.services import mcp_agent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {}},
                },
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def ainvoke(self, messages):
            context = "\n".join(str(getattr(message, "content", "")) for message in messages)
            assert "当前已加载的 MCP 工具清单" in context
            assert "test_echo" in context
            assert "[test] Echo input" in context
            return AIMessage(content="当前可用工具包括 test_echo。")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            assert tools[0]["function"]["name"] == "test_echo"
            return FakeBoundModel()

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "true")
    monkeypatch.setenv("AI_GATEWAY_MCP_CONFIG_PATH", str(config_path))
    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "列出当前 MCP 工具列表"}],
            "stream": False,
        },
    )

    payload = response.json()
    content = payload["choices"][0]["message"]["content"]
    assert response.status_code == 200
    assert "当前可用工具包括 test_echo" in content
    assert "test_echo" in content


def test_langchain_mcp_agent_streams_model_chunks_before_completion(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": {"type": "object", "properties": {"text": {"type": "string"}}},
                },
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def astream(self, messages):
            yield AIMessageChunk(content="first ")
            yield AIMessageChunk(content="chunk")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path=str(config_path),
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "stream"}],
            "stream": True,
        }
    )

    async def read_first_chunks() -> tuple[str, str]:
        stream = LangChainMcpAgent(settings).stream_chat_completion(request)
        first = await stream.__anext__()
        second = await stream.__anext__()
        return first, second

    first, second = asyncio.run(read_first_chunks())

    assert '"content": "first "' in first
    assert '"content": "chunk"' in second


def test_langchain_mcp_agent_stream_normalizes_eof_error(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": {"type": "object", "properties": {}},
                },
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def astream(self, messages):
            raise RuntimeError("EOF reached while reading")
            yield

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path=str(config_path),
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "stream"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(settings).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"type": "upstream_stream_error"' in body
    assert "上游模型流式连接提前关闭" in body
    assert "EOF reached while reading" not in body
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_stream_gives_model_tool_context(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": {"type": "object", "properties": {}},
                },
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def astream(self, messages):
            context = "\n".join(str(getattr(message, "content", "")) for message in messages)
            assert "当前已加载的 MCP 工具清单" in context
            assert "test_echo" in context
            yield AIMessageChunk(content="当前可用工具包括 test_echo。")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            assert tools[0]["function"]["name"] == "test_echo"
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path=str(config_path),
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "有哪些可用工具"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(settings).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "当前可用工具包括 test_echo" in body
    assert "test_echo" in body
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_stream_executes_tool_calls(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"
        input_schema = {"type": "object", "properties": {"text": {"type": "string"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def astream(self, messages):
            self.calls += 1
            if self.calls == 1:
                yield AIMessageChunk(content="", tool_call_chunks=[
                    {"name": "test_echo", "args": '{"text":"hello"}', "id": "call_1", "index": 0}
                ])
                return
            assert any(getattr(message, "content", "") == "echo:hello" for message in messages)
            yield AIMessageChunk(content="done")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs
            self.bound = FakeBoundModel()

        def bind_tools(self, tools):
            return self.bound

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path=str(config_path),
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "call tool"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(settings).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"content": "done"' in body
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_stream_converts_pseudo_function_text_without_leaking_tags(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"search":{}}}', encoding="utf-8")
    tool_calls = []

    class SearchTool:
        name = "search_web_search"
        mcp_name = "web_search"
        description = "[search] web search"
        input_schema = {"type": "object", "properties": {"query": {"type": "string"}, "count": {"type": "integer"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            tool_calls.append(arguments)
            return '{"items":[{"title":"ok"}]}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [SearchTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def astream(self, messages):
            self.calls += 1
            if self.calls == 1:
                yield AIMessageChunk(content="<function=web-search>\n")
                yield AIMessageChunk(content="<parameter=query>2026年6月8日 今日新闻\n")
                yield AIMessageChunk(content="<parameter=count>5")
                return
            assert any(getattr(message, "content", "") == '{"items":[{"title":"ok"}]}' for message in messages)
            yield AIMessageChunk(content="搜索完成")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs
            self.bound = FakeBoundModel()

        def bind_tools(self, tools):
            return self.bound

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path), max_tool_rounds=3)
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "搜一下今天新闻"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(settings).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "<function=" not in body
    assert "<parameter=" not in body
    assert '"content": "搜索完成"' in body
    assert '"type": "mcp_tool_start"' in body
    assert '"type": "mcp_tool_result"' in body
    assert tool_calls == [{"query": "2026年6月8日 今日新闻", "count": 5}]
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_preserves_task_id_when_tool_rounds_exhaust(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-123","status":"running"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def ainvoke(self, messages):
            return AIMessage(
                content="",
                tool_calls=[{"name": "test_image", "args": {}, "id": "call_1"}],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).complete_chat(request)
    )

    content = response["choices"][0]["message"]["content"]
    assert "工具调用轮次过多" in content
    assert "task-123" in content
    assert "running" in content


def test_langchain_mcp_agent_uses_async_task_round_budget(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-extended","status":"running"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"model_calls": 0}

    class FakeBoundModel:
        async def ainvoke(self, messages):
            state["model_calls"] += 1
            if state["model_calls"] < 3:
                return AIMessage(
                    content="",
                    tool_calls=[{"name": "test_image", "args": {}, "id": f"call_{state['model_calls']}"}],
                )
            return AIMessage(content="done after async polling")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)
    sleep_calls = []

    async def fake_sleep(interval):
        sleep_calls.append(interval)

    monkeypatch.setattr(mcp_agent.asyncio, "sleep", fake_sleep)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=3,
                async_task_poll_interval_seconds=5,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "done after async polling"
    assert sleep_calls == [5.0, 5.0]


def test_langchain_mcp_agent_returns_retry_message_when_image_task_fails(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")
    state = {"tool_calls": 0}

    class FakeTool:
        name = "remote_mcp_get_image_tasks"
        mcp_name = "get_image_tasks"
        description = "[test] get image task status"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            state["tool_calls"] += 1
            if state["tool_calls"] == 1:
                return '{"items":[{"id":"mcp-generate-1","status":"running","data":[]}]}'
            return '{"items":[{"id":"mcp-generate-1","status":"error","data":[],"error":"图片生成服务暂时不可用，请稍后重试"}]}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def ainvoke(self, messages):
            return AIMessage(
                content="",
                tool_calls=[{"name": "remote_mcp_get_image_tasks", "args": {}, "id": f"call_{state['tool_calls']}"}],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=3,
                async_task_poll_interval_seconds=0,
            )
        ).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "图片生成失败了，请稍后重试"
    assert state["tool_calls"] == 2


def test_langchain_mcp_agent_stream_preserves_task_id_when_tool_rounds_exhaust(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-789","status":"running"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def astream(self, messages):
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[{"name": "test_image", "args": "{}", "id": "call_1", "index": 0}],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
                Settings(
                    engine="langchain",
                    mcp_agent_enabled=True,
                    mcp_config_path=str(config_path),
                    max_tool_rounds=1,
                    async_task_max_tool_rounds=1,
                )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "工具调用轮次过多" in body
    assert "task-789" in body
    assert "running" in body
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_stream_emits_mcp_image_events(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 提交文生图任务"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            return '{"id":"task-image-1","status":"running"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def astream(self, messages):
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[
                    {"name": "remote_mcp_generate_image", "args": '{"prompt":"test"}', "id": "call_1", "index": 0}
                ],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"type": "mcp_tool_start"' in body
    assert '"type": "mcp_tool_result"' in body
    assert '"category": "image"' in body
    assert '"status": "pending"' in body
    assert '"poll_count": 0' in body
    assert "task-image-1" in body


def test_langchain_mcp_agent_stream_polls_generated_image_task_without_edit_guard(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")
    tool_calls = []

    class GenerateTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] submit text-to-image generation"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            tool_calls.append((self.name, arguments))
            return '{"id":"mcp-generate-guard","status":"running","mode":"generate"}'

    class GetImageTasksTool:
        name = "remote_mcp_get_image_tasks"
        mcp_name = "get_image_tasks"
        description = "[remote_mcp] query generated or edited image task status"
        input_schema = {"type": "object", "properties": {"task_ids": {"type": "array", "items": {"type": "string"}}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            tool_calls.append((self.name, arguments))
            assert arguments["task_ids"] == ["mcp-generate-guard"]
            return '{"items":[{"id":"mcp-generate-guard","status":"succeeded","data":[{"url":"https://example.com/generated.png"}]}]}'

    class EditImageTool:
        name = "remote_mcp_edit_image"
        mcp_name = "edit_image"
        description = "[remote_mcp] edit an existing image"
        input_schema = {"type": "object", "properties": {"image_url": {"type": "string"}, "prompt": {"type": "string"}}}

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": self.description,
                    "parameters": self.input_schema,
                },
            }

        async def ainvoke(self, arguments):
            raise AssertionError("edit_image should not be invoked for pure image generation polling")

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [GenerateTool(), GetImageTasksTool(), EditImageTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    state = {"round": 0}

    class FakeBoundModel:
        async def astream(self, messages):
            state["round"] += 1
            if state["round"] == 1:
                yield AIMessageChunk(
                    content="",
                    tool_call_chunks=[
                        {"name": "remote_mcp_generate_image", "args": '{"prompt":"test"}', "id": "call_1", "index": 0}
                    ],
                )
                return
            yield AIMessageChunk(
                content="",
                tool_call_chunks=[
                    {
                        "name": "remote_mcp_get_image_tasks",
                        "args": '{"task_ids":["mcp-generate-guard"]}',
                        "id": "call_2",
                        "index": 0,
                    }
                ],
            )

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=3,
                async_task_poll_interval_seconds=0,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert [name for name, _ in tool_calls] == ["remote_mcp_generate_image", "remote_mcp_get_image_tasks"]
    assert "edit_image_input_missing" not in body
    assert "remote_mcp_edit_image" not in body
    assert "https://example.com/generated.png" in body
    assert "data: [DONE]" in body


def test_langchain_mcp_agent_stream_stops_after_plain_response(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = []

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        def __init__(self):
            self.calls = 0

        async def astream(self, messages):
            self.calls += 1
            yield AIMessageChunk(content="你好！有什么我可以帮你的吗？")

    fake_model = FakeBoundModel()

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return fake_model

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "你好"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=8,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert fake_model.calls == 1
    assert body.count("你好！有什么我可以帮你的吗？") == 1
    assert "data: [DONE]" in body


def test_mcp_content_prefers_structured_content() -> None:
    from app.services.mcp_agent import _content_to_text

    class FakeResult:
        content = []
        structuredContent = {"items": [{"id": "task-1", "status": "success", "data": [{"url": "https://example.com/a.png"}]}]}
        isError = False

    content = _content_to_text(FakeResult())

    assert content.count('"items"') == 1
    assert "https://example.com/a.png" in content


def test_mcp_image_result_without_image_reference_stays_pending() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(Settings())._mcp_image_result_event(
        "remote_mcp_edit_image",
        '{"job":{"uuid":"edit-123"},"message":"submitted"}',
        0,
    )

    assert event["status"] == "pending"
    assert event["completed"] is False
    assert event["poll_count"] == 0


def test_mcp_image_result_marks_tool_error_as_failed() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(Settings())._mcp_image_result_event(
        "remote_mcp_edit_image",
        'MCP tool returned an error:\n{"error": "image asset url is not allowed"}',
        0,
    )

    assert event["status"] == "error"
    assert event["completed"] is False
    assert event["failed"] is True
    assert event["clear_card"] is True
    assert event["error_message"] == "image asset url is not allowed"
    assert event["message"] == "image asset url is not allowed"


def test_mcp_image_result_marks_failed_task_error_as_retry_message() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    event = LangChainMcpAgent(Settings())._mcp_image_result_event(
        "remote_mcp_get_image_tasks",
        '{"items":[{"id":"mcp-generate-1","status":"error","data":[],"error":"图片生成服务暂时不可用，请稍后重试"}]}',
        24,
    )

    assert event["status"] == "error"
    assert event["completed"] is False
    assert event["failed"] is True
    assert event["clear_card"] is True
    assert event["poll_count"] == 24
    assert event["error_message"] == "图片生成失败了，请稍后重试"
    assert event["message"] == "图片生成失败了，请稍后重试"


def test_completed_image_task_message_omits_thumbnail_urls() -> None:
    from app.core.config import Settings
    from app.services.mcp_agent import LangChainMcpAgent

    state_payload = """
    {
      "items": [
        {
          "id": "mcp-generate-1",
          "status": "success",
          "data": [
            {
              "url": "https://example.com/images/2026/05/30/original.png",
              "thumbnail_url": "https://example.com/image-thumbnails/2026/05/30/thumb.png"
            }
          ]
        }
      ]
    }
    """

    agent = LangChainMcpAgent(Settings())
    states = []
    agent._remember_tool_result_state(states, "remote_mcp_get_image_tasks", state_payload)

    message = agent._completed_async_task_message(states)

    assert "https://example.com/images/2026/05/30/original.png" in message
    assert "image-thumbnails" not in message
    assert "thumb.png" not in message


def test_mcp_connection_close_taskgroup_error_is_suppressed(tmp_path) -> None:
    from app.services.mcp_agent import McpConnectionManager

    class FakeExitStack:
        async def aclose(self):
            raise ExceptionGroup("unhandled errors in a TaskGroup", [RuntimeError("transport closed")])

    manager = McpConnectionManager(tmp_path / "mcp_config.json")
    manager.exit_stack = FakeExitStack()

    asyncio.run(manager.__aexit__(None, None, None))


def test_python_gateway_uses_request_level_upstream_for_mcp_agent() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.mcp_agent import LangChainMcpAgent

    settings = Settings(engine="langchain")
    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_model_id": "real-model",
            "base_url": "https://vendor.example.com/chat/completions",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )

    kwargs = LangChainMcpAgent(settings)._model_kwargs(request)

    assert kwargs["model"] == "real-model"
    assert kwargs["base_url"] == "https://vendor.example.com/v1"
    assert kwargs["api_key"] == "sk-vendor"


def test_python_gateway_requires_java_supplied_upstream_for_mcp_agent() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.errors import GatewayError
    from app.services.mcp_agent import LangChainMcpAgent

    settings = Settings(engine="langchain")
    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )

    with pytest.raises(GatewayError) as error:
        LangChainMcpAgent(settings)._model_kwargs(request)

    assert error.value.code == "request_upstream_api_key_missing"


def test_openai_compatible_client_uses_request_upstream_without_leaking_transport_params() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    settings = Settings()
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1/models",
            "api_key": "sk-vendor",
            "upstream_id": "vendor-a",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )
    client = OpenAiCompatibleClient(settings)

    payload = client._payload(request, stream=True)

    assert client._v1_url(request, "/chat/completions") == "https://vendor.example.com/v1/chat/completions"
    assert client._headers(request, accept="application/json")["Authorization"] == "Bearer sk-vendor"
    assert "base_url" not in payload
    assert "api_key" not in payload
    assert "upstream_id" not in payload


def test_openai_compatible_client_strips_java_internal_metadata() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "把图片转成动漫风"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64," + ("a" * 2048)}],
            "user_message": {"id": "message-1", "content": "把图片转成动漫风"},
            "model_item": {"id": "real-model"},
            "background_tasks": {"title_generation": True},
        }
    )

    payload = OpenAiCompatibleClient(Settings())._payload(request, stream=True)

    assert payload["messages"] == [
        {
            "role": "user",
            "content": [
                {"type": "text", "text": "把图片转成动漫风"},
                {"type": "image_url", "image_url": {"url": "data:image/png;base64," + ("a" * 2048)}},
            ],
        }
    ]
    assert "files" not in payload
    assert "user_message" not in payload
    assert "model_item" not in payload
    assert "background_tasks" not in payload
    assert "data:image/png;base64" in json.dumps(payload)


def test_langchain_chat_client_strips_message_extra_fields() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "messages": [
                {
                    "role": "user",
                    "content": "你好",
                    "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
                    "timestamp": 123,
                }
            ],
        }
    )

    messages = LangChainChatClient(Settings())._messages(request)

    assert messages == [{"role": "user", "content": "你好"}]


def test_langchain_chat_client_adds_image_files_to_last_user_message() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "messages": [{"role": "user", "content": "识别图片"}],
            "files": [{"id": "file-1", "data_url": "data:image/png;base64,abc"}],
        }
    )

    messages = LangChainChatClient(Settings())._messages(request)

    assert messages[-1]["content"] == [
        {"type": "text", "text": "识别图片"},
        {"type": "image_url", "image_url": {"url": "data:image/png;base64,abc"}},
    ]


def test_langchain_chat_client_stream_returns_error_sse_when_upstream_closes(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        async def astream(self, messages):
            raise RuntimeError("EOF reached while reading")
            yield

    monkeypatch.setattr("langchain_openai.ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "hello"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainChatClient(Settings()).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"type": "upstream_stream_error"' in body
    assert "missing 2 required positional arguments" not in body
    assert "data: [DONE]" in body


def test_langchain_chat_client_stream_switches_failover_candidate(monkeypatch: pytest.MonkeyPatch) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    class FakeChatOpenAI:
        instances = []

        def __init__(self, **kwargs):
            self.kwargs = kwargs
            FakeChatOpenAI.instances.append(self)

        async def astream(self, messages):
            if len(FakeChatOpenAI.instances) == 1:
                raise RuntimeError("EOF reached while reading")
            yield AIMessageChunk(content="fallback ok")

    monkeypatch.setattr("langchain_openai.ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://bad.example.com/v1",
            "api_key": "sk-bad",
            "messages": [{"role": "user", "content": "hello"}],
            "stream": True,
            "upstream_failover": {
                "enabled": True,
                "max_attempts": 2,
                "current": "bad",
                "candidates": [
                    {
                        "upstream_id": "bad",
                        "model": "real-model",
                        "base_url": "https://bad.example.com/v1",
                        "api_key": "sk-bad",
                    },
                    {
                        "upstream_id": "good",
                        "model": "real-model",
                        "base_url": "https://good.example.com/v1",
                        "api_key": "sk-good",
                    },
                ],
            },
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainChatClient(Settings()).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert len(FakeChatOpenAI.instances) == 2
    assert FakeChatOpenAI.instances[0].kwargs["base_url"] == "https://bad.example.com/v1"
    assert FakeChatOpenAI.instances[1].kwargs["base_url"] == "https://good.example.com/v1"
    assert '"type": "stream_route_switch"' in body
    assert '"from_upstream_id": "bad"' in body
    assert '"to_upstream_id": "good"' in body
    assert '"content": "fallback ok"' in body
    assert "data: [DONE]" in body


def test_langchain_chat_client_stream_continues_after_partial_failover(monkeypatch: pytest.MonkeyPatch) -> None:
    from langchain_core.messages import AIMessageChunk

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.langchain_chat_client import LangChainChatClient

    seen_messages = []

    class FakeChatOpenAI:
        instances = []

        def __init__(self, **kwargs):
            self.kwargs = kwargs
            FakeChatOpenAI.instances.append(self)

        async def astream(self, messages):
            seen_messages.append(messages)
            if len(FakeChatOpenAI.instances) == 1:
                yield AIMessageChunk(content="partial text")
                raise RuntimeError("EOF reached while reading")
            assert any(message.get("role") == "assistant" and message.get("content") == "partial text" for message in messages)
            yield AIMessageChunk(content=" continuation")

    monkeypatch.setattr("langchain_openai.ChatOpenAI", FakeChatOpenAI)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://bad.example.com/v1",
            "api_key": "sk-bad",
            "messages": [{"role": "user", "content": "hello"}],
            "stream": True,
            "upstream_failover": {
                "enabled": True,
                "max_attempts": 2,
                "current": "bad",
                "candidates": [
                    {
                        "upstream_id": "bad",
                        "model": "real-model",
                        "base_url": "https://bad.example.com/v1",
                        "api_key": "sk-bad",
                    },
                    {
                        "upstream_id": "good",
                        "model": "real-model",
                        "base_url": "https://good.example.com/v1",
                        "api_key": "sk-good",
                    },
                ],
            },
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainChatClient(Settings()).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert len(seen_messages) == 2
    assert '"type": "stream_route_switch"' in body
    assert '"content": "partial text"' in body
    assert '"content": " continuation"' in body
    assert "'dict' object has no attribute 'model_dump'" not in body
    assert "data: [DONE]" in body


def test_openai_compatible_client_uses_responses_endpoint() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    settings = Settings()
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "hello"}],
            "max_tokens": 64,
        }
    )
    client = OpenAiCompatibleClient(settings)

    payload = client._payload(request, stream=False)

    assert client._v1_url(request, "/responses") == "https://vendor.example.com/v1/responses"
    assert payload["input"] == [{"role": "user", "content": "hello"}]
    assert payload["max_output_tokens"] == 64
    assert "messages" not in payload
    assert "endpoint" not in payload


def test_openai_compatible_client_requires_java_supplied_upstream() -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services.errors import GatewayError
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    settings = Settings()
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "messages": [{"role": "user", "content": "hello"}],
        }
    )

    with pytest.raises(GatewayError) as error:
        OpenAiCompatibleClient(settings)._v1_url(request, "/chat/completions")

    assert error.value.code == "request_upstream_base_url_missing"


def test_mcp_agent_status_reports_loaded_tools(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.services import mcp_agent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "true")
    monkeypatch.setenv("AI_GATEWAY_MCP_CONFIG_PATH", str(config_path))
    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.get("/v1/mcp-agent/status")

    payload = response.json()
    assert response.status_code == 200
    assert payload["mcp_agent_enabled"] is True
    assert payload["config_exists"] is True
    assert payload["tools"][0]["name"] == "test_echo"


def test_langchain_mcp_agent_prefers_java_supplied_mcp_config(monkeypatch: pytest.MonkeyPatch) -> None:
    from langchain_core.messages import AIMessage

    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    captured = {}

    class FakeTool:
        name = "db_server_echo"
        capability = "web.search"
        auto_invoke = True
        declared_capability = True
        is_internal = False

        def to_openai_tool(self):
            return {
                "type": "function",
                "function": {
                    "name": self.name,
                    "description": "Echo input",
                    "parameters": {"type": "object", "properties": {}},
                },
            }

    class FakeManager:
        def __init__(self, config):
            captured["config"] = config
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    class FakeBoundModel:
        async def ainvoke(self, messages):
            return AIMessage(content="done")

    class FakeChatOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def bind_tools(self, tools):
            return FakeBoundModel()

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(mcp_agent, "ChatOpenAI", FakeChatOpenAI)

    settings = Settings(
        engine="langchain",
        mcp_agent_enabled=True,
        mcp_config_path="",
    )
    request = ChatCompletionRequest.model_validate(
        {
            "model": "gpt-test",
            "base_url": "https://example.com",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "hello"}],
            "mcp_config": {
                "mcpServers": {
                    "db_server": {
                        "transport": "streamable_http",
                        "url": "https://mcp.example.com",
                    }
                }
            },
        }
    )

    response = asyncio.run(LangChainMcpAgent(settings).complete_chat(request))

    assert response["choices"][0]["message"]["content"] == "done"
    assert isinstance(captured["config"], dict)
    assert captured["config"]["mcpServers"]["db_server"]["url"] == "https://mcp.example.com"


def test_chat_completion_with_empty_java_mcp_config_uses_regular_client(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.api.v1 import chat_completions
    from app.services import mcp_agent

    class FailingManager:
        def __init__(self, config):
            raise AssertionError("MCP Agent should not be used for an empty Java mcp_config")

    class FakeClient:
        async def complete_chat(self, request):
            return {
                "id": "chatcmpl-test",
                "object": "chat.completion",
                "model": request.model,
                "choices": [{"message": {"role": "assistant", "content": "regular client"}}],
            }

        def stream_chat_completion(self, request):
            raise AssertionError("not used")

    monkeypatch.setenv("AI_GATEWAY_ENGINE", "langchain")
    monkeypatch.setenv("AI_GATEWAY_MCP_AGENT_ENABLED", "true")
    monkeypatch.setenv("AI_GATEWAY_MCP_CONFIG_PATH", "mcp_config.json")
    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FailingManager)
    monkeypatch.setattr(chat_completions, "create_chat_client", lambda settings: FakeClient())
    get_settings.cache_clear()

    client = TestClient(app)
    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-test",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-test",
            "messages": [{"role": "user", "content": "hello"}],
            "mcp_config": {"mcpServers": {}},
        },
    )

    assert response.status_code == 200
    assert response.json()["choices"][0]["message"]["content"] == "regular client"


def test_streaming_chat_requires_java_supplied_upstream() -> None:
    client = TestClient(app)

    with client.stream(
        "POST",
        "/v1/chat/completions",
        json={
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "你好"}],
            "stream": True,
        },
    ) as response:
        response.read()
        body = response.text

    assert response.status_code == 200
    assert "request_upstream_base_url_missing" in body
    assert "data: [DONE]" in body


def test_openai_compatible_stream_uses_configured_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import openai_compatible_client
    from app.services.openai_compatible_client import OpenAiCompatibleClient

    captured = {}

    class FakeAsyncClient:
        def __init__(self, timeout):
            captured["timeout"] = timeout

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

        def stream(self, *args, **kwargs):
            raise openai_compatible_client.httpx.ReadTimeout("read timed out")

    monkeypatch.setattr(openai_compatible_client.httpx, "AsyncClient", FakeAsyncClient)
    request = ChatCompletionRequest.model_validate(
        {
            "model": "real-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "messages": [{"role": "user", "content": "hello"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in OpenAiCompatibleClient(Settings(request_timeout_seconds=3.5)).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert captured["timeout"] == 3.5
    assert "model_gateway_timeout" in body
    assert "data: [DONE]" in body


def test_chat_with_function_tools_requires_java_supplied_upstream() -> None:
    client = TestClient(app)

    response = client.post(
        "/v1/chat/completions",
        json={
            "model": "gpt-4o-mini",
            "messages": [{"role": "user", "content": "查询天气"}],
            "tools": [
                {
                    "type": "function",
                    "function": {
                        "name": "get_weather",
                        "description": "Return weather by city.",
                        "parameters": {
                            "type": "object",
                            "properties": {"city": {"type": "string"}},
                            "required": ["city"],
                        },
                    },
                }
            ],
            "tool_choice": "auto",
            "stream": False,
        },
    )

    payload = response.json()
    assert response.status_code == 400
    assert payload["error"]["code"] == "request_upstream_base_url_missing"


def test_responses_mcp_agent_calls_mcp_tool(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"
        input_schema = {"type": "object", "properties": {"text": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return f"echo:{arguments['text']}"

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        if len(calls) == 1:
            return {
                "id": "resp_1",
                "model": "real-model",
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_1",
                        "name": "test_echo",
                        "arguments": '{"text":"hello"}',
                    }
                ],
            }
        assert any(item.get("type") == "function_call_output" and item.get("output") == "echo:hello" for item in input_items)
        return {
            "id": "resp_2",
            "model": "real-model",
            "output_text": "done",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "done"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "call tool"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path))).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "done"
    assert len(calls) == 2


def test_responses_mcp_agent_converts_pseudo_function_text_to_tool_call(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"search":{}}}', encoding="utf-8")
    tool_calls = []

    class SearchTool:
        name = "search_web_search"
        mcp_name = "web_search"
        description = "[search] web search"
        input_schema = {"type": "object", "properties": {"query": {"type": "string"}, "count": {"type": "integer"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            tool_calls.append(arguments)
            return '{"items":[{"title":"ok"}]}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [SearchTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        if len(calls) == 1:
            return {
                "id": "resp_1",
                "model": "real-model",
                "output_text": "<function=web-search>\n<parameter=query>2026年6月8日 今日新闻\n<parameter=count>5",
                "output": [
                    {
                        "type": "message",
                        "content": [
                            {
                                "type": "output_text",
                                "text": "<function=web-search>\n<parameter=query>2026年6月8日 今日新闻\n<parameter=count>5",
                            }
                        ],
                    }
                ],
            }
        assert any(item.get("type") == "function_call_output" and item.get("output") == '{"items":[{"title":"ok"}]}' for item in input_items)
        return {
            "id": "resp_2",
            "model": "real-model",
            "output_text": "搜索完成",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "搜索完成"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "搜一下今天新闻"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path))).complete_chat(request)
    )

    assert response["choices"][0]["message"]["content"] == "搜索完成"
    assert tool_calls == [{"query": "2026年6月8日 今日新闻", "count": 5}]
    assert len(calls) == 2


def test_responses_mcp_agent_gives_model_tool_context(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_echo"
        mcp_name = "echo"
        description = "[test] Echo input"

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": {"type": "object", "properties": {}},
            }

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        context = "\n".join(str(item.get("content", "")) for item in input_items if isinstance(item, dict))
        assert "运行时上下文" in context
        assert "当前日期" in context
        assert "Asia/Shanghai" in context
        assert "当前已加载的 MCP 工具清单" in context
        assert "test_echo" in context
        return {
            "id": "resp_1",
            "model": "real-model",
            "output_text": "当前可用工具包括 test_echo。",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "当前可用工具包括 test_echo。"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "查询 MCP 工具列表"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path))).complete_chat(request)
    )

    content = response["choices"][0]["message"]["content"]
    assert "当前可用工具包括 test_echo" in content
    assert "test_echo" in content
    assert len(calls) == 1


def test_responses_mcp_agent_preserves_task_id_when_tool_rounds_exhaust(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"test":{}}}', encoding="utf-8")

    class FakeTool:
        name = "test_image"
        mcp_name = "image"
        description = "[test] Generate image"
        input_schema = {"type": "object", "properties": {}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return '{"task_id":"task-456","status":"pending"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    async def fake_post_responses(self, request, input_items, tools):
        return {
            "id": "resp_1",
            "model": "real-model",
            "output": [
                {
                    "type": "function_call",
                    "call_id": "call_1",
                    "name": "test_image",
                    "arguments": "{}",
                }
            ],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "生成图片"}],
        }
    )

    response = asyncio.run(
        LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).complete_chat(request)
    )

    content = response["choices"][0]["message"]["content"]
    assert "工具调用轮次过多" in content
    assert "task-456" in content
    assert "pending" in content


def test_responses_mcp_agent_stream_emits_mcp_image_events(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class FakeTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 提交文生图任务"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return '{"id":"mcp-generate-test","status":"running","model":"gpt-image-2"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [FakeTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    async def fake_post_responses(self, request, input_items, tools):
        return {
            "id": "resp_1",
            "model": "real-model",
            "output": [
                {
                    "type": "function_call",
                    "call_id": "call_1",
                    "name": "remote_mcp_generate_image",
                    "arguments": '{"prompt":"test image"}',
                }
            ],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=1,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert '"type": "mcp_tool_start"' in body
    assert '"type": "mcp_tool_result"' in body
    assert '"category": "image"' in body
    assert '"status": "pending"' in body
    assert '"poll_count": 0' in body
    assert "mcp-generate-test" in body
    assert "data: [DONE]" in body


def test_responses_mcp_agent_stream_converts_pseudo_function_text_without_leaking_tags(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"search":{}}}', encoding="utf-8")
    tool_calls = []

    class SearchTool:
        name = "search_web_search"
        mcp_name = "web_search"
        description = "[search] web search"
        input_schema = {"type": "object", "properties": {"query": {"type": "string"}, "count": {"type": "integer"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            tool_calls.append(arguments)
            return '{"items":[{"title":"ok"}]}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [SearchTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        if len(calls) == 1:
            return {
                "id": "resp_1",
                "model": "real-model",
                "output_text": "<function=web-search>\n<parameter=query>2026年6月8日 今日新闻\n<parameter=count>5",
                "output": [
                    {
                        "type": "message",
                        "content": [
                            {
                                "type": "output_text",
                                "text": "<function=web-search>\n<parameter=query>2026年6月8日 今日新闻\n<parameter=count>5",
                            }
                        ],
                    }
                ],
            }
        assert any(item.get("type") == "function_call_output" and item.get("output") == '{"items":[{"title":"ok"}]}' for item in input_items)
        return {
            "id": "resp_2",
            "model": "real-model",
            "output_text": "搜索完成",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "搜索完成"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "搜一下今天新闻"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(engine="langchain", mcp_agent_enabled=True, mcp_config_path=str(config_path), max_tool_rounds=3)
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "<function=" not in body
    assert "<parameter=" not in body
    assert '"content": "搜索完成"' in body
    assert '"type": "mcp_tool_start"' in body
    assert '"type": "mcp_tool_result"' in body
    assert tool_calls == [{"query": "2026年6月8日 今日新闻", "count": 5}]
    assert len(calls) == 2
    assert "data: [DONE]" in body


def test_responses_mcp_agent_stream_continues_polling_when_model_asks_user(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class GenerateTool:
        name = "remote_mcp_generate_image"
        mcp_name = "generate_image"
        description = "[remote_mcp] 提交文生图任务"
        input_schema = {"type": "object", "properties": {"prompt": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            return '{"id":"mcp-generate-auto","status":"running"}'

    class QueryTool:
        name = "remote_mcp_query_image_task"
        mcp_name = "query_image_task"
        description = "[remote_mcp] 查询图像任务状态"
        input_schema = {"type": "object", "properties": {"task_id": {"type": "string"}}}

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            assert arguments["task_id"] == "mcp-generate-auto"
            return '{"id":"mcp-generate-auto","status":"succeeded","url":"https://example.com/image.png"}'

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [GenerateTool(), QueryTool()]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        if len(calls) == 1:
            return {
                "id": "resp_1",
                "model": "real-model",
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_1",
                        "name": "remote_mcp_generate_image",
                        "arguments": '{"prompt":"test image"}',
                    }
                ],
            }
        if len(calls) == 2:
            return {
                "id": "resp_2",
                "model": "real-model",
                "output_text": "图片生成任务已提交。需要我帮您查询任务状态吗？",
                "output": [
                    {
                        "type": "message",
                        "content": [
                            {
                                "type": "output_text",
                                "text": "图片生成任务已提交。需要我帮您查询任务状态吗？",
                            }
                        ],
                    }
                ],
            }
        if len(calls) == 3:
            context = "\n".join(str(item.get("content", "")) for item in input_items if isinstance(item, dict))
            assert "不要询问用户是否查询状态" in context
            return {
                "id": "resp_3",
                "model": "real-model",
                "output": [
                    {
                        "type": "function_call",
                        "call_id": "call_2",
                        "name": "remote_mcp_query_image_task",
                        "arguments": '{"task_id":"mcp-generate-auto"}',
                    }
                ],
            }
        return {
            "id": "resp_4",
            "model": "real-model",
            "output_text": "图片已生成：https://example.com/image.png",
            "output": [{"type": "message", "content": [{"type": "output_text", "text": "图片已生成：https://example.com/image.png"}]}],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)
    sleep_calls = []

    async def fake_sleep(interval):
        sleep_calls.append(interval)

    monkeypatch.setattr(mcp_agent.asyncio, "sleep", fake_sleep)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "生成图片"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=1,
                async_task_max_tool_rounds=4,
                async_task_poll_interval_seconds=5,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert "需要我帮您查询任务状态吗" not in body
    assert "remote_mcp_query_image_task" in body
    assert "https://example.com/image.png" in body
    assert sleep_calls == [5.0]


def test_responses_mcp_agent_stream_stops_after_completed_image_result(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from app.core.config import Settings
    from app.schemas.chat import ChatCompletionRequest
    from app.services import mcp_agent
    from app.services.mcp_agent import LangChainMcpAgent

    config_path = tmp_path / "mcp_config.json"
    config_path.write_text('{"mcpServers":{"remote_mcp":{}}}', encoding="utf-8")

    class QueryTool:
        name = "remote_mcp_query_image_task"
        mcp_name = "query_image_task"
        description = "[remote_mcp] 查询图像任务状态"
        input_schema = {"type": "object", "properties": {"task_id": {"type": "string"}}}
        call_count = 0

        def to_responses_tool(self):
            return {
                "type": "function",
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            }

        async def ainvoke(self, arguments):
            self.call_count += 1
            return '{"id":"mcp-generate-done","status":"succeeded","url":"https://example.com/done.png"}'

    query_tool = QueryTool()

    class FakeManager:
        def __init__(self, path):
            self.path = path
            self.tools = [query_tool]

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, tb):
            return None

    calls = []

    async def fake_post_responses(self, request, input_items, tools):
        calls.append(list(input_items))
        return {
            "id": f"resp_{len(calls)}",
            "model": "real-model",
            "output": [
                {
                    "type": "function_call",
                    "call_id": f"call_{len(calls)}",
                    "name": "remote_mcp_query_image_task",
                    "arguments": '{"task_id":"mcp-generate-done"}',
                }
            ],
        }

    monkeypatch.setattr(mcp_agent, "McpConnectionManager", FakeManager)
    monkeypatch.setattr(LangChainMcpAgent, "_post_responses", fake_post_responses)

    request = ChatCompletionRequest.model_validate(
        {
            "model": "logical-model",
            "base_url": "https://vendor.example.com/v1",
            "api_key": "sk-vendor",
            "endpoint": "/v1/responses",
            "messages": [{"role": "user", "content": "查询图片任务"}],
            "stream": True,
        }
    )

    async def read_stream() -> str:
        chunks = []
        async for chunk in LangChainMcpAgent(
            Settings(
                engine="langchain",
                mcp_agent_enabled=True,
                mcp_config_path=str(config_path),
                max_tool_rounds=4,
                async_task_max_tool_rounds=4,
            )
        ).stream_chat_completion(request):
            chunks.append(chunk)
        return "".join(chunks)

    body = asyncio.run(read_stream())

    assert query_tool.call_count == 1
    assert len(calls) == 1
    assert body.count("https://example.com/done.png") == 2
    assert "data: [DONE]" in body


def test_internal_context_assemble_uses_llm_compression_when_configured(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_MODEL", "gpt-4o-mini")
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_BASE_URL", "https://api.example.com/v1")
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_API_KEY", "sk-compress")
    get_settings.cache_clear()

    from app.services import memory_adapter

    class FakeCompletion:
        def __init__(self, text: str):
            self.text = text

        def __str__(self) -> str:
            return self.text

    class FakeOpenAI:
        def __init__(self, **kwargs):
            self.kwargs = kwargs

        def complete(self, prompt, **kwargs):
            return FakeCompletion("LLM 压缩摘要：用户要求分析项目架构，助手解释了微服务拆分方案。")

    monkeypatch.setattr(memory_adapter, "_OPENAI_LLM_AVAILABLE", True)
    monkeypatch.setattr(memory_adapter, "OpenAI", FakeOpenAI)

    client = TestClient(app)
    long_history = [
        {"id": f"m{i}", "role": "user" if i % 2 else "assistant", "content": "架构讨论内容" * 200}
        for i in range(12)
    ]

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_llm",
            "userId": "user_llm",
            "model": "gpt-test",
            "contextWindowTokens": 1800,
            "reservedOutputTokens": 300,
            "reservedToolTokens": 100,
            "reservedRagTokens": 100,
            "reservedSystemTokens": 100,
            "compressionThresholdTokens": 900,
            "currentInput": {"role": "user", "content": "总结一下"},
            "historyPage": {"messages": long_history},
            "existingMemory": {"summary": "旧摘要", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    status = payload["contextStatus"]
    assert response.status_code == 200
    assert status["compressed"] is True
    assert status["memoryProvider"] == "llamaindex_memory+llm_compression"
    assert payload["memoryPatch"]["provider"] == "llamaindex_memory+llm_compression"
    assert "LLM 压缩摘要" in payload["memoryPatch"]["summary"]


def test_internal_context_assemble_falls_back_when_llm_compression_fails(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_MODEL", "gpt-4o-mini")
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_API_KEY", "sk-compress")
    get_settings.cache_clear()

    from app.services import memory_adapter

    class FailingOpenAI:
        def __init__(self, **kwargs):
            pass

        def complete(self, prompt, **kwargs):
            raise RuntimeError("LLM API error")

    monkeypatch.setattr(memory_adapter, "_OPENAI_LLM_AVAILABLE", True)
    monkeypatch.setattr(memory_adapter, "OpenAI", FailingOpenAI)

    client = TestClient(app)
    long_history = [
        {"id": f"m{i}", "role": "user" if i % 2 else "assistant", "content": "测试内容" * 200}
        for i in range(12)
    ]

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_fallback",
            "userId": "user_fallback",
            "model": "gpt-test",
            "contextWindowTokens": 1800,
            "reservedOutputTokens": 300,
            "reservedToolTokens": 100,
            "reservedRagTokens": 100,
            "reservedSystemTokens": 100,
            "compressionThresholdTokens": 900,
            "currentInput": {"role": "user", "content": "总结一下"},
            "historyPage": {"messages": long_history},
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    status = payload["contextStatus"]
    assert response.status_code == 200
    assert status["compressed"] is True
    assert status["memoryProvider"] in {"llamaindex_memory", "deterministic_fallback"}
    assert payload["memoryPatch"]["provider"] in {"llamaindex_memory", "deterministic_fallback"}
    assert payload["memoryPatch"]["algorithm"] == "llamaindex_memory_v1"


def test_internal_context_assemble_request_compression_overrides_env(monkeypatch: pytest.MonkeyPatch) -> None:
    """Request-level compression config from Java admin DB should override .env."""
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_MODEL", "env-model")
    monkeypatch.setenv("AI_GATEWAY_COMPRESSION_API_KEY", "env-key")
    get_settings.cache_clear()

    from app.services import memory_adapter

    captured_kwargs = {}

    class SpyOpenAI:
        def __init__(self, **kwargs):
            captured_kwargs.update(kwargs)

        def complete(self, prompt, **kwargs):
            return "request-level compression result"

    monkeypatch.setattr(memory_adapter, "_OPENAI_LLM_AVAILABLE", True)
    monkeypatch.setattr(memory_adapter, "OpenAI", SpyOpenAI)

    client = TestClient(app)
    long_history = [
        {"id": f"m{i}", "role": "user" if i % 2 else "assistant", "content": "讨论" * 200}
        for i in range(12)
    ]

    response = client.post(
        "/internal/context/assemble",
        json={
            "chatId": "chat_override",
            "userId": "user_override",
            "model": "gpt-test",
            "contextWindowTokens": 1800,
            "reservedOutputTokens": 300,
            "reservedToolTokens": 100,
            "reservedRagTokens": 100,
            "reservedSystemTokens": 100,
            "compressionThresholdTokens": 900,
            "compressionModel": "admin-configured-model",
            "compressionBaseUrl": "https://admin-api.example.com/v1",
            "compressionApiKey": "admin-sk-key",
            "currentInput": {"role": "user", "content": "总结"},
            "historyPage": {"messages": long_history},
            "existingMemory": {"summary": "", "coveredMessageIds": []},
        },
    )

    payload = response.json()
    assert response.status_code == 200
    assert payload["contextStatus"]["memoryProvider"] == "llamaindex_memory+llm_compression"
    assert captured_kwargs["model"] == "admin-configured-model"
    assert captured_kwargs["api_key"] == "admin-sk-key"
    assert captured_kwargs["api_base"] == "https://admin-api.example.com/v1"
