#!/usr/bin/env python3
"""Track 05: 3-Tier Property-Based Testing (Rust proptest + JVM kotest-property + Desktop fast-check, real parsed counts)."""

from __future__ import annotations

import json
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

from tools.qa_runners.common import REPO_ROOT, Anomaly, RunnerResult, write_json_atomic


def _parse_rust_passed(output: str) -> int:
    return sum(int(m) for m in re.findall(r"test result:\s+ok\.\s+(\d+)\s+passed", output))


def _parse_jvm_xml_tests() -> int:
    results_dir = REPO_ROOT / "core" / "domain" / "build" / "test-results" / "test"
    total = 0
    for xml_f in results_dir.glob("TEST-*DomainPropertyTest*.xml"):
        try:
            root = ET.parse(xml_f).getroot()
            tests = int(root.attrib.get("tests") or 0)
            skipped = int(root.attrib.get("skipped") or 0)
            failures = int(root.attrib.get("failures") or 0)
            errors = int(root.attrib.get("errors") or 0)
            total += max(0, tests - skipped - failures - errors)
        except Exception:
            continue
    return total


def _parse_vitest_passed(output: str) -> int:
    clean = re.sub(r"\x1b\[[0-9;]*[A-Za-z]", "", output)
    m = re.search(r"Tests\s+(\d+)\s+passed", clean)
    return int(m.group(1)) if m else 0


