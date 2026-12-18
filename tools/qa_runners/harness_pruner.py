#!/usr/bin/env python3
"""G8 Harness Self-Pruning & Saturation Audit (Anthropic Mar 2026: prune dead/saturated harness assumptions)."""

from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

_REPO_ROOT = Path(__file__).resolve().parent.parent.parent
if str(_REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(_REPO_ROOT))

from tools.qa_runners.common import DEFAULT_STATE_DIR, REPO_ROOT, utc_now_iso, write_json_atomic
from tools.qa_runners.manifest_store import QAManifestStore


def audit_harness_pruning(
    state_dir: Path = DEFAULT_STATE_DIR,
    repo_root: Path = REPO_ROOT,
    saturation_streak_threshold: int = 20,
) -> dict[str, Any]:
    """Identify zero-hit saturated tracks, overdue quarantined flakes (>7d SLA), and AST rule inventory."""
    store = QAManifestStore(state_dir)
    manifest = store.load_manifest()
    flaky = store.load_flaky_ledger()
    now = datetime.now(timezone.utc)

    saturated_tracks: list[dict[str, Any]] = []
    never_run_tracks: list[int] = []
    high_value_tracks: list[dict[str, Any]] = []

    for tid_str, cell in sorted(manifest["tracks"].items(), key=lambda kv: int(kv[0])):
        runs = int(cell.get("total_runs") or 0)
        hits = int(cell.get("total_hits") or 0)
        streak = int(cell.get("clean_streak") or 0)
        if runs == 0:
            never_run_tracks.append(int(tid_str))
        elif hits > 0:
            high_value_tracks.append({"track_id": int(tid_str), "slug": cell["slug"], "runs": runs, "hits": hits})
        elif streak >= saturation_streak_threshold:
            saturated_tracks.append(
                {
                    "track_id": int(tid_str),
                    "slug": cell["slug"],
                    "clean_streak": streak,
                    "recommendation": "Candidate for difficulty elevation (harder corpus/fuzzer) or T3-only demotion.",
                }
            )

    overdue_flakes: list[dict[str, Any]] = []
    for key, entry in flaky.get("entries", {}).items():
        if entry.get("status") != "QUARANTINED":
            continue
        due_str = str(entry.get("deflake_sla_due") or "")
        try:
            due = datetime.strptime(due_str, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
        except ValueError:
            due = now
        if now > due:
            overdue_flakes.append({"key": key, "due": due_str, "occurrences": entry.get("occurrences", 1)})

    ast_rules_dir = repo_root / "tools" / "ast-rules" / "rules"
    ast_rule_files = sorted(p.name for p in ast_rules_dir.glob("*.yml")) if ast_rules_dir.is_dir() else []

    bucket_rt = manifest.get("bucket_runtime_s") or {}
    total_rt = sum(float(v) for v in bucket_rt.values())
    ui_share_pct = round((float(bucket_rt.get("ui_perf", 0.0)) / total_rt) * 100.0, 2) if total_rt > 0 else 0.0

    return {
        "timestamp": utc_now_iso(),
        "total_tracks": len(manifest["tracks"]),
        "never_run_tracks": never_run_tracks,
        "high_value_tracks": high_value_tracks,
        "saturated_candidates": saturated_tracks,
        "overdue_quarantined_flakes": overdue_flakes,
        "ast_rule_count": len(ast_rule_files),
        "ast_rule_files": ast_rule_files,
        "ui_runtime_share_pct": ui_share_pct,
        "ui_bias_warning": ui_share_pct > 15.0 and total_rt > 60.0,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="G8 Harness Self-Pruning & Saturation Audit")
    parser.add_argument("--state-dir", default=str(DEFAULT_STATE_DIR))
    parser.add_argument("--out", default="")
    args = parser.parse_args(argv)

    rep = audit_harness_pruning(Path(args.state_dir))
    if args.out:
        write_json_atomic(Path(args.out), rep)
    print(json.dumps(rep, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
