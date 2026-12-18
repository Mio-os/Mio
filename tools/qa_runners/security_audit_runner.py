#!/usr/bin/env python3
"""Track 18 (G3): Security, SAST, Supply-Chain CVE (cargo-audit + pnpm audit) & Secret Leak Scanner."""

from __future__ import annotations

import json
import os
import re
import subprocess
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import REPO_ROOT, Anomaly, RunnerResult, run_git, write_json_atomic

SECRET_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    ("PRIVATE_KEY_HEADER", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----")),
    ("AWS_ACCESS_KEY", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("GITHUB_PAT", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{36}\b")),
    ("OPENAI_KEY", re.compile(r"\bsk-(?:proj-)?[A-Za-z0-9_-]{32,}\b")),
    ("ANTHROPIC_KEY", re.compile(r"\bsk-ant-api03-[A-Za-z0-9_-]{40,}\b")),
    ("NVIDIA_API_KEY", re.compile(r"\bnvapi-[A-Za-z0-9_-]{32,}\b")),
]

SECRET_ALLOW_FILES = {
    "tools/qa_runners/security_audit_runner.py",
    "tools/test_gates.py",
}
SECRET_PLACEHOLDER_MARKERS = ("example", "placeholder", "dummy", "redacted", "xxxx", "000000", "fake", "test-key", "test-secret", "headless-test")

SAST_RULES: list[tuple[str, tuple[str, ...], re.Pattern[str], str]] = [
    (
        "TS_DANGEROUS_EVAL",
        (".ts", ".tsx"),
        re.compile(r"\b(?:eval\s*\(|new\s+Function\s*\()"),
        "Avoid dynamic eval/new Function in desktop UI; parse structured data safely.",
    ),
    (
        "TS_DANGEROUS_INNER_HTML",
        (".ts", ".tsx"),
        re.compile(r"dangerouslySetInnerHTML"),
        "Avoid dangerouslySetInnerHTML or route through audited sanitizer allowlist.",
    ),
    (
        "RUST_SQL_FORMAT_INTERP",
        (".rs",),
        re.compile(r'format!\(\s*"\s*(?:SELECT|INSERT|UPDATE|DELETE)\b[^"]*\{\}'),
        "Use parameterized rusqlite `params![]` bindings instead of format!() SQL interpolation.",
    ),
    (
        "KT_SQL_RAW_INTERP",
        (".kt",),
        re.compile(r'(?:execSQL|rawQuery)\(\s*"[^"]*(?:SELECT|INSERT|UPDATE|DELETE)[^"]*\$\{?'),
        "Use Room/SQLite bound parameters (`?`) instead of Kotlin string interpolation in SQL.",
    ),
]

# Known audited sites (e.g. safe KaTeX SVG/HTML rendering or dynamic PRAGMA/table-name allowlisted internal helpers)
SAST_AUDITED_FILES = {
    "desktop/src/shared/render/shikiSlim.ts",
    "desktop/src/features/chat/timeline/MarkdownMath.tsx",
    "desktop/src/components/MarkdownRenderer.tsx",
    "core-rs/crates/mio-db/src/schema.rs",
    "core-rs/crates/mio-db/src/messages.rs",
    "core-rs/crates/mio-db/src/messages_write.rs",
    "core-rs/crates/mio-db/src/sessions_db.rs",
    "core-rs/crates/mio-knowledge/src/knowledge_schema.rs",
    "core-rs/crates/mio-knowledge/src/knowledge_db.rs",
}


def _scan_secrets(tracked_files: list[str], extra_untracked: list[str]) -> tuple[int, list[dict[str, Any]]]:
    scanned = 0
    hits: list[dict[str, Any]] = []
    # Hard redline (AGENTS.md §2.5): ANY tracked file under keystore/ is immediately fatal!
    for rel in tracked_files:
        if rel.startswith("keystore/"):
            hits.append({"rule": "TRACKED_KEYSTORE_SECRET", "file": rel, "line": 1})
    skip_exts = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico", ".so", ".dll", ".exe", ".bin", ".zip", ".jar", ".woff2", ".ttf", ".mp4", ".pdf", ".lock"}
    all_candidates = sorted(set(tracked_files + extra_untracked))
    for rel in all_candidates:
        if rel in SECRET_ALLOW_FILES or rel.startswith(("docs/", "keystore/", "desktop/pnpm-lock.yaml")):
            continue
        p = REPO_ROOT / rel
        if p.suffix.lower() in skip_exts or not p.is_file() or p.stat().st_size > 1_500_000:
            continue
        scanned += 1
        try:
            text = p.read_text(encoding="utf-8", errors="ignore")
        except Exception:
            continue
        for lineno, line in enumerate(text.splitlines(), 1):
            low = line.lower()
            if any(m in low for m in SECRET_PLACEHOLDER_MARKERS):
                continue
            for rule_name, rx in SECRET_PATTERNS:
                if rx.search(line):
                    hits.append({"rule": rule_name, "file": rel, "line": lineno})
    return scanned, hits


def _scan_sast(tracked_files: list[str]) -> tuple[int, list[dict[str, Any]]]:
    hits: list[dict[str, Any]] = []
    for rel in tracked_files:
        if rel in SAST_AUDITED_FILES:
            continue
        # Only scan production code (skip tests and generated files)
        if "/tests/" in rel or "/src/test/" in rel or "/src/androidTest/" in rel or rel.endswith(".test.ts") or rel.endswith(".test.tsx"):
            continue
        if rel.startswith("desktop/src/api/generated/") or rel.startswith("tools/"):
            continue
        p = REPO_ROOT / rel
        if not p.is_file():
            continue
        ext = p.suffix.lower()
        applicable = [r for r in SAST_RULES if ext in r[1]]
        if not applicable:
            continue
        text = p.read_text(encoding="utf-8", errors="ignore")
        # Strip Rust #[cfg(test)] tail for prod accuracy
        if ext == ".rs" and "#[cfg(test)]" in text:
            text = text.split("#[cfg(test)]", 1)[0]
        for lineno, line in enumerate(text.splitlines(), 1):
            stripped = line.strip()
            if stripped.startswith("//") or stripped.startswith("*"):
                continue
            for rule_id, _, rx, hint in applicable:
                if rx.search(line):
                    hits.append({"rule": rule_id, "file": rel, "line": lineno, "hint": hint})
    return len(SAST_RULES), hits


def _run_cargo_audit() -> dict[str, Any]:
    try:
        proc = subprocess.run(
            ["cargo", "audit", "--json"],
            cwd=str(REPO_ROOT / "core-rs"),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=90,
            check=False,
        )
    except Exception as exc:
        return {"status": "ERROR", "error": str(exc), "vulns": []}
    out = proc.stdout.strip()
    try:
        data = json.loads(out) if out.startswith("{") else {}
    except json.JSONDecodeError:
        data = {}
    vulns = data.get("vulnerabilities", {}).get("list", []) if isinstance(data, dict) else []
    if proc.returncode != 0 and not data:
        # Offline / advisory DB fetch error on airgapped run
        return {"status": "OFFLINE_OR_FETCH_WARN", "stderr": proc.stderr[-400:], "vulns": []}
    return {"status": "CLEAN" if not vulns else "VULNERABILITIES_FOUND", "count": len(vulns), "vulns": vulns[:10]}


def _run_pnpm_audit() -> dict[str, Any]:
    pnpm = "pnpm.cmd" if os.name == "nt" else "pnpm"
    try:
        proc = subprocess.run(
            [pnpm, "audit", "--prod", "--json"],
            cwd=str(REPO_ROOT / "desktop"),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=60,
            check=False,
        )
    except Exception as exc:
        return {"status": "ERROR", "error": str(exc), "high_or_critical": 0}
    try:
        data = json.loads(proc.stdout) if proc.stdout.strip().startswith("{") else {}
    except json.JSONDecodeError:
        data = {}
    meta = (data.get("metadata") or {}).get("vulnerabilities") or {}
    high_crit = int(meta.get("high") or 0) + int(meta.get("critical") or 0)
    if not data and proc.returncode != 0:
        return {"status": "OFFLINE_OR_FETCH_WARN", "stderr": proc.stderr[-400:], "high_or_critical": 0}
    return {"status": "CLEAN" if high_crit == 0 else "HIGH_OR_CRITICAL_FOUND", "metadata": meta, "high_or_critical": high_crit}


def run(
    *,
    scope: str = "diff",
    tier: str = "T1",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    tracked = [f.strip().replace("\\", "/") for f in run_git(["ls-files"]).splitlines() if f.strip()]
    untracked = [f.strip().replace("\\", "/") for f in run_git(["ls-files", "--others", "--exclude-standard"]).splitlines() if f.strip()]
    secret_files, secret_hits = _scan_secrets(tracked, untracked)
    sast_rules_checked, sast_hits = _scan_sast(sorted(set(tracked + untracked)))
    cargo_res = {"status": "SKIPPED_FAST", "count": 0} if fast_mode and tier == "T0" else _run_cargo_audit()
    pnpm_res = {"status": "SKIPPED_FAST", "high_or_critical": 0} if fast_mode and tier == "T0" else _run_pnpm_audit()

    anomalies: list[Anomaly] = []
    for sh in secret_hits:
        anomalies.append(
            Anomaly(
                id=f"T18_SECRET_{sh['rule']}",
                severity="fatal",
                summary=f"Potential leaked credential ({sh['rule']}) in {sh['file']}:{sh['line']}",
                repro_command="python tools/qa_runners/run_track.py --track 18 --force",
                remediation_hint="Remove the secret immediately, rotate the key, and read credentials only from runtime storage/env.",
                file_hint=f"{sh['file']}:{sh['line']}",
            )
        )
    for hit in sast_hits:
        anomalies.append(
            Anomaly(
                id=f"T18_SAST_{hit['rule']}",
                severity="high",
                summary=f"SAST pattern {hit['rule']} in {hit['file']}:{hit['line']}",
                repro_command="python tools/qa_runners/run_track.py --track 18 --force",
                remediation_hint=hit["hint"],
                file_hint=f"{hit['file']}:{hit['line']}",
            )
        )
    if cargo_res.get("status") == "VULNERABILITIES_FOUND":
        for v in cargo_res.get("vulns", [])[:5]:
            adv = v.get("advisory") or {}
            anomalies.append(
                Anomaly(
                    id=f"T18_CARGO_{adv.get('id', 'CVE')}",
                    severity="high",
                    summary=f"Rust dependency advisory {adv.get('id')} in {adv.get('package')}: {adv.get('title', '')[:90]}",
                    repro_command="cd core-rs; cargo audit",
                    remediation_hint="Upgrade the affected crate in core-rs/Cargo.toml and re-run `cargo audit`.",
                    file_hint="core-rs/Cargo.lock",
                )
            )
    if cargo_res.get("status") == "ERROR":
        anomalies.append(
            Anomaly(
                id="T18_CARGO_AUDIT_ERROR",
                severity="high",
                summary=f"cargo-audit failed to run: {cargo_res.get('error', '')[:120]}",
                repro_command="cd core-rs; cargo audit",
                remediation_hint="Verify cargo-audit installation and advisory DB accessibility.",
            )
        )
    if pnpm_res.get("status") == "ERROR":
        anomalies.append(
            Anomaly(
                id="T18_PNPM_AUDIT_ERROR",
                severity="high",
                summary=f"pnpm audit failed to run: {pnpm_res.get('error', '')[:120]}",
                repro_command="cd desktop; pnpm.cmd audit --prod",
                remediation_hint="Verify pnpm installation and desktop/pnpm-lock.yaml validity.",
            )
        )
    if pnpm_res.get("status") == "HIGH_OR_CRITICAL_FOUND":
        anomalies.append(
            Anomaly(
                id="T18_PNPM_AUDIT_HIGH",
                severity="high",
                summary=f"Desktop prod dependencies have {pnpm_res['high_or_critical']} high/critical advisories",
                repro_command="cd desktop; pnpm.cmd audit --prod",
                remediation_hint="Update vulnerable production packages in desktop/package.json and re-run `pnpm audit --prod`.",
                file_hint="desktop/pnpm-lock.yaml",
            )
        )

    report = {
        "secret_files_scanned": secret_files,
        "secret_hits": secret_hits,
        "sast_rules_checked": sast_rules_checked,
        "sast_hits": sast_hits,
        "cargo_audit": cargo_res,
        "pnpm_audit": pnpm_res,
    }
    rep_path = out_dir / "security_report.json"
    write_json_atomic(rep_path, report)

    total_checks = 4
    failed_checks = sum([
        bool(secret_hits),
        bool(sast_hits),
        cargo_res.get("status") in {"VULNERABILITIES_FOUND", "ERROR"},
        pnpm_res.get("status") in {"HIGH_OR_CRITICAL_FOUND", "ERROR"},
    ])
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=18,
        track_slug="security_audit",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if failed_checks == 0 else "FAIL",
        exit_code=0 if failed_checks == 0 else 2,
        duration_s=dur,
        cases_executed=total_checks + secret_files,
        passed=(total_checks - failed_checks) + (secret_files - len(secret_hits)),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 18 --force",
        metrics={
            "secret_files_scanned": secret_files,
            "secret_hits": len(secret_hits),
            "sast_rules_checked": sast_rules_checked,
            "sast_hits": len(sast_hits),
            "cargo_audit_status": cargo_res.get("status"),
            "pnpm_audit_status": pnpm_res.get("status"),
        },
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)