def run(
    *,
    scope: str = "diff",
    tier: str = "T1",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    rng_seed = seed if seed is not None else 20261219
    cases_per_prop = 64 if fast_mode else 256
    logs: list[str] = []
    anomalies: list[Anomaly] = []
    tiers_report: dict[str, Any] = {}

    # 1. Rust proptest across mio-tools, mio-prompt, mio-kernel
    rust_env = os.environ.copy()
    rust_env["PROPTEST_CASES"] = str(cases_per_prop)
    t_rs = time.perf_counter()
    rs_proc = subprocess.run(
        [
            "cargo",
            "test",
            "--test",
            "proptest_policy",
            "--test",
            "proptest_macro_regex",
            "--test",
            "proptest_effective_config",
        ],
        cwd=str(REPO_ROOT / "core-rs"),
        env=rust_env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=240,
        check=False,
    )
    rs_dur = round(time.perf_counter() - t_rs, 2)
    rs_out = rs_proc.stdout + "\n" + rs_proc.stderr
    logs.append(f"=== RUST PROPTEST (rc={rs_proc.returncode}, {rs_dur}s) ===\n{rs_out}")
    rust_props = _parse_rust_passed(rs_out)
    tiers_report["rust"] = {
        "rc": rs_proc.returncode,
        "duration_s": rs_dur,
        "properties_executed": rust_props,
        "cases_per_property": cases_per_prop,
    }
    if rs_proc.returncode != 0 or rust_props == 0:
        anomalies.append(
            Anomaly(
                id="T05_RUST_PROPTEST_FAIL",
                severity="high",
                summary=f"Rust proptest failed or executed 0 tests (rc={rs_proc.returncode}, passed={rust_props})",
                repro_command="cd core-rs; cargo test --test proptest_policy --test proptest_macro_regex --test proptest_effective_config",
                remediation_hint="Inspect shrinking minimal counterexample in full.log and ensure proptest targets execute.",
                file_hint="core-rs/crates/",
            )
        )

    # 2. JVM kotest-property-jvm (--rerun-tasks prevents silent UP-TO-DATE 0-test execution!)
    gradlew = REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    xml_dir = REPO_ROOT / "core" / "domain" / "build" / "test-results" / "test"
    for old_xml in xml_dir.glob("TEST-*DomainPropertyTest*.xml"):
        try:
            old_xml.unlink()
        except OSError:
            pass
    t_jvm = time.perf_counter()
    jvm_proc = subprocess.run(
        [
            str(gradlew),
            ":core:domain:test",
            "--rerun-tasks",
            "--tests",
            "*DomainPropertyTest*",
            f"-Dmio.proptest.iterations={cases_per_prop}",
            f"-Dmio.proptest.seed={rng_seed}",
            "--console=plain",
        ],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=240,
        check=False,
    )
    jvm_dur = round(time.perf_counter() - t_jvm, 2)
    jvm_out = jvm_proc.stdout + "\n" + jvm_proc.stderr
    logs.append(f"=== JVM KOTEST PROPERTY (rc={jvm_proc.returncode}, {jvm_dur}s) ===\n{jvm_out}")
    jvm_props = _parse_jvm_xml_tests()
    tiers_report["jvm"] = {
        "rc": jvm_proc.returncode,
        "duration_s": jvm_dur,
        "properties_executed": jvm_props,
        "cases_per_property": cases_per_prop,
    }
    if jvm_proc.returncode != 0 or jvm_props == 0:
        anomalies.append(
            Anomaly(
                id="T05_JVM_PROPERTY_FAIL",
                severity="high",
                summary=f"JVM kotest-property DomainPropertyTest failed or ran 0 tests (rc={jvm_proc.returncode}, executed={jvm_props})",
                repro_command="./gradlew :core:domain:test --rerun-tasks --tests *DomainPropertyTest*",
                remediation_hint="Inspect failing kotest-property shrunk input or JUnit XML in full.log.",
                file_hint="core/domain/src/test/java/com/mine/mio/core/domain/DomainPropertyTest.kt",
            )
        )

    # 3. Desktop TS fast-check
    ts_env = os.environ.copy()
    ts_env["FAST_CHECK_NUM_RUNS"] = str(cases_per_prop)
    ts_env["FAST_CHECK_SEED"] = str(rng_seed)
    pnpm = "pnpm.cmd" if os.name == "nt" else "pnpm"
    t_ts = time.perf_counter()
    ts_proc = subprocess.run(
        [pnpm, "exec", "vitest", "run", "tests/coreInvariants.prop.test.ts"],
        cwd=str(REPO_ROOT / "desktop"),
        env=ts_env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=180,
        check=False,
    )
    ts_dur = round(time.perf_counter() - t_ts, 2)
    ts_out = ts_proc.stdout + "\n" + ts_proc.stderr
    logs.append(f"=== DESKTOP FAST-CHECK (rc={ts_proc.returncode}, {ts_dur}s) ===\n{ts_out}")
    ts_props = _parse_vitest_passed(ts_out)
    tiers_report["ts"] = {
        "rc": ts_proc.returncode,
        "duration_s": ts_dur,
        "properties_executed": ts_props,
        "cases_per_property": cases_per_prop,
    }
    if ts_proc.returncode != 0 or ts_props == 0:
        anomalies.append(
            Anomaly(
                id="T05_TS_FAST_CHECK_FAIL",
                severity="high",
                summary=f"Desktop fast-check property test failed or ran 0 tests (rc={ts_proc.returncode}, passed={ts_props})",
                repro_command="cd desktop; pnpm.cmd exec vitest run tests/coreInvariants.prop.test.ts",
                remediation_hint="Inspect fast-check counterexample and seed in full.log and fix desktop invariant.",
                file_hint="desktop/tests/coreInvariants.prop.test.ts",
            )
        )

    total_props = rust_props + jvm_props + ts_props
    total_samples = total_props * cases_per_prop
    rep_path = out_dir / "property_report.json"
    report = {
        "seed": rng_seed,
        "cases_per_property": cases_per_prop,
        "total_properties": total_props,
        "samples_executed": total_samples,
        "tiers": tiers_report,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=5,
        track_slug="property_based",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=total_samples,
        passed=total_samples if not anomalies else max(0, total_samples - len(anomalies) * cases_per_prop),
        failed=len(anomalies),
        seed=rng_seed,
        repro_command=f"python tools/qa_runners/run_track.py --track 5 --seed {rng_seed} --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, "\n".join(logs)
