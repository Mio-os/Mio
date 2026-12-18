#!/usr/bin/env python3
"""Track 01: White-Box Static Analysis, AST, Hygiene, Contract Coverage, Entropy GC & Doc Gardening."""

from __future__ import annotations

import collections
import hashlib
import json
import re
import subprocess
import sys
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    RunnerResult,
    write_json_atomic,
)


def _check_rust_crate_dag() -> tuple[list[str], dict[str, list[str]]]:
    """Structural architecture test: enforce Rust workspace crate layering & zero platform leaks into core-rs/crates."""
    violations: list[str] = []
    deps_map: dict[str, list[str]] = {}
    crates_dir = REPO_ROOT / "core-rs" / "crates"
    platforms_dir = REPO_ROOT / "core-rs" / "platforms"
    platform_names = {p.name for p in platforms_dir.iterdir() if p.is_dir()} if platforms_dir.is_dir() else set()
    dep_re = re.compile(r"^\s*(mio-[a-z0-9_-]+)\s*=", re.MULTILINE)

    if crates_dir.is_dir():
        for cdir in sorted(crates_dir.iterdir()):
            ctoml = cdir / "Cargo.toml"
            if not ctoml.is_file():
                continue
            txt = ctoml.read_text(encoding="utf-8", errors="ignore")
            # Strip [dev-dependencies] section to inspect production dependency graph
            prod_txt = txt.split("[dev-dependencies]", 1)[0]
            ws_deps = sorted(set(dep_re.findall(prod_txt)) - {cdir.name})
            deps_map[cdir.name] = ws_deps
            if cdir.name == "mio-model" and ws_deps:
                violations.append(f"mio-model must have 0 workspace prod deps, found {ws_deps}")
            for d in ws_deps:
                if d.replace("mio-platform-", "") in platform_names or d.startswith("mio-platform-"):
                    violations.append(f"core crate {cdir.name} illegally depends on platform plug {d}")
                if cdir.name not in ("mio-server", "mio-ffi") and d in ("mio-server", "mio-ffi"):
                    violations.append(f"upward dependency violation: {cdir.name} -> {d}")
    return violations, deps_map


def _scan_clone_hotspots(window: int = 15) -> dict[str, Any]:
    """Fast normalized 15-line shingle clone detector across Rust, JVM core & Desktop prod sources."""
    shingles: dict[str, list[tuple[str, int]]] = collections.defaultdict(list)
    roots = ("core-rs/crates", "core", "desktop/src")
    exts = {".rs", ".kt", ".ts", ".tsx"}
    files_scanned = 0
    for r in roots:
        rp = REPO_ROOT / r
        if not rp.is_dir():
            continue
        for p in rp.rglob("*"):
            if not p.is_file() or p.suffix.lower() not in exts:
                continue
            rel = p.relative_to(REPO_ROOT).as_posix()
            if any(m in rel for m in ("/tests/", "/test/", "/jvmTest/", "/androidTest/", "api/generated/", ".test.", ".spec.")):
                continue
            files_scanned += 1
            txt = p.read_text(encoding="utf-8", errors="ignore")
            if p.suffix.lower() == ".rs" and "#[cfg(test)]" in txt:
                txt = txt.split("#[cfg(test)]", 1)[0]
            norm = [re.sub(r"\s+", " ", ln.strip()) for ln in txt.splitlines()]
            norm = [ln for ln in norm if len(ln) > 3 and not ln.startswith(("//", "/*", "*", "import ", "use ", "package "))]
            if len(norm) < window:
                continue
            for idx in range(0, len(norm) - window + 1, 5):
                block = "\n".join(norm[idx : idx + window])
                if len(block) < 220:
                    continue
                h = hashlib.sha1(block.encode("utf-8", errors="ignore")).hexdigest()[:12]
                if len(shingles[h]) < 6:
                    shingles[h].append((rel, idx + 1))
    cross_file_clones = [
        {"hash": h, "occurrences": locs}
        for h, locs in shingles.items()
        if len({loc[0] for loc in locs}) >= 2
    ]
    cross_file_clones.sort(key=lambda x: len(x["occurrences"]), reverse=True)
    return {
        "files_scanned": files_scanned,
        "cross_file_clone_clusters": len(cross_file_clones),
        "top_clusters": cross_file_clones[:15],
    }


