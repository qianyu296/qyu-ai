import os
from functools import lru_cache
from pathlib import Path

from dotenv import load_dotenv
from pydantic import BaseModel

GATEWAY_ROOT = Path(__file__).resolve().parents[2]

# Match the terminal MCP agent behavior: always load the gateway-local .env
# first. Existing shell environment variables still win because python-dotenv
# does not override them by default.
load_dotenv(GATEWAY_ROOT / ".env")
load_dotenv()


class Settings(BaseModel):
    """Runtime configuration loaded from environment variables.

    The first migration stage keeps configuration intentionally small: one
    OpenAI-compatible upstream, one default fallback model, and a request
    timeout. The engine switch lets the gateway gray-release LangChain while
    keeping the direct httpx path available for quick rollback.
    """

    engine: str = "httpx"
    internal_token: str = ""
    mcp_agent_enabled: bool = False
    mcp_config_path: str = "mcp_config.json"
    max_tool_rounds: int = 8
    async_task_max_tool_rounds: int = 50
    async_task_poll_interval_seconds: float = 5.0
    default_model: str = "gpt-4o-mini"
    request_timeout_seconds: float = 120.0
    timezone: str = "Asia/Shanghai"
    redis_url: str = ""
    redis_password: str = ""
    redis_key_prefix: str = "ai-gateway"
    redis_memory_ttl_seconds: int = 86400
    compression_model: str = ""
    compression_base_url: str = ""
    compression_api_key: str = ""


@lru_cache
def get_settings() -> Settings:
    engine = os.getenv("AI_GATEWAY_ENGINE", "httpx").strip().lower() or "httpx"
    if engine not in {"httpx", "langchain"}:
        engine = "httpx"

    return Settings(
        engine=engine,
        internal_token=os.getenv("AI_GATEWAY_INTERNAL_TOKEN", "").strip(),
        mcp_agent_enabled=os.getenv("AI_GATEWAY_MCP_AGENT_ENABLED", "false").strip().lower() == "true",
        mcp_config_path=os.getenv("AI_GATEWAY_MCP_CONFIG_PATH", "mcp_config.json").strip() or "mcp_config.json",
        max_tool_rounds=max(1, int(os.getenv("AI_GATEWAY_MAX_TOOL_ROUNDS", "8"))),
        async_task_max_tool_rounds=max(1, int(os.getenv("AI_GATEWAY_ASYNC_TASK_MAX_TOOL_ROUNDS", "50"))),
        async_task_poll_interval_seconds=max(0.0, float(os.getenv("AI_GATEWAY_ASYNC_TASK_POLL_INTERVAL_SECONDS", "5"))),
        default_model=os.getenv("AI_GATEWAY_DEFAULT_MODEL", "gpt-4o-mini").strip() or "gpt-4o-mini",
        request_timeout_seconds=float(os.getenv("AI_GATEWAY_REQUEST_TIMEOUT_SECONDS", "120")),
        timezone=os.getenv("AI_GATEWAY_TIMEZONE", "Asia/Shanghai").strip() or "Asia/Shanghai",
        redis_url=os.getenv("AI_GATEWAY_REDIS_URL", "").strip(),
        redis_password=os.getenv("AI_GATEWAY_REDIS_PASSWORD", "").strip(),
        redis_key_prefix=os.getenv("AI_GATEWAY_REDIS_KEY_PREFIX", "ai-gateway").strip() or "ai-gateway",
        redis_memory_ttl_seconds=max(60, int(os.getenv("AI_GATEWAY_REDIS_MEMORY_TTL_SECONDS", "86400"))),
        compression_model=os.getenv("AI_GATEWAY_COMPRESSION_MODEL", "").strip(),
        compression_base_url=os.getenv("AI_GATEWAY_COMPRESSION_BASE_URL", "").strip(),
        compression_api_key=os.getenv("AI_GATEWAY_COMPRESSION_API_KEY", "").strip(),
    )
