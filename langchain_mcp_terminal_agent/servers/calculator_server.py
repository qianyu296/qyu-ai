import asyncio
import math
from typing import Any

from mcp.server import Server
from mcp.server.stdio import stdio_server
from mcp.types import TextContent, Tool


server = Server("calculator-server")

SAFE_GLOBALS = {name: getattr(math, name) for name in dir(math) if not name.startswith("_")}
SAFE_GLOBALS.update({"abs": abs, "round": round, "min": min, "max": max})


@server.list_tools()
async def list_tools() -> list[Tool]:
    return [
        Tool(
            name="evaluate",
            description=(
                "计算数学表达式。支持四则运算、幂运算(**)、取模(%)、括号，"
                "以及 math 模块函数（sin/cos/log/sqrt/pi/e 等）。"
                "示例：'2**10'、'math.sqrt(2)'、'math.log(100, 10)'"
            ),
            inputSchema={
                "type": "object",
                "properties": {
                    "expression": {
                        "type": "string",
                        "description": "要计算的数学表达式"
                    }
                },
                "required": ["expression"]
            }
        )
    ]


@server.call_tool()
async def call_tool(name: str, arguments: dict[str, Any]) -> list[TextContent]:
    if name != "evaluate":
        return [TextContent(type="text", text=f"未知工具: {name}")]
    try:
        expression = arguments["expression"]
        result = eval(expression, {"__builtins__": {}, "math": math}, SAFE_GLOBALS)
        return [TextContent(type="text", text=str(result))]
    except Exception as e:
        return [TextContent(type="text", text=f"计算错误: {e}")]


async def main() -> None:
    async with stdio_server() as (read_stream, write_stream):
        await server.run(read_stream, write_stream, server.create_initialization_options())


if __name__ == "__main__":
    asyncio.run(main())
