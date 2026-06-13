from __future__ import annotations

import argparse
import json
import os
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import httpx

GATEWAY_ROOT = Path(__file__).resolve().parents[1]


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Export live Java retrieval candidates into a rag_eval-compatible dataset."
    )
    parser.add_argument(
        "--dataset",
        default=str(GATEWAY_ROOT / "evals" / "rag_realistic_zh.json"),
        help="Golden query dataset. Cases should provide query and live_knowledge_id or knowledge.knowledgeId.",
    )
    parser.add_argument(
        "--output",
        default=str(GATEWAY_ROOT / "evals" / "rag_live_export.json"),
        help="Output dataset path that can be passed to scripts/rag_eval.py.",
    )
    parser.add_argument(
        "--backend-url",
        default=os.getenv("RAG_EVAL_BACKEND_URL", "http://localhost:8080"),
        help="Java backend base URL. Env fallback: RAG_EVAL_BACKEND_URL.",
    )
    parser.add_argument(
        "--token",
        default=os.getenv("RAG_EVAL_TOKEN", ""),
        help="Bearer token for the Java backend. Env fallback: RAG_EVAL_TOKEN.",
    )
    parser.add_argument(
        "--knowledge-id",
        default=os.getenv("RAG_EVAL_KNOWLEDGE_ID", ""),
        help="Default live knowledge id for cases without live_knowledge_id. Env fallback: RAG_EVAL_KNOWLEDGE_ID.",
    )
    parser.add_argument("--top-k", type=int, default=20, help="Number of live retrieval candidates to export per case.")
    parser.add_argument("--timeout", type=float, default=60.0, help="HTTP timeout seconds.")
    parser.add_argument(
        "--expected-filename",
        action="append",
        default=[],
        help="Expected filename substring for all exported cases. Can be passed multiple times.",
    )
    parser.add_argument(
        "--keep-expected-refs",
        action="store_true",
        help="Keep expected_refs from the source dataset. By default live exports skip exact source-id scoring because live chunk ids usually differ from offline golden ids.",
    )
    parser.add_argument(
        "--allow-missing",
        action="store_true",
        help="Continue exporting other cases when one live retrieval request fails.",
    )
    args = parser.parse_args()

    dataset_path = Path(args.dataset)
    payload = json.loads(dataset_path.read_text(encoding="utf-8"))
    cases = payload.get("cases") if isinstance(payload, dict) else []
    if not isinstance(cases, list) or not cases:
        raise SystemExit(f"No cases found in {dataset_path}")
    if not args.token:
        raise SystemExit("Missing token. Pass --token or set RAG_EVAL_TOKEN.")

    exported_cases: list[dict[str, Any]] = []
    failures: list[dict[str, Any]] = []
    headers = {"Authorization": f"Bearer {args.token}", "Content-Type": "application/json"}
    with httpx.Client(base_url=args.backend_url.rstrip("/"), headers=headers, timeout=args.timeout) as client:
        for case in cases:
            if not isinstance(case, dict):
                continue
            query = str(case.get("query") or "").strip()
            if not query:
                continue
            knowledge_id = _case_knowledge_id(case, args.knowledge_id)
            if not knowledge_id:
                failures.append({"id": case.get("id"), "query": query, "error": "missing knowledge id"})
                if args.allow_missing:
                    continue
                raise SystemExit(f"Case {case.get('id')} is missing live knowledge id")
            try:
                response = client.post(
                    "/api/v1/retrieval/query/debug",
                    json={"knowledge_id": knowledge_id, "query": query, "k": args.top_k},
                )
                response.raise_for_status()
                retrieval_payload = response.json()
            except Exception as exc:
                failures.append({"id": case.get("id"), "query": query, "knowledge_id": knowledge_id, "error": str(exc)})
                if args.allow_missing:
                    continue
                raise

            exported_cases.append(_export_case(
                case,
                retrieval_payload,
                knowledge_id,
                args.top_k,
                args.expected_filename,
                args.keep_expected_refs,
            ))

    output_payload = {
        "description": "Live retrieval candidate export for RAG evaluation.",
        "source_dataset": str(dataset_path),
        "exported_at": datetime.now(timezone.utc).isoformat(),
        "backend_url": args.backend_url.rstrip("/"),
        "top_k": args.top_k,
        "cases": exported_cases,
        "failures": failures,
    }
    output_path = Path(args.output)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text(json.dumps(output_payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({
        "output": str(output_path),
        "cases": len(exported_cases),
        "failures": len(failures),
    }, ensure_ascii=False, indent=2))


def _case_knowledge_id(case: dict[str, Any], default_knowledge_id: str) -> str:
    value = case.get("live_knowledge_id") or case.get("knowledge_id") or default_knowledge_id
    if value:
        return str(value).strip()
    knowledge = case.get("knowledge")
    if isinstance(knowledge, dict):
        value = knowledge.get("knowledgeId") or knowledge.get("knowledge_id")
        if value:
            return str(value).strip()
        collection_ids = knowledge.get("collectionIds") or knowledge.get("collection_ids")
        if isinstance(collection_ids, list) and collection_ids:
            return str(collection_ids[0]).strip()
    return ""


def _export_case(
    case: dict[str, Any],
    retrieval_payload: dict[str, Any],
    knowledge_id: str,
    top_k: int,
    expected_filenames_override: list[str],
    keep_expected_refs: bool,
) -> dict[str, Any]:
    query = str(case.get("query") or "").strip()
    exported = {
        "id": case.get("id"),
        "tags": case.get("tags") or [],
        "query": query,
        "live_knowledge_id": knowledge_id,
        "expected_refs": case.get("expected_refs") or [] if keep_expected_refs else [],
        "expected_files": case.get("expected_files") or [],
        "expected_filenames": expected_filenames_override or case.get("expected_filenames") or _expected_filenames(case),
        "expected_sections": case.get("expected_sections") or [],
        "knowledge": {
            "collectionIds": [knowledge_id],
            "topK": top_k,
            "scoreThreshold": 0.0,
            "useLlamaIndexRetriever": False,
            "retriever_provider": "java_live_debug_query",
            "retriever_status": "exported",
            "query": query,
            "candidates": [
                _candidate_from_live_item(index, item, knowledge_id)
                for index, item in enumerate(retrieval_payload.get("items") or [], start=1)
                if isinstance(item, dict)
            ],
        },
        "live_retrieval": {
            "knowledge_id": retrieval_payload.get("knowledgeId") or retrieval_payload.get("knowledge_id") or knowledge_id,
            "requested_k": retrieval_payload.get("requestedK") or retrieval_payload.get("requested_k") or top_k,
            "result_count": retrieval_payload.get("resultCount") or retrieval_payload.get("result_count"),
        },
    }
    return exported


def _candidate_from_live_item(index: int, item: dict[str, Any], fallback_knowledge_id: str) -> dict[str, Any]:
    metadata = item.get("metadata") if isinstance(item.get("metadata"), dict) else {}
    source_id = (
        metadata.get("source_id")
        or metadata.get("embedding_ref")
        or metadata.get("chunk_id")
        or f"live_{index}"
    )
    return {
        "source_id": str(source_id),
        "knowledge_id": metadata.get("knowledge_id") or fallback_knowledge_id,
        "file_id": metadata.get("file_id") or "",
        "filename": metadata.get("filename") or "",
        "chunk_start": metadata.get("chunk_start") or metadata.get("chunk_no"),
        "chunk_end": metadata.get("chunk_end") or metadata.get("chunk_no"),
        "score": item.get("score"),
        "embedding_ref": metadata.get("embedding_ref") or "",
        "content": item.get("content") or "",
        "metadata": metadata,
    }


def _expected_filenames(case: dict[str, Any]) -> list[str]:
    values: list[str] = []
    knowledge = case.get("knowledge")
    if not isinstance(knowledge, dict):
        return values
    raw_candidates = knowledge.get("candidates") or knowledge.get("items") or []
    expected_refs = {str(value) for value in case.get("expected_refs") or []}
    if not isinstance(raw_candidates, list) or not expected_refs:
        return values
    for candidate in raw_candidates:
        if not isinstance(candidate, dict):
            continue
        source_id = str(candidate.get("source_id") or candidate.get("embedding_ref") or "")
        if source_id in expected_refs and candidate.get("filename"):
            values.append(str(candidate["filename"]))
    return list(dict.fromkeys(values))


if __name__ == "__main__":
    try:
        main()
    except httpx.HTTPStatusError as exc:
        detail = exc.response.text[:1000] if exc.response is not None else str(exc)
        print(detail, file=sys.stderr)
        raise
