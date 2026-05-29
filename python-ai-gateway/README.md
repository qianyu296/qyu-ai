# Python AI Gateway

FastAPI AI 网关用于承接变化较快的模型调用层，并对 Java 后端暴露 OpenAI-compatible 子集。

## 启动

```bash
uv sync
uv run uvicorn app.main:app --host 0.0.0.0 --port 8001
```

未配置上游时，网关会返回本地占位模型和占位文本，便于 Java 侧联调接口形状。

## 配置

配置通过环境变量传入：

- `AI_GATEWAY_UPSTREAM_BASE_URL`：OpenAI-compatible 上游地址，例如 `https://api.openai.com` 或 `https://api.openai.com/v1`
- `AI_GATEWAY_UPSTREAM_API_KEY`：上游 API Key
- `AI_GATEWAY_INTERNAL_TOKEN`：Java 调用网关使用的内部服务 token；为空时本地调试不校验
- `AI_GATEWAY_DEFAULT_MODEL`：未配置上游时返回的默认模型，默认 `gpt-4o-mini`
- `AI_GATEWAY_REQUEST_TIMEOUT_SECONDS`：非流式请求超时，默认 `120`

## 接口

- `GET /health`
- `GET /v1/models`
- `POST /v1/chat/completions`

`POST /v1/chat/completions` 支持 `stream=false` 的 JSON 响应，也支持 `stream=true` 的 OpenAI chunk 风格 SSE，并以 `data: [DONE]` 结束。
