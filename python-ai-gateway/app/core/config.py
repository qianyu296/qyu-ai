from functools import lru_cache
import os

from dotenv import load_dotenv
from pydantic import BaseModel

load_dotenv()


class Settings(BaseModel):
    """Runtime configuration loaded from environment variables.

    The first migration stage keeps configuration intentionally small: one
    OpenAI-compatible upstream, one default fallback model, and a request
    timeout. Java remains responsible for user and business authorization.
    """

    upstream_base_url: str = ""
    upstream_api_key: str = ""
    internal_token: str = ""
    default_model: str = "gpt-4o-mini"
    request_timeout_seconds: float = 120.0

    @property
    def upstream_enabled(self) -> bool:
        return bool(self.upstream_base_url.strip() and self.upstream_api_key.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings(
        upstream_base_url=os.getenv("AI_GATEWAY_UPSTREAM_BASE_URL", "").strip(),
        upstream_api_key=os.getenv("AI_GATEWAY_UPSTREAM_API_KEY", "").strip(),
        internal_token=os.getenv("AI_GATEWAY_INTERNAL_TOKEN", "").strip(),
        default_model=os.getenv("AI_GATEWAY_DEFAULT_MODEL", "gpt-4o-mini").strip() or "gpt-4o-mini",
        request_timeout_seconds=float(os.getenv("AI_GATEWAY_REQUEST_TIMEOUT_SECONDS", "120")),
    )
