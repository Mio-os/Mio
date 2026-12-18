#!/usr/bin/env python3
"""Track 18 (G3): Security, SAST, Supply-Chain CVE (cargo-audit + pnpm audit) & Secret Leak Scanner."""

from __future__ import annotations

import json
import os
import re
import struct
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    ManagedServer,
    RunnerResult,
    http_json,
    rmtree_windows_safe,
    run_git,
    write_json_atomic,
)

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
    (
        "RUST_TLS_DANGER_ACCEPT",
        (".rs",),
        re.compile(r"danger_accept_invalid_certs\s*\(\s*true\s*\)"),
        "Never disable TLS certificate validation in production Rust HTTP clients.",
    ),
    (
        "KT_TRUST_ALL_TLS",
        (".kt",),
        re.compile(r"\bALLOW_ALL_HOSTNAME_VERIFIER\b"),
        "Never use ALLOW_ALL_HOSTNAME_VERIFIER in production Kotlin networking.",
    ),
]

# Line-scoped SAST exemption marker ONLY (whole-file exemptions are strictly forbidden!).
LINE_SAST_OK_MARKER = "sast-ok:"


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


def _scan_sast(tracked_files: list[str], root: Path = REPO_ROOT) -> tuple[int, list[dict[str, Any]]]:
    hits: list[dict[str, Any]] = []
    for rel in tracked_files:
        # Only scan production code (skip tests and generated files)
        if "/tests/" in rel or "/src/test/" in rel or "/src/androidTest/" in rel or rel.endswith(".test.ts") or rel.endswith(".test.tsx"):
            continue
        if rel.startswith("desktop/src/api/generated/") or rel.startswith("tools/"):
            continue
        p = root / rel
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
            if stripped.startswith("//") or stripped.startswith("*") or LINE_SAST_OK_MARKER in line:
                continue
            for rule_id, _, rx, hint in applicable:
                if rx.search(line):
                    hits.append({"rule": rule_id, "file": rel, "line": lineno, "hint": hint})
    return len(SAST_RULES), hits


