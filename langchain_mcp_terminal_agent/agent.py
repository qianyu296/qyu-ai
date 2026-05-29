import argparse
import asyncio
import json
import os
from dataclasses import dataclass
from contextlib import AsyncExitStack
from pathlib import Path
from typing import Any

from dotenv import load_dotenv
from langchain_core.messages import (
    AIMessage,
    BaseMessage,
    HumanMessage,
    SystemMessage,
    ToolMessage,
)
from langchain_openai import ChatOpenAI
from mcp import ClientSession
from mcp.client.stdio import StdioServerParameters, stdio_client


DEFAULT_SYSTEM_PROMPT = (
    "你是一个能调用 MCP 工具的终端 AI 助手。"
    "需要外部能力时优先调用可用工具；回答时用中文，简洁但要给出关键依据。"
)


def load_json(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as file:
        return json.load(file)


def normalize_schema(schema: dict[str, Any] | None) -> dict[str, Any]:
    if not schema:
        return {"type": "object", "properties": {}}
    if schema.get("type") != "object":
        return {
            "type": "object",
            "properties": {},
            "description": json.dumps(schema, ensure_ascii=False),
        }
    schema.setdefault("properties", {})
    return schema


def content_to_text(result: Any) -> str:
    parts: list[str] = []

    for item in getattr(result, "content", []) or []:
        item_type = getattr(item, "type", None)
        if item_type == "text":
            parts.append(getattr(item, "text", ""))
        elif hasattr(item, "model_dump"):
            parts.append(json.dumps(item.model_dump(), ensure_ascii=False))
        else:
            parts.append(str(item))

    structured = getattr(result, "structuredContent", None)
    if structured:
        parts.append(json.dumps(structured, ensure_ascii=False))

    if not parts:
        return ""

    text = "\n".join(part for part in parts if part)
    if getattr(result, "isError", False):
        return f"MCP tool returned an error:\n{text}"
    return text


@dataclass
class MCPTool:
    name: str
    mcp_name: str
    description: str
    input_schema: dict[str, Any]
    session: Any

    def to_openai_tool(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": self.description,
                "parameters": self.input_schema,
            },
        }

    async def ainvoke(self, arguments: dict[str, Any]) -> str:
        result = await self.session.call_tool(self.mcp_name, arguments=arguments)
        return content_to_text(result)


class MCPConnectionManager:
    def __init__(self, config_path: Path):
        self.config_path = config_path
        self.config_dir = config_path.parent
        self.exit_stack = AsyncExitStack()
        self.sessions: dict[str, ClientSession] = {}
        self.tools: list[MCPTool] = []

    async def __aenter__(self) -> "MCPConnectionManager":
        config = load_json(self.config_path)
        servers = config.get("mcpServers", {})
        if not servers:
            raise ValueError(f"{self.config_path} 里没有 mcpServers 配置")

        for server_name, server_config in servers.items():
            try:
                await self._connect_server(server_name, server_config)
            except Exception as exc:
                print(f"⚠️  服务器 [{server_name}] 连接失败（跳过）: {exc}")
                continue

        if not self.tools:
            raise RuntimeError(
                "所有 MCP 服务器均连接失败，无法启动。请检查网络或配置。"
            )

        return self

    async def __aexit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        await self.exit_stack.aclose()

    async def _connect_server(
        self, server_name: str, server_config: dict[str, Any]
    ) -> None:
        transport = server_config.get("transport")
        if not transport:
            transport = "sse" if server_config.get("url") else "stdio"

        if transport == "stdio":
            read_stream, write_stream = await self._open_stdio(server_config)
        elif transport == "sse":
            read_stream, write_stream = await self._open_sse(server_config)
        elif transport in {"http", "streamable_http"}:
            read_stream, write_stream = await self._open_streamable_http(server_config)
        else:
            raise ValueError(f"不支持的 MCP transport: {transport}")

        session = await self.exit_stack.enter_async_context(
            ClientSession(read_stream, write_stream)
        )
        await session.initialize()
        self.sessions[server_name] = session

        tools_result = await session.list_tools()
        for tool in tools_result.tools:
            tool_name = f"{server_name}_{tool.name}"
            self.tools.append(
                MCPTool(
                    name=tool_name,
                    mcp_name=tool.name,
                    description=f"[{server_name}] {tool.description or tool.name}",
                    input_schema=normalize_schema(getattr(tool, "inputSchema", None)),
                    session=session,
                )
            )

    async def _open_stdio(self, server_config: dict[str, Any]) -> tuple[Any, Any]:
        command = server_config.get("command")
        if not command:
            raise ValueError("stdio MCP server 缺少 command")

        args = server_config.get("args", [])
        cwd = Path(server_config.get("cwd", self.config_dir)).resolve()
        env = os.environ.copy()
        env.update(
            {key: str(value) for key, value in server_config.get("env", {}).items()}
        )

        parameters_kwargs = {"command": command, "args": args, "env": env}
        try:
            parameters = StdioServerParameters(**parameters_kwargs, cwd=str(cwd))
            return await self.exit_stack.enter_async_context(stdio_client(parameters))
        except Exception as exc:
            if "cwd" not in str(exc):
                raise

        parameters = StdioServerParameters(**parameters_kwargs)
        original_cwd = Path.cwd()
        os.chdir(cwd)
        try:
            return await self.exit_stack.enter_async_context(stdio_client(parameters))
        finally:
            os.chdir(original_cwd)

    async def _open_sse(self, server_config: dict[str, Any]) -> tuple[Any, Any]:
        from mcp.client.sse import sse_client

        url = server_config.get("url")
        if not url:
            raise ValueError("sse MCP server 缺少 url")
        streams = await self.exit_stack.enter_async_context(
            sse_client(url, headers=server_config.get("headers"))
        )
        return streams[0], streams[1]

    async def _open_streamable_http(
        self, server_config: dict[str, Any]
    ) -> tuple[Any, Any]:
        from mcp.client.streamable_http import streamablehttp_client

        url = server_config.get("url")
        if not url:
            raise ValueError("streamable_http MCP server 缺少 url")
        streams = await self.exit_stack.enter_async_context(
            streamablehttp_client(url, headers=server_config.get("headers"))
        )
        return streams[0], streams[1]


