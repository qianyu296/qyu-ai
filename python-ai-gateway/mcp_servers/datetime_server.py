import asyncio
from datetime import datetime, timedelta, timezone
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from mcp.server import Server
from mcp.server.stdio import stdio_server
from mcp.types import TextContent, Tool


server = Server("datetime-server")


COMMON_TIMEZONES = [
    "Asia/Shanghai", "Asia/Tokyo", "Asia/Seoul", "Asia/Singapore",
    "America/New_York", "America/Los_Angeles", "America/Chicago",
    "Europe/London", "Europe/Paris", "Europe/Berlin",
    "Australia/Sydney", "Pacific/Auckland", "UTC"
]


@server.list_tools()
async def list_tools() -> list[Tool]:
    return [
        Tool(
            name="now",
            description="获取当前日期和时间（可指定时区）",
            inputSchema={
                "type": "object",
                "properties": {
                    "timezone": {
                        "type": "string",
                        "description": "时区名称，如 Asia/Shanghai、America/New_York、UTC。默认为系统本地时区"
                    }
                }
            }
        ),
        Tool(
            name="convert_timezone",
            description="将时间从一个时区转换到另一个时区",
            inputSchema={
                "type": "object",
                "properties": {
                    "time_str": {
                        "type": "string",
                        "description": "时间字符串，格式为 YYYY-MM-DD HH:MM:SS"
                    },
                    "from_tz": {
                        "type": "string",
                        "description": "源时区，如 Asia/Shanghai"
                    },
                    "to_tz": {
                        "type": "string",
                        "description": "目标时区，如 America/New_York"
                    }
                },
                "required": ["time_str", "from_tz", "to_tz"]
            }
        ),
        Tool(
            name="date_diff",
            description="计算两个日期之间的差值（天数）",
            inputSchema={
                "type": "object",
                "properties": {
                    "date1": {
                        "type": "string",
                        "description": "第一个日期，格式为 YYYY-MM-DD"
                    },
                    "date2": {
                        "type": "string",
                        "description": "第二个日期，格式为 YYYY-MM-DD"
                    }
                },
                "required": ["date1", "date2"]
            }
        ),
        Tool(
            name="date_add",
            description="在日期上加减天数/小时/分钟",
            inputSchema={
                "type": "object",
                "properties": {
                    "date_str": {
                        "type": "string",
                        "description": "起始日期时间，格式为 YYYY-MM-DD 或 YYYY-MM-DD HH:MM:SS"
                    },
                    "days": {"type": "number", "description": "增加的天数（可为负数）", "default": 0},
                    "hours": {"type": "number", "description": "增加的小时数（可为负数）", "default": 0},
                    "minutes": {"type": "number", "description": "增加的分钟数（可为负数）", "default": 0}
                },
                "required": ["date_str"]
            }
        ),
        Tool(
            name="format_timestamp",
            description="将 Unix 时间戳转换为可读日期时间",
            inputSchema={
                "type": "object",
                "properties": {
                    "timestamp": {
                        "type": "number",
                        "description": "Unix 时间戳（秒）"
                    },
                    "timezone": {
                        "type": "string",
                        "description": "目标时区，默认 UTC"
                    }
                },
                "required": ["timestamp"]
            }
        ),
        Tool(
            name="to_timestamp",
            description="将日期时间字符串转换为 Unix 时间戳",
            inputSchema={
                "type": "object",
                "properties": {
                    "date_str": {
                        "type": "string",
                        "description": "日期时间字符串，格式为 YYYY-MM-DD HH:MM:SS"
                    },
                    "timezone": {
                        "type": "string",
                        "description": "时间所在时区，默认 UTC"
                    }
                },
                "required": ["date_str"]
            }
        ),
        Tool(
            name="list_timezones",
            description="列出常用时区及其当前时间",
            inputSchema={
                "type": "object",
                "properties": {}
            }
        ),
        Tool(
            name="weekday",
            description="查询某个日期是星期几",
            inputSchema={
                "type": "object",
                "properties": {
                    "date_str": {
                        "type": "string",
                        "description": "日期，格式为 YYYY-MM-DD"
                    }
                },
                "required": ["date_str"]
            }
        ),
    ]


