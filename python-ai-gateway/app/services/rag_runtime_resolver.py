from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from app.schemas.rag import RagRuntimeConfig


@dataclass(frozen=True)
class ResolvedEmbeddingRuntime:
    """Embedding runtime resolved inside Python from raw runtime and upstream config."""

    base_url: str
    api_key: str
    source_type: str
    upstream_id: str
    upstream_name: str
    model_name: str


class RagRuntimeResolver:
    """Resolve embedding runtime connection details for Python-side RAG."""

    def resolve(self, runtime: RagRuntimeConfig) -> ResolvedEmbeddingRuntime:
        self._ensure_embedding_enabled(runtime)

        openai_config = runtime.openai_config or {}
        upstream_id = self._first_text(
            openai_config.get("upstreamId"),
            openai_config.get("upstream_id"),
        )
        base_url = self._first_text(
            openai_config.get("baseUrl"),
            openai_config.get("base_url"),
        )
        api_key = self._first_text(
            openai_config.get("apiKey"),
            openai_config.get("api_key"),
        )
        if base_url and api_key:
            return ResolvedEmbeddingRuntime(
                base_url=base_url,
                api_key=api_key,
                source_type="manual",
                upstream_id="",
                upstream_name="",
                model_name=self.resolve_model_name(runtime),
            )

        upstreams = self._gateway_upstreams(runtime)
        if upstream_id:
            for upstream in upstreams:
                if upstream["id"] != upstream_id:
                    continue
                if not upstream["enabled"]:
                    raise ValueError("Embedding 上游渠道已禁用")
                return self._require_connection(upstream, "upstream", runtime, "Embedding 上游渠道配置不完整")
            raise ValueError("Embedding 上游渠道不存在")

        default_upstream_id = self._first_text(
            runtime.gateway_openai_config.get("OPENAI_DEFAULT_UPSTREAM_ID"),
            runtime.gateway_openai_config.get("openaiDefaultUpstreamId"),
            runtime.gateway_openai_config.get("openai_default_upstream_id"),
        )
        if default_upstream_id:
            for upstream in upstreams:
                if upstream["id"] == default_upstream_id and upstream["enabled"]:
                    return self._require_connection(upstream, "default_upstream", runtime, "默认上游渠道配置不完整")

        for upstream in upstreams:
            if upstream["enabled"]:
                return self._require_connection(upstream, "fallback_upstream", runtime, "可用上游渠道配置不完整")

        raise ValueError("尚未配置可用的 Embedding 上游渠道")

    def resolve_model_name(self, runtime: RagRuntimeConfig) -> str:
        model_name = (runtime.embedding_model or "").strip()
        return model_name or "text-embedding-3-small"

    def _gateway_upstreams(self, runtime: RagRuntimeConfig) -> list[dict[str, Any]]:
        payload = runtime.gateway_openai_config or {}
        raw_upstreams = (
            payload.get("OPENAI_UPSTREAMS")
            or payload.get("openaiUpstreams")
            or payload.get("openai_upstreams")
            or []
        )
        upstreams: list[dict[str, Any]] = []
        for item in raw_upstreams:
            if not isinstance(item, dict):
                continue
            upstreams.append(
                {
                    "id": self._first_text(item.get("id"), item.get("ID")),
                    "name": self._first_text(item.get("name"), item.get("NAME")),
                    "base_url": self._first_text(
                        item.get("baseUrl"),
                        item.get("base_url"),
                        item.get("BASE_URL"),
                    ),
                    "api_key": self._first_text(
                        item.get("apiKey"),
                        item.get("api_key"),
                        item.get("API_KEY"),
                    ),
                    "enabled": self._bool_value(
                        item.get("enabled"),
                        item.get("is_enabled"),
                        item.get("IS_ENABLED"),
                        item.get("ENABLED"),
                    ),
                }
            )
        return upstreams

    def _require_connection(
        self,
        upstream: dict[str, Any],
        source_type: str,
        runtime: RagRuntimeConfig,
        message: str,
    ) -> ResolvedEmbeddingRuntime:
        base_url = self._first_text(upstream.get("base_url"))
        api_key = self._first_text(upstream.get("api_key"))
        if not base_url or not api_key:
            raise ValueError(message)
        return ResolvedEmbeddingRuntime(
            base_url=base_url,
            api_key=api_key,
            source_type=source_type,
            upstream_id=self._first_text(upstream.get("id")),
            upstream_name=self._first_text(upstream.get("name")),
            model_name=self.resolve_model_name(runtime),
        )

    def _ensure_embedding_enabled(self, runtime: RagRuntimeConfig) -> None:
        if not runtime.enabled:
            raise ValueError("RAG Embedding 未启用")
        if runtime.embedding_engine.strip().lower() != "openai":
            raise ValueError(f"当前仅支持 openai 兼容 embedding: {runtime.embedding_engine}")

    def _first_text(self, *values: Any) -> str:
        for value in values:
            if value is None:
                continue
            text = str(value).strip()
            if text:
                return text
        return ""

    def _bool_value(self, *values: Any) -> bool:
        for value in values:
            if isinstance(value, bool):
                return value
            if value is None:
                continue
            text = str(value).strip().lower()
            if text in {"true", "1", "yes", "on"}:
                return True
            if text in {"false", "0", "no", "off"}:
                return False
        return False