def _run_py(script: str, args: list[str], timeout_s: int = 180) -> tuple[int, str, float]:
    t0 = time.perf_counter()
    proc = subprocess.run(
        [sys.executable, str(REPO_ROOT / script), *args],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout_s,
        check=False,
    )
    dur = round(time.perf_counter() - t0, 2)
    out = (proc.stdout or "") + ("\n" + proc.stderr if proc.stderr else "")
    return proc.returncode, out, dur


def run(
    *,
    scope: str = "diff",
    tier: str = "T1",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    checks: list[tuple[str, str, list[str], str]] = [
        (
            "check_docs_and_contracts",
            "tools/check_docs_and_contracts.py",
            [],
            "Run `python tools/check_docs_and_contracts.py` and fix the failing doc/contract/full-surface/AST/hygiene gate.",
        ),
        (
            "entropy_gc_audit",
            "tools/entropy_gc_audit.py",
            ["--json"],
            "Run `python tools/entropy_gc_audit.py` and clean up reported drift, orphan symbols, or doc staleness.",
        ),
        (
            "doc_and_harness_gardener",
            "tools/doc_and_harness_gardener.py",
            ["--json"],
            "Run `python tools/doc_and_harness_gardener.py` and repair broken backticked paths, line caps, or harness rules.",
        ),
    ]
    if not fast_mode:
        checks.append(
            (
                "test_gates",
                "tools/test_gates.py",
                [],
                "Run `python tools/test_gates.py` and fix broken gate or negative counterexample tests.",
            )
        )

    logs: list[str] = []
    report: dict[str, Any] = {"checks": {}}
    anomalies: list[Anomaly] = []
    passed = 0
    failed = 0

    for name, script, cli_args, hint in checks:
        rc, out, dur = _run_py(script, cli_args)
        logs.append(f"=== {name} (rc={rc}, {dur}s) ===\n{out}\n")
        parsed_json = None
        if "--json" in cli_args and "{" in out:
            try:
                parsed_json = json.loads(out[out.index("{") :])
            except Exception:
                parsed_json = None
        report["checks"][name] = {"rc": rc, "duration_s": dur, "json": parsed_json}
        if rc == 0:
            passed += 1
        else:
            failed += 1
            tail = " | ".join(line.strip() for line in out.strip().splitlines()[-3:])[:220]
            anomalies.append(
                Anomaly(
                    id=f"T01_{name.upper()}",
                    severity="high",
                    summary=f"{name} exited {rc}: {tail}",
                    repro_command=f"python {script} {' '.join(cli_args)}".strip(),
                    remediation_hint=hint,
                    file_hint=script,
                )
            )

    dag_violations, dag_map = _check_rust_crate_dag()
    report["rust_crate_dag"] = {"crates": len(dag_map), "violations": dag_violations}
    logs.append(f"=== rust_crate_dag (crates={len(dag_map)}, violations={len(dag_violations)}) ===\n")
    if dag_violations:
        failed += 1
        anomalies.append(
            Anomaly(
                id="T01_RUST_CRATE_DAG",
                severity="fatal",
                summary=f"Rust crate dependency DAG violation: {'; '.join(dag_violations[:3])}",
                repro_command="python tools/qa_runners/run_track.py --track 1 --force",
                remediation_hint="Move platform-specific code to core-rs/platforms/* and keep core-rs/crates/* strictly layered.",
                file_hint="core-rs/Cargo.toml",
            )
        )
    else:
        passed += 1

    clones = _scan_clone_hotspots()
    report["clone_hotspots"] = clones
    logs.append(f"=== clone_hotspots (files={clones['files_scanned']}, cross_file_clusters={clones['cross_file_clone_clusters']}) ===\n")

    rep_path = out_dir / "static_gc_report.json"
    write_json_atomic(rep_path, report)
    dur_total = round(time.perf_counter() - t0, 2)
    status = "PASS" if failed == 0 else "FAIL"
    total_checks = len(checks) + 1
    res = RunnerResult(
        track_id=1,
        track_slug="static_gc",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status=status,
        exit_code=0 if failed == 0 else 2,
        duration_s=dur_total,
        cases_executed=total_checks,
        passed=passed,
        failed=failed,
        repro_command="python tools/qa_runners/run_track.py --track 1 --force",
        metrics={
            "checks_total": total_checks,
            "checks_passed": passed,
            "checks_failed": failed,
            "rust_dag_violations": len(dag_violations),
            "clone_clusters": clones["cross_file_clone_clusters"],
        },
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, "\n".join(logs)
