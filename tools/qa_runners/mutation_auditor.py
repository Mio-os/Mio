#!/usr/bin/env python3
"""Track 11: Incremental 3-Tier Mutation Testing (Rust cargo-mutants + JVM PITest Kotlin + Desktop Stryker >=10.1.1)."""

from __future__ import annotations

import json
import os
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    RunnerResult,
    git_changed_files,
    rmtree_windows_safe,
    write_json_atomic,
)


def _select_mutation_targets(fast_mode: bool, seed: int | None) -> dict[str, Any]:
    """Select mutation targets dynamically from git diff / rotating core pool (kills 3-file saturation)."""
    rust_pool = [
        ("mio-tools", "crates/mio-tools/src/policy.rs"),
        ("mio-prompt", "crates/mio-prompt/src/macro_engine.rs"),
        ("mio-model", "crates/mio-model/src/session_config.rs"),
        ("mio-agent", "crates/mio-agent/src/doom_loop.rs"),
    ]
    ts_pool = [
        "src/api/partPatch.ts",
        "src/features/chat/timeline/turnGrouping.ts",
        "src/store/chatServerEvents.ts",
    ]
    jvm_pool = [
        ("com.mine.mio.core.domain.chat.ChainPager*", "com.mine.mio.core.domain.chat.ChainPagerTest*,com.mine.mio.core.domain.DomainPropertyTest*"),
        ("com.mine.mio.core.domain.session.SessionConfigAccess*", "com.mine.mio.core.domain.ThreeTierSessionConfigTest*,com.mine.mio.core.domain.DomainPropertyTest*"),
    ]
    changed = set(git_changed_files())
    # Default baseline for deterministic fast runs; rotate by seed / diff on full runs
    idx = abs(seed) if (seed is not None and not fast_mode) else 0
    rust_pkg, rust_file = rust_pool[idx % len(rust_pool)]
    for pkg, rel in rust_pool:
        if f"core-rs/{rel}" in changed:
            rust_pkg, rust_file = pkg, rel
            break
    ts_target = ts_pool[idx % len(ts_pool)] if not fast_mode else ts_pool[0]
    for rel in ts_pool:
        if f"desktop/{rel}" in changed:
            ts_target = rel
            break
    if not fast_mode and ts_target == ts_pool[0]:
        ts_target = "src/api/partPatch.ts,src/features/chat/timeline/turnGrouping.ts"
    jvm_cls, jvm_tst = jvm_pool[idx % len(jvm_pool)]
    return {
        "rust_pkg": rust_pkg,
        "rust_file": rust_file,
        "ts_mutate": ts_target,
        "jvm_cls": jvm_cls,
        "jvm_tst": jvm_tst,
    }


