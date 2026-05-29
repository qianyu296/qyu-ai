import asyncio
import json
import os
import shutil
from datetime import datetime
from pathlib import Path
from typing import Any

from mcp.server import Server
from mcp.server.stdio import stdio_server
from mcp.types import TextContent, Tool


server = Server("filesystem-server")

# 限制可访问的根目录（安全考虑），默认为当前工作目录
ALLOWED_ROOT = Path(os.environ.get("FS_ROOT", ".")).resolve()


def safe_path(user_path: str) -> Path:
    """确保路径在允许的根目录内"""
    resolved = (ALLOWED_ROOT / user_path).resolve()
    if not str(resolved).startswith(str(ALLOWED_ROOT)):
        raise PermissionError(f"路径 {user_path} 超出允许范围 ({ALLOWED_ROOT})")
    return resolved


def format_size(size: int) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if size < 1024:
            return f"{size:.1f}{unit}"
        size /= 1024
    return f"{size:.1f}TB"


@server.list_tools()
async def list_tools() -> list[Tool]:
    return [
        Tool(
            name="read_file",
            description="读取文件内容",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件路径（相对于工作目录）"},
                    "encoding": {"type": "string", "description": "编码，默认 utf-8", "default": "utf-8"}
                },
                "required": ["path"]
            }
        ),
        Tool(
            name="write_file",
            description="写入文件内容（覆盖或创建）",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件路径"},
                    "content": {"type": "string", "description": "要写入的内容"},
                    "encoding": {"type": "string", "description": "编码，默认 utf-8", "default": "utf-8"}
                },
                "required": ["path", "content"]
            }
        ),
        Tool(
            name="append_file",
            description="追加内容到文件末尾",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件路径"},
                    "content": {"type": "string", "description": "要追加的内容"}
                },
                "required": ["path", "content"]
            }
        ),
        Tool(
            name="list_directory",
            description="列出目录内容",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "目录路径，默认为工作目录", "default": "."},
                    "recursive": {"type": "boolean", "description": "是否递归列出子目录", "default": False},
                    "max_depth": {"type": "integer", "description": "递归最大深度", "default": 3}
                }
            }
        ),
        Tool(
            name="file_info",
            description="获取文件或目录的详细信息（大小、修改时间等）",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "文件或目录路径"}
                },
                "required": ["path"]
            }
        ),
        Tool(
            name="search_files",
            description="在目录中搜索匹配模式的文件",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "搜索起始目录", "default": "."},
                    "pattern": {"type": "string", "description": "文件名匹配模式（支持 * 和 ? 通配符），如 *.py"},
                    "content_pattern": {"type": "string", "description": "文件内容搜索关键词（可选）"}
                },
                "required": ["pattern"]
            }
        ),
        Tool(
            name="create_directory",
            description="创建目录（支持多级创建）",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "目录路径"}
                },
                "required": ["path"]
            }
        ),
        Tool(
            name="move_file",
            description="移动或重命名文件/目录",
            inputSchema={
                "type": "object",
                "properties": {
                    "source": {"type": "string", "description": "源路径"},
                    "destination": {"type": "string", "description": "目标路径"}
                },
                "required": ["source", "destination"]
            }
        ),
        Tool(
            name="delete_file",
            description="删除文件或空目录",
            inputSchema={
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "要删除的文件或目录路径"}
                },
                "required": ["path"]
            }
        ),
    ]


def list_dir_recursive(path: Path, depth: int, max_depth: int) -> list[str]:
    """递归列出目录内容"""
    items = []
    indent = "  " * depth
    try:
        for entry in sorted(path.iterdir()):
            if entry.name.startswith("."):
                continue
            if entry.is_dir():
                items.append(f"{indent}📁 {entry.name}/")
                if depth < max_depth:
                    items.extend(list_dir_recursive(entry, depth + 1, max_depth))
            else:
                size = format_size(entry.stat().st_size)
                items.append(f"{indent}📄 {entry.name} ({size})")
    except PermissionError:
        items.append(f"{indent}⚠️ [权限不足]")
    return items


