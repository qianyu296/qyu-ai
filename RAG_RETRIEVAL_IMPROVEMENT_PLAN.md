# RAG Retrieval Improvement Status

更新时间：2026-06-10

## 目标

提升知识库 RAG 检索的可测性、召回率、排序精度和可诊断性，同时避免写死业务词规则，保证换文档后仍能泛化。

## 当前完成情况

### Phase 1: Baseline Evaluation - 已完成

- 已新增本地 golden-query 样例数据：
  - `python-ai-gateway/evals/rag_baseline_sample.json`
- 已新增更真实的中文 RAG 回归评测集：
  - `python-ai-gateway/evals/rag_realistic_zh.json`
- 已新增确定性评估脚本：
  - `python-ai-gateway/scripts/rag_eval.py`
- 已新增真实检索链路候选导出脚本：
  - `python-ai-gateway/scripts/rag_export_live_candidates.py`
- 评估输出包含：
  - 命中情况
  - ranked refs
  - source/file/section Recall@selected
  - MRR
  - by-tag 分类指标
  - rerank provider
  - retriever provider/status
  - budget status

运行方式：

```bash
cd python-ai-gateway
uv run python scripts/rag_eval.py
uv run python scripts/rag_eval.py --dataset evals/rag_realistic_zh.json
```

真实线上链路评测分两步：

```bash
cd python-ai-gateway

# 1. 从 Java 后端真实检索接口导出候选结果。
# RAG_EVAL_TOKEN 使用浏览器登录后的 Bearer token。
# RAG_EVAL_KNOWLEDGE_ID 使用待测知识库 ID，例如 kb_xxx。
RAG_EVAL_TOKEN="..." RAG_EVAL_KNOWLEDGE_ID="kb_xxx" \
uv run python scripts/rag_export_live_candidates.py \
  --backend-url http://localhost:8080 \
  --dataset evals/rag_realistic_zh.json \
  --output evals/rag_live_export.json \
  --top-k 20 \
  --expected-filename "你的知识库文件名关键字"

# 2. 对导出的真实候选结果进行同一套 recall/MRR 评估。
uv run python scripts/rag_eval.py --dataset evals/rag_live_export.json
```

说明：

- 真实链路导出会调用 `/api/v1/retrieval/query/debug`，因此会覆盖 Java 检索、Qdrant/dense、MySQL sparse、hybrid merge、窗口扩展等后端检索路径。
- 默认不保留离线样例的 `expected_refs`，因为线上 chunk/source id 通常和离线 golden id 不一致。
- 真实链路更推荐看 `file_recall_at_selected`、`section_recall_at_selected` 和 by-tag 指标。
- 如果你的线上 source id 稳定，可以给导出脚本加 `--keep-expected-refs` 同时评估 exact source recall。

真实评测集当前覆盖：

- 仓库管理模块用例、同义问法、入库/出库/库存查询操作手册
- 表格问答：会员权益、模型路由字段
- RAG 运维诊断：rerank 配置、后台索引状态、知识库上下文为空
- 权限问答：知识库共享读取权限
- 长文档章节：项目背景、致谢、PDF 结构化抽取计划
- 多文档问答：API 错误字段、前端 axios 与流式 fetch 例外
- 上下文预算和后处理行为

### Phase 2: Recall Improvements - 已完成

- 已把聊天 RAG 候选池从固定小值改成运行时配置。
- 已增加 `candidatePoolSize`，区分“初始召回候选数”和“最终上下文 topK”。
- 已降低过早过滤风险：默认 score threshold 不再过早卡死候选。
- Java 聊天上下文会向 Python 传递更大的候选池。
- 相关状态字段继续保留：
  - `retriever_provider`
  - `retriever_status`
  - `retriever_items`
  - `selected_rag_items`
  - `budget_status`

主要文件：