class TerminalMCPAgent:
    def __init__(
        self, tools: list[MCPTool], system_prompt: str = DEFAULT_SYSTEM_PROMPT
    ):
        api_key = os.getenv("OPENAI_API_KEY", "").strip()
        if not api_key or api_key == "填你的key":
            raise ValueError(
                "请先设置 OPENAI_API_KEY，或把 .env.example 复制成 .env 后填写 key"
            )

        openai_tools = [tool.to_openai_tool() for tool in tools]
        self.llm = ChatOpenAI(
            api_key=api_key,
            base_url=os.getenv("OPENAI_BASE_URL", "https://api.openai.com/v1"),
            model=os.getenv("OPENAI_MODEL", "gpt-4o-mini"),
            temperature=float(os.getenv("OPENAI_TEMPERATURE", "0.2")),
        ).bind_tools(openai_tools)

        self.tools = {tool.name: tool for tool in tools}
        self.messages: list[BaseMessage] = [SystemMessage(content=system_prompt)]

    async def ask(self, question: str) -> str:
        self.messages.append(HumanMessage(content=question))

        for _ in range(8):
            response = await self.llm.ainvoke(self.messages)
            self.messages.append(response)

            tool_calls = getattr(response, "tool_calls", None) or []
            if not tool_calls:
                return self._message_text(response)

            for tool_call in tool_calls:
                tool_name = tool_call["name"]
                tool = self.tools.get(tool_name)
                if not tool:
                    tool_result = f"工具 {tool_name} 不存在"
                else:
                    args_str = json.dumps(tool_call.get("args", {}), ensure_ascii=False)
                    desc = tool.description or tool_name
                    print(f"  ⚙ 调用工具: {desc}")
                    print(f"    参数: {args_str}")
                    tool_result = await tool.ainvoke(tool_call.get("args", {}))
                    preview = str(tool_result)[:200]
                    print(
                        f"    结果: {preview}{'...' if len(str(tool_result)) > 200 else ''}"
                    )

                self.messages.append(
                    ToolMessage(
                        content=str(tool_result),
                        tool_call_id=tool_call["id"],
                        name=tool_name,
                    )
                )

        return "工具调用轮次过多，已停止。请把问题拆小后再试。"

    def clear(self) -> None:
        system_message = self.messages[0]
        self.messages = [system_message]

    @staticmethod
    def _message_text(message: AIMessage) -> str:
        content = message.content
        if isinstance(content, str):
            return content
        return json.dumps(content, ensure_ascii=False)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="LangChain terminal agent with MCP tools."
    )
    default_config = Path(__file__).resolve().with_name("mcp_config.json")
    parser.add_argument(
        "--mcp-config",
        default=str(default_config),
        help="MCP server config file path. Default: mcp_config.json",
    )
    return parser.parse_args()


async def main() -> None:
    load_dotenv(Path(__file__).resolve().with_name(".env"))
    load_dotenv()
    args = parse_args()
    config_path = Path(args.mcp_config).resolve()

    async with MCPConnectionManager(config_path) as mcp:
        print("已连接 MCP servers。可用工具：")
        for tool in mcp.tools:
            print(f"  - {tool.name}: {tool.description}")

        agent = TerminalMCPAgent(mcp.tools)
        print(
            "\n终端 AI 已启动。输入问题开始对话；输入 tools 查看工具；clear 清空记忆；exit 退出。\n"
        )

        while True:
            try:
                user_input = input("你: ").strip()
            except (EOFError, KeyboardInterrupt):
                print("\n已退出。")
                break

            if not user_input:
                continue
            if user_input.lower() in {"exit", "quit", "q"}:
                print("已退出。")
                break
            if user_input.lower() == "clear":
                agent.clear()
                print("对话记忆已清空。")
                continue
            if user_input.lower() == "tools":
                for tool in mcp.tools:
                    print(f"  - {tool.name}: {tool.description}")
                continue

            try:
                answer = await agent.ask(user_input)
                print(f"助手: {answer}\n")
            except Exception as exc:
                print(f"出错: {exc}\n")


if __name__ == "__main__":
    asyncio.run(main())
