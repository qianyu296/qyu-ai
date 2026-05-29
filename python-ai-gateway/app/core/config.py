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
    upstream_base_url: str = ""
    upstream_api_key: str = ""
    internal_token: str = ""
    java_internal_base_url: str = ""
    java_internal_token: str = ""
    tool_loop_enabled: bool = False
    mcp_agent_enabled: bool = False
    mcp_config_path: str = ""
    max_tool_rounds: int = 8
    default_model: str = "gpt-4o-mini"
    request_timeout_seconds: float = 120.0

    @property
    def upstream_enabled(self) -> bool:
        return bool(self.upstream_base_url.strip() and self.upstream_api_key.strip())

    @property
    def java_tool_execution_enabled(self) -> bool:
        return bool(self.tool_loop_enabled and self.java_internal_base_url.strip() and self.java_internal_token.strip())


@lru_cache
def get_settings() -> Settings:
    engine = os.getenv("AI_GATEWAY_ENGINE", "httpx").strip().lower() or "httpx"
    if engine not in {"httpx", "langchain"}:
        engine = "httpx"

    return Settings(
        engine=engine,
        upstream_base_url=os.getenv("AI_GATEWAY_UPSTREAM_BASE_URL", "").strip(),
        upstream_api_key=os.getenv("AI_GATEWAY_UPSTREAM_API_KEY", "").strip(),
        internal_token=os.getenv("AI_GATEWAY_INTERNAL_TOKEN", "").strip(),
        java_internal_base_url=os.getenv("AI_GATEWAY_JAVA_INTERNAL_BASE_URL", "").strip(),
        java_internal_token=os.getenv("AI_GATEWAY_JAVA_INTERNAL_TOKEN", "").strip(),
        tool_loop_enabled=os.getenv("AI_GATEWAY_TOOL_LOOP_ENABLED", "false").strip().lower() == "true",
        mcp_agent_enabled=os.getenv("AI_GATEWAY_MCP_AGENT_ENABLED", "false").strip().lower() == "true",
        mcp_config_path=os.getenv("AI_GATEWAY_MCP_CONFIG_PATH", "").strip(),
        max_tool_rounds=max(1, int(os.getenv("AI_GATEWAY_MAX_TOOL_ROUNDS", "8"))),
        default_model=os.getenv("AI_GATEWAY_DEFAULT_MODEL", "gpt-4o-mini").strip() or "gpt-4o-mini",
        request_timeout_seconds=float(os.getenv("AI_GATEWAY_REQUEST_TIMEOUT_SECONDS", "120")),
    )
