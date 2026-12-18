#!/usr/bin/env python3
"""Persistent 18-track QA matrix manifest, G1 Flaky Quarantine ledger, G2 4-tier quota planner, G9 receipts, G10 lockfiles."""

from __future__ import annotations

import json
import os
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    DEFAULT_STATE_DIR,
    QUOTA_TARGETS,
    TRACK_BY_ID,
    TRACK_CATALOG,
    append_jsonl,
    utc_now_iso,
    write_json_atomic,
)


def _parse_iso(ts: str) -> datetime | None:
    if not ts:
        return None
    try:
        return datetime.strptime(ts, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except ValueError:
        return None


class QAManifestStore:
    """Manages qa_matrix_manifest.json, flaky_ledger.json, run_receipts.jsonl, and worker_locks.json."""

    def __init__(self, state_dir: Path = DEFAULT_STATE_DIR) -> None:
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.manifest_path = self.state_dir / "qa_matrix_manifest.json"
        self.flaky_path = self.state_dir / "flaky_ledger.json"
        self.receipts_path = self.state_dir / "run_receipts.jsonl"
        self.locks_dir = self.state_dir / "worker_locks"
        self.locks_dir.mkdir(parents=True, exist_ok=True)

    def load_manifest(self) -> dict[str, Any]:
        if self.manifest_path.is_file():
            data = json.loads(self.manifest_path.read_text(encoding="utf-8"))
        else:
            data = {
                "schema_version": 3,
                "created_at": utc_now_iso(),
                "tracks": {},
                "bucket_runtime_s": {k: 0.0 for k in QUOTA_TARGETS},
            }
        tracks = data.setdefault("tracks", {})
        for t in TRACK_CATALOG:
            key = str(t["id"])
            if key not in tracks:
                tracks[key] = {
                    "id": t["id"],
                    "slug": t["slug"],
                    "name": t["name"],
                    "quota_bucket": t["quota_bucket"],
                    "tiers": t["tiers"],
                    "passes": False,
                    "status": "NEVER_RUN",
                    "last_commit": "",
                    "last_tree_sha": "",
                    "last_green_commit": "",
                    "last_green_tree_sha": "",
                    "last_run_at": "",
                    "clean_streak": 0,
                    "total_runs": 0,
                    "total_hits": 0,
                    "last_duration_s": 0.0,
                    "last_result_path": "",
                }
        data.setdefault("bucket_runtime_s", {k: 0.0 for k in QUOTA_TARGETS})
        return data

    def save_manifest(self, data: dict[str, Any]) -> None:
        data["updated_at"] = utc_now_iso()
        write_json_atomic(self.manifest_path, data)

    def should_skip_green_cell(
        self,
        track_id: int,
        tree_sha: str,
        *,
        max_age_hours: float = 24.0,
        force: bool = False,
    ) -> tuple[bool, str]:
        """G2: Keyed by (track, git_tree_sha) — never waste cycles re-running a green cell at the same tree SHA."""
        if force:
            return False, "forced"
        manifest = self.load_manifest()
        cell = manifest["tracks"].get(str(track_id))
        if not cell or not cell.get("passes"):
            return False, "not_green"
        if cell.get("last_green_tree_sha") != tree_sha:
            return False, "tree_changed"
        last_dt = _parse_iso(str(cell.get("last_run_at") or ""))
        if last_dt is None:
            return False, "no_timestamp"
        age_h = (datetime.now(timezone.utc) - last_dt).total_seconds() / 3600.0
        if age_h > max_age_hours:
            return False, f"stale_{age_h:.1f}h"
        return True, f"green_at_same_tree_sha ({age_h:.2f}h old)"

    def record_track_outcome(self, result: dict[str, Any], result_path: str) -> dict[str, Any]:
        manifest = self.load_manifest()
        tid = str(result["track_id"])
        cell = manifest["tracks"][tid]
        status = str(result["status"])
        dur = float(result.get("duration_s") or 0.0)

        cell["total_runs"] = int(cell.get("total_runs") or 0) + 1
        cell["last_run_at"] = str(result.get("timestamp") or utc_now_iso())
        cell["last_duration_s"] = round(dur, 2)
        cell["last_result_path"] = result_path
        cell["status"] = status
        cell["last_commit"] = str(result.get("git_head") or "")
        cell["last_tree_sha"] = str(result.get("git_tree_sha") or "")

        if status == "PASS":
            cell["passes"] = True
            cell["clean_streak"] = int(cell.get("clean_streak") or 0) + 1
            cell["last_green_commit"] = cell["last_commit"]
            cell["last_green_tree_sha"] = cell["last_tree_sha"]
        elif status == "FAIL":
            cell["passes"] = False
            cell["clean_streak"] = 0
            cell["total_hits"] = int(cell.get("total_hits") or 0) + 1
        elif status == "FLAKY":
            cell["passes"] = False
            cell["clean_streak"] = 0
            cell["total_hits"] = int(cell.get("total_hits") or 0) + 1
        elif status == "INFRA_ERROR":
            cell["passes"] = False
            cell["clean_streak"] = 0

        bucket = TRACK_BY_ID[int(tid)]["quota_bucket"]
        manifest["bucket_runtime_s"][bucket] = round(float(manifest["bucket_runtime_s"].get(bucket, 0.0)) + dur, 2)
        self.save_manifest(manifest)
        return cell

    # ---- G1: Flaky-Test Quarantine Ledger (3x confirmation, 7-day deflake SLA) ----
    def load_flaky_ledger(self) -> dict[str, Any]:
        if self.flaky_path.is_file():
            return json.loads(self.flaky_path.read_text(encoding="utf-8"))
        return {"schema_version": 1, "entries": {}}

    def quarantine_flake(
        self,
        track_id: int,
        fingerprint: str,
        summary: str,
        pass_count: int,
        fail_count: int,
        host_load: dict[str, Any],
    ) -> dict[str, Any]:
        ledger = self.load_flaky_ledger()
        key = f"T{track_id:02d}:{fingerprint}"
        now = datetime.now(timezone.utc)
        entry = ledger["entries"].get(key) or {
            "key": key,
            "track_id": track_id,
            "fingerprint": fingerprint,
            "first_seen_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "deflake_sla_due": (now + timedelta(days=7)).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "occurrences": 0,
            "status": "QUARANTINED",
        }
        entry["summary"] = summary
        entry["last_seen_at"] = now.strftime("%Y-%m-%dT%H:%M:%SZ")
        entry["occurrences"] = int(entry.get("occurrences") or 0) + 1
        entry["last_trial_split"] = f"{fail_count}/{pass_count + fail_count}_failed"
        entry["last_host_load"] = host_load
        entry["status"] = "QUARANTINED"
        ledger["entries"][key] = entry
        write_json_atomic(self.flaky_path, ledger)
        return entry

    # ---- G9: Guaranteed Run Receipt Heartbeat (never silent cron halts) ----
    def write_run_receipt(
        self,
        tier: str,
        outcome: str,
        tracks_selected: list[int],
        tracks_executed: list[int],
        tracks_skipped: list[int],
        confirmed_bugs: int,
        quarantined_flakes: int,
        duration_s: float,
        git_head: str,
        git_tree_sha: str,
        notes: str = "",
    ) -> dict[str, Any]:
        receipt = {
            "timestamp": utc_now_iso(),
            "tier": tier,
            "outcome": outcome,
            "git_head": git_head,
            "git_tree_sha": git_tree_sha,
            "tracks_selected": tracks_selected,
            "tracks_executed": tracks_executed,
            "tracks_skipped": tracks_skipped,
            "confirmed_bugs": confirmed_bugs,
            "quarantined_flakes": quarantined_flakes,
            "duration_s": round(duration_s, 2),
            "auto_merge_to_main": False,
            "notes": notes,
        }
        append_jsonl(self.receipts_path, receipt)
        return receipt

    # ---- G10: Atomic O_CREAT|O_EXCL Lockfile Claims (zero TOCTOU race across parallel workers) ----
    def _lock_file(self, fingerprint: str) -> Path:
        safe = "".join(c if c.isalnum() or c in "-_" else "_" for c in fingerprint)[:64]
        return self.locks_dir / f"{safe}.lock"

    def claim_anomaly_lock(self, fingerprint: str, worker_id: str, ttl_seconds: int = 3600) -> bool:
        now = time.time()
        lp = self._lock_file(fingerprint)
        payload = json.dumps(
            {
                "fingerprint": fingerprint,
                "worker_id": worker_id,
                "pid": os.getpid(),
                "claimed_at": utc_now_iso(),
                "expires_at": now + ttl_seconds,
            },
            ensure_ascii=False,
        )
        for _ in range(2):
            try:
                fd = os.open(str(lp), os.O_CREAT | os.O_EXCL | os.O_WRONLY)
                try:
                    os.write(fd, payload.encode("utf-8"))
                finally:
                    os.close(fd)
                return True
            except FileExistsError:
                try:
                    existing = json.loads(lp.read_text(encoding="utf-8"))
                except Exception:
                    existing = {}
                if existing.get("worker_id") == worker_id:
                    return True
                if float(existing.get("expires_at") or 0.0) <= now:
                    try:
                        lp.unlink()
                        continue
                    except OSError:
                        return False
                return False
        return False

    def release_anomaly_lock(self, fingerprint: str, worker_id: str) -> None:
        lp = self._lock_file(fingerprint)
        if not lp.is_file():
            return
        try:
            existing = json.loads(lp.read_text(encoding="utf-8"))
        except Exception:
            existing = {}
        if existing.get("worker_id") == worker_id:
            try:
                lp.unlink()
            except OSError:
                pass

    # ---- G2: 4-Tier Scheduler + Anti-UI-Bias Quota Planner ----
    def plan_tier_tracks(
        self,
        tier: str,
        changed_files: list[str],
        tree_sha: str,
        *,
        force: bool = False,
        max_ui_ratio: float = 0.15,
    ) -> dict[str, Any]:
        """Select tracks for T0/T1/T2/T3/debut enforcing Diff-Driven priority and <=15% UI cap in T2."""
        manifest = self.load_manifest()
        tier_up = tier.upper()
        if tier.lower() == "debut":
            return {
                "tier": "debut",
                "selected": [t["id"] for t in TRACK_CATALOG],
                "skipped": [],
                "diff_impacted": [],
                "ui_cap_enforced": False,
            }

        eligible = [t for t in TRACK_CATALOG if tier_up in t["tiers"]]
        diff_impacted: list[int] = []
        for t in eligible:
            if any(cf.startswith(wp) for cf in changed_files for wp in t["watch_paths"]):
                diff_impacted.append(t["id"])

        selected: list[int] = []
        skipped: list[int] = []

        if tier_up == "T0":
            # Fast pre-commit/PR gate: Track 1 + Track 18 only
            for t in eligible:
                selected.append(t["id"])
        elif tier_up == "T1":
            # Diff-driven sentinel: only diff-impacted tracks or never-run tracks, deduped by tree_sha
            candidates = sorted(
                eligible,
                key=lambda t: (0 if t["id"] in diff_impacted else 1, manifest["tracks"][str(t["id"])]["last_run_at"]),
            )
            for t in candidates:
                skip, _ = self.should_skip_green_cell(t["id"], tree_sha, max_age_hours=24.0, force=force)
                if skip:
                    skipped.append(t["id"])
                elif t["id"] in diff_impacted or not manifest["tracks"][str(t["id"])]["passes"]:
                    selected.append(t["id"])
        elif tier_up == "T2":
            # Nightly deep rotation: diff-impacted + least-recently-run non-UI first, enforce <=15% UI runtime share
            non_ui = [t for t in eligible if t["quota_bucket"] != "ui_perf"]
            ui_tracks = [t for t in eligible if t["quota_bucket"] == "ui_perf"]
            # Prioritize never-run -> failed -> diff-impacted -> oldest
            def sort_key(t: dict[str, Any]) -> tuple[int, int, int, str]:
                cell = manifest["tracks"][str(t["id"])]
                never = 0 if cell["status"] == "NEVER_RUN" else 1
                failed = 0 if not cell["passes"] else 1
                impacted = 0 if t["id"] in diff_impacted else 1
                return (never, failed, impacted, str(cell.get("last_run_at") or ""))

            for t in sorted(non_ui, key=sort_key):
                skip, _ = self.should_skip_green_cell(t["id"], tree_sha, max_age_hours=20.0, force=force)
                if skip:
                    skipped.append(t["id"])
                else:
                    selected.append(t["id"])

            bucket_rt = manifest.get("bucket_runtime_s") or {}
            total_rt = sum(float(v) for v in bucket_rt.values())
            ui_rt = float(bucket_rt.get("ui_perf", 0.0))
            ui_share = (ui_rt / total_rt) if total_rt > 0 else 0.0
            # Allow UI tracks only if historical share <= max_ui_ratio OR none have ever run yet
            ui_candidates = sorted(ui_tracks, key=sort_key)
            max_ui_slots = max(1, int(len(selected) * max_ui_ratio / max(0.01, 1.0 - max_ui_ratio)))
            if ui_share > max_ui_ratio and all(manifest["tracks"][str(u["id"])]["total_runs"] > 0 for u in ui_candidates):
                skipped.extend(u["id"] for u in ui_candidates)
            else:
                picked_ui = 0
                for u in ui_candidates:
                    skip, _ = self.should_skip_green_cell(u["id"], tree_sha, max_age_hours=20.0, force=force)
                    if skip or picked_ui >= max_ui_slots:
                        skipped.append(u["id"])
                    else:
                        selected.append(u["id"])
                        picked_ui += 1
        else:  # T3 weekly full audit
            for t in eligible:
                selected.append(t["id"])

        return {
            "tier": tier_up,
            "selected": selected,
            "skipped": skipped,
            "diff_impacted": diff_impacted,
            "ui_cap_enforced": tier_up == "T2",
        }