def _run_rust_mutants(fast_mode: bool, rust_pkg: str = "mio-tools", rust_file: str = "crates/mio-tools/src/policy.rs") -> tuple[dict[str, Any], str]:
    tmp_out = Path(tempfile.mkdtemp(prefix="cm_"))
    env = os.environ.copy()
    env["PROPTEST_CASES"] = "32"  # Throttle proptest during mutation runs to prevent timeouts
    # Isolate CARGO_TARGET_DIR per mutation run to prevent Windows shared-target mtime poisoning across mutants!
    env["CARGO_TARGET_DIR"] = str(tmp_out / "target")
    cmd = [
        "cargo",
        "mutants",
        "-p",
        rust_pkg,
        "--file",
        rust_file,
        "--jobs",
        "1",
        "--output",
        str(tmp_out),
    ]
    if fast_mode:
        cmd.extend(["--shard", "0/4"])
    t0 = time.perf_counter()
    try:
        proc = subprocess.run(
            cmd,
            cwd=str(REPO_ROOT / "core-rs"),
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=300,
            check=False,
        )
        dur = round(time.perf_counter() - t0, 2)
        outcomes_file = tmp_out / "mutants.out" / "outcomes.json"
        if not outcomes_file.is_file():
            outcomes_file = tmp_out / "outcomes.json"
        caught = missed = unviable = timeout_cnt = 0
        if outcomes_file.is_file():
            data = json.loads(outcomes_file.read_text(encoding="utf-8"))
            for oc in data.get("outcomes", []):
                if oc.get("scenario") == "Baseline":
                    continue
                summary = oc.get("summary")
                if summary == "CaughtMutant":
                    caught += 1
                elif summary == "MissedMutant":
                    missed += 1
                elif summary == "Unviable":
                    unviable += 1
                elif summary == "Timeout":
                    timeout_cnt += 1
        viable = caught + missed + timeout_cnt
        kill_rate = round(((caught + timeout_cnt) / viable) * 100.0, 2) if viable > 0 else 0.0
        info = {
            "rc": proc.returncode,
            "duration_s": dur,
            "mutants_generated": caught + missed + unviable + timeout_cnt,
            "killed": caught + timeout_cnt,
            "survived": missed,
            "unviable": unviable,
            "kill_rate_pct": kill_rate,
        }
        return info, f"=== CARGO-MUTANTS (rc={proc.returncode}, {dur}s) ===\n{proc.stdout[-2000:]}\n{proc.stderr[-1000:]}"
    finally:
        rmtree_windows_safe(tmp_out)


def _run_stryker_ts(fast_mode: bool, mutate_target: str | None = None) -> tuple[dict[str, Any], str]:
    pnpm = "pnpm.cmd" if os.name == "nt" else "pnpm"
    desktop = REPO_ROOT / "desktop"
    env = os.environ.copy()
    env["FAST_CHECK_NUM_RUNS"] = "32"  # Throttle fast-check inside Stryker
    env["FAST_CHECK_SEED"] = "20261219"  # Deterministic seed for Stryker per-test matching
    inc_file = desktop / ".stryker-incremental.json"
    if inc_file.is_file():
        inc_file.unlink()
    rep_file = desktop / "reports" / "mutation" / "mutation.json"
    if rep_file.is_file():
        rep_file.unlink()

    # Pre-warm Vite cache to prevent Windows concurrent ENOTEMPTY race
    subprocess.run(
        [pnpm, "exec", "vitest", "run", "tests/coreInvariants.prop.test.ts"],
        cwd=str(desktop),
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=90,
        check=False,
    )

    mutate_target = mutate_target or ("src/api/partPatch.ts" if fast_mode else "src/api/partPatch.ts,src/features/chat/timeline/turnGrouping.ts")
    # NEVER pass --logLevel debug (Stryker #6258 circular JSON crash on Vitest 5)
    cmd = [
        pnpm,
        "exec",
        "stryker",
        "run",
        "--logLevel",
        "info",
        "--concurrency",
        "2",
        "--mutate",
        mutate_target,
    ]
    t0 = time.perf_counter()
    proc = subprocess.run(
        cmd,
        cwd=str(desktop),
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=240,
        check=False,
    )
    dur = round(time.perf_counter() - t0, 2)
    rep_file = desktop / "reports" / "mutation" / "mutation.json"
    killed = survived = timeout_cnt = no_cov = ignored = 0
    if rep_file.is_file():
        data = json.loads(rep_file.read_text(encoding="utf-8"))
        for fmeta in (data.get("files") or {}).values():
            for m in fmeta.get("mutants") or []:
                st = m.get("status")
                if st == "Killed":
                    killed += 1
                elif st == "Timeout":
                    timeout_cnt += 1
                elif st == "Survived":
                    survived += 1
                elif st == "NoCoverage":
                    no_cov += 1
                else:
                    ignored += 1
    total_scored = killed + timeout_cnt + survived + no_cov
    kill_rate = round(((killed + timeout_cnt) / total_scored) * 100.0, 2) if total_scored > 0 else 0.0
    info = {
        "rc": proc.returncode,
        "duration_s": dur,
        "mutants_generated": total_scored + ignored,
        "killed": killed + timeout_cnt,
        "survived": survived,
        "no_coverage": no_cov,
        "kill_rate_pct": kill_rate,
    }
    return info, f"=== STRYKER TS (rc={proc.returncode}, {dur}s) ===\n{proc.stdout[-2000:]}\n{proc.stderr[-1000:]}"


