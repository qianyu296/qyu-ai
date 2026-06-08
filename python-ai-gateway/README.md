# Python AI Gateway

FastAPI AI 网关用于承接变化较快的模型调用层，并对 Java 后端暴露 OpenAI-compatible 子集。

## 启动

```bash
uv sync
uv run uvicorn app.main:app --host 0.0.0.0 --port 8001
```

Python 侧不保存模型商上游配置。真实模型调用必须由 Java 后端在每次请求中传入 `base_url` 和 `api_key`，保证模型商配置只有 Java 管理后台一个来源。

## 配置

配置可以写入模块根目录的 `.env` 文件，也可以通过系统环境变量传入。系统环境变量优先级更高。

首次本地启动可以复制模板：

```bash
cp .env.example .env
```

然后按本地运行方式修改 `.env`：

- `AI_GATEWAY_ENGINE`：模型调用引擎，可选 `httpx` 或 `langchain`，默认 `httpx`
- `AI_GATEWAY_INTERNAL_TOKEN`：Java 调用网关使用的内部服务 token；为空时本地调试不校验
- `AI_GATEWAY_MCP_AGENT_ENABLED`：是否启用 Python 内部 LangChain MCP Agent；启用后由 Python 直接连接 MCP、`bind_tools` 并执行工具循环，默认 `false`
- `AI_GATEWAY_MCP_CONFIG_PATH`：MCP Agent 使用的 `mcp_config.json` 路径；示例配置使用网关目录下的 `mcp_config.json`，相对路径会按当前工作目录、网关目录和仓库根目录依次解析
- `AI_GATEWAY_MAX_TOOL_ROUNDS`：Python 工具循环最大轮数，默认 `8`
- `AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS`：检测到异步任务仍在运行时使用的最大工具轮数，默认 `50`
- `AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS`：异步任务继续查询前的等待间隔，默认 `5`
- `AI_GATEWAY_DEFAULT_MODEL`：模型列表探针返回的占位模型名，默认 `gpt-4o-mini`
- `AI_GATEWAY_REQUEST_TIMEOUT_SECONDS`：非流式请求超时，默认 `120`；如果启用长轮询异步任务，需要大于异步任务轮数乘以轮询间隔
- `AI_GATEWAY_REDIS_URL`：可选 Redis 连接地址，用于阶段 4 会话记忆加速层；为空时禁用
- `AI_GATEWAY_REDIS_PASSWORD`：可选 Redis 密码；也可以把密码直接写在 `AI_GATEWAY_REDIS_URL` 中
- `AI_GATEWAY_REDIS_KEY_PREFIX`：Redis key 前缀，默认 `ai-gateway`
- `AI_GATEWAY_REDIS_MEMORY_TTL_SECONDS`：Redis 会话记忆 TTL，默认 `86400`

Redis 当前使用用户隔离 key：`{prefix}:user:{userId}:chat:{chatId}:summary`、`memory_meta` 和 `recent`。`recent` 只缓存最近热窗口，用于减少连续请求的上下文重建成本；Java 仍必须在每次请求中完成会话权限校验并传入当前授权历史页。

`.env` 包含密钥，已被 `.gitignore` 忽略；不要提交真实 API Key。

## 接口

- `GET /health`
- `GET /v1/models`
- `GET /v1/mcp-agent/status`
- `POST /v1/chat/completions`
- `POST /internal/context/assemble`

`POST /v1/chat/completions` 支持 `stream=false` 的 JSON 响应，也支持 `stream=true` 的 OpenAI chunk 风格 SSE，并以 `data: [DONE]` 结束。

当 `AI_GATEWAY_ENGINE=langchain` 时，网关会用 LangChain `ChatOpenAI` 调用 Java 请求中传入的 OpenAI-compatible 上游，并把 LangChain 的普通文本输出和标准 function calling 输出转换回 OpenAI Chat Completions 格式。开启 `AI_GATEWAY_MCP_AGENT_ENABLED=true` 并配置 `AI_GATEWAY_MCP_CONFIG_PATH` 后，网关会复用终端 Agent 的稳定模式：Python 直接连接 MCP servers、把工具绑定给模型、执行 `AIMessage.tool_calls -> MCP call_tool -> ToolMessage` 循环，Java 只负责鉴权、上下文、附件内联、上游配置解析和 SSE 转发，不再参与模型/MCP 编排。

Java 会把聊天请求中的 `files` 等业务元数据随请求转发给网关。MCP Agent 会把这些附件写入模型上下文；需要图像编辑、图生图或文件相关能力时，由 Python 侧模型工具循环选择并填充对应 MCP 工具参数。

`GET /v1/mcp-agent/status` 用于确认当前运行中的 Python 进程是否启用了 MCP Agent、解析到了哪个 MCP 配置文件，以及实际加载了哪些工具。该接口同样受 `AI_GATEWAY_INTERNAL_TOKEN` 保护。

## 后续：LlamaIndex 上下文压缩与 RAG

阶段 4/5 计划把会话记忆、上下文压缩、RAG 检索增强和滑动窗口历史读取迁到 Python AI Gateway，并优先使用 LlamaIndex 实现。Java 继续负责会话历史、知识库权限和摘要元数据持久化；Python 负责运行时 token 预算、短期窗口、长期摘要、retriever/rerank、citation 和最终 messages 组装。

当前阶段 4 主链路已经落地：Java 调用 `POST /internal/context/assemble`，把已校验的最近历史窗口、当前输入、模型上下文窗口、预留输出/工具/RAG/system 预算、已有摘要元数据和知识库选择传给 Python。Python 当前已经统一负责最终 `messages`、`contextStatus`、`memoryPatch`、`knowledgeContext` 和 `historyPageRequest` 组装，并实际承接确定性预算估算、最近窗口选择、LlamaIndex Memory、RAG retriever/postprocess/citation 以及 Redis cache 读写。Java 侧只保留授权历史读取、知识库权限、持久化、前端兼容映射和必要 fallback，不再继续扩展旧的手写压缩触发逻辑。

当前事件契约已经收敛出两类边界：

- `session_memory_*` 这一组前端事件字段已经从 Java 前端事件透传、Python `contextStatus` 输出和前端类型声明层移除，不再属于当前前端兼容事件边界；但 Python 内部 session memory 运行时仍保留。
- `query_rewrite_status`、`rag_retriever_provider`、`knowledge_context.retriever_provider`、`rerank_provider`、`postprocess_provider` 仍被 Python/Java 运行时与双端测试共同依赖，当前仍属于阶段 4 的高风险遥测契约字段，不应按低风险清理项直接删除。

该方向会替换旧的手写会话压缩逻辑。压缩触发必须基于模型上下文窗口、预留输出预算、RAG/工具预算和真实 token 估算，不能再按固定消息数或粗略字符数触发。详细方案见 `java-backend/docs/FastAPI_AI网关迁移方案.md` 的阶段 4/5。

Redis / Redis Stack 已作为阶段 4 的记忆加速层接入：当前用于缓存热会话窗口、LlamaIndex memory 状态和短 TTL 的上下文组装结果。Redis 仍只作为可重建的加速层和派生记忆层；完整聊天记录、权限、文件和知识库元数据仍以 Java 后端和数据库为准。长期用户记忆向量索引、以及是否继续引入更完整的 LlamaIndex `QueryEngine` / reranker，仍属于后续增强项，不作为当前主链路是否完成的判定条件。
