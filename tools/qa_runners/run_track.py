#!/usr/bin/env python3
"""Unified CLI Bus for all 18 Mio QA v3 tracks, 4-tier OpenAI+Anthropic scheduling, G1 3x flaky quarantine & G3 zero-trust verification."""

from __future__ import annotations

import argparse
import hashlib
import importlib
import json
import sys
import time
from pathlib import Path
from typing import Any

# Allow running both as `python tools/qa_runners/run_track.py` and `python -m tools.qa_runners.run_track`
_REPO_ROOT = Path(__file__).resolve().parent.parent.parent
if str(_REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(_REPO_ROOT))

from tools.qa_runners.common import (
    DEFAULT_STATE_DIR,
    REPO_ROOT,
    TRACK_BY_ID,
    TRACK_BY_SLUG,
    TRACK_CATALOG,
    Anomaly,
    RunnerResult,
    format_budgeted_summary,
    git_changed_files,
    git_head_sha,
    git_tree_sha,
    reap_orphan_qa_processes,
    sample_host_load,
    save_result_and_log,
    utc_now_iso,
    write_json_atomic,
)
from tools.qa_runners.evidence_gate_v3 import verify_track_result
from tools.qa_runners.manifest_store import QAManifestStore


def _resolve_track(spec: str) -> dict[str, Any]:
    s = spec.strip()
    if s.isdigit() and int(s) in TRACK_BY_ID:
        return TRACK_BY_ID[int(s)]
    if s in TRACK_BY_SLUG:
        return TRACK_BY_SLUG[s]
    raise SystemExit(f"Unknown track '{spec}'. Run `--list` to inspect all 18 tracks.")


def _anomaly_fingerprint(result: RunnerResult) -> str:
    keys = sorted(
        f"{a.id if isinstance(a, Anomaly) else a.get('id')}:{(a.summary if isinstance(a, Anomaly) else a.get('summary', ''))[:60]}"
        for a in result.anomalies
    )
    raw = f"{result.track_id}|" + "|".join(keys or [result.status])
    return hashlib.sha256(raw.encode("utf-8", errors="replace")).hexdigest()[:12]