@server.call_tool()
async def call_tool(name: str, arguments: dict[str, Any]) -> list[TextContent]:
    try:
        if name == "read_file":
            file_path = safe_path(arguments["path"])
            encoding = arguments.get("encoding", "utf-8")
            if not file_path.exists():
                return [TextContent(type="text", text=f"文件不存在: {arguments['path']}")]
            if file_path.stat().st_size > 1024 * 1024:  # 1MB limit
                return [TextContent(type="text", text="文件过大（超过1MB），请指定读取范围")]
            content = file_path.read_text(encoding=encoding)
            return [TextContent(type="text", text=content)]

        elif name == "write_file":
            file_path = safe_path(arguments["path"])
            encoding = arguments.get("encoding", "utf-8")
            file_path.parent.mkdir(parents=True, exist_ok=True)
            file_path.write_text(arguments["content"], encoding=encoding)
            return [TextContent(type="text", text=f"已写入文件: {arguments['path']} ({format_size(len(arguments['content'].encode(encoding)))})")]

        elif name == "append_file":
            file_path = safe_path(arguments["path"])
            file_path.parent.mkdir(parents=True, exist_ok=True)
            with file_path.open("a", encoding="utf-8") as f:
                f.write(arguments["content"])
            return [TextContent(type="text", text=f"已追加内容到: {arguments['path']}")]

        elif name == "list_directory":
            dir_path = safe_path(arguments.get("path", "."))
            recursive = arguments.get("recursive", False)
            max_depth = arguments.get("max_depth", 3)

            if not dir_path.exists():
                return [TextContent(type="text", text=f"目录不存在: {arguments.get('path', '.')}")]

            if recursive:
                items = list_dir_recursive(dir_path, 0, max_depth)
            else:
                items = []
                for entry in sorted(dir_path.iterdir()):
                    if entry.name.startswith("."):
                        continue
                    if entry.is_dir():
                        items.append(f"📁 {entry.name}/")
                    else:
                        size = format_size(entry.stat().st_size)
                        items.append(f"📄 {entry.name} ({size})")

            result = f"目录: {dir_path.relative_to(ALLOWED_ROOT)}\n" + "\n".join(items) if items else "目录为空"
            return [TextContent(type="text", text=result)]

        elif name == "file_info":
            file_path = safe_path(arguments["path"])
            if not file_path.exists():
                return [TextContent(type="text", text=f"路径不存在: {arguments['path']}")]
            stat = file_path.stat()
            info = {
                "路径": str(file_path.relative_to(ALLOWED_ROOT)),
                "类型": "目录" if file_path.is_dir() else "文件",
                "大小": format_size(stat.st_size),
                "修改时间": datetime.fromtimestamp(stat.st_mtime).strftime("%Y-%m-%d %H:%M:%S"),
                "创建时间": datetime.fromtimestamp(stat.st_ctime).strftime("%Y-%m-%d %H:%M:%S"),
            }
            if file_path.is_file():
                info["扩展名"] = file_path.suffix or "无"
            result = "\n".join(f"{k}: {v}" for k, v in info.items())
            return [TextContent(type="text", text=result)]

        elif name == "search_files":
            dir_path = safe_path(arguments.get("path", "."))
            pattern = arguments["pattern"]
            content_pattern = arguments.get("content_pattern")

            matches = []
            for file_path in dir_path.rglob(pattern):
                if not str(file_path.resolve()).startswith(str(ALLOWED_ROOT)):
                    continue
                if file_path.name.startswith("."):
                    continue

                if content_pattern:
                    try:
                        text = file_path.read_text(encoding="utf-8", errors="ignore")
                        if content_pattern not in text:
                            continue
                    except (PermissionError, IsADirectoryError):
                        continue

                rel = file_path.relative_to(ALLOWED_ROOT)
                matches.append(str(rel))

                if len(matches) >= 50:
                    matches.append("... (结果过多，仅显示前50个)")
                    break

            result = f"搜索 '{pattern}'" + (f" 包含 '{content_pattern}'" if content_pattern else "") + f":\n"
            result += "\n".join(f"  {m}" for m in matches) if matches else "  未找到匹配文件"
            return [TextContent(type="text", text=result)]

        elif name == "create_directory":
            dir_path = safe_path(arguments["path"])
            dir_path.mkdir(parents=True, exist_ok=True)
            return [TextContent(type="text", text=f"已创建目录: {arguments['path']}")]

        elif name == "move_file":
            src = safe_path(arguments["source"])
            dst = safe_path(arguments["destination"])
            if not src.exists():
                return [TextContent(type="text", text=f"源路径不存在: {arguments['source']}")]
            shutil.move(str(src), str(dst))
            return [TextContent(type="text", text=f"已移动: {arguments['source']} -> {arguments['destination']}")]

        elif name == "delete_file":
            file_path = safe_path(arguments["path"])
            if not file_path.exists():
                return [TextContent(type="text", text=f"路径不存在: {arguments['path']}")]
            if file_path.is_dir():
                if any(file_path.iterdir()):
                    return [TextContent(type="text", text="目录非空，拒绝删除（安全考虑）")]
                file_path.rmdir()
            else:
                file_path.unlink()
            return [TextContent(type="text", text=f"已删除: {arguments['path']}")]

        else:
            raise ValueError(f"未知工具: {name}")

    except PermissionError as e:
        return [TextContent(type="text", text=f"权限错误: {e}")]
    except Exception as e:
        return [TextContent(type="text", text=f"错误: {e}")]


async def main() -> None:
    async with stdio_server() as (read_stream, write_stream):
        await server.run(
            read_stream,
            write_stream,
            server.create_initialization_options()
        )


if __name__ == "__main__":
    asyncio.run(main())
