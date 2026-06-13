from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from collections import defaultdict
from typing import Any

GATEWAY_ROOT = Path(__file__).resolve().parents[1]
if str(GATEWAY_ROOT) not in sys.path:
    sys.path.insert(0, str(GATEWAY_ROOT))

from app.services.rag_adapter import LlamaIndexRagAdapter


def main() -> None:
    parser = argparse.ArgumentParser(description="Run a deterministic RAG retrieval baseline.")
    parser.add_argument(
        "--dataset",
        default=str(GATEWAY_ROOT / "evals" / "rag_baseline_sample.json"),
        help="Path to a JSON dataset with cases[].",
    )
    parser.add_argument("--budget-tokens", type=int, default=2048)
    args = parser.parse_args()

    dataset_path = Path(args.dataset)
    payload = json.loads(dataset_path.read_text(encoding="utf-8"))
    cases = payload.get("cases") if isinstance(payload, dict) else []
    if not isinstance(cases, list) or not cases:
        raise SystemExit(f"No cases found in {dataset_path}")

    adapter = LlamaIndexRagAdapter()
    reports: list[dict[str, Any]] = []
    reciprocal_ranks: list[float] = []
    source_hits = 0
    source_total = 0
    file_hits = 0
    file_total = 0
    section_hits = 0
    section_total = 0
    tag_totals: dict[str, int] = defaultdict(int)
    tag_source_hits: dict[str, int] = defaultdict(int)
    tag_source_totals: dict[str, int] = defaultdict(int)
    tag_file_hits: dict[str, int] = defaultdict(int)
    tag_file_totals: dict[str, int] = defaultdict(int)
    tag_section_hits: dict[str, int] = defaultdict(int)
    tag_section_totals: dict[str, int] = defaultdict(int)

    for case in cases:
        if not isinstance(case, dict):
            continue
        query = str(case.get("query") or "").strip()
        expected_refs = [str(value) for value in case.get("expected_refs") or [] if str(value).strip()]
        expected_files = [str(value) for value in case.get("expected_files") or [] if str(value).strip()]
        expected_filenames = [str(value) for value in case.get("expected_filenames") or [] if str(value).strip()]
        expected_sections = [str(value) for value in case.get("expected_sections") or [] if str(value).strip()]
        tags = [str(value) for value in case.get("tags") or [] if str(value).strip()]
        knowledge = dict(case.get("knowledge") or {})
        knowledge["query"] = knowledge.get("query") or query
        candidate_lookup = _candidate_lookup(knowledge)
        result = adapter.build(
            knowledge=knowledge,
            model=str(case.get("model") or "eval-model"),
            budget_tokens=max(1, args.budget_tokens),
            current_input={"role": "user", "content": query},
            recent_messages=[],
        )
        items = result.event.get("items") if isinstance(result.event, dict) else []
        ranked_refs = []
        ranked_files = []
        ranked_filenames = []
        ranked_sections = []
        for item in items:
            if not isinstance(item, dict):
                continue
            ref = str(item.get("source_id") or item.get("embedding_ref") or "")
            ranked_refs.append(ref)
            ranked_files.append(str(item.get("file_id") or candidate_lookup.get(ref, {}).get("file_id") or ""))
            ranked_filenames.append(str(item.get("filename") or candidate_lookup.get(ref, {}).get("filename") or ""))
            ranked_sections.extend(_item_sections(item))
            ranked_sections.extend(_item_sections(candidate_lookup.get(ref, {})))

        expected_set = set(expected_refs)
        first_rank = _first_rank(ranked_refs, expected_refs)
        source_hit = first_rank is not None
        file_hit = _has_any(ranked_files, expected_files)
        filename_hit = _has_filename_hit(ranked_filenames, expected_filenames)
        section_hit = _has_section_hit(ranked_sections, expected_sections)
        source_evaluable = bool(expected_set)
        file_evaluable = bool(expected_files or expected_filenames)
        section_evaluable = bool(expected_sections)

        if source_evaluable:
            source_total += 1
            if source_hit:
                source_hits += 1
                reciprocal_ranks.append(1.0 / float(first_rank))
            else:
                reciprocal_ranks.append(0.0)
        if file_evaluable:
            file_total += 1
            if file_hit or filename_hit:
                file_hits += 1
        if section_evaluable:
            section_total += 1
            if section_hit:
                section_hits += 1
        for tag in tags:
            tag_totals[tag] += 1
            if source_evaluable:
                tag_source_totals[tag] += 1
                if source_hit:
                    tag_source_hits[tag] += 1
            if file_evaluable:
                tag_file_totals[tag] += 1
                if file_hit or filename_hit:
                    tag_file_hits[tag] += 1
            if section_evaluable:
                tag_section_totals[tag] += 1
                if section_hit:
                    tag_section_hits[tag] += 1

        reports.append(
            {
                "id": case.get("id"),
                "tags": tags,
                "query": query,
                "expected_refs": expected_refs,
                "expected_files": expected_files,
                "expected_filenames": expected_filenames,
                "expected_sections": expected_sections,
                "ranked_refs": ranked_refs,
                "ranked_files": ranked_files,
                "ranked_filenames": ranked_filenames,
                "ranked_sections": ranked_sections,
                "source_evaluable": source_evaluable,
                "file_evaluable": file_evaluable,
                "section_evaluable": section_evaluable,
                "source_hit": source_hit,
                "file_hit": file_hit or filename_hit,
                "filename_hit": filename_hit,
                "section_hit": section_hit,
                "first_rank": first_rank,
                "rerank_provider": result.rerank_provider,
                "retriever_provider": result.retriever_provider,
                "retriever_status": result.retriever_status,
                "selected_items": result.selected_rag_items,
                "budget_status": result.rag_budget_status,
            }
        )

    total = len(reports)
    summary = {
        "dataset": str(dataset_path),
        "cases": total,
        "source_evaluable_cases": source_total,
        "file_evaluable_cases": file_total,
        "section_evaluable_cases": section_total,
        "source_recall_at_selected": _ratio(source_hits, source_total),
        "file_recall_at_selected": _ratio(file_hits, file_total),
        "section_recall_at_selected": _ratio(section_hits, section_total),
        "mrr": round(sum(reciprocal_ranks) / source_total, 4) if source_total else None,
        "by_tag": {
            tag: {
                "cases": count,
                "source_evaluable_cases": tag_source_totals[tag],
                "file_evaluable_cases": tag_file_totals[tag],
                "section_evaluable_cases": tag_section_totals[tag],
                "source_recall_at_selected": _ratio(tag_source_hits[tag], tag_source_totals[tag]),
                "file_recall_at_selected": _ratio(tag_file_hits[tag], tag_file_totals[tag]),
                "section_recall_at_selected": _ratio(tag_section_hits[tag], tag_section_totals[tag]),
            }
            for tag, count in sorted(tag_totals.items())
        },
    }
    print(json.dumps({"summary": summary, "cases": reports}, ensure_ascii=False, indent=2))