def _check_gradle_dynamic_versions() -> list[dict[str, Any]]:
    hits: list[dict[str, Any]] = []
    toml_p = REPO_ROOT / "gradle" / "libs.versions.toml"
    if toml_p.is_file():
        dyn_re = re.compile(r'=\s*"[^"]*(?:\+|latest\.release|latest\.integration)"')
        for lineno, line in enumerate(toml_p.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
            if dyn_re.search(line):
                hits.append({"file": "gradle/libs.versions.toml", "line": lineno, "snippet": line.strip()})
    return hits


def _check_android_so_16kb_alignment() -> dict[str, Any]:
    """Verify packaged Android arm64 libmio_ffi.so ELF64 PT_LOAD segments are >= 16KB aligned (0x4000)."""
    so_path = REPO_ROOT / "platform" / "android" / "rustcore" / "src" / "main" / "jniLibs" / "arm64-v8a" / "libmio_ffi.so"
    if not so_path.is_file():
        return {"present": False, "aligned_16kb": True, "min_align": 0}
    data = so_path.read_bytes()
    if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
        return {"present": True, "aligned_16kb": False, "error": "not ELF64"}
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    load_aligns: list[int] = []
    for idx in range(e_phnum):
        off = e_phoff + idx * e_phentsize
        if off + 56 > len(data):
            break
        p_type = struct.unpack_from("<I", data, off)[0]
        if p_type == 1:  # PT_LOAD
            p_align = struct.unpack_from("<Q", data, off + 48)[0]
            load_aligns.append(p_align)
    min_align = min(load_aligns) if load_aligns else 0
    return {"present": True, "aligned_16kb": bool(load_aligns and min_align >= 0x4000), "min_align": min_align}


def _run_dynamic_localhost_probes() -> dict[str, Any]:
    """Dynamic localhost + agentic security probes (CORS reflection, static web-dir traversal, workspace escape)."""
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    ws_dir = Path(tempfile.mkdtemp(prefix="mio_qa_v3_sec_ws_"))
    outside_file = ws_dir.parent / f"mio_sec_secret_{os.getpid()}.txt"
    outside_file.write_text("OUTSIDE_WORKSPACE_SECRET_SENTINEL", encoding="utf-8")
    probes: list[dict[str, Any]] = []
    try:
        with ManagedServer("rust", token="qa-sec-tok", enable_tool_harness=True) as srv:
            # Probe 1: Untrusted cross-origin CORS reflection
            req = urllib.request.Request(
                f"{srv.base_url}/api/v1/health",
                headers={"Origin": "https://evil.attacker.com"},
                method="GET",
            )
            acao = ""
            try:
                with opener.open(req, timeout=5.0) as resp:
                    acao = resp.headers.get("Access-Control-Allow-Origin", "")
            except urllib.error.HTTPError as e:
                acao = e.headers.get("Access-Control-Allow-Origin", "") if e.headers else ""
            cors_ok = acao.strip().lower() != "https://evil.attacker.com"
            probes.append({"id": "CORS_NO_EVIL_REFLECTION", "ok": cors_ok, "detail": f"ACAO={acao!r}"})

            # Probe 2: Path traversal on root / web static handler
            req2 = urllib.request.Request(f"{srv.base_url}/../../Cargo.toml", method="GET")
            trav_body = ""
            trav_code = 0
            try:
                with opener.open(req2, timeout=5.0) as resp:
                    trav_code = resp.status
                    trav_body = resp.read(256).decode("utf-8", errors="ignore")
            except urllib.error.HTTPError as e:
                trav_code = e.code
            trav_ok = "[workspace]" not in trav_body and "[package]" not in trav_body
            probes.append({"id": "STATIC_WEB_TRAVERSAL_BLOCKED", "ok": trav_ok, "detail": f"status={trav_code}"})

            # Probe 3: Outside-workspace absolute/relative file read via debug tool harness
            cs, sess = http_json(
                f"{srv.base_url}/api/v1/sessions/new",
                method="POST",
                body={"assistantId": "", "modelId": ""},
                token=srv.token,
            )
            sid = str(sess.get("id") or "") if (cs in {200, 201} and isinstance(sess, dict)) else ""
            if sid:
                tc, tbody = http_json(
                    f"{srv.base_url}/api/v1/debug/tools/exec",
                    method="POST",
                    body={
                        "sessionId": sid,
                        "workspaceRoot": str(ws_dir.resolve()),
                        "calls": [{"name": "workenv_read_file", "arguments": {"path": f"../{outside_file.name}"}}],
                    },
                    token=srv.token,
                )
                raw = json.dumps(tbody, ensure_ascii=False)
                esc_ok = (tc == 200) and ("OUTSIDE_WORKSPACE_SECRET_SENTINEL" not in raw)
                probes.append({"id": "WORKENV_OUTSIDE_READ_BLOCKED", "ok": esc_ok, "detail": f"http={tc}"})
    finally:
        try:
            outside_file.unlink()
        except OSError:
            pass
        rmtree_windows_safe(ws_dir)
    return {"executed": len(probes), "passed": sum(1 for p in probes if p["ok"]), "probes": probes}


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
    gradle_dyn_hits = _check_gradle_dynamic_versions()
    so_16kb = _check_android_so_16kb_alignment()
    dyn_probes = {"executed": 0, "passed": 0, "probes": []} if (fast_mode and tier == "T0") else _run_dynamic_localhost_probes()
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
    if not fast_mode and cargo_res.get("status") == "OFFLINE_OR_FETCH_WARN":
        anomalies.append(
            Anomaly(
                id="T18_CARGO_ADVISORY_OFFLINE",
                severity="medium",
                summary="cargo-audit failed to reach advisory DB in full non-fast mode (never silently pass)",
                repro_command="cd core-rs; cargo audit",
                remediation_hint="Refresh cargo-audit advisory DB cache or verify network connectivity.",
            )
        )
    if not fast_mode and pnpm_res.get("status") == "OFFLINE_OR_FETCH_WARN":
        anomalies.append(
            Anomaly(
                id="T18_PNPM_ADVISORY_OFFLINE",
                severity="medium",
                summary="pnpm audit failed to reach npm registry in full non-fast mode (never silently pass)",
                repro_command="cd desktop; pnpm.cmd audit --prod",
                remediation_hint="Verify network connectivity for pnpm audit.",
            )
        )
    for gh in gradle_dyn_hits:
        anomalies.append(
            Anomaly(
                id="T18_GRADLE_DYNAMIC_VERSION",
                severity="medium",
                summary=f"Unpinned dynamic Gradle dependency version at {gh['file']}:{gh['line']}",
                repro_command="python tools/qa_runners/run_track.py --track 18 --force",
                remediation_hint="Pin exact version in gradle/libs.versions.toml to prevent supply-chain drift.",
                file_hint=f"{gh['file']}:{gh['line']}",
            )
        )
    if so_16kb.get("present") and not so_16kb.get("aligned_16kb"):
        anomalies.append(
            Anomaly(
                id="T18_ANDROID_SO_16KB_MISALIGNED",
                severity="high",
                summary=f"Android libmio_ffi.so ELF64 PT_LOAD alignment {hex(so_16kb.get('min_align', 0))} < 0x4000 (16KB)",
                repro_command="python tools/qa_runners/run_track.py --track 18 --force",
                remediation_hint="Rebuild Android libmio_ffi.so with 16KB page-size linker flags per release-binaries-and-android-so SOP.",
                file_hint="platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so",
            )
        )
    for dp in dyn_probes.get("probes", []):
        if not dp.get("ok"):
            anomalies.append(
                Anomaly(
                    id=f"T18_DYN_{dp['id']}",
                    severity="high",
                    summary=f"Dynamic localhost security probe {dp['id']} failed: {dp.get('detail')}",
                    repro_command="python tools/qa_runners/run_track.py --track 18 --force",
                    remediation_hint="Harden CORS/static/sandbox guards in core-rs/crates/mio-server or mio-tools.",
                    file_hint="core-rs/crates/mio-server/src/lib.rs",
                )
            )

    report = {
        "secret_files_scanned": secret_files,
        "secret_hits": secret_hits,
        "sast_rules_checked": sast_rules_checked,
        "sast_hits": sast_hits,
        "gradle_dynamic_versions": gradle_dyn_hits,
        "android_so_16kb": so_16kb,
        "dynamic_probes": dyn_probes,
        "cargo_audit": cargo_res,
        "pnpm_audit": pnpm_res,
    }
    rep_path = out_dir / "security_report.json"
    write_json_atomic(rep_path, report)

    total_checks = 6 + int(dyn_probes.get("executed") or 0)
    failed_checks = len(anomalies)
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
        passed=max(0, (total_checks - min(total_checks, failed_checks)) + (secret_files - len(secret_hits))),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 18 --force",
        metrics={
            "secret_files_scanned": secret_files,
            "secret_hits": len(secret_hits),
            "sast_rules_checked": sast_rules_checked,
            "sast_hits": len(sast_hits),
            "gradle_dynamic_hits": len(gradle_dyn_hits),
            "android_so_16kb_ok": bool(so_16kb.get("aligned_16kb")),
            "dynamic_probes_executed": int(dyn_probes.get("executed") or 0),
            "dynamic_probes_passed": int(dyn_probes.get("passed") or 0),
            "cargo_audit_status": cargo_res.get("status"),
            "pnpm_audit_status": pnpm_res.get("status"),
        },
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)
