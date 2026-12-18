#!/usr/bin/env python3
"""Track 20: Macro Doc-Gardening & Spec-vs-Code Drift Forensics (INDEX staleness, path checks, MIO_* env/flag parity, QUALITY_SCORE drift)."""

from __future__ import annotations

import json
import re
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    RunnerResult,
    run_git,
    write_json_atomic,
)

# Backticked repo-relative paths inside markdown
BACKTICK_PATH_RE = re.compile(
    r"`((?:core-rs|core|feature|client|platform|desktop|server|tools|docs|\.agents)/[A-Za-z0-9_.\-/]+)`"
)
ENV_VAR_RE = re.compile(r"\b(MIO_[A-Z0-9_]{3,})\b")
CODE_EXTS = {".rs", ".kt", ".ts", ".tsx", ".py"}


def _git_last_ts(paths: list[str]) -> int:
    if not paths:
        return 0
    out = run_git(["log", "-n1", "--format=%ct", "--", *paths]).strip()
    return int(out) if out.isdigit() else 0


def _git_commits_since(ts: int, prefixes: list[str]) -> int:
    if ts <= 0 or not prefixes:
        return 0
    existing = [p for p in prefixes if (REPO_ROOT / p).exists()]
    if not existing:
        return 0
    out = run_git(["rev-list", "--count", f"--since={ts + 1}", "HEAD", "--", *existing]).strip()
    return int(out) if out.isdigit() else 0


def _is_concrete_path(p: str) -> bool:
    if any(ch in p for ch in ("*", "<", ">", "{", "}", "$", " ", "...")):
        return False
    if p.endswith("/") or p.startswith(("docs/exec-plans/active/2026-",)):
        return False
    # Ignore example placeholders like XxxLanguage.kt or foo.rs
    if any(tok in p for tok in ("Xxx", "Example", "your_", "<id>", "foo")):
        return False
    return "." in Path(p).name


def _scan_doc_paths(doc_files: list[Path]) -> list[dict[str, Any]]:
    broken: list[dict[str, Any]] = []
    for df in doc_files:
        rel_doc = df.relative_to(REPO_ROOT).as_posix()
        text = df.read_text(encoding="utf-8", errors="ignore")
        in_fence = False
        for lineno, line in enumerate(text.splitlines(), 1):
            if line.strip().startswith("```"):
                in_fence = not in_fence
                continue
            if in_fence:
                continue
            for m in BACKTICK_PATH_RE.finditer(line):
                cand = m.group(1).rstrip(".,;:")
                if not _is_concrete_path(cand):
                    continue
                if not (REPO_ROOT / cand).exists():
                    broken.append({"doc": rel_doc, "line": lineno, "path": cand})
    return broken


def _collect_env_vars(files: list[str]) -> set[str]:
    found: set[str] = set()
    for rel in files:
        if any(m in rel for m in ("/tests/", "/test/", "/jvmTest/", "/androidTest/", ".test.", "tools/qa_runners/", "tools/test_")):
            continue
        p = REPO_ROOT / rel
        if not p.is_file() or p.suffix.lower() not in CODE_EXTS:
            continue
        text = p.read_text(encoding="utf-8", errors="ignore")
        if p.suffix.lower() == ".rs" and "#[cfg(test)]" in text:
            text = text.split("#[cfg(test)]", 1)[0]
        for m in ENV_VAR_RE.finditer(text):
            found.add(m.group(1))
    return found