def _first_rank(ranked_values: list[str], expected_values: list[str]) -> int | None:
    expected_set = set(expected_values)
    if not expected_set:
        return None
    return next((index + 1 for index, value in enumerate(ranked_values) if value in expected_set), None)


def _ratio(hit_count: int, total_count: int) -> float | None:
    if total_count <= 0:
        return None
    return round(hit_count / total_count, 4)


def _has_any(ranked_values: list[str], expected_values: list[str]) -> bool:
    expected_set = set(expected_values)
    if not expected_set:
        return False
    return any(value in expected_set for value in ranked_values)


def _has_section_hit(ranked_sections: list[str], expected_sections: list[str]) -> bool:
    if not expected_sections:
        return False
    normalized_ranked = [value.strip().lower() for value in ranked_sections if value.strip()]
    for expected in expected_sections:
        normalized_expected = expected.strip().lower()
        if not normalized_expected:
            continue
        if any(normalized_expected in ranked or ranked in normalized_expected for ranked in normalized_ranked):
            return True
    return False


def _has_filename_hit(ranked_filenames: list[str], expected_filenames: list[str]) -> bool:
    if not expected_filenames:
        return False
    normalized_ranked = [value.strip().lower() for value in ranked_filenames if value.strip()]
    for expected in expected_filenames:
        normalized_expected = expected.strip().lower()
        if not normalized_expected:
            continue
        if any(normalized_expected in ranked or ranked in normalized_expected for ranked in normalized_ranked):
            return True
    return False


def _item_sections(item: dict[str, Any]) -> list[str]:
    sections: list[str] = []
    for key in ("section_title", "section_id"):
        value = item.get(key)
        if value is not None:
            sections.append(str(value))
    heading_path = item.get("heading_path")
    if isinstance(heading_path, list):
        sections.extend(str(value) for value in heading_path if str(value).strip())
    metadata = item.get("metadata")
    if isinstance(metadata, dict):
        for key in ("section_title", "section_id"):
            value = metadata.get(key)
            if value is not None:
                sections.append(str(value))
        metadata_heading_path = metadata.get("heading_path")
        if isinstance(metadata_heading_path, list):
            sections.extend(str(value) for value in metadata_heading_path if str(value).strip())
    return list(dict.fromkeys(sections))


def _candidate_lookup(knowledge: dict[str, Any]) -> dict[str, dict[str, Any]]:
    raw_candidates = knowledge.get("candidates") or knowledge.get("items") or []
    if not isinstance(raw_candidates, list):
        return {}
    lookup: dict[str, dict[str, Any]] = {}
    for index, candidate in enumerate(raw_candidates):
        if not isinstance(candidate, dict):
            continue
        keys = [
            candidate.get("source_id"),
            candidate.get("embedding_ref"),
            f"candidate_{index}",
        ]
        for key in keys:
            normalized_key = str(key or "").strip()
            if normalized_key:
                lookup[normalized_key] = candidate
    return lookup


if __name__ == "__main__":
    main()
