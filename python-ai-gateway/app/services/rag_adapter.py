from __future__ import annotations

from dataclasses import dataclass
from typing import Any

import httpx


@dataclass(frozen=True)
class RagBuildResult:
    """Budgeted RAG context built from Java-authorized candidates."""

    message: dict[str, Any] | None
    event: dict[str, Any]
    used_tokens: int
    provider: str
    status: str
    error: str | None = None
    query_rewrite_status: str = "disabled"
    rewritten_query: str = ""
    rerank_status: str = "disabled"
    rerank_provider: str = "deterministic_lexical"
    selected_rag_items: int = 0
    rag_query_request: dict[str, Any] | None = None
    retrieval_query: str = ""
    rag_retrieval_status: str = "not_requested"
    retriever_provider: str = "java_authorized_candidates"
    retriever_status: str = "not_applicable"
    retriever_items: int = 0
    rag_truncated_items: int = 0
    rag_dropped_items: int = 0
    rag_budget_status: str = "not_applicable"
    postprocess_provider: str = "deterministic_auto_merge"
    postprocess_status: str = "disabled"
    merged_rag_items: int = 0
    window_expanded_items: int = 0


class LlamaIndexRagAdapter:
    """Prepare RAG prompt context behind the Python gateway boundary.

    Java performs authorization and retrieval against its business data. Python
    receives bounded candidates and owns final prompt assembly, source labels,
    and budget-aware truncation. When LlamaIndex is available, candidates are
    wrapped as `Document` objects at this boundary so later retriever/reranker
    work can replace the simple ranking without changing Java.
    """

    def build(
        self,
        *,
        knowledge: dict[str, Any],
        model: str,
        budget_tokens: int,
        current_input: dict[str, Any] | None = None,
        recent_messages: list[dict[str, Any]] | None = None,
    ) -> RagBuildResult:
        candidates = self._candidate_items(knowledge)
        query = self._string_value(knowledge.get("query"))
        rewritten_query, query_rewrite_status = self._rewrite_query(query, current_input, recent_messages or [])
        collection_ids = self._string_list(knowledge.get("collectionIds") or knowledge.get("collection_ids"))
        retrieval_query = self._string_value(knowledge.get("retrievalQuery") or knowledge.get("retrieval_query") or query)
        rewrite_retrieval_applied = self._bool_value(
            knowledge.get("rewriteRetrievalApplied") or knowledge.get("rewrite_retrieval_applied")
        )
        rag_query_request = self._rag_query_request(
            query=query,
            rewritten_query=rewritten_query,
            retrieval_query=retrieval_query,
            collection_ids=collection_ids,
            knowledge=knowledge,
            rewrite_retrieval_applied=rewrite_retrieval_applied,
        )
        rag_retrieval_status = "applied" if rewrite_retrieval_applied else ("requested" if rag_query_request["needQuery"] else "not_requested")
        provider, status, error = self._probe_llamaindex_documents(candidates)

        if not candidates:
            return RagBuildResult(
                message=None,
                event=self._event(
                    "disabled" if not collection_ids else "miss",
                    query,
                    rewritten_query,
                    collection_ids,
                    [],
                    [],
                    provider,
                    status,
                    error,
                    query_rewrite_status,
                    "miss",
                    "deterministic_lexical",
                ),
                used_tokens=0,
                provider=provider,
                status=status,
                error=error,
                query_rewrite_status=query_rewrite_status,
                rewritten_query=rewritten_query,
                rerank_status="miss",
                rag_query_request=rag_query_request,
                retrieval_query=retrieval_query,
                rag_retrieval_status=rag_retrieval_status,
            )

        retrieved_candidates, retriever_provider, retriever_status, retriever_items = self._retrieve_from_authorized_candidates(
            candidates,
            rewritten_query or query,
            knowledge,
        )
        postprocessed_candidates, postprocess_provider, postprocess_status, merged_rag_items, window_expanded_items = self._postprocess_candidates(retrieved_candidates, knowledge)
        reranked_candidates, rerank_status, rerank_provider = self._rerank_and_postprocess(
            postprocessed_candidates,
            rewritten_query or query,
            knowledge,
        )
        selected: list[dict[str, Any]] = []
        citations: list[dict[str, Any]] = []
        sections: list[str] = []
        preamble = (
            "Knowledge context:\n"
            "Use these authorized excerpts when relevant. Cite labels such as [S1] when helpful.\n\n"
        )
        used_tokens = self._estimate_text_tokens(preamble)
        truncated_items = 0
        dropped_items = 0
        for index, candidate in enumerate(reranked_candidates, start=1):
            source_id = self._string_value(candidate.get("source_id")) or f"S{index}"
            section, truncated = self._budgeted_section(
                source_id,
                candidate,
                max(0, budget_tokens - used_tokens),
                bool(selected),
            )
            if not section:
                dropped_items += 1
                continue
            section_tokens = self._estimate_text_tokens(section)
            separator_tokens = self._estimate_text_tokens("\n\n") if selected else 0
            if used_tokens + separator_tokens + section_tokens > budget_tokens:
                dropped_items += 1
                break
            sections.append(section)
            selected.append(candidate | {"source_id": source_id, "truncated": truncated})
            citations.append(self._citation(source_id, candidate))
            used_tokens += separator_tokens + section_tokens
            if truncated:
                truncated_items += 1

        if not selected:
            return RagBuildResult(
                message=None,
                event=self._event(
                    "budget_exhausted",
                    query,
                    rewritten_query,
                    collection_ids,
                    [],
                    [],
                    provider,
                    status,
                    error,
                query_rewrite_status,
                rerank_status,
                rerank_provider,
                0,
                len(reranked_candidates),
                "budget_exhausted",
            ),
                used_tokens=0,
                provider=provider,
                status=status,
                error=error,
                query_rewrite_status=query_rewrite_status,
                rewritten_query=rewritten_query,
                rerank_status=rerank_status,
                rerank_provider=rerank_provider,
                rag_query_request=rag_query_request,
                retrieval_query=retrieval_query,
                rag_retrieval_status=rag_retrieval_status,
                retriever_provider=retriever_provider,
                retriever_status=retriever_status,
                retriever_items=retriever_items,
                rag_dropped_items=len(reranked_candidates),
                rag_budget_status="budget_exhausted",
                postprocess_provider=postprocess_provider,
                postprocess_status=postprocess_status,
                merged_rag_items=merged_rag_items,
                window_expanded_items=window_expanded_items,
            )

        content = preamble + "\n\n".join(sections)
        message = {
            "role": "system",
            "content": content,
            "metadata": {
                "source": "llamaindex_rag_context",
                "rag_provider": provider,
                "rag_status": status,
            },
        }
        return RagBuildResult(
            message=message,
            event=self._event(
                "hit",
                query,
                rewritten_query,
                collection_ids,
                selected,
                citations,
                provider,
                status,
                error,
                query_rewrite_status,
                rerank_status,
                rerank_provider,
                truncated_items,
                dropped_items,
                self._rag_budget_status(truncated_items, dropped_items, used_tokens, budget_tokens),
                postprocess_provider,
                postprocess_status,
                merged_rag_items,
                window_expanded_items,
                retriever_provider,
                retriever_status,
                retriever_items,
            ),
            used_tokens=used_tokens,
            provider=provider,
            status=status,
            error=error,
            query_rewrite_status=query_rewrite_status,
            rewritten_query=rewritten_query,
            rerank_status=rerank_status,
            rerank_provider=rerank_provider,
            selected_rag_items=len(selected),
            rag_query_request=rag_query_request,
            retrieval_query=retrieval_query,
            rag_retrieval_status=rag_retrieval_status,
            retriever_provider=retriever_provider,
            retriever_status=retriever_status,
            retriever_items=retriever_items,
            rag_truncated_items=truncated_items,
            rag_dropped_items=dropped_items,
            rag_budget_status=self._rag_budget_status(truncated_items, dropped_items, used_tokens, budget_tokens),
            postprocess_provider=postprocess_provider,
            postprocess_status=postprocess_status,
            merged_rag_items=merged_rag_items,
            window_expanded_items=window_expanded_items,
        )

    def _retrieve_from_authorized_candidates(
        self,
        candidates: list[dict[str, Any]],
        query: str,
        knowledge: dict[str, Any],
    ) -> tuple[list[dict[str, Any]], str, str, int]:
        if not candidates:
            return [], "java_authorized_candidates", "miss", 0
        if knowledge.get("useLlamaIndexRetriever") is False or knowledge.get("use_llamaindex_retriever") is False:
            return candidates, "java_authorized_candidates", "disabled", len(candidates)

        try:
            from llama_index.core import Document, SummaryIndex  # type: ignore

            documents = []
            for index, candidate in enumerate(candidates):
                doc_id = self._string_value(candidate.get("source_id") or candidate.get("embedding_ref") or f"candidate_{index}")
                metadata = self._metadata(candidate)
                metadata.update(self._raw_metadata(candidate))
                documents.append(
                    Document(
                        id_=doc_id,
                        text=self._string_value(candidate.get("content")),
                        metadata=metadata | {"candidate_index": index},
                    )
                )

            top_k = min(
                len(candidates),
                self._positive_int(knowledge.get("retrieverTopK") or knowledge.get("retriever_top_k"), default=len(candidates)),
            )
            retriever = SummaryIndex.from_documents(documents).as_retriever(retriever_mode="default")
            nodes = retriever.retrieve(query or " ")
            retrieved: list[dict[str, Any]] = []
            seen_indexes: set[int] = set()
            for node in nodes:
                candidate_index = self._int_value(node.node.metadata.get("candidate_index"), default=-1)
                if candidate_index < 0 or candidate_index >= len(candidates) or candidate_index in seen_indexes:
                    continue
                candidate = candidates[candidate_index]
                retrieved.append(candidate | {"retriever_score": node.score, "retriever_provider": "llamaindex_summary"})
                seen_indexes.add(candidate_index)
                if len(retrieved) >= top_k:
                    break
            if retrieved:
                return retrieved, "llamaindex_summary", "active", len(retrieved)
        except Exception:
            return candidates, "java_authorized_candidates", "llamaindex_retriever_failed", len(candidates)

        return candidates, "java_authorized_candidates", "fallback_empty", len(candidates)

    def _postprocess_candidates(self, candidates: list[dict[str, Any]], knowledge: dict[str, Any]) -> tuple[list[dict[str, Any]], str, str, int, int]:
        if not candidates:
            return [], "disabled", "miss", 0, 0

        window_candidates, window_status, window_expanded_items = self._apply_metadata_window_postprocessor(candidates, knowledge)
        auto_merge_enabled = not (knowledge.get("autoMergeAdjacent") is False or knowledge.get("auto_merge_adjacent") is False)
        if not auto_merge_enabled:
            provider = "llamaindex_metadata_replacement" if window_expanded_items else "disabled"
            return window_candidates, provider, window_status, 0, window_expanded_items

        ordered = sorted(
            window_candidates,
            key=lambda item: (
                self._string_value(item.get("knowledge_id") or self._metadata(item).get("knowledge_id")),
                self._string_value(item.get("file_id") or self._metadata(item).get("file_id")),
                self._int_value(item.get("chunk_start"), default=10**9),
                -self._score(item),
            ),
        )
        merged: list[dict[str, Any]] = []
        merged_count = 0
        for candidate in ordered:
            if merged and self._can_merge_adjacent(merged[-1], candidate):
                merged[-1] = self._merge_adjacent(merged[-1], candidate)
                merged_count += 1
                continue
            merged.append(candidate)

        merged.sort(key=lambda item: self._score(item), reverse=True)
        provider = "deterministic_auto_merge"
        if window_expanded_items:
            provider = "llamaindex_metadata_replacement+deterministic_auto_merge"
        status = self._combined_postprocess_status(window_status, merged_count)
        return merged, provider, status, merged_count, window_expanded_items

    def _apply_metadata_window_postprocessor(
        self,
        candidates: list[dict[str, Any]],
        knowledge: dict[str, Any],
    ) -> tuple[list[dict[str, Any]], str, int]:
        if knowledge.get("metadataWindowPostprocess") is False or knowledge.get("metadata_window_postprocess") is False:
            return candidates, "disabled", 0

        target_key = self._metadata_window_key(knowledge)
        if not target_key:
            return candidates, "active", 0

        try:
            from llama_index.core.postprocessor import MetadataReplacementPostProcessor  # type: ignore
            from llama_index.core.schema import NodeWithScore, TextNode  # type: ignore

            nodes: list[Any] = []
            for index, candidate in enumerate(candidates):
                metadata = self._metadata(candidate)
                metadata.update(self._raw_metadata(candidate))
                nodes.append(
                    NodeWithScore(
                        node=TextNode(
                            id_=self._string_value(candidate.get("source_id") or candidate.get("embedding_ref") or index),
                            text=self._string_value(candidate.get("content")),
                            metadata=metadata,
                        ),
                        score=self._score(candidate),
                    )
                )
            processed_nodes = MetadataReplacementPostProcessor(target_metadata_key=target_key).postprocess_nodes(nodes)
            processed: list[dict[str, Any]] = []
            expanded = 0
            for candidate, processed_node in zip(candidates, processed_nodes, strict=False):
                replacement = self._string_value(processed_node.node.get_content())
                if replacement and replacement != self._string_value(candidate.get("content")):
                    next_candidate = dict(candidate)
                    next_candidate["original_content"] = candidate.get("content")
                    next_candidate["content"] = replacement
                    next_candidate["postprocessed"] = self._append_postprocess_marker(candidate, "metadata_replacement_window")
                    next_candidate["metadata_window_key"] = target_key
                    processed.append(next_candidate)
                    expanded += 1
                else:
                    processed.append(candidate)
            return processed, "window_expanded" if expanded else "active", expanded
        except Exception:
            return self._deterministic_metadata_window_replacement(candidates, target_key)

    def _deterministic_metadata_window_replacement(
        self,
        candidates: list[dict[str, Any]],
        target_key: str,
    ) -> tuple[list[dict[str, Any]], str, int]:
        processed: list[dict[str, Any]] = []
        expanded = 0
        for candidate in candidates:
            metadata = self._raw_metadata(candidate)
            replacement = self._string_value(metadata.get(target_key) or candidate.get(target_key))
            if replacement and replacement != self._string_value(candidate.get("content")):
                next_candidate = dict(candidate)
                next_candidate["original_content"] = candidate.get("content")
                next_candidate["content"] = replacement
                next_candidate["postprocessed"] = self._append_postprocess_marker(candidate, "metadata_replacement_window")
                next_candidate["metadata_window_key"] = target_key
                processed.append(next_candidate)
                expanded += 1
            else:
                processed.append(candidate)
        return processed, "window_expanded_fallback" if expanded else "active", expanded

    def _metadata_window_key(self, knowledge: dict[str, Any]) -> str:
        configured_key = self._string_value(
            knowledge.get("metadataWindowKey")
            or knowledge.get("metadata_window_key")
            or knowledge.get("sentenceWindowKey")
            or knowledge.get("sentence_window_key")
        )
        if configured_key:
            return configured_key
        known_keys = ["section_context", "window", "sentence_window", "context_window", "llamaindex_window"]
        for candidate in self._candidate_items(knowledge):
            metadata = self._raw_metadata(candidate)
            for key in known_keys:
                if self._string_value(metadata.get(key) or candidate.get(key)):
                    return key
        return ""

    def _combined_postprocess_status(self, window_status: str, merged_count: int) -> str:
        window_expanded = window_status in {"window_expanded", "window_expanded_fallback"}
        if window_expanded and merged_count > 0:
            return "window_expanded_and_merged"
        if window_expanded:
            return window_status
        if merged_count > 0:
            return "merged"
        return "active"

    def _can_merge_adjacent(self, left: dict[str, Any], right: dict[str, Any]) -> bool:
        left_start = self._int_value(left.get("chunk_start"), default=-1)
        left_end = self._int_value(left.get("chunk_end"), default=left_start)
        right_start = self._int_value(right.get("chunk_start"), default=-1)
        if left_end < 0 or right_start < 0 or right_start != left_end + 1:
            return False
        left_metadata = self._metadata(left)
        right_metadata = self._metadata(right)
        return (
            self._string_value(left.get("knowledge_id") or left_metadata.get("knowledge_id"))
            == self._string_value(right.get("knowledge_id") or right_metadata.get("knowledge_id"))
            and self._string_value(left.get("file_id") or left_metadata.get("file_id"))
            == self._string_value(right.get("file_id") or right_metadata.get("file_id"))
        )

    def _merge_adjacent(self, left: dict[str, Any], right: dict[str, Any]) -> dict[str, Any]:
        left_start = self._int_value(left.get("chunk_start"), default=self._int_value(right.get("chunk_start"), default=0))
        right_end = self._int_value(right.get("chunk_end"), default=self._int_value(right.get("chunk_start"), default=left_start))
        merged = dict(left)
        merged["chunk_start"] = left_start
        merged["chunk_end"] = right_end
        merged["score"] = max(self._score(left), self._score(right))
        merged["content"] = f"{self._string_value(left.get('content')).strip()}\n\n{self._string_value(right.get('content')).strip()}".strip()
        merged_refs = self._string_list(left.get("merged_embedding_refs"))
        for value in [left.get("embedding_ref"), right.get("embedding_ref"), *self._string_list(right.get("merged_embedding_refs"))]:
            text = self._string_value(value)
            if text and text not in merged_refs:
                merged_refs.append(text)
        merged["merged_embedding_refs"] = merged_refs
        merged["postprocessed"] = self._append_postprocess_marker(left, "auto_merged_adjacent")
        if "metadata_window_key" in right and "metadata_window_key" not in merged:
            merged["metadata_window_key"] = right.get("metadata_window_key")
        return merged

    def _rag_query_request(
        self,
        *,
        query: str,
        rewritten_query: str,
        retrieval_query: str,
        collection_ids: list[str],
        knowledge: dict[str, Any],
        rewrite_retrieval_applied: bool,
    ) -> dict[str, Any]:
        allow_rewrite_retrieval = not (knowledge.get("allowRewriteRetrieval") is False or knowledge.get("allow_rewrite_retrieval") is False)
        need_query = bool(
            allow_rewrite_retrieval
            and not rewrite_retrieval_applied
            and collection_ids
            and rewritten_query
            and self._normalize_query(rewritten_query) != self._normalize_query(retrieval_query or query)
        )
        return {
            "needQuery": need_query,
            "query": rewritten_query if need_query else retrieval_query,
            "direction": "rewrite",
            "reason": "query_rewrite" if need_query else None,
            "topK": self._positive_int(knowledge.get("topK") or knowledge.get("top_k"), default=6),
            "candidatePoolSize": self._positive_int(
                knowledge.get("candidatePoolSize") or knowledge.get("candidate_pool_size"),
                default=self._positive_int(knowledge.get("topK") or knowledge.get("top_k"), default=6),
            ),
            "scoreThreshold": self._float_value(knowledge.get("scoreThreshold") or knowledge.get("score_threshold")),
        }

    def _rewrite_query(
        self,
        query: str,
        current_input: dict[str, Any] | None,
        recent_messages: list[dict[str, Any]],
    ) -> tuple[str, str]:
        current_text = self._string_value((current_input or {}).get("content"))
        base_query = current_text or query
        if not base_query:
            return "", "empty"
        if current_text and not self._looks_context_dependent(base_query):
            return base_query, "unchanged"

        context_hints: list[str] = []
        for message in reversed(recent_messages[-6:]):
            content = self._compact_text(message.get("content"))
            if content and content not in context_hints and content != base_query:
                context_hints.append(content)
            if len(context_hints) >= 2:
                break
        context_hints.reverse()
        if not context_hints:
            return base_query, "unchanged"
        return f"{base_query}\nRecent context: {' | '.join(context_hints)}", "deterministic_context_rewrite"

    def _looks_context_dependent(self, query: str) -> bool:
        normalized = self._compact_text(query).lower()
        if len(normalized) <= 12:
            return True
        return any(marker in normalized for marker in [
            "它",
            "他",
            "她",
            "这个",
            "那个",
            "这些",
            "那些",
            "上述",
            "前面",
            "刚才",
            "this",
            "that",
            "these",
            "those",
            "it ",
            "its",
        ])

    def _rerank_and_postprocess(
        self,
        candidates: list[dict[str, Any]],
        query: str,
        knowledge: dict[str, Any],
    ) -> tuple[list[dict[str, Any]], str, str]:
        if not candidates:
            return [], "miss", "deterministic_lexical"

        score_threshold = self._float_value(knowledge.get("scoreThreshold") or knowledge.get("score_threshold"))
        filtered = [item for item in candidates if self._score(item) >= score_threshold] if score_threshold > 0 else list(candidates)
        if not filtered:
            filtered = list(candidates)

        max_score = max((self._score(item) for item in filtered), default=0.0) or 1.0
        query_terms = self._terms(query)
        scored: list[tuple[float, int, dict[str, Any]]] = []
        for index, candidate in enumerate(filtered):
            content_terms = self._terms(
                " ".join(
                    [
                        self._string_value(candidate.get("content")),
                        self._string_value(candidate.get("filename")),
                        self._string_value(candidate.get("knowledge_id")),
                    ]
                )
            )
            lexical_score = self._overlap_score(query_terms, content_terms)
            normalized_score = min(1.0, max(0.0, self._score(candidate) / max_score))
            rerank_score = round((lexical_score * 0.65) + (normalized_score * 0.35), 6)
            scored.append((rerank_score, index, candidate | {"rerank_score": rerank_score, "lexical_score": round(lexical_score, 6)}))
        scored.sort(key=lambda item: (item[0], self._score(item[2])), reverse=True)

        scored_candidates, rerank_provider = self._apply_external_reranker(scored, query, knowledge)
        if rerank_provider == "deterministic_lexical":
            scored_candidates, rerank_provider = self._apply_similarity_postprocessor(scored, knowledge)
        scored_candidates.sort(key=lambda item: (self._float_value(item.get("rerank_score")), self._score(item)), reverse=True)

        top_k = self._positive_int(knowledge.get("topK") or knowledge.get("top_k"), default=6)
        max_per_source = self._positive_int(knowledge.get("maxPerSource") or knowledge.get("max_per_source"), default=2)
        max_per_filename = self._positive_int(knowledge.get("maxPerFilename") or knowledge.get("max_per_filename"), default=3)
        source_counts: dict[str, int] = {}
        filename_counts: dict[str, int] = {}
        selected: list[dict[str, Any]] = []
        for candidate in scored_candidates:
            source_key = self._string_value(candidate.get("source_id") or candidate.get("embedding_ref")) or "unknown"
            filename_key = self._string_value(candidate.get("filename") or self._metadata(candidate).get("filename")) or "unknown"
            if source_counts.get(source_key, 0) >= max_per_source:
                continue
            if filename_counts.get(filename_key, 0) >= max_per_filename:
                continue
            selected.append(candidate)
            source_counts[source_key] = source_counts.get(source_key, 0) + 1
            filename_counts[filename_key] = filename_counts.get(filename_key, 0) + 1
            if len(selected) >= top_k:
                break

        if not selected:
            return [], "filtered", rerank_provider
        return selected, "active", rerank_provider

    def _apply_external_reranker(
        self,
        scored: list[tuple[float, int, dict[str, Any]]],
        query: str,
        knowledge: dict[str, Any],
    ) -> tuple[list[dict[str, Any]], str]:
        provider = self._normalize_reranking_provider(knowledge)
        if provider in {"", "none", "off", "disabled", "deterministic", "lexical"}:
            return [candidate for _, _, candidate in sorted(scored, key=lambda item: (item[0], self._score(item[2])), reverse=True)], "deterministic_lexical"
        if provider not in {"http", "openai", "openai_compatible"}:
            return [candidate for _, _, candidate in sorted(scored, key=lambda item: (item[0], self._score(item[2])), reverse=True)], f"deterministic_lexical_unsupported_{provider}"

        base_url = self._string_value(
            knowledge.get("rerankingBaseUrl")
            or knowledge.get("reranking_base_url")
            or knowledge.get("rerankBaseUrl")
            or knowledge.get("rerank_base_url")
        )
        model = self._string_value(
            knowledge.get("rerankingModel")
            or knowledge.get("reranking_model")
            or knowledge.get("rerankModel")
            or knowledge.get("rerank_model")
        )
        if not base_url or not model:
            return [candidate for _, _, candidate in sorted(scored, key=lambda item: (item[0], self._score(item[2])), reverse=True)], "deterministic_lexical_reranker_unconfigured"

        sorted_scored = sorted(scored, key=lambda item: (item[0], self._score(item[2])), reverse=True)
        documents = [self._string_value(candidate.get("content")) for _, _, candidate in sorted_scored]
        if not documents:
            return [], "deterministic_lexical"

        try:
            scores = self._request_rerank_scores(
                base_url=base_url,
                api_key=self._string_value(knowledge.get("rerankingApiKey") or knowledge.get("reranking_api_key")),
                model=model,
                query=query,
                documents=documents,
            )
        except Exception:
            return [candidate for _, _, candidate in sorted_scored], "deterministic_lexical_reranker_failed"

        reranked: list[dict[str, Any]] = []
        for fallback_rank, (lexical_score, _, candidate) in enumerate(sorted_scored):
            reranker_score = scores.get(fallback_rank)
            if reranker_score is None:
                reranker_score = lexical_score
            reranked.append(
                candidate
                | {
                    "rerank_score": round(float(reranker_score), 6),
                    "external_rerank_score": round(float(reranker_score), 6),
                    "rerank_model": model,
                }
            )
        reranked.sort(key=lambda item: (self._float_value(item.get("rerank_score")), self._score(item)), reverse=True)
        return reranked, f"{provider}_reranker"

    def _request_rerank_scores(
        self,
        *,
        base_url: str,
        api_key: str,
        model: str,
        query: str,
        documents: list[str],
    ) -> dict[int, float]:
        url = base_url.rstrip("/") + "/rerank"
        headers = {"Content-Type": "application/json"}
        if api_key:
            headers["Authorization"] = "Bearer " + api_key
        with httpx.Client(timeout=60.0, trust_env=not self._is_local_url(base_url)) as client:
            response = client.post(
                url,
                headers=headers,
                json={
                    "model": model,
                    "query": query,
                    "documents": documents,
                    "top_n": len(documents),
                },
            )
            response.raise_for_status()
            payload = response.json()
        return self._parse_rerank_scores(payload)

    def _parse_rerank_scores(self, payload: dict[str, Any]) -> dict[int, float]:
        raw_results = payload.get("results")
        if not isinstance(raw_results, list):
            raw_results = payload.get("data")
        if not isinstance(raw_results, list):
            raise ValueError("Rerank response missing results/data")

        scores: dict[int, float] = {}
        for fallback_index, item in enumerate(raw_results):
            if not isinstance(item, dict):
                continue
            index = self._int_value(item.get("index"), default=fallback_index)
            score = self._float_value(
                item.get("relevance_score")
                or item.get("score")
                or item.get("rerank_score")
            )
            scores[index] = score
        if not scores:
            raise ValueError("Rerank response has no usable scores")
        return scores

    def _normalize_reranking_provider(self, knowledge: dict[str, Any]) -> str:
        return self._string_value(
            knowledge.get("rerankingProvider")
            or knowledge.get("reranking_provider")
            or knowledge.get("rerankProvider")
            or knowledge.get("rerank_provider")
            or "deterministic"
        ).strip().lower()

    def _is_local_url(self, value: str) -> bool:
        normalized = value.lower()
        return "://127.0.0.1" in normalized or "://localhost" in normalized or "://[::1]" in normalized

    def _apply_similarity_postprocessor(
        self,
        scored: list[tuple[float, int, dict[str, Any]]],
        knowledge: dict[str, Any],
    ) -> tuple[list[dict[str, Any]], str]:
        if not scored:
            return [], "deterministic_lexical"

        scored_sorted = sorted(scored, key=lambda item: (item[0], self._score(item[2])), reverse=True)
        cutoff = self._similarity_cutoff(knowledge, scored_sorted)
        if cutoff <= 0:
            return [candidate for _, _, candidate in scored_sorted], "deterministic_lexical"

        try:
            from llama_index.core.postprocessor import SimilarityPostprocessor  # type: ignore
            from llama_index.core.schema import NodeWithScore, TextNode  # type: ignore

            nodes: list[Any] = []
            candidates_by_id: dict[str, dict[str, Any]] = {}
            for index, (_, original_index, candidate) in enumerate(scored_sorted):
                node_id = self._string_value(candidate.get("source_id") or candidate.get("embedding_ref") or f"rag_{original_index}_{index}")
                while node_id in candidates_by_id:
                    node_id = f"{node_id}_{index}"
                candidates_by_id[node_id] = candidate
                nodes.append(
                    NodeWithScore(
                        node=TextNode(
                            id_=node_id,
                            text=self._string_value(candidate.get("content")),
                            metadata=self._metadata(candidate),
                        ),
                        score=self._float_value(candidate.get("rerank_score")),
                    )
                )
            filtered_nodes = SimilarityPostprocessor(similarity_cutoff=cutoff).postprocess_nodes(nodes)
            filtered: list[dict[str, Any]] = []
            for node in filtered_nodes:
                candidate = candidates_by_id.get(self._string_value(node.node.node_id))
                if candidate:
                    filtered.append(candidate | {"similarity_cutoff": cutoff})
            if filtered:
                return filtered, "llamaindex_similarity+deterministic_lexical"
        except Exception:
            pass

        return [candidate for score, _, candidate in scored_sorted if score >= cutoff], "deterministic_lexical_fallback"

    def _similarity_cutoff(self, knowledge: dict[str, Any], scored: list[tuple[float, int, dict[str, Any]]]) -> float:
        configured = self._float_value(
            knowledge.get("rerankSimilarityCutoff")
            or knowledge.get("rerank_similarity_cutoff")
            or knowledge.get("similarityCutoff")
            or knowledge.get("similarity_cutoff")
        )
        if configured > 0:
            return min(1.0, configured)
        if knowledge.get("useSimilarityPostprocessor") is False or knowledge.get("use_similarity_postprocessor") is False:
            return 0.0
        if len(scored) < 3:
            return 0.0
        best = scored[0][0]
        if best <= 0:
            return 0.0
        return round(max(0.05, best * 0.35), 6)

    def _probe_llamaindex_documents(self, candidates: list[dict[str, Any]]) -> tuple[str, str, str | None]:
        try:
            from llama_index.core import Document  # type: ignore
        except Exception as exception:
            return "deterministic_fallback", "llamaindex_unavailable", str(exception)

        try:
            for candidate in candidates[:3]:
                Document(text=self._string_value(candidate.get("content")), metadata=self._metadata(candidate))
            return "llamaindex_documents", "active", None
        except Exception as exception:
            return "deterministic_fallback", "llamaindex_probe_failed", str(exception)

    def _candidate_items(self, knowledge: dict[str, Any]) -> list[dict[str, Any]]:
        raw_candidates = knowledge.get("candidates") or knowledge.get("items") or []
        if not isinstance(raw_candidates, list):
            return []
        candidates: list[dict[str, Any]] = []
        for item in raw_candidates:
            if not isinstance(item, dict):
                continue
            content = self._string_value(item.get("content") or item.get("content_preview"))
            if not content:
                continue
            candidates.append(dict(item) | {"content": content})
        candidates.sort(key=lambda item: float(item.get("score") or 0), reverse=True)
        return candidates

    def _section(self, source_id: str, candidate: dict[str, Any]) -> str:
        return f"{self._section_header(source_id, candidate)}\n{self._string_value(candidate.get('content')).strip()}"

    def _section_header(self, source_id: str, candidate: dict[str, Any]) -> str:
        metadata = self._metadata(candidate)
        chunk_label = self._chunk_label(candidate)
        return (
            f"[{source_id}] "
            f"knowledge_id={metadata.get('knowledge_id') or '-'}, "
            f"file_id={metadata.get('file_id') or '-'}, "
            f"chunks={chunk_label}, "
            f"filename={metadata.get('filename') or '-'}"
        )

    def _budgeted_section(self, source_id: str, candidate: dict[str, Any], budget_tokens: int, has_previous: bool) -> tuple[str, bool]:
        header = self._section_header(source_id, candidate)
        header_tokens = self._estimate_text_tokens(header)
        separator_tokens = self._estimate_text_tokens("\n\n") if has_previous else 0
        content_budget = budget_tokens - header_tokens - separator_tokens - 4
        if content_budget <= 0:
            return "", False
        content = self._string_value(candidate.get("content")).strip()
        content_tokens = self._estimate_text_tokens(content)
        if content_tokens <= content_budget:
            return f"{header}\n{content}", False
        truncation_marker = "\n[truncated to fit RAG budget]"
        marker_tokens = self._estimate_text_tokens(truncation_marker)
        trimmed = self._trim_text_to_tokens(content, max(1, content_budget - marker_tokens - 4))
        if not trimmed:
            return "", False
        section = f"{header}\n{trimmed}{truncation_marker}"
        while trimmed and self._estimate_text_tokens(section) + separator_tokens > budget_tokens:
            trimmed = trimmed[:-12].rstrip()
            section = f"{header}\n{trimmed}{truncation_marker}" if trimmed else ""
        return section, bool(section)

    def _citation(self, source_id: str, candidate: dict[str, Any]) -> dict[str, Any]:
        metadata = self._metadata(candidate)
        return {
            "source_id": source_id,
            "knowledge_id": metadata.get("knowledge_id"),
            "file_id": metadata.get("file_id"),
            "filename": metadata.get("filename"),
            "chunk_start": candidate.get("chunk_start"),
            "chunk_end": candidate.get("chunk_end"),
            "score": candidate.get("score"),
            "embedding_ref": candidate.get("embedding_ref"),
        }

    def _event(
        self,
        status: str,
        query: str,
        rewritten_query: str,
        collection_ids: list[str],
        items: list[dict[str, Any]],
        citations: list[dict[str, Any]],
        provider: str,
        provider_status: str,
        error: str | None,
        query_rewrite_status: str,
        rerank_status: str,
        rerank_provider: str,
        truncated_items: int = 0,
        dropped_items: int = 0,
        budget_status: str = "not_applicable",
        postprocess_provider: str = "deterministic_auto_merge",
        postprocess_status: str = "disabled",
        merged_items: int = 0,
        window_expanded_items: int = 0,
        retriever_provider: str = "java_authorized_candidates",
        retriever_status: str = "not_applicable",
        retriever_items: int = 0,
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "status": status,
            "query": query,
            "rewritten_query": rewritten_query,
            "knowledge_ids": collection_ids,
            "result_count": len(items),
            "items": [self._public_item(item) for item in items],
            "citations": citations,
            "provider": provider,
            "provider_status": provider_status,
            "query_rewrite_status": query_rewrite_status,
            "rerank_status": rerank_status,
            "rerank_provider": rerank_provider,
            "selected_rag_items": len(items),
            "truncated_items": truncated_items,
            "dropped_items": dropped_items,
            "budget_status": budget_status,
            "postprocess_provider": postprocess_provider,
            "postprocess_status": postprocess_status,
            "merged_items": merged_items,
            "window_expanded_items": window_expanded_items,
            "retriever_provider": retriever_provider,
            "retriever_status": retriever_status,
            "retriever_items": retriever_items,
        }
        if error:
            payload["error"] = error
        return payload

    def _public_item(self, item: dict[str, Any]) -> dict[str, Any]:
        preview = self._string_value(item.get("content")).replace("\n", " ").replace("\r", " ")
        preview = " ".join(preview.split())
        return {
            "source_id": item.get("source_id"),
            "knowledge_id": item.get("knowledge_id"),
            "file_id": item.get("file_id"),
            "filename": item.get("filename"),
            "chunk_start": item.get("chunk_start"),
            "chunk_end": item.get("chunk_end"),
            "score": item.get("score"),
            "rerank_score": item.get("rerank_score"),
            "lexical_score": item.get("lexical_score"),
            "external_rerank_score": item.get("external_rerank_score"),
            "rerank_model": item.get("rerank_model"),
            "similarity_cutoff": item.get("similarity_cutoff"),
            "retriever_provider": item.get("retriever_provider"),
            "retriever_score": item.get("retriever_score"),
            "truncated": bool(item.get("truncated")),
            "content_preview": preview[:240] + ("..." if len(preview) > 240 else ""),
            "embedding_ref": item.get("embedding_ref"),
            "merged_embedding_refs": item.get("merged_embedding_refs") or [],
            "postprocessed": item.get("postprocessed"),
            "metadata_window_key": item.get("metadata_window_key"),
        }

    def _metadata(self, candidate: dict[str, Any]) -> dict[str, Any]:
        metadata = candidate.get("metadata") if isinstance(candidate.get("metadata"), dict) else {}
        return {
            "knowledge_id": candidate.get("knowledge_id") or metadata.get("knowledge_id"),
            "file_id": candidate.get("file_id") or metadata.get("file_id"),
            "filename": candidate.get("filename") or metadata.get("filename"),
        }

    def _raw_metadata(self, candidate: dict[str, Any]) -> dict[str, Any]:
        return candidate.get("metadata") if isinstance(candidate.get("metadata"), dict) else {}

    def _append_postprocess_marker(self, candidate: dict[str, Any], marker: str) -> str:
        current = self._string_value(candidate.get("postprocessed"))
        if not current:
            return marker
        values = [value.strip() for value in current.split("+") if value.strip()]
        if marker not in values:
            values.append(marker)
        return "+".join(values)

    def _chunk_label(self, candidate: dict[str, Any]) -> str:
        start = candidate.get("chunk_start")
        end = candidate.get("chunk_end")
        if start is None:
            return "-"
        if end is None or end == start:
            return str(start)
        return f"{start}-{end}"

    def _estimate_text_tokens(self, value: Any) -> int:
        text = "" if value is None else str(value)
        return max(1, (len(text) + 2) // 3) if text else 0

    def _trim_text_to_tokens(self, text: str, token_budget: int) -> str:
        if token_budget <= 0:
            return ""
        max_chars = max(1, token_budget * 3)
        if len(text) <= max_chars:
            return text
        return text[:max_chars].rstrip()

    def _rag_budget_status(self, truncated_items: int, dropped_items: int, used_tokens: int, budget_tokens: int) -> str:
        if budget_tokens <= 0:
            return "budget_exhausted"
        if dropped_items > 0 and truncated_items > 0:
            return "truncated_and_dropped"
        if dropped_items > 0:
            return "dropped"
        if truncated_items > 0:
            return "truncated"
        if used_tokens >= budget_tokens:
            return "filled"
        return "within_budget"

    def _terms(self, value: Any) -> set[str]:
        text = self._string_value(value).lower()
        terms: set[str] = set()
        current = []
        for char in text:
            if char.isalnum() or "\u4e00" <= char <= "\u9fff":
                current.append(char)
            elif current:
                terms.update(self._term_fragments("".join(current)))
                current.clear()
        if current:
            terms.update(self._term_fragments("".join(current)))
        return {term for term in terms if term}

    def _term_fragments(self, text: str) -> set[str]:
        if not text:
            return set()
        if any("\u4e00" <= char <= "\u9fff" for char in text):
            if len(text) == 1:
                return {text}
            return {text[index : index + 2] for index in range(len(text) - 1)}
        return {text}

    def _overlap_score(self, query_terms: set[str], content_terms: set[str]) -> float:
        if not query_terms or not content_terms:
            return 0.0
        return len(query_terms & content_terms) / max(1, len(query_terms))

    def _normalize_query(self, value: Any) -> str:
        return " ".join(self._string_value(value).lower().split())

    def _score(self, candidate: dict[str, Any]) -> float:
        return self._float_value(candidate.get("score"))

    def _float_value(self, value: Any) -> float:
        if isinstance(value, (int, float)):
            return float(value)
        try:
            return float(str(value).strip())
        except (TypeError, ValueError):
            return 0.0

    def _positive_int(self, value: Any, *, default: int) -> int:
        try:
            parsed = int(str(value).strip())
        except (TypeError, ValueError):
            return default
        return parsed if parsed > 0 else default

    def _int_value(self, value: Any, *, default: int) -> int:
        try:
            return int(str(value).strip())
        except (TypeError, ValueError):
            return default

    def _bool_value(self, value: Any) -> bool:
        if isinstance(value, bool):
            return value
        if value is None:
            return False
        return str(value).strip().lower() in {"1", "true", "yes", "on"}

    def _compact_text(self, value: Any) -> str:
        text = self._string_value(value).replace("\n", " ").replace("\r", " ")
        return " ".join(text.split())[:160]

    def _string_list(self, value: Any) -> list[str]:
        if not isinstance(value, list):
            return []
        return [text for item in value if (text := self._string_value(item))]

    def _string_value(self, value: Any) -> str:
        return "" if value is None else str(value).strip()
