from __future__ import annotations

import time
from typing import Any

from app.schemas.context import ContextAssembleRequest
from app.core.config import Settings, get_settings
from app.services.memory_adapter import LlamaIndexMemoryAdapter
from app.services.rag_adapter import LlamaIndexRagAdapter
from app.services.redis_cache import RedisMemoryCache, RedisMemoryState, RedisRecentWindowState


class ContextOrchestrator:
    """Stage-4 context budget and window orchestrator.

    This class is the new Python-side boundary for context assembly. The first
    implementation is deterministic and dependency-light so Java can stop
    extending its hand-written compression trigger. LlamaIndex Memory,
    retrievers, rerankers, and Redis-backed state can be attached here without
    changing the Java/frontend event contract.
    """

    def __init__(
        self,
        memory_adapter: LlamaIndexMemoryAdapter | None = None,
        rag_adapter: LlamaIndexRagAdapter | None = None,
        redis_cache: RedisMemoryCache | None = None,
        settings: Settings | None = None,
    ) -> None:
        self.settings = settings or get_settings()
        self.memory_adapter = memory_adapter or LlamaIndexMemoryAdapter()
        self.rag_adapter = rag_adapter or LlamaIndexRagAdapter()
        self.redis_cache = redis_cache or RedisMemoryCache(self.settings)

    def assemble(self, request: ContextAssembleRequest) -> dict[str, Any]:
        system_messages = [message.model_dump(exclude_none=True) for message in request.system_messages]
        history_messages = self._normalized_messages(request.history_page.messages)
        current_input = self._current_input(request)

        existing_memory = request.existing_memory or {}
        redis_recent_read = self.redis_cache.read_recent(chat_id=request.chat_id, user_id=request.user_id)
        if redis_recent_read.hit:
            history_messages = self._merge_history_windows(redis_recent_read.messages or [], history_messages)
        redis_read = self.redis_cache.read(chat_id=request.chat_id, user_id=request.user_id)
        redis_memory_meta = redis_read.memory_meta or {}
        covered_ids = self._merged_string_list(
            existing_memory.get("coveredMessageIds") or existing_memory.get("covered_message_ids"),
            redis_memory_meta.get("coveredMessageIds") or redis_memory_meta.get("covered_message_ids"),
        )
        last_summarized_id = self._string_value(
            existing_memory.get("lastSummarizedMessageId")
            or existing_memory.get("last_summarized_message_id")
            or redis_memory_meta.get("lastSummarizedMessageId")
            or redis_memory_meta.get("last_summarized_message_id")
        )
        if covered_ids:
            history_messages = [
                message
                for message in history_messages
                if self._string_value(message.get("id") or message.get("messageId")) not in set(covered_ids)
            ]

        summary = self._string_value(existing_memory.get("summary") or existing_memory.get("content"))
        if not summary and redis_read.summary:
            summary = redis_read.summary
        compression_config = self._resolve_compression_config(request)
        memory_result = self.memory_adapter.build(
            existing_summary=summary,
            dropped_history=[],
            covered_ids=covered_ids,
            last_summarized_id=last_summarized_id,
            token_limit=max(1000, request.context_window_tokens),
            token_flush_size=max(256, min(4096, request.context_window_tokens // 20)),
            updated_at=int(time.time()),
            **compression_config,
        )
        summary_message = memory_result.summary_message
        final_budget = self._final_budget(request)
        non_rag_budget = self._non_rag_budget(request)
        memory_budget_status = "not_applicable"
        memory_truncated = False

        raw_history_tokens_before = self._estimate_messages_tokens(history_messages)
        fixed_tokens = self._estimate_messages_tokens(system_messages)
        current_input_tokens = self._estimate_messages_tokens([current_input]) if current_input else 0
        base_fixed_tokens = fixed_tokens + current_input_tokens
        summary_message, memory_truncated, memory_budget_status = self._budget_summary_message(
            summary_message,
            max(0, non_rag_budget - base_fixed_tokens),
        )
        if summary_message:
            fixed_tokens += self._estimate_messages_tokens([summary_message])
        if current_input:
            fixed_tokens += self._estimate_messages_tokens([current_input])

        threshold = request.compression_threshold_tokens if request.compression_threshold_tokens and request.compression_threshold_tokens > 0 else None
        trigger_budget = non_rag_budget
        if threshold:
            trigger_budget = min(trigger_budget, threshold)

        kept_history, dropped_history = self._select_recent_window(history_messages, max(1, trigger_budget - fixed_tokens))
        raw_history_tokens_after = self._estimate_messages_tokens(kept_history)
        compressed = bool(dropped_history) and (
            fixed_tokens + raw_history_tokens_before > non_rag_budget
            or (threshold is not None and raw_history_tokens_before > threshold)
        )

        if compressed:
            memory_result = self.memory_adapter.build(
                existing_summary=summary,
                dropped_history=dropped_history,
                covered_ids=covered_ids,
                last_summarized_id=last_summarized_id,
                token_limit=max(1000, non_rag_budget),
                token_flush_size=max(256, min(4096, non_rag_budget // 20)),
                updated_at=int(time.time()),
                **compression_config,
            )
        memory_patch = memory_result.memory_patch if compressed else None
        if memory_result.summary_message:
            summary_message = memory_result.summary_message
        fixed_tokens = self._estimate_messages_tokens(system_messages)
        current_input_tokens = self._estimate_messages_tokens([current_input]) if current_input else 0
        base_fixed_tokens = fixed_tokens + current_input_tokens
        summary_message, memory_truncated, memory_budget_status = self._budget_summary_message(
            summary_message,
            max(0, non_rag_budget - base_fixed_tokens),
        )
        fixed_tokens = self._estimate_messages_tokens(system_messages)
        if summary_message:
            fixed_tokens += self._estimate_messages_tokens([summary_message])
        if current_input:
            fixed_tokens += self._estimate_messages_tokens([current_input])
        if compressed:
            kept_history, dropped_after_summary = self._select_recent_window(history_messages, max(1, non_rag_budget - fixed_tokens))
            if dropped_after_summary:
                dropped_history = dropped_after_summary
            raw_history_tokens_after = self._estimate_messages_tokens(kept_history)
        elif fixed_tokens + raw_history_tokens_after > non_rag_budget:
            kept_history, _ = self._select_recent_window(history_messages, max(1, non_rag_budget - fixed_tokens))
            raw_history_tokens_after = self._estimate_messages_tokens(kept_history)
        redis_write = self.redis_cache.write(
            chat_id=request.chat_id,
            user_id=request.user_id,
            memory_patch=memory_patch,
        )
        redis_recent_write = self.redis_cache.write_recent(
            chat_id=request.chat_id,
            user_id=request.user_id,
            messages=kept_history,
        )

        non_rag_used_tokens = self._estimate_messages_tokens([*system_messages, *([summary_message] if summary_message else []), *kept_history, *([current_input] if current_input else [])])
        semantic_budget = max(0, min(2048, final_budget - non_rag_used_tokens))
        semantic_message, semantic_status = self._build_semantic_memory_message(
            request.semantic_memory or {},
            semantic_budget,
        )
        semantic_tokens = self._estimate_messages_tokens([semantic_message]) if semantic_message else 0
        non_rag_used_tokens += semantic_tokens

        rag_budget = max(0, min(request.reserved_rag_tokens, final_budget - non_rag_used_tokens))
        rag_result = self.rag_adapter.build(
            knowledge=request.knowledge or {},
            model=request.model,
            budget_tokens=rag_budget,
            current_input=current_input,
            recent_messages=kept_history,
        )

        final_messages: list[dict[str, Any]] = []
        final_messages.extend(system_messages)
        if summary_message:
            final_messages.append(summary_message)
        if semantic_message:
            final_messages.append(semantic_message)
        if rag_result.message:
            final_messages.append(rag_result.message)
        final_messages.extend(kept_history)
        if current_input:
            final_messages.append(current_input)

        used_tokens = self._estimate_messages_tokens(final_messages)
        history_page_request = self._history_page_request(
            request=request,
            history_messages=history_messages,
            used_tokens=used_tokens,
            usable_budget=final_budget,
            compressed=compressed,
        )
        context_status = {
            "usedTokens": used_tokens,
            "budgetTokens": final_budget,
            "compressed": compressed,
            "compressionReason": self._compression_reason(compressed, fixed_tokens + raw_history_tokens_before, non_rag_budget, threshold),
            "rawHistoryTokensBefore": raw_history_tokens_before,
            "rawHistoryTokensAfter": raw_history_tokens_after,
            "compressedTokens": max(0, raw_history_tokens_before - raw_history_tokens_after),
            "compressionRatio": self._compression_ratio(raw_history_tokens_before, raw_history_tokens_after),
            "coveredMessageIds": memory_patch["coveredMessageIds"] if memory_patch else covered_ids,
            "historyTokens": raw_history_tokens_after,
            "summaryTokens": self._estimate_messages_tokens([summary_message]) if summary_message else 0,
            "memoryBudgetStatus": memory_budget_status,
            "memoryTruncated": memory_truncated,
            "ragTokens": rag_result.used_tokens,
            "ragBudgetTokens": rag_budget,
            "nonRagBudgetTokens": non_rag_budget,
            "nonRagUsedTokens": non_rag_used_tokens,
            "ragProvider": rag_result.provider,
            "ragStatus": rag_result.status,
            "queryRewriteStatus": rag_result.query_rewrite_status,
            "rewrittenQuery": rag_result.rewritten_query,
            "rerankStatus": rag_result.rerank_status,
            "rerankProvider": rag_result.rerank_provider,
            "selectedRagItems": rag_result.selected_rag_items,
            "retrievalQuery": rag_result.retrieval_query,
            "ragRetrievalStatus": rag_result.rag_retrieval_status,
            "ragRetrieverProvider": rag_result.retriever_provider,
            "ragRetrieverStatus": rag_result.retriever_status,
            "ragRetrieverItems": rag_result.retriever_items,
            "ragTruncatedItems": rag_result.rag_truncated_items,
            "ragDroppedItems": rag_result.rag_dropped_items,
            "ragBudgetStatus": rag_result.rag_budget_status,
            "postprocessProvider": rag_result.postprocess_provider,
            "postprocessStatus": rag_result.postprocess_status,
            "mergedRagItems": rag_result.merged_rag_items,
            "windowExpandedRagItems": rag_result.window_expanded_items,
            "toolTokensReserved": request.reserved_tool_tokens,
            "sessionMemoryProvider": semantic_status.get("provider"),
            "sessionMemoryStatus": semantic_status.get("status"),
            "sessionMemoryScope": semantic_status.get("scope"),
            "sessionMemoryItems": semantic_status.get("items", 0),
            "sessionMemoryTokens": semantic_tokens,
            "sessionMemoryBudgetStatus": semantic_status.get("budgetStatus"),
            "sessionMemoryScoreThreshold": semantic_status.get("scoreThreshold"),
            "historyPageNeedMore": history_page_request["needMore"],
            "memoryProvider": memory_result.provider,
            "memoryStatus": memory_result.status,
            "memoryAlgorithm": self.memory_adapter.algorithm,
            "memoryCache": self._memory_cache_status(redis_read, redis_write),
            "recentWindowCache": self._recent_window_cache_status(redis_recent_read, redis_recent_write),
            "tokenizer": "gateway_estimator_v1",
            "orchestrator": "python_llamaindex_stage4_boundary",
        }
        if memory_result.error:
            context_status["memoryError"] = memory_result.error
        if rag_result.error:
            context_status["ragError"] = rag_result.error
        if semantic_status.get("error"):
            context_status["sessionMemoryError"] = semantic_status.get("error")

        return {
            "messages": final_messages,
            "contextStatus": context_status,
            "memoryPatch": memory_patch,
            "knowledgeContext": rag_result.event,
            "historyPageRequest": history_page_request,
            "ragQueryRequest": rag_result.rag_query_request or {"needQuery": False},
        }

    def _build_semantic_memory_message(
        self,
        semantic_memory: dict[str, Any],
        budget_tokens: int,
    ) -> tuple[dict[str, Any] | None, dict[str, Any]]:
        provider = self._string_value(semantic_memory.get("provider")) or "none"
        status = self._string_value(semantic_memory.get("status")) or "miss"
        scope = self._string_value(semantic_memory.get("scope")) or "current_chat"
        score_threshold = semantic_memory.get("scoreThreshold") or semantic_memory.get("score_threshold")
        base_status = {
            "provider": provider,
            "status": status,
            "scope": scope,
            "items": 0,
            "budgetStatus": "not_applicable",
            "scoreThreshold": score_threshold,
        }
        if semantic_memory.get("error"):
            base_status["error"] = semantic_memory.get("error")
        if semantic_memory.get("enabled") is False or status == "disabled":
            base_status["status"] = "disabled"
            return None, base_status
        candidates = semantic_memory.get("candidates")
        if not isinstance(candidates, list) or not candidates:
            base_status["status"] = status if status in {"error", "disabled"} else "miss"
            return None, base_status
        if budget_tokens <= 0:
            base_status["status"] = "dropped"
            base_status["budgetStatus"] = "dropped"
            return None, base_status

        lines = [
            "Relevant earlier messages from this same chat:",
            "These snippets were semantically retrieved from earlier, non-recent turns in the current chat. They may be non-contiguous; use them only when relevant.",
        ]
        selected = 0
        truncated = False
        for item in candidates:
            if not isinstance(item, dict):
                continue
            role = self._string_value(item.get("role")) or "message"
            source_id = self._string_value(item.get("source_id") or item.get("sourceId")) or f"SM{selected + 1}"
            score = item.get("score")
            content = self._string_value(item.get("content"))
            if not content:
                continue
            candidate_line = f"[{source_id} | {role} | score={score}]\n{content.strip()}"
            trial = {"role": "system", "content": "\n\n".join([*lines, candidate_line])}
            if self._estimate_messages_tokens([trial]) > budget_tokens:
                truncated = True
                break
            lines.append(candidate_line)
            selected += 1
        if selected == 0:
            base_status["status"] = "dropped"
            base_status["budgetStatus"] = "dropped"
            return None, base_status
        message = {"role": "system", "content": "\n\n".join(lines)}
        base_status["status"] = "hit"
        base_status["items"] = selected
        base_status["budgetStatus"] = "truncated" if truncated or selected < len(candidates) else "within_budget"
        return message, base_status

    def _final_budget(self, request: ContextAssembleRequest) -> int:
        reserved = (
            request.reserved_output_tokens
            + request.reserved_tool_tokens
            + request.reserved_system_tokens
        )
        return max(1000, request.context_window_tokens - reserved)

    def _non_rag_budget(self, request: ContextAssembleRequest) -> int:
        reserved = (
            request.reserved_output_tokens
            + request.reserved_tool_tokens
            + request.reserved_rag_tokens
            + request.reserved_system_tokens
        )
        return max(1000, request.context_window_tokens - reserved)

    def _select_recent_window(self, messages: list[dict[str, Any]], budget_tokens: int) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
        selected_reversed: list[dict[str, Any]] = []
        running_tokens = 0
        for message in reversed(messages):
            message_tokens = self._estimate_messages_tokens([message])
            must_keep_tail = not selected_reversed
            if must_keep_tail or running_tokens + message_tokens <= budget_tokens:
                selected_reversed.append(message)
                running_tokens += message_tokens
            else:
                break
        selected_reversed.reverse()
        dropped_count = max(0, len(messages) - len(selected_reversed))
        return selected_reversed, messages[:dropped_count]

    def _budget_summary_message(self, summary_message: dict[str, Any] | None, budget_tokens: int) -> tuple[dict[str, Any] | None, bool, str]:
        if not summary_message:
            return None, False, "not_applicable"
        if budget_tokens <= 0:
            return None, True, "dropped"
        current_tokens = self._estimate_messages_tokens([summary_message])
        if current_tokens <= budget_tokens:
            return summary_message, False, "within_budget"

        content = self._string_value(summary_message.get("content"))
        marker = "\n[summary truncated to fit context budget]"
        marker_tokens = self._estimate_text_tokens(marker)
        role_tokens = self._estimate_text_tokens(summary_message.get("role")) + 12
        content_budget = max(0, budget_tokens - role_tokens - marker_tokens)
        trimmed = self._trim_text_to_tokens(content, content_budget)
        if not trimmed:
            return None, True, "dropped"
        next_message = dict(summary_message)
        next_message["content"] = trimmed + marker
        metadata = next_message.get("metadata") if isinstance(next_message.get("metadata"), dict) else {}
        next_message["metadata"] = dict(metadata) | {"truncated": True}
        while trimmed and self._estimate_messages_tokens([next_message]) > budget_tokens:
            trimmed = trimmed[:-12].rstrip()
            next_message["content"] = trimmed + marker if trimmed else ""
        if not trimmed:
            return None, True, "dropped"
        return next_message, True, "truncated"

    def _history_page_request(
        self,
        request: ContextAssembleRequest,
        history_messages: list[dict[str, Any]],
        used_tokens: int,
        usable_budget: int,
        compressed: bool,
    ) -> dict[str, Any]:
        has_more_before = bool(getattr(request.history_page, "has_more_before", False))
        budget_remaining = usable_budget - used_tokens
        need_more = bool(has_more_before and not compressed and history_messages and budget_remaining > max(500, usable_budget // 10))
        return {
            "needMore": need_more,
            "direction": "before",
            "anchorMessageId": self._oldest_message_id(history_messages) if need_more else self._string_value(request.history_page.anchor_message_id),
            "limit": request.history_page.limit,
            "reason": "budget_available" if need_more else None,
        }

    def _compression_reason(self, compressed: bool, raw_total: int, budget: int, threshold: int | None) -> str | None:
        if not compressed:
            return None
        if raw_total > budget:
            return "history_over_budget"
        if threshold is not None and raw_total > threshold:
            return "admin_threshold"
        return "window_limit"

    def _memory_cache_status(self, read: RedisMemoryState, write: RedisMemoryState) -> dict[str, Any]:
        status: dict[str, Any] = {
            "provider": read.provider if read.provider != "disabled" else write.provider,
            "status": read.status,
            "hit": read.hit,
            "reads": read.reads,
            "writes": write.writes,
            "rebuilds": 0 if read.hit else 1,
            "write_status": write.status,
        }
        error = read.error or write.error
        if error:
            status["error"] = error
        return status

    def _recent_window_cache_status(self, read: RedisRecentWindowState, write: RedisRecentWindowState) -> dict[str, Any]:
        status: dict[str, Any] = {
            "provider": read.provider if read.provider != "disabled" else write.provider,
            "status": read.status,
            "hit": read.hit,
            "reads": read.reads,
            "writes": write.writes,
            "message_count": len(read.messages or []),
            "write_status": write.status,
        }
        error = read.error or write.error
        if error:
            status["error"] = error
        return status

    def _compression_ratio(self, before: int, after: int) -> float:
        if before <= 0:
            return 0.0
        return round(max(0, before - after) / before, 4)

    def _current_input(self, request: ContextAssembleRequest) -> dict[str, Any] | None:
        if request.current_input:
            message = dict(request.current_input)
            message.setdefault("role", "user")
            return message
        return None

    def _normalized_messages(self, messages: list[dict[str, Any]]) -> list[dict[str, Any]]:
        normalized: list[dict[str, Any]] = []
        for message in messages or []:
            role = self._string_value(message.get("role"))
            if not role or role == "tool":
                continue
            normalized.append(dict(message))
        return normalized

    def _merge_history_windows(self, cached_messages: list[dict[str, Any]], page_messages: list[dict[str, Any]]) -> list[dict[str, Any]]:
        by_key: dict[str, dict[str, Any]] = {}
        for message in cached_messages:
            key = self._message_identity(message)
            by_key[key] = dict(message)

        # Java/MySQL is the authoritative source. Redis is a rebuildable hot
        # window, so a fresh page item must replace stale cached content.
        for message in page_messages:
            key = self._message_identity(message)
            by_key[key] = dict(message)

        return sorted(by_key.values(), key=self._message_sort_key)

    def _message_identity(self, message: dict[str, Any]) -> str:
        message_id = self._string_value(message.get("id") or message.get("messageId"))
        if message_id:
            return "id:" + message_id
        return "content:" + self._string_value(message.get("role")) + ":" + self._compact_text(message.get("content"))

    def _message_sort_key(self, message: dict[str, Any]) -> tuple[int, str]:
        timestamp = message.get("timestamp") or message.get("messageTs") or message.get("created_at") or 0
        try:
            normalized_timestamp = int(timestamp)
        except (TypeError, ValueError):
            normalized_timestamp = 0
        return (normalized_timestamp, self._message_identity(message))

    def _estimate_messages_tokens(self, messages: list[dict[str, Any]]) -> int:
        total = 3
        for message in messages or []:
            total += 3
            total += self._estimate_text_tokens(message.get("role"))
            total += self._estimate_text_tokens(message.get("content"))
        return max(0, total)

    def _estimate_text_tokens(self, value: Any) -> int:
        if value is None:
            return 0
        if isinstance(value, list):
            return sum(self._estimate_text_tokens(item) for item in value)
        if isinstance(value, dict):
            return sum(self._estimate_text_tokens(key) + self._estimate_text_tokens(item) for key, item in value.items())
        text = str(value)
        # Conservative multilingual approximation until model-specific
        # tokenizers are wired through LlamaIndex.
        return max(1, (len(text) + 2) // 3) if text else 0

    def _trim_text_to_tokens(self, text: str, token_budget: int) -> str:
        if token_budget <= 0:
            return ""
        max_chars = max(1, token_budget * 3)
        if len(text) <= max_chars:
            return text
        return text[:max_chars].rstrip()

    def _message_ids(self, messages: list[dict[str, Any]]) -> list[str]:
        ids: list[str] = []
        for message in messages:
            value = self._string_value(message.get("id") or message.get("messageId"))
            if value:
                ids.append(value)
        return ids

    def _oldest_message_id(self, messages: list[dict[str, Any]]) -> str:
        if not messages:
            return ""
        return self._string_value(messages[0].get("id") or messages[0].get("messageId"))

    def _compact_text(self, value: Any) -> str:
        text = self._string_value(value).replace("\n", " ").replace("\r", " ")
        return " ".join(text.split())[:240]

    def _string_list(self, value: Any) -> list[str]:
        if not isinstance(value, list):
            return []
        return [text for item in value if (text := self._string_value(item))]

    def _merged_string_list(self, *values: Any) -> list[str]:
        merged: list[str] = []
        for value in values:
            for item in self._string_list(value):
                if item not in merged:
                    merged.append(item)
        return merged

    def _resolve_compression_config(self, request: ContextAssembleRequest) -> dict[str, Any]:
        """Resolve compression settings with request-level priority over env."""
        model = self._string_value(request.compression_model) or self.settings.compression_model
        base_url = self._string_value(request.compression_base_url) or self.settings.compression_base_url
        api_key = self._string_value(request.compression_api_key) or self.settings.compression_api_key
        return {
            "compression_model": model,
            "compression_base_url": base_url,
            "compression_api_key": api_key,
        }

    def _string_value(self, value: Any) -> str:
        return "" if value is None else str(value).strip()