- `java-backend/src/main/java/com/mygpt/javabackend/rag/dto/RagRuntimeConfig.java`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/RetrievalConfigService.java`
- `java-backend/src/main/java/com/mygpt/javabackend/chat/service/ChatContextService.java`
- `python-ai-gateway/app/schemas/rag.py`

### Phase 3: Pluggable Reranker - 已完成

- 已新增 Java 到 Python 的 reranking runtime 配置传递。
- Python RAG adapter 已支持：
  - deterministic lexical fallback
  - OpenAI-compatible HTTP reranker
  - rerank score / external score / model telemetry
- 前端设置页已支持配置 rerank provider、model、base URL、API key。
- RAG context 输出保留并扩展：
  - `rerank_status`
  - `rerank_provider`
  - `rerank_score`
  - `external_rerank_score`
  - `rerank_model`

主要文件：

- `python-ai-gateway/app/services/rag_adapter.py`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/PythonAiGatewayRagClient.java`
- `vue-frontend/src/views/admin/SettingsView.vue`

### Phase 4: Local Sparse/BM25 Hybrid - 已完成

已完成：

- Java 侧增加本地 `rag_document_chunk` BM25 sparse 兜底。
- Dense vector 候选和 sparse 候选做 hybrid merge。
- Merge 时为 sparse 候选保留配额，避免 dense 候选填满后把关键词强命中挤掉。
- BM25 支持中文 2-gram，能覆盖“仓库管理模块的用例”这类短中文查询。
- 去掉了业务词硬编码，结构权重只看通用文档形态和 metadata。
- 已升级为 MySQL 持久化 sparse inverted index：
  - `rag_sparse_document` 保存 chunk 文档长度和归属信息。
  - `rag_sparse_term_posting` 保存 term -> chunk posting 和 term frequency。
  - 索引阶段随 chunk 入库同步写 sparse index。
  - 检索阶段先按 query terms 拉 posting 做 BM25，不再每次扫描整个 chunk 表。
  - sparse index 不可用时自动降级到旧的 `rag_document_chunk` 实时 BM25。

当前边界：

- 这是“项目内可落地”的持久化 sparse index 第一版。
- 超大规模、多租户高并发场景仍建议迁移到 Elasticsearch/OpenSearch/Lucene/Tantivy 或 Qdrant sparse vectors。

主要文件：

- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/RetrievalService.java`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/repository/RagDocumentChunkRepository.java`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/RagSparseIndexService.java`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/SparseTextAnalyzer.java`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/repository/RagSparseIndexRepository.java`

### Phase 5: Structure-Aware Chunking - 已完成第一版

已完成：

- DOCX 不再只用 `XWPFWordExtractor` 拉平文本。
- DOCX 现在按 body elements 遍历：
  - 段落识别 Word heading style / 编号标题
  - 表格转 Markdown table
  - 输出 `[TABLE_START]` / `[TABLE_END]` 标记供 Python 识别
- Python 入库先做结构切 block，再做子块切分。
- Chunk metadata 已新增：
  - `content_type`: `toc | body | table | list`
  - `section_title`
  - `heading_path`
  - `section_id`
  - `parent_id`
  - `parent_chunk_total`
  - `parent_child_index`
  - `section_context`
  - `context_window`
- metadata replacement 默认优先使用 `section_context`，避免目录和正文互相污染。

主要文件：

- `java-backend/src/main/java/com/mygpt/javabackend/file/service/FileTextExtractionService.java`
- `python-ai-gateway/app/services/llamaindex_rag_service.py`
- `python-ai-gateway/app/services/rag_adapter.py`

注意：

- 已有旧知识库不会自动变成新分块，需要重新索引或重新上传文件。

### Phase 6: Retrieval Diagnostics UI - 已完成

- 前端知识库检索调试面板已展示更多检索诊断字段：
  - retriever provider/status
  - rerank provider/status
  - sparse score / sparse algorithm
  - window expanded 信息
  - chunk metadata
- 管理后台已支持 retrieval/rerank 相关配置。

主要文件：

- `vue-frontend/src/views/workspace/KnowledgeView.vue`
- `vue-frontend/src/views/admin/SettingsView.vue`
- `vue-frontend/src/api/knowledge.ts`
- `vue-frontend/src/types/knowledge.ts`

### Phase 7: Timeout Handling / Background Indexing - 已完成

日志显示：

- 文件上传接口约 10 秒完成。
- 添加知识库文件并同步索引约 61 秒完成。
- 前端默认 30 秒 timeout 会先 abort，造成“看起来超时”，但后端实际返回 200。

已完成：

- API client 支持单次请求自定义 timeout。
- 文件上传 timeout 提高到 5 分钟。
- 知识库 add/update/reindex/reset timeout 提高到 10 分钟。
- `addFile` / `updateFile` / `reindexKnowledge` 已后台任务化：
  - HTTP 请求线程只负责校验、标记 `processing`、提交后台任务。
  - 后台任务完成后更新 `process_status` / `process_result_json`。
  - 前端通过轮询刷新文件状态、分块预览和图谱。
- 新增索引 telemetry：
  - `index_started_at`
  - `index_finished_at`
  - `index_elapsed_ms`
  - `index_status`
  - `index_operation`

主要文件：

- `vue-frontend/src/api/client.ts`
- `vue-frontend/src/api/files.ts`
- `vue-frontend/src/api/knowledge.ts`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/KnowledgeService.java`
- `java-backend/src/main/java/com/mygpt/javabackend/rag/service/DocumentChunkService.java`