WEEKDAY_NAMES = ["星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"]
FIXED_TIMEZONE_FALLBACKS = {
    "UTC": timezone.utc,
    "Etc/UTC": timezone.utc,
    "Asia/Shanghai": timezone(timedelta(hours=8), "CST"),
    "Asia/Singapore": timezone(timedelta(hours=8), "SGT"),
    "Asia/Tokyo": timezone(timedelta(hours=9), "JST"),
    "Asia/Seoul": timezone(timedelta(hours=9), "KST"),
    "Europe/London": timezone.utc,
    "Europe/Paris": timezone(timedelta(hours=1), "CET"),
    "Europe/Berlin": timezone(timedelta(hours=1), "CET"),
    "America/New_York": timezone(timedelta(hours=-5), "EST"),
    "America/Chicago": timezone(timedelta(hours=-6), "CST"),
    "America/Los_Angeles": timezone(timedelta(hours=-8), "PST"),
}


def safe_zoneinfo(tz_name: str):
    """在精简 Python 环境缺少 IANA tzdata 时，给常用时区提供固定偏移兜底。"""
    try:
        return ZoneInfo(tz_name)
    except ZoneInfoNotFoundError:
        fallback = FIXED_TIMEZONE_FALLBACKS.get(tz_name)
        if fallback is not None:
            return fallback
        raise


def parse_datetime(s: str) -> datetime:
    """尝试多种格式解析日期时间字符串"""
    for fmt in ("%Y-%m-%d %H:%M:%S", "%Y-%m-%d", "%Y/%m/%d %H:%M:%S", "%Y/%m/%d"):
        try:
            return datetime.strptime(s, fmt)
        except ValueError:
            continue
    raise ValueError(f"无法解析日期时间: {s}，请使用 YYYY-MM-DD 或 YYYY-MM-DD HH:MM:SS 格式")


@server.call_tool()
async def call_tool(name: str, arguments: dict[str, Any]) -> list[TextContent]:
    try:
        if name == "now":
            tz_name = arguments.get("timezone")
            if tz_name:
                tz = safe_zoneinfo(tz_name)
            else:
                tz = None
            now = datetime.now(tz)
            result = now.strftime("%Y-%m-%d %H:%M:%S %Z (UTC%z)")

        elif name == "convert_timezone":
            dt = parse_datetime(arguments["time_str"])
            from_tz = safe_zoneinfo(arguments["from_tz"])
            to_tz = safe_zoneinfo(arguments["to_tz"])
            dt_with_tz = dt.replace(tzinfo=from_tz)
            converted = dt_with_tz.astimezone(to_tz)
            result = f"{arguments['time_str']} ({arguments['from_tz']}) = {converted.strftime('%Y-%m-%d %H:%M:%S')} ({arguments['to_tz']})"

        elif name == "date_diff":
            d1 = parse_datetime(arguments["date1"])
            d2 = parse_datetime(arguments["date2"])
            diff = (d2 - d1).days
            result = f"{arguments['date1']} 到 {arguments['date2']} 相差 {diff} 天"

        elif name == "date_add":
            dt = parse_datetime(arguments["date_str"])
            days = arguments.get("days", 0)
            hours = arguments.get("hours", 0)
            minutes = arguments.get("minutes", 0)
            new_dt = dt + timedelta(days=days, hours=hours, minutes=minutes)
            result = f"{arguments['date_str']} + ({days}天 {hours}小时 {minutes}分钟) = {new_dt.strftime('%Y-%m-%d %H:%M:%S')}"

        elif name == "format_timestamp":
            ts = arguments["timestamp"]
            tz_name = arguments.get("timezone", "UTC")
            tz = safe_zoneinfo(tz_name)
            dt = datetime.fromtimestamp(ts, tz=tz)
            result = dt.strftime(f"%Y-%m-%d %H:%M:%S %Z")

        elif name == "to_timestamp":
            dt = parse_datetime(arguments["date_str"])
            tz_name = arguments.get("timezone", "UTC")
            tz = safe_zoneinfo(tz_name)
            dt_with_tz = dt.replace(tzinfo=tz)
            result = str(int(dt_with_tz.timestamp()))

        elif name == "list_timezones":
            lines = []
            for tz_name in COMMON_TIMEZONES:
                tz = safe_zoneinfo(tz_name)
                now = datetime.now(tz)
                lines.append(f"  {tz_name:<25} {now.strftime('%Y-%m-%d %H:%M:%S')}")
            result = "常用时区当前时间:\n" + "\n".join(lines)

        elif name == "weekday":
            dt = parse_datetime(arguments["date_str"])
            wd = WEEKDAY_NAMES[dt.weekday()]
            result = f"{arguments['date_str']} 是 {wd}"

        else:
            raise ValueError(f"未知工具: {name}")

        return [TextContent(type="text", text=result)]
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
