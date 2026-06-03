from __future__ import annotations

import json
from dataclasses import dataclass, replace
from typing import Any

from app.core.config import Settings


@dataclass(frozen=True)
class RedisMemoryState:
    """Redis memory cache state exposed through context_status."""

    provider: str
    status: str
    hit: bool
    reads: int = 0
    writes: int = 0
    rebuilds: int = 0
    error: str | None = None
    summary: str = ""
    memory_meta: dict[str, Any] | None = None


@dataclass(frozen=True)
class RedisRecentWindowState:
    """Redis hot-window state for recently used chat messages."""

    provider: str
    status: str
    hit: bool
    messages: list[dict[str, Any]] | None = None
    reads: int = 0
    writes: int = 0
    error: str | None = None


class RedisMemoryCache:
    """Optional Redis cache for derived conversation memory.

    Redis is only a rebuildable acceleration layer. Java remains authoritative
    for chat history, permissions, files, and knowledge metadata. Any Redis
    failure is reported as cache status and never blocks context assembly.
    """

    def __init__(self, settings: Settings) -> None:
        self.settings = settings

    def read(self, *, chat_id: str | None, user_id: str | None) -> RedisMemoryState:
        if not self.settings.redis_url:
            return RedisMemoryState(provider="disabled", status="disabled", hit=False)
        if not chat_id or not user_id:
            return RedisMemoryState(provider="redis", status="skipped", hit=False)

        try:
            client = self._client()
            user_state = self._read_key_pair(
                client=client,
                summary_key=self._user_key(user_id, chat_id, "summary"),
                meta_key=self._user_key(user_id, chat_id, "memory_meta"),
                user_id=user_id,
                require_meta_user_match=False,
            )
            if user_state.hit or user_state.status == "user_mismatch":
                return user_state

            legacy_state = self._read_key_pair(
                client=client,
                summary_key=self._legacy_key(chat_id, "summary"),
                meta_key=self._legacy_key(chat_id, "memory_meta"),
                user_id=user_id,
                require_meta_user_match=True,
            )
            if legacy_state.hit or legacy_state.status in {"user_mismatch", "legacy_unverified"}:
                return replace(legacy_state, reads=user_state.reads + legacy_state.reads)

            return RedisMemoryState(provider="redis", status="miss", hit=False, reads=2)
        except Exception as exception:
            return RedisMemoryState(provider="redis", status="error", hit=False, reads=1, error=str(exception))

    def write(
        self,
        *,
        chat_id: str | None,
        user_id: str | None,
        memory_patch: dict[str, Any] | None,
    ) -> RedisMemoryState:
        if not self.settings.redis_url:
            return RedisMemoryState(provider="disabled", status="disabled", hit=False)
        if not chat_id or not user_id or not memory_patch:
            return RedisMemoryState(provider="redis", status="skipped", hit=False)

        try:
            client = self._client()
            ttl = self.settings.redis_memory_ttl_seconds
            summary = str(memory_patch.get("summary") or "")
            meta = {
                "user_id": user_id,
                "chat_id": chat_id,
                "coveredMessageIds": memory_patch.get("coveredMessageIds") or [],
                "lastSummarizedMessageId": memory_patch.get("lastSummarizedMessageId"),
                "algorithm": memory_patch.get("algorithm"),
                "updatedAt": memory_patch.get("updatedAt"),
            }
            if summary:
                client.setex(self._user_key(user_id, chat_id, "summary"), ttl, summary)
            client.setex(self._user_key(user_id, chat_id, "memory_meta"), ttl, json.dumps(meta, ensure_ascii=False))
            return RedisMemoryState(provider="redis", status="write_ok", hit=True, writes=1)
        except Exception as exception:
            return RedisMemoryState(provider="redis", status="write_error", hit=False, writes=1, error=str(exception))

    def read_recent(self, *, chat_id: str | None, user_id: str | None) -> RedisRecentWindowState:
        if not self.settings.redis_url:
            return RedisRecentWindowState(provider="disabled", status="disabled", hit=False)
        if not chat_id or not user_id:
            return RedisRecentWindowState(provider="redis", status="skipped", hit=False)

        try:
            payload = self._client().get(self._user_key(user_id, chat_id, "recent"))
            if not payload:
                return RedisRecentWindowState(provider="redis", status="miss", hit=False, reads=1)
            messages = self._json_list(payload)
            if not messages:
                return RedisRecentWindowState(provider="redis", status="invalid", hit=False, reads=1)
            return RedisRecentWindowState(provider="redis", status="hit", hit=True, messages=messages, reads=1)
        except Exception as exception:
            return RedisRecentWindowState(provider="redis", status="error", hit=False, reads=1, error=str(exception))

    def write_recent(
        self,
        *,
        chat_id: str | None,
        user_id: str | None,
        messages: list[dict[str, Any]] | None,
    ) -> RedisRecentWindowState:
        if not self.settings.redis_url:
            return RedisRecentWindowState(provider="disabled", status="disabled", hit=False)
        if not chat_id or not user_id or not messages:
            return RedisRecentWindowState(provider="redis", status="skipped", hit=False)

        try:
            self._client().setex(
                self._user_key(user_id, chat_id, "recent"),
                self.settings.redis_memory_ttl_seconds,
                json.dumps(messages, ensure_ascii=False),
            )
            return RedisRecentWindowState(provider="redis", status="write_ok", hit=True, writes=1)
        except Exception as exception:
            return RedisRecentWindowState(provider="redis", status="write_error", hit=False, writes=1, error=str(exception))

    def purge_chat(self, *, chat_id: str | None, user_id: str | None) -> dict[str, Any]:
        if not self.settings.redis_url:
            return {"provider": "disabled", "status": "disabled", "deletedKeys": 0}
        if not chat_id or not user_id:
            return {"provider": "redis", "status": "skipped", "deletedKeys": 0}

        keys = [
            self._user_key(user_id, chat_id, "summary"),
            self._user_key(user_id, chat_id, "memory_meta"),
            self._user_key(user_id, chat_id, "recent"),
            self._legacy_key(chat_id, "summary"),
            self._legacy_key(chat_id, "memory_meta"),
        ]
        try:
            deleted = self._client().delete(*keys)
            return {
                "provider": "redis",
                "status": "purged",
                "deletedKeys": int(deleted or 0),
                "keys": keys,
            }
        except Exception as exception:
            return {
                "provider": "redis",
                "status": "error",
                "deletedKeys": 0,
                "error": str(exception),
            }

    def _client(self):
        import redis

        connection_kwargs = {
            "socket_connect_timeout": 0.5,
            "socket_timeout": 0.5,
        }
        if self.settings.redis_password:
            connection_kwargs["password"] = self.settings.redis_password
        return redis.Redis.from_url(self.settings.redis_url, **connection_kwargs)

    def _read_key_pair(
        self,
        *,
        client: Any,
        summary_key: str,
        meta_key: str,
        user_id: str,
        require_meta_user_match: bool,
    ) -> RedisMemoryState:
        summary = client.get(summary_key)
        meta_raw = client.get(meta_key)
        summary_text = summary.decode("utf-8") if isinstance(summary, bytes) else (summary or "")
        memory_meta = self._json_loads(meta_raw)
        cached_user_id = str(memory_meta.get("user_id") or "").strip()
        has_payload = bool(summary_text or memory_meta)
        if not has_payload:
            return RedisMemoryState(provider="redis", status="miss", hit=False, reads=1)

        # Legacy chat-scoped keys are readable only when their metadata proves
        # ownership. User-scoped keys are structurally isolated, but a mismatched
        # meta user still indicates stale or corrupt cache and is rejected.
        if memory_meta and cached_user_id and cached_user_id != user_id:
            return RedisMemoryState(
                provider="redis",
                status="user_mismatch",
                hit=False,
                reads=1,
                error="cached memory belongs to a different user",
            )
        if require_meta_user_match and (not memory_meta or cached_user_id != user_id):
            return RedisMemoryState(
                provider="redis",
                status="legacy_unverified",
                hit=False,
                reads=1,
                error="legacy memory cache has no matching user metadata",
            )
        return RedisMemoryState(
            provider="redis",
            status="hit",
            hit=True,
            reads=1,
            summary=summary_text,
            memory_meta=memory_meta,
        )

    def _user_key(self, user_id: str, chat_id: str, suffix: str) -> str:
        return f"{self.settings.redis_key_prefix}:user:{user_id}:chat:{chat_id}:{suffix}"

    def _legacy_key(self, chat_id: str, suffix: str) -> str:
        return f"{self.settings.redis_key_prefix}:chat:{chat_id}:{suffix}"

    def _json_loads(self, value: Any) -> dict[str, Any]:
        if not value:
            return {}
        text = value.decode("utf-8") if isinstance(value, bytes) else str(value)
        try:
            payload = json.loads(text)
            return payload if isinstance(payload, dict) else {}
        except json.JSONDecodeError:
            return {}

    def _json_list(self, value: Any) -> list[dict[str, Any]]:
        if not value:
            return []
        text = value.decode("utf-8") if isinstance(value, bytes) else str(value)
        try:
            payload = json.loads(text)
        except json.JSONDecodeError:
            return []
        if not isinstance(payload, list):
            return []
        return [item for item in payload if isinstance(item, dict)]