## 已验证命令

```bash
cd java-backend
mvn -q "-Dtest=FileTextExtractionServiceTest,RetrievalServiceTest,DocumentChunkServiceTest" test
mvn -q "-Dtest=DocumentChunkServiceTest,RetrievalServiceTest,RagSparseIndexServiceTest" test
mvn -q -DskipTests compile
```

```bash
cd python-ai-gateway
uv run pytest tests/test_gateway.py -k "internal_rag_index_adds_structure_aware_chunk_metadata or metadata_window_postprocessor"
uv run pytest tests/test_gateway.py -k "internal_rag_index_query_delete_round_trip or internal_rag_query_supports_knowledge_and_file_filters or internal_rag_index_adds_structure_aware_chunk_metadata"
```

```bash
cd vue-frontend
npm run type-check
```

## 未完成 / 后续优先级

### P1: 扩展真实评测集 - 已完成第一版

当前已新增 17 条真实风格中文 golden cases，能覆盖主要 RAG 风险场景。

已完成：

- 每个查询标注 `expected_refs`、`expected_files`、`expected_sections`。
- 覆盖目录、正文、表格、长章节、短问法、同义问法、近似干扰、多文档问答。
- 评测脚本输出 source/file/section 三层 recall、MRR、by-tag 分类指标。
- 真实集使用内嵌 candidates，可离线稳定运行。
- 新增真实链路导出脚本，可从 Java 后端 `/api/v1/retrieval/query/debug` 导出线上候选。
- 导出的线上 candidates 可复用同一个 `rag_eval.py` 评估，形成“真实检索链路 + 离线复现”的闭环。

运行方式：

```bash
cd python-ai-gateway
uv run python scripts/rag_eval.py --dataset evals/rag_realistic_zh.json
RAG_EVAL_TOKEN="..." RAG_EVAL_KNOWLEDGE_ID="kb_xxx" uv run python scripts/rag_export_live_candidates.py --output evals/rag_live_export.json --expected-filename "你的文件名关键字"
uv run python scripts/rag_eval.py --dataset evals/rag_live_export.json
```

后续建议：

- 将关键指标阈值接入 CI，例如 source recall 或 MRR 低于阈值时失败。
- 按用户实际上传文档继续扩充，每类文档保持 10-20 个查询。

### P2: PDF 结构化抽取

DOCX 已完成结构化抽取第一版，PDF 目前仍主要依赖 `PDFTextStripper` 平铺文本。

建议后续：

- 页码 metadata
- 页标题/章节识别
- 表格抽取
- 页窗口扩展

### P2: 索引性能优化

现在结构化分块会增加 metadata 和上下文窗口，质量更好，但索引时间可能变长。

建议后续：

- embedding batch size 可配置
- 索引阶段耗时 telemetry
- 分块数量/平均长度统计
- 超大文档分段入库与断点续建
- 后台索引任务持久化任务表，支持服务重启后恢复。
- sparse posting 写入批大小可配置。

### P2: 外部企业搜索引擎适配

当前已经有项目内 MySQL sparse inverted index。后续如果文档规模继续扩大，可再适配：

- Elasticsearch / OpenSearch BM25
- Lucene/Tantivy 本地索引
- Qdrant sparse vectors / hybrid search

## 当前结论

原计划 Phase 1-3 已完成；后续提出的 BM25、持久化 sparse index、结构化分块、前端诊断、超时止血和后台索引任务化也已落地。

当前最值得继续投入的是扩展真实评测集，并补 PDF 结构化抽取与索引性能统计。