def execute_single_track(
    track: dict[str, Any],
    *,
    scope: str,
    tier: str,
    fast_mode: bool,
    out_dir: Path,
    store: QAManifestStore,
    confirm_flaky: bool = True,
    force: bool = False,
    seed: int | None = None,
    head_sha: str | None = None,
    tree_sha: str | None = None,
) -> tuple[RunnerResult, bool, list[str]]:
    """Run one track with G2 tree_sha dedup, G1 3x flaky confirmation, and G3 Zero-Trust Evidence Gate."""
    tid = int(track["id"])
    head = head_sha or git_head_sha()
    tree = tree_sha or git_tree_sha()
    track_out = out_dir / f"track_{tid:02d}_{track['slug']}"
    track_out.mkdir(parents=True, exist_ok=True)

    skip, skip_reason = store.should_skip_green_cell(tid, tree, force=force)
    if skip:
        res = RunnerResult(
            track_id=tid,
            track_slug=track["slug"],
            scope=scope,
            tier=tier,
            fast_mode=fast_mode,
            status="SKIPPED_CLEAN",
            exit_code=0,
            duration_s=0.0,
            cases_executed=0,
            passed=0,
            failed=0,
            repro_command=f"python tools/qa_runners/run_track.py --track {tid} --force",
            metrics={"skip_reason": skip_reason},
            git_head=head,
            git_tree_sha=tree,
            host_load=sample_host_load(),
            timestamp=utc_now_iso(),
        )
        save_result_and_log(res, track_out, f"SKIPPED_CLEAN: {skip_reason}\n")
        return res, True, []

    mod = importlib.import_module(track["module"])
    run_fn = getattr(mod, "run")

    def _invoke(attempt: int) -> tuple[RunnerResult, str]:
        attempt_dir = track_out if attempt == 1 else track_out / f"retry_{attempt}"
        attempt_dir.mkdir(parents=True, exist_ok=True)
        t0 = time.perf_counter()
        try:
            res, log_text = run_fn(scope=scope, tier=tier, fast_mode=fast_mode, out_dir=attempt_dir, seed=seed)
        except Exception as exc:
            dur = round(time.perf_counter() - t0, 2)
            res = RunnerResult(
                track_id=tid,
                track_slug=track["slug"],
                scope=scope,
                tier=tier,
                fast_mode=fast_mode,
                status="INFRA_ERROR",
                exit_code=1,
                duration_s=dur,
                cases_executed=0,
                passed=0,
                failed=1,
                repro_command=f"python tools/qa_runners/run_track.py --track {tid} --scope {scope} --force",
                anomalies=[
                    Anomaly(
                        id=f"T{tid:02d}_CRASH",
                        severity="fatal",
                        summary=f"Runner raised unhandled exception: {exc}",
                        repro_command=f"python tools/qa_runners/run_track.py --track {tid} --force",
                        remediation_hint="Inspect full.log traceback in track output dir and verify runner dependencies.",
                    )
                ],
                git_head=head,
                git_tree_sha=tree,
                host_load=sample_host_load(),
                timestamp=utc_now_iso(),
            )
            log_text = f"UNHANDLED EXCEPTION: {exc!r}\n"
        res.git_head = head
        res.git_tree_sha = tree
        if not res.host_load:
            res.host_load = sample_host_load()
        if not res.timestamp:
            res.timestamp = utc_now_iso()
        return res, log_text

    res, full_log = _invoke(1)

    # G1: 3-run confirmation protocol on real defect failures (exit_code == 2)
    if confirm_flaky and res.exit_code == 2 and res.status == "FAIL":
        fails = 1
        passes = 0
        trial_logs = [f"=== Trial 1: status={res.status} exit={res.exit_code} ===\n{full_log}"]
        for attempt in (2, 3):
            r2, l2 = _invoke(attempt)
            trial_logs.append(f"=== Trial {attempt}: status={r2.status} exit={r2.exit_code} ===\n{l2}")
            if r2.exit_code == 0 and r2.status == "PASS":
                passes += 1
            else:
                fails += 1
        full_log = "\n".join(trial_logs)
        res.metrics["flaky_trials"] = {"passed": passes, "failed": fails, "total": passes + fails}
        if passes > 0 and fails > 0:
            fp = _anomaly_fingerprint(res)
            summary = res.anomalies[0].summary if res.anomalies else f"Intermittent failure in track {tid}"
            entry = store.quarantine_flake(tid, fp, summary, passes, fails, res.host_load)
            res.status = "FLAKY"
            res.exit_code = 0  # Quarantined flake does NOT wake product-fix Builder
            res.metrics["quarantine_entry"] = entry["key"]

    res_path = save_result_and_log(res, track_out, full_log)
    ok_ev, violations = verify_track_result(res.to_dict())
    if not ok_ev:
        res.status = "INFRA_ERROR"
        res.exit_code = 1
        res.metrics["evidence_gate_violations"] = violations
        res.anomalies.append(
            Anomaly(
                id=f"T{tid:02d}_EVIDENCE_REJECTED",
                severity="fatal",
                summary="; ".join(violations[:4]),
                repro_command=f"python tools/qa_runners/evidence_gate_v3.py {res_path}",
                remediation_hint="Fix the runner to emit authentic physical artifacts required by evidence_gate_v3.py.",
            )
        )
        res_path = save_result_and_log(res, track_out, full_log + "\nEVIDENCE_GATE_V3 VIOLATIONS:\n" + "\n".join(violations))

    store.record_track_outcome(res.to_dict(), str(res_path))
    return res, ok_ev, violations


