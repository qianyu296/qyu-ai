from __future__ import annotations

from dataclasses import dataclass
from typing import Any

_OPENAI_LLM_AVAILABLE = False
try:
    from llama_index.llms.openai import OpenAI  # type: ignore
    _OPENAI_LLM_AVAILABLE = True
except Exception:
    OpenAI = None  # type: ignore[assignment,misc]


@dataclass(frozen=True)
class MemoryBuildResult:
    """Result of preparing conversation memory for the context assembler."""

    summary_message: dict[str, Any] | None
    memory_patch: dict[str, Any] | None
    provider: str
    status: str
    error: str | None = None


class LlamaIndexMemoryAdapter:
    """Thin adapter around LlamaIndex Memory with a deterministic fallback.

    Stage 4 requires memory/compression to live behind the Python gateway and
    use LlamaIndex component boundaries. The adapter attempts to instantiate
    `llama_index.core.memory.Memory` when the dependency is present. When LLM
    compression parameters are provided, it uses LlamaIndex OpenAI LLM to
    generate a concise summary of dropped messages. Otherwise it falls back to
    deterministic text merging.
    """

    algorithm = "llamaindex_memory_v1"

    def build(
        self,
        *,
        existing_summary: str,
        dropped_history: list[dict[str, Any]],
        covered_ids: list[str],
        last_summarized_id: str,
        token_limit: int,
        token_flush_size: int,
        updated_at: int,
        compression_model: str = "",
        compression_base_url: str = "",
        compression_api_key: str = "",
    ) -> MemoryBuildResult:
        provider, status, error = self._probe_llamaindex_memory(token_limit, token_flush_size)

        if not dropped_history:
            summary = existing_summary.strip()
            return MemoryBuildResult(
                summary_message=self.summary_message(summary, provider) if summary else None,
                memory_patch=None,
                provider=provider,
                status=status,
                error=error,
            )

        summary, llm_compressed = self._merge_summary(
            existing_summary,
            dropped_history,
            compression_model=compression_model,
            compression_base_url=compression_base_url,
            compression_api_key=compression_api_key,
        )
        if llm_compressed and provider == "llamaindex_memory":
            provider = "llamaindex_memory+llm_compression"
        if not summary:
            return MemoryBuildResult(None, None, provider, "compression_failed", error)

        covered_message_ids = list(dict.fromkeys([*covered_ids, *self._message_ids(dropped_history)]))
        last_ids = self._message_ids(dropped_history)[-1:] or [last_summarized_id]
        patch = {
            "summary": summary,
            "coveredMessageIds": covered_message_ids,
            "lastSummarizedMessageId": last_ids[0] if last_ids else None,
            "algorithm": self.algorithm,
            "provider": provider,
            "status": status,
            "updatedAt": updated_at,
        }
        if error:
            patch["error"] = error
        return MemoryBuildResult(self.summary_message(summary, provider), patch, provider, status, error)

    def summary_message(self, summary: str, provider: str) -> dict[str, Any]:
        return {
            "role": "system",
            "content": "Earlier conversation summary:\n" + summary.strip(),
            "metadata": {
                "source": "conversation_summary_memory",
                "memory_provider": provider,
                "algorithm": self.algorithm,
            },
        }

    def _probe_llamaindex_memory(self, token_limit: int, token_flush_size: int) -> tuple[str, str, str | None]:
        try:
            from llama_index.core.memory import Memory  # type: ignore
        except Exception as exception:
            return "deterministic_fallback", "llamaindex_unavailable", str(exception)

        try:
            # Constructor signatures have changed across LlamaIndex releases.
            # Try the documented modern shape first, then fall back to a minimal
            # constructor only to prove the component is importable.
            try:
                Memory.from_defaults(token_limit=token_limit, token_flush_size=token_flush_size)
            except AttributeError:
                Memory(token_limit=token_limit, token_flush_size=token_flush_size)
            return "llamaindex_memory", "active", None
        except Exception as exception:
            return "deterministic_fallback", "llamaindex_probe_failed", str(exception)

    def _merge_summary(
        self,
        existing_summary: str,
        dropped_history: list[dict[str, Any]],
        *,
        compression_model: str = "",
        compression_base_url: str = "",
        compression_api_key: str = "",
    ) -> tuple[str, bool]:
        if compression_model and compression_api_key:
            llm_result = self._compress_with_llm(
                existing_summary,
                dropped_history,
                model=compression_model,
                base_url=compression_base_url,
                api_key=compression_api_key,
            )
            if llm_result:
                return llm_result, True
        return self._deterministic_merge(existing_summary, dropped_history), False

    def _compress_with_llm(
        self,
        existing_summary: str,
        dropped_history: list[dict[str, Any]],
        *,
        model: str,
        base_url: str,
        api_key: str,
    ) -> str | None:
        if not _OPENAI_LLM_AVAILABLE or OpenAI is None:
            return None

        try:
            llm_kwargs: dict[str, Any] = {"model": model, "api_key": api_key}
            if base_url:
                llm_kwargs["api_base"] = base_url
            llm = OpenAI(**llm_kwargs)
        except Exception:
            return None

        transcript_parts: list[str] = []
        if existing_summary.strip():
            transcript_parts.append(f"Existing summary:\n{existing_summary.strip()}")
        for message in dropped_history[-24:]:
            role = self._string_value(message.get("role")) or "unknown"
            content = self._compact_text(message.get("content"), max_len=400)
            if content:
                transcript_parts.append(f"[{role}] {content}")
        transcript = "\n".join(transcript_parts)
        if not transcript:
            return None

        prompt = (
            "You are a context compression assistant. Merge the existing summary "
            "and new conversation turns below into one concise summary for future "
            "continuation. Keep decisions, requirements, constraints, user "
            "preferences, unresolved questions, and important facts. Remove "
            "duplication and filler. Keep the output compact and directly reusable "
            "as system context. Output ONLY the summary text, no preamble.\n\n"
            f"{transcript}"
        )

        try:
            response = llm.complete(prompt, temperature=0.2, max_tokens=1024)
            result = str(response).strip()
            if result and len(result) > 20:
                return result[:8000]
        except Exception:
            pass
        return None

    def _deterministic_merge(self, existing_summary: str, dropped_history: list[dict[str, Any]]) -> str:
        summary_parts = [existing_summary.strip()] if existing_summary.strip() else []
        for message in dropped_history[-12:]:
            role = self._string_value(message.get("role")) or "unknown"
            content = self._compact_text(message.get("content"))
            if content:
                summary_parts.append(f"- {role}: {content}")
        return "\n".join(summary_parts)[-4000:]

    def _message_ids(self, messages: list[dict[str, Any]]) -> list[str]:
        ids: list[str] = []
        for message in messages:
            value = self._string_value(message.get("id") or message.get("messageId"))
            if value:
                ids.append(value)
        return ids

    def _compact_text(self, value: Any, max_len: int = 240) -> str:
        text = self._string_value(value).replace("\n", " ").replace("\r", " ")
        return " ".join(text.split())[:max_len]

    def _string_value(self, value: Any) -> str:
        return "" if value is None else str(value).strip()
