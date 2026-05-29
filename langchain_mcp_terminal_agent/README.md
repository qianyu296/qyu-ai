# LangChain MCP Terminal Agent

这是一个独立的终端版 AI 助手示例：用 LangChain 连接 OpenAI 风格的大模型，并把 MCP server 暴露的工具交给模型自动调用。

## 1. 安装依赖

```powershell
cd F:\code\BigModel\langchain_mcp_terminal_agent
python -m pip install -r requirements.txt
```

## 2. 配置模型

复制环境变量模板：

```powershell
copy .env.example .env
```

然后编辑 `.env`：

```env
OPENAI_API_KEY=你的key
OPENAI_BASE_URL=https://api.openai.com/v1
OPENAI_MODEL=gpt-4o-mini
OPENAI_TEMPERATURE=0.2
```

如果你用 DeepSeek 这类 OpenAI 兼容接口，可以这样填：

```env
OPENAI_API_KEY=你的key
OPENAI_BASE_URL=https://api.deepseek.com/v1
OPENAI_MODEL=deepseek-chat
```

## 3. 配置 MCP server

默认 `mcp_config.json` 已经配置了一个本地计算器 MCP server：

```json
{
  "mcpServers": {
    "calculator": {
      "transport": "stdio",
      "command": "python",
      "args": ["servers/calculator_server.py"]
    }
  }
}
```

你可以参考 `mcp_config.example.json` 改成自己的 stdio、SSE 或 streamable HTTP MCP server。

## 4. 运行

```powershell
python agent.py
```

可以试着问：

```text
23 加 19 等于多少？再乘以 4
```

终端里如果看到 `[tool] ...`，说明模型正在调用 MCP 工具。

## 终端命令

- `tools`：查看当前 MCP 工具
- `clear`：清空对话记忆
- `exit` / `quit` / `q`：退出