def run_tier(
    tier: str,
    *,
    scope: str,
    fast_mode: bool,
    out_dir: Path,
    state_dir: Path,
    confirm_flaky: bool,
    force: bool,
    seed: int | None,
) -> int:
    t0 = time.perf_counter()
    reap_orphan_qa_processes()
    store = QAManifestStore(state_dir)
    head = git_head_sha()
    tree = git_tree_sha()
    manifest = store.load_manifest()
    latest_cell = max(
        manifest["tracks"].values(),
        key=lambda c: str(c.get("last_run_at") or ""),
        default={},
    )
    last_head = str(latest_cell.get("last_commit") or "")
    changed = git_changed_files(last_head if last_head and last_head != head else None)
    plan = store.plan_tier_tracks(tier, changed, tree, force=force)
    selected = plan["selected"]
    skipped = plan["skipped"]

    if not selected:
        dur = round(time.perf_counter() - t0, 2)
        store.write_run_receipt(
            tier=plan["tier"],
            outcome="SKIPPED_CLEAN",
            tracks_selected=[],
            tracks_executed=[],
            tracks_skipped=skipped,
            confirmed_bugs=0,
            quarantined_flakes=0,
            duration_s=dur,
            git_head=head,
            git_tree_sha=tree,
            notes="All eligible tracks already green at current git_tree_sha",
        )
        print(f"[QA-v3 Tier {plan['tier']}] SKIPPED_CLEAN tree={tree[:16]} skipped={skipped} dur={dur:.2f}s")
        return 0

    executed: list[int] = []
    confirmed_bugs = 0
    quarantined_flakes = 0
    infra_errors = 0
    summary_rows: list[dict[str, Any]] = []

    try:
        for tid in selected:
            track = TRACK_BY_ID[tid]
            res, ok_ev, violations = execute_single_track(
                track,
                scope=scope,
                tier=plan["tier"],
                fast_mode=fast_mode,
                out_dir=out_dir,
                store=store,
                confirm_flaky=confirm_flaky,
                force=force,
                seed=seed,
                head_sha=head,
                tree_sha=tree,
            )
            executed.append(tid)
            if res.status == "FAIL":
                confirmed_bugs += 1
            elif res.status == "FLAKY":
                quarantined_flakes += 1
            elif res.status == "INFRA_ERROR" or not ok_ev:
                infra_errors += 1
            summary_rows.append(
                {
                    "track_id": tid,
                    "slug": track["slug"],
                    "status": res.status,
                    "exit_code": res.exit_code,
                    "duration_s": res.duration_s,
                    "cases": res.cases_executed,
                    "evidence_ok": ok_ev,
                    "violations": violations,
                }
            )
            print(format_budgeted_summary(res, max_lines=12))
    finally:
        reap_orphan_qa_processes()

    dur = round(time.perf_counter() - t0, 2)
    outcome = "PASS" if (confirmed_bugs == 0 and infra_errors == 0) else ("INFRA_ERROR" if infra_errors else "FAIL")
    receipt = store.write_run_receipt(
        tier=plan["tier"],
        outcome=outcome,
        tracks_selected=selected,
        tracks_executed=executed,
        tracks_skipped=skipped,
        confirmed_bugs=confirmed_bugs,
        quarantined_flakes=quarantined_flakes,
        duration_s=dur,
        git_head=head,
        git_tree_sha=tree,
    )
    write_json_atomic(out_dir / "tier_summary.json", {"receipt": receipt, "tracks": summary_rows})
    print(
        f"[QA-v3 Tier {plan['tier']} DONE] outcome={outcome} executed={len(executed)} skipped={len(skipped)} "
        f"confirmed_bugs={confirmed_bugs} flakes={quarantined_flakes} infra_errors={infra_errors} dur={dur:.2f}s"
    )
    if infra_errors:
        return 1
    return 2 if confirmed_bugs else 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Mio Full-Stack QA v3 Unified Track Bus")
    parser.add_argument("--list", action="store_true", help="List all 18 QA tracks and exit")
    parser.add_argument("--track", help="Run a single track by ID (1..18) or slug")
    parser.add_argument("--tier", choices=["T0", "T1", "T2", "T3", "debut"], help="Run a scheduled tier")
    parser.add_argument("--scope", choices=["diff", "module", "full"], default="diff")
    parser.add_argument("--fast", action="store_true", help="G4 deterministic 10%% fast sampling mode")
    parser.add_argument("--force", action="store_true", help="Bypass git_tree_sha green dedup")
    parser.add_argument("--no-flaky-retry", action="store_true", help="Disable G1 3x flaky confirmation retries")
    parser.add_argument("--seed", type=int, default=None, help="Deterministic seed for stochastic tracks")
    parser.add_argument("--out", default="", help="Output directory for run artifacts")
    parser.add_argument("--state-dir", default=str(DEFAULT_STATE_DIR), help="Persistent manifest/ledger state dir")
    args = parser.parse_args(argv)

    if args.list:
        for t in TRACK_CATALOG:
            print(
                f"{t['id']:02d}  {t['slug']:<24} [{t['quota_bucket']:<24}] tiers={','.join(t['tiers']):<11} "
                f"risk={t['risk_tier']}  {t['name']}"
            )
        print(f"\nTotal tracks: {len(TRACK_CATALOG)}")
        return 0

    state_dir = Path(args.state_dir)
    out_dir = Path(args.out) if args.out else state_dir / "runs" / time.strftime("%Y%m%d-%H%M%S")
    out_dir.mkdir(parents=True, exist_ok=True)

    if args.tier:
        return run_tier(
            args.tier,
            scope=args.scope,
            fast_mode=args.fast or (args.tier == "T1"),
            out_dir=out_dir,
            state_dir=state_dir,
            confirm_flaky=not args.no_flaky_retry,
            force=args.force or (args.tier == "debut"),
            seed=args.seed,
        )

    if args.track:
        track = _resolve_track(args.track)
        store = QAManifestStore(state_dir)
        reap_orphan_qa_processes()
        try:
            res, ok_ev, _ = execute_single_track(
                track,
                scope=args.scope,
                tier="MANUAL",
                fast_mode=args.fast,
                out_dir=out_dir,
                store=store,
                confirm_flaky=not args.no_flaky_retry,
                force=args.force,
                seed=args.seed,
            )
        finally:
            reap_orphan_qa_processes()
        print(format_budgeted_summary(res))
        return res.exit_code if ok_ev else 1

    parser.print_help()
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
