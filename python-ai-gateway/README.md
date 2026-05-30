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
- `AI_GATEWAY_TOOL_LOOP_ENABLED`：是否允许 Python 通过 Java 内部接口执行普通 JSON function tools，默认 `false`
- `AI_GATEWAY_MCP_AGENT_ENABLED`：是否启用 Python 内部 LangChain MCP Agent；启用后由 Python 直接连接 MCP、`bind_tools` 并执行工具循环，默认 `false`
- `AI_GATEWAY_MCP_CONFIG_PATH`：MCP Agent 使用的 `mcp_config.json` 路径，格式兼容 `langchain_mcp_terminal_agent/mcp_config.json`
- `AI_GATEWAY_JAVA_INTERNAL_BASE_URL` / `AI_GATEWAY_JAVA_INTERNAL_TOKEN`：Python 调用 Java 内部工具执行接口的地址和服务 token
- `AI_GATEWAY_MAX_TOOL_ROUNDS`：Python 工具循环最大轮数，默认 `8`
- `AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS`：检测到异步任务仍在运行时使用的最大工具轮数，默认 `50`
- `AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS`：异步任务继续查询前的等待间隔，默认 `5`
- `AI_GATEWAY_DEFAULT_MODEL`：模型列表探针返回的占位模型名，默认 `gpt-4o-mini`
- `AI_GATEWAY_REQUEST_TIMEOUT_SECONDS`：非流式请求超时，默认 `120`；如果启用长轮询异步任务，需要大于异步任务轮数乘以轮询间隔

`.env` 包含密钥，已被 `.gitignore` 忽略；不要提交真实 API Key。

## 接口

- `GET /health`
- `GET /v1/models`
- `GET /v1/mcp-agent/status`
- `POST /v1/chat/completions`

`POST /v1/chat/completions` 支持 `stream=false` 的 JSON 响应，也支持 `stream=true` 的 OpenAI chunk 风格 SSE，并以 `data: [DONE]` 结束。

当 `AI_GATEWAY_ENGINE=langchain` 时，网关会用 LangChain `ChatOpenAI` 调用 Java 请求中传入的 OpenAI-compatible 上游，并把 LangChain 的普通文本输出和标准 function calling 输出转换回 OpenAI Chat Completions 格式。开启 `AI_GATEWAY_MCP_AGENT_ENABLED=true` 并配置 `AI_GATEWAY_MCP_CONFIG_PATH` 后，网关会复用终端 Agent 的稳定模式：Python 直接连接 MCP servers、把工具绑定给模型、执行 `AIMessage.tool_calls -> MCP call_tool -> ToolMessage` 循环，Java 只负责转发和会话管理。开启 `AI_GATEWAY_TOOL_LOOP_ENABLED=true` 且配置 Java 内部 token 后，Python 也可通过 Java 的内部工具执行接口完成普通 JSON function calling 循环。

`GET /v1/mcp-agent/status` 用于确认当前运行中的 Python 进程是否启用了 MCP Agent、解析到了哪个 MCP 配置文件，以及实际加载了哪些工具。该接口同样受 `AI_GATEWAY_INTERNAL_TOKEN` 保护。
