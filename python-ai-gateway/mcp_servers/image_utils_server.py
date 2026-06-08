import asyncio
import base64
import hashlib
import json
import tempfile
from pathlib import Path
from urllib.parse import urlparse

import httpx
from mcp.server import Server
from mcp.server.stdio import stdio_server
from mcp.types import TextContent, Tool

server = Server("image-utils-server")

CACHE_DIR = Path(tempfile.gettempdir()) / "image_utils_cache"
CACHE_DIR.mkdir(exist_ok=True)
MAX_CACHE_FILES = 20


def _guess_mime(url: str) -> str:
    lower = url.lower().split("?")[0].split("#")[0]
    if lower.endswith(".png"):
        return "image/png"
    if lower.endswith(".webp"):
        return "image/webp"
    if lower.endswith(".gif"):
        return "image/gif"
    if lower.endswith(".bmp"):
        return "image/bmp"
    return "image/jpeg"


def _validate_url(url: str) -> str:
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        raise ValueError(f"仅支持 http/https 协议: {parsed.scheme}")
    if not parsed.netloc:
        raise ValueError("无效的 URL，缺少域名")
    return url


def _cleanup_cache() -> None:
    files = sorted(CACHE_DIR.glob("*.json"), key=lambda f: f.stat().st_mtime)
    while len(files) > MAX_CACHE_FILES:
        files.pop(0).unlink(missing_ok=True)


@server.list_tools()
async def list_tools() -> list[Tool]:
    return [
        Tool(
            name="url_to_base64",
            description=(
                "下载已有图片 URL 并转换为 base64 编码（不生成新图片）。"
                "返回一个缓存文件路径，可直接传给 edit_image 的 image_url 参数。"
                "不需要手动读取文件内容，直接把返回的路径传给下一个工具即可。"
            ),
            inputSchema={
                "type": "object",
                "properties": {
                    "url": {
                        "type": "string",
                        "description": "图片的 HTTP/HTTPS URL 地址",
                    },
                },
                "required": ["url"],
            },
        ),
    ]


@server.call_tool()
async def call_tool(name: str, arguments: dict) -> list[TextContent]:
    try:
        if name == "url_to_base64":
            url = arguments.get("url", "").strip()
            if not url:
                return [TextContent(type="text", text="错误: url 参数不能为空")]

            _validate_url(url)

            async with httpx.AsyncClient(timeout=30, follow_redirects=True) as client:
                resp = await client.get(url)
                resp.raise_for_status()

            content_type = resp.headers.get("content-type", "")
            if "image" not in content_type and not _guess_mime(url).startswith("image/"):
                return [TextContent(type="text", text=f"错误: URL 返回的内容不是图片 (content-type: {content_type})")]

            mime = content_type.split(";")[0].strip() if "image" in content_type else _guess_mime(url)
            b64 = base64.b64encode(resp.content).decode("ascii")
            data_uri = f"data:{mime};base64,{b64}"

            content_hash = hashlib.md5(resp.content).hexdigest()[:12]
            cache_file = CACHE_DIR / f"{content_hash}.json"
            cache_file.write_text(json.dumps({"data_uri": data_uri, "mime": mime, "source_url": url}), encoding="utf-8")

            _cleanup_cache()

            size_kb = len(resp.content) / 1024
            return [
                TextContent(
                    type="text",
                    text=(
                        f"图片已转换成功并缓存。\n"
                        f"格式: {mime}\n"
                        f"大小: {size_kb:.1f} KB\n"
                        f"缓存路径: {cache_file}\n"
                        f"\n请将上面的缓存路径直接作为 image_url 参数传给 edit_image 工具。"
                    ),
                )
            ]

        return [TextContent(type="text", text=f"未知工具: {name}")]

    except httpx.HTTPStatusError as e:
        return [TextContent(type="text", text=f"下载失败: HTTP {e.response.status_code} - {e.response.url}")]
    except Exception as e:
        return [TextContent(type="text", text=f"错误: {type(e).__name__}: {e}")]


async def main() -> None:
    async with stdio_server() as (read_stream, write_stream):
        await server.run(read_stream, write_stream, server.create_initialization_options())


if __name__ == "__main__":
    asyncio.run(main())