def run(
    *,
    scope: str = "full",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    anomalies: list[Anomaly] = []

    # 1. Canonical docs staleness delta from docs/INDEX.json
    index_path = REPO_ROOT / "docs" / "INDEX.json"
    staleness_rows: list[dict[str, Any]] = []
    canonical_docs: list[Path] = []
    if index_path.is_file():
        idx_data = json.loads(index_path.read_text(encoding="utf-8"))
        entries = idx_data.get("docs") or idx_data.get("entries") or (idx_data if isinstance(idx_data, list) else [])
        for entry in entries:
            if not isinstance(entry, dict):
                continue
            doc_rel = str(entry.get("path") or entry.get("file") or "").strip()
            if not doc_rel:
                continue
            dp = REPO_ROOT / doc_rel
            if dp.is_file():
                canonical_docs.append(dp)
                doc_ts = _git_last_ts([doc_rel])
                prefixes = [str(p) for p in (entry.get("codePrefixes") or [])]
                behind = _git_commits_since(doc_ts, prefixes) if (doc_ts and prefixes) else 0
                staleness_rows.append(
                    {"doc": doc_rel, "code_prefixes": prefixes, "commits_behind": behind}
                )

    # Also include root authoritative docs + all docs/**/*.md (excluding completed archive noise for broken-path gate)
    active_docs: list[Path] = []
    for root_md in ("AGENTS.md", "ARCHITECTURE.md", "docs/README.md", "docs/QUALITY_SCORE.md"):
        p = REPO_ROOT / root_md
        if p.is_file():
            active_docs.append(p)
    for sub in ("architecture", "specs", "guides", "adr"):
        d = REPO_ROOT / "docs" / sub
        if d.is_dir():
            active_docs.extend(sorted(d.glob("*.md")))
    active_docs = sorted(set(active_docs + canonical_docs))

    # 2. Broken backticked repo paths across ALL active authoritative docs
    broken_paths = _scan_doc_paths(active_docs)
    for bp in broken_paths[:15]:
        anomalies.append(
            Anomaly(
                id="T20_BROKEN_DOC_PATH",
                severity="medium",
                summary=f"Doc {bp['doc']}:{bp['line']} references non-existent path `{bp['path']}`",
                repro_command="python tools/qa_runners/run_track.py --track 20 --force",
                remediation_hint=f"Update or remove stale path `{bp['path']}` in {bp['doc']}:{bp['line']}.",
                file_hint=f"{bp['doc']}:{bp['line']}",
            )
        )

    # 3. MIO_* env-var code-vs-doc parity
    tracked = [f.strip().replace("\\", "/") for f in run_git(["ls-files"]).splitlines() if f.strip()]
    prod_code_files = [f for f in tracked if f.startswith(("core-rs/crates/", "core-rs/platforms/", "core/", "server/", "desktop/src/"))]
    doc_md_files = [f for f in tracked if f.endswith(".md")]
    code_envs = _collect_env_vars(prod_code_files)
    doc_envs: set[str] = set()
    for rel in doc_md_files:
        p = REPO_ROOT / rel
        if p.is_file():
            doc_envs.update(ENV_VAR_RE.findall(p.read_text(encoding="utf-8", errors="ignore")))
    undocumented_envs = sorted(code_envs - doc_envs)

    # 4. Semantic & live-count drift in ARCHITECTURE.md / QUALITY_SCORE.md vs full_surface_registry.json
    semantic_drifts: list[dict[str, str]] = []
    arch_p = REPO_ROOT / "ARCHITECTURE.md"
    if arch_p.is_file():
        arch_txt = arch_p.read_text(encoding="utf-8", errors="ignore")
        if "配置二层" in arch_txt:
            semantic_drifts.append(
                {
                    "id": "T20_ARCH_STALE_TWO_TIER_CONFIG",
                    "file": "ARCHITECTURE.md",
                    "summary": "ARCHITECTURE.md still documents legacy 2-tier config ('配置二层'), while production uses 3-tier Global -> Workspace -> Copy-on-Create Session config.",
                    "hint": "Update ARCHITECTURE.md to document the live 3-tier workspace/session config architecture.",
                }
            )
    qs_p = REPO_ROOT / "docs" / "QUALITY_SCORE.md"
    reg_p = REPO_ROOT / "docs" / "specs" / "full_surface_registry.json"
    if qs_p.is_file() and reg_p.is_file():
        qs_txt = qs_p.read_text(encoding="utf-8", errors="ignore")
        reg = json.loads(reg_p.read_text(encoding="utf-8"))
        actual_dtos = len(reg.get("modelTypes") or {})
        if "150+" in qs_txt and actual_dtos >= 250:
            semantic_drifts.append(
                {
                    "id": "T20_QUALITY_SCORE_STALE_DTO_COUNT",
                    "file": "docs/QUALITY_SCORE.md",
                    "summary": f"docs/QUALITY_SCORE.md still says '150+' DTOs while full_surface_registry.json tracks {actual_dtos} Rust DTOs.",
                    "hint": f"Sync docs/QUALITY_SCORE.md metrics with full_surface_registry.json ({actual_dtos} DTOs) and current test counts.",
                }
            )

    for sd in semantic_drifts:
        anomalies.append(
            Anomaly(
                id=sd["id"],
                severity="medium",
                summary=sd["summary"],
                repro_command="python tools/qa_runners/run_track.py --track 20 --force",
                remediation_hint=sd["hint"],
                file_hint=sd["file"],
            )
        )

    # 5. Stale active ExecPlans untouched > 14 days
    stale_plans: list[dict[str, Any]] = []
    active_plan_dir = REPO_ROOT / "docs" / "exec-plans" / "active"
    now_ts = time.time()
    if active_plan_dir.is_dir():
        for pf in sorted(active_plan_dir.glob("*.md")):
            rel = pf.relative_to(REPO_ROOT).as_posix()
            ts = _git_last_ts([rel]) or int(pf.stat().st_mtime)
            age_d = round((now_ts - ts) / 86400.0, 1)
            if age_d > 14.0:
                stale_plans.append({"file": rel, "age_days": age_d})

    stale_docs = [r for r in staleness_rows if r["commits_behind"] >= 20]
    report = {
        "canonical_docs_checked": len(active_docs),
        "staleness_rows": sorted(staleness_rows, key=lambda r: r["commits_behind"], reverse=True),
        "stale_docs_gt20_commits": stale_docs,
        "broken_paths": broken_paths,
        "env_vars_in_code": sorted(code_envs),
        "undocumented_env_vars": undocumented_envs,
        "semantic_drifts": semantic_drifts,
        "stale_active_exec_plans": stale_plans,
    }
    rep_path = out_dir / "doc_drift_report.json"
    write_json_atomic(rep_path, report)

    dur = round(time.perf_counter() - t0, 2)
    status = "PASS" if not anomalies else "FAIL"
    checks_total = len(active_docs) + len(code_envs) + 2
    res = RunnerResult(
        track_id=20,
        track_slug="doc_drift_forensics",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status=status,
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=max(1, checks_total),
        passed=max(0, checks_total - len(anomalies)),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 20 --force",
        metrics={
            "canonical_docs_checked": len(active_docs),
            "broken_paths_count": len(broken_paths),
            "env_vars_discovered": len(code_envs),
            "undocumented_env_vars_count": len(undocumented_envs),
            "semantic_drifts_count": len(semantic_drifts),
            "stale_docs_count": len(stale_docs),
            "stale_active_plans_count": len(stale_plans),
        },
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    logs = [
        f"Checked {len(active_docs)} authoritative docs, {len(code_envs)} MIO_* env vars.",
        f"Broken backticked paths: {len(broken_paths)}",
        f"Semantic drifts: {len(semantic_drifts)}",
        f"Undocumented MIO_* env vars ({len(undocumented_envs)}): {undocumented_envs[:20]}",
        f"Docs >20 commits behind codePrefixes: {[(r['doc'], r['commits_behind']) for r in stale_docs[:10]]}",
    ]
    return res, "\n".join(logs) + "\n"