def _run_pitest_jvm(
    fast_mode: bool,
    target_cls: str = "com.mine.mio.core.domain.chat.ChainPager*",
    target_tst: str = "com.mine.mio.core.domain.chat.ChainPagerTest*,com.mine.mio.core.domain.DomainPropertyTest*",
) -> tuple[dict[str, Any], str]:
    gradlew = REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    xml_path = REPO_ROOT / "core" / "domain" / "build" / "reports" / "pitest" / "mutations.xml"
    if xml_path.is_file():
        xml_path.unlink()
    cmd = [
        str(gradlew),
        ":core:domain:pitest",
        "--rerun-tasks",
        f"-PpitestTargetClasses={target_cls}",
        f"-PpitestTargetTests={target_tst}",
        "--console=plain",
    ]
    t0 = time.perf_counter()
    proc = subprocess.run(
        cmd,
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=240,
        check=False,
    )
    dur = round(time.perf_counter() - t0, 2)
    xml_path = REPO_ROOT / "core" / "domain" / "build" / "reports" / "pitest" / "mutations.xml"
    generated = killed = survived = no_cov = 0
    if xml_path.is_file():
        tree = ET.parse(xml_path)
        for m in tree.getroot().findall("mutation"):
            generated += 1
            st = m.attrib.get("status", "")
            if st in {"KILLED", "TIMED_OUT"}:
                killed += 1
            elif st == "NO_COVERAGE":
                no_cov += 1
            elif st == "SURVIVED":
                survived += 1
    covered = generated - no_cov
    kill_rate = round((killed / generated) * 100.0, 2) if generated > 0 else 0.0
    info = {
        "rc": proc.returncode,
        "duration_s": dur,
        "mutants_generated": generated,
        "mutants_covered": covered,
        "killed": killed,
        "survived": survived,
        "no_coverage": no_cov,
        "kill_rate_pct": kill_rate,
    }
    return info, f"=== PITEST JVM (rc={proc.returncode}, {dur}s) ===\n{proc.stdout[-2000:]}\n{proc.stderr[-1000:]}"


def run(
    *,
    scope: str = "diff",
    tier: str = "T1",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    logs: list[str] = []
    anomalies: list[Anomaly] = []

    targets = _select_mutation_targets(fast_mode, seed)
    rs_info, rs_log = _run_rust_mutants(fast_mode, targets["rust_pkg"], targets["rust_file"])
    logs.append(rs_log)
    ts_info, ts_log = _run_stryker_ts(fast_mode, targets["ts_mutate"])
    logs.append(ts_log)
    jvm_info, jvm_log = _run_pitest_jvm(fast_mode, targets["jvm_cls"], targets["jvm_tst"])
    logs.append(jvm_log)

    total_generated = rs_info["mutants_generated"] + ts_info["mutants_generated"] + jvm_info["mutants_generated"]
    total_killed = rs_info["killed"] + ts_info["killed"] + jvm_info["killed"]
    total_survived = rs_info["survived"] + ts_info["survived"] + jvm_info["survived"]
    total_no_cov = ts_info.get("no_coverage", 0) + jvm_info.get("no_coverage", 0)
    overall_kill = round((total_killed / max(1, total_killed + total_survived + total_no_cov)) * 100.0, 2)

    # Reject any engine crash (note: cargo-mutants exits 2 on missed mutants, 0 on all caught; non-{0,2} is infra fail)
    if rs_info["rc"] not in {0, 2} or rs_info["mutants_generated"] <= 0:
        anomalies.append(
            Anomaly(
                id="T11_RUST_MUTANTS_ENGINE_FAIL",
                severity="fatal",
                summary=f"cargo-mutants failed (rc={rs_info['rc']}, mutants={rs_info['mutants_generated']})",
                repro_command="python tools/qa_runners/run_track.py --track 11 --force",
                remediation_hint="Inspect cargo-mutants log in full.log and verify isolated CARGO_TARGET_DIR baseline builds cleanly.",
            )
        )
    if ts_info["rc"] != 0 or ts_info["mutants_generated"] <= 0:
        anomalies.append(
            Anomaly(
                id="T11_STRYKER_ENGINE_FAIL",
                severity="fatal",
                summary=f"Stryker failed (rc={ts_info['rc']}, mutants={ts_info['mutants_generated']})",
                repro_command="cd desktop; pnpm.cmd exec stryker run --logLevel info --mutate src/api/partPatch.ts",
                remediation_hint="Inspect Stryker log in full.log and verify desktop/stryker.config.mjs plugins & Vitest cache.",
            )
        )
    if jvm_info["rc"] != 0 or jvm_info["mutants_generated"] <= 0:
        anomalies.append(
            Anomaly(
                id="T11_PITEST_ENGINE_FAIL",
                severity="fatal",
                summary=f"PITest failed (rc={jvm_info['rc']}, mutants={jvm_info['mutants_generated']})",
                repro_command="./gradlew :core:domain:pitest --rerun-tasks -PpitestTargetClasses=com.mine.mio.core.domain.chat.ChainPager*",
                remediation_hint="Inspect PITest log in full.log and verify core/domain/build.gradle.kts pitest config.",
            )
        )

    # Anti-gaming canaries + kill-rate threshold checks
    if ts_info["killed"] == 0 and ts_info["survived"] > 0:
        anomalies.append(
            Anomaly(
                id="T11_STRYKER_VITEST_FILTER_MISMATCH",
                severity="fatal",
                summary="Stryker reported killed=0 with survived>0 (Vitest 5 filter bug #6210 canary)",
                repro_command="cd desktop; pnpm.cmd exec stryker run --logLevel info --mutate src/api/partPatch.ts",
                remediation_hint="Ensure @stryker-mutator/vitest-runner >= 10.1.1 and warm Vite cache before running Stryker.",
                file_hint="desktop/stryker.config.mjs",
            )
        )
    if jvm_info["mutants_generated"] > 0 and jvm_info["mutants_covered"] == 0:
        anomalies.append(
            Anomaly(
                id="T11_PITEST_SILENT_NO_COVERAGE",
                severity="fatal",
                summary="PITest generated mutants with 0 covered (silent JDK/JUnit 6 minion mismatch)",
                repro_command="./gradlew :core:domain:pitest -PpitestTargetClasses=com.mine.mio.core.domain.chat.ChainPager*",
                remediation_hint="Verify pitest-junit5-plugin and Gradle daemon JDK compatibility in core/domain/build.gradle.kts.",
                file_hint="core/domain/build.gradle.kts",
            )
        )
    if overall_kill < 60.0 and total_generated > 0:
        anomalies.append(
            Anomaly(
                id="T11_LOW_MUTATION_KILL_RATE",
                severity="medium",
                summary=f"Combined mutation kill rate {overall_kill}% is below 60% floor (killed={total_killed}, survived={total_survived})",
                repro_command="python tools/qa_runners/run_track.py --track 11 --force",
                remediation_hint="Strengthen assertions against surviving mutants listed in mutation_report.json.",
            )
        )

    rep_path = out_dir / "mutation_report.json"
    report = {
        "mutants_generated": total_generated,
        "mutants_killed": total_killed,
        "mutants_survived": total_survived,
        "overall_kill_rate_pct": overall_kill,
        "rust": rs_info,
        "stryker": ts_info,
        "pitest": jvm_info,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=11,
        track_slug="mutation_audit",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=max(1, total_generated),
        passed=total_killed,
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 11 --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, "\n".join(logs)
