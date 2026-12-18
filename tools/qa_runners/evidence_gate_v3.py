#!/usr/bin/env python3
"""Zero-Trust Evidence Gate v3: mechanically rejects forged, degenerate, or evidence-missing track runs."""

from __future__ import annotations

import json
import struct
import sys
from pathlib import Path
from typing import Any

from PIL import Image, ImageStat

VALID_STATUSES = {"PASS", "FAIL", "FLAKY", "INFRA_ERROR", "SKIPPED_CLEAN"}


def _is_valid_nonblank_png(path: Path) -> tuple[bool, str]:
    if not path.is_file():
        return False, f"PNG missing: {path}"
    data = path.read_bytes()
    if len(data) < 200 or not data.startswith(b"\x89PNG\r\n\x1a\n"):
        return False, f"Invalid or tiny PNG ({len(data)} bytes): {path.name}"
    w, h = struct.unpack(">II", data[16:24])
    if w < 100 or h < 100:
        return False, f"Degenerate PNG dimensions {w}x{h}: {path.name}"
    try:
        with Image.open(path) as img:
            stat = ImageStat.Stat(img.convert("RGB"))
            if max(stat.stddev) < 0.5:
                return False, f"Blank constant-color PNG (max_stddev={max(stat.stddev):.2f}): {path.name}"
    except Exception as e:
        return False, f"Unreadable PNG {path.name}: {e}"
    return True, "ok"


def _count_jsonl_lines(path: Path) -> int:
    if not path.is_file():
        return 0
    count = 0
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        if line.strip():
            json.loads(line)
            count += 1
    return count


def verify_track_result(result: dict[str, Any]) -> tuple[bool, list[str]]:
    """Validate a RunnerResult dict against Zero-Trust v3 physical evidence rules.

    Returns (ok, violations). Every violation starts with an explicit machine tag such as
    EVIDENCE_MISSING, INFRA_SUSPECT_PITEST_NO_COVERAGE, or INFRA_SUSPECT_VITEST_FILTER_MISMATCH.
    """
    violations: list[str] = []

    if result.get("schema_version") != 3:
        violations.append(f"EVIDENCE_MISSING: schema_version must be 3, got {result.get('schema_version')}")

    status = str(result.get("status") or "")
    if status not in VALID_STATUSES:
        violations.append(f"EVIDENCE_MISSING: invalid status '{status}'")

    track_id = result.get("track_id")
    if not isinstance(track_id, int) or not (1 <= track_id <= 21):
        violations.append(f"EVIDENCE_MISSING: invalid track_id '{track_id}'")

    # Host load telemetry (G1)
    host_load = result.get("host_load") or {}
    if not isinstance(host_load, dict) or "cpu_percent" not in host_load or "ram_used_percent" not in host_load:
        violations.append("EVIDENCE_MISSING: host_load telemetry (cpu_percent, ram_used_percent) missing")

    if not str(result.get("repro_command") or "").strip():
        violations.append("EVIDENCE_MISSING: top-level repro_command is empty")

    # G6 Remediation-injecting anomalies
    anomalies = result.get("anomalies") or []
    for idx, anomaly in enumerate(anomalies):
        if not isinstance(anomaly, dict):
            violations.append(f"EVIDENCE_MISSING: anomaly[{idx}] is not a dict")
            continue
        if not str(anomaly.get("repro_command") or "").strip():
            violations.append(f"EVIDENCE_MISSING: anomaly[{idx}] missing repro_command")
        if not str(anomaly.get("remediation_hint") or "").strip():
            violations.append(f"EVIDENCE_MISSING: anomaly[{idx}] missing mandatory remediation_hint (G6)")

    if status == "SKIPPED_CLEAN":
        if not str(result.get("git_tree_sha") or "").strip():
            violations.append("EVIDENCE_MISSING: SKIPPED_CLEAN requires non-empty git_tree_sha")
        metrics_skip = result.get("metrics") or {}
        if not str(metrics_skip.get("skip_reason") or "").strip():
            violations.append("EVIDENCE_MISSING: SKIPPED_CLEAN requires non-empty metrics.skip_reason")
        return len(violations) == 0, violations

    if status == "PASS":
        if int(result.get("exit_code") or 0) != 0:
            violations.append(f"EVIDENCE_MISSING: status=PASS contradicts exit_code={result.get('exit_code')}")
        if int(result.get("failed") or 0) != 0:
            violations.append(f"EVIDENCE_MISSING: status=PASS contradicts failed={result.get('failed')}")
        if anomalies:
            violations.append(f"EVIDENCE_MISSING: status=PASS contradicts non-empty anomalies ({len(anomalies)})")

    full_log = Path(str(result.get("full_log_path") or ""))
    if not full_log.is_file():
        violations.append(f"EVIDENCE_MISSING: full_log_path does not exist ({full_log})")

    cases = int(result.get("cases_executed") or 0)
    if cases <= 0:
        violations.append(f"EVIDENCE_MISSING: cases_executed must be > 0, got {cases}")

    evidence_files = [Path(p) for p in (result.get("evidence_files") or [])]
    if not evidence_files:
        violations.append("EVIDENCE_MISSING: evidence_files is empty")
    for ef in evidence_files:
        if not ef.is_file() or ef.stat().st_size == 0:
            violations.append(f"EVIDENCE_MISSING: missing or empty evidence file {ef}")

    metrics = result.get("metrics") or {}
    fast_mode = bool(result.get("fast_mode", False))

    # Track-specific anti-gaming physical artifact checks
    if track_id == 3:  # Gray-box 3-way oracle
        if int(metrics.get("request_bodies_checked") or 0) <= 0:
            violations.append("EVIDENCE_MISSING: Track 03 requires request_bodies_checked > 0")
        if int(metrics.get("sqlite_rows_verified") or 0) <= 0:
            violations.append("EVIDENCE_MISSING: Track 03 requires sqlite_rows_verified > 0")
        if "stderr_panic_count" not in metrics:
            violations.append("EVIDENCE_MISSING: Track 03 requires stderr_panic_count metric")

    elif track_id == 4:  # Contract & 4-state dirty prober
        min_routes = 20 if fast_mode else 200
        probed = int(metrics.get("routes_probed") or 0)
        if probed < min_routes:
            violations.append(f"EVIDENCE_MISSING: Track 04 routes_probed={probed} < required {min_routes}")

    elif track_id == 5:  # Property-based testing
        min_samples = 100 if fast_mode else 200
        samples = int(metrics.get("samples_executed") or 0)
        if samples < min_samples:
            violations.append(f"EVIDENCE_MISSING: Track 05 samples_executed={samples} < required {min_samples}")
        if result.get("seed") is None:
            violations.append("EVIDENCE_MISSING: Track 05 requires deterministic seed in result.json")

    elif track_id == 6:  # Dual-core differential
        min_routes = 10 if fast_mode else 100
        diff_log = next((p for p in evidence_files if p.name.endswith(".jsonl")), None)
        if diff_log is None or not diff_log.is_file():
            violations.append("EVIDENCE_MISSING: Track 06 requires dual_core_diff.jsonl")
        else:
            try:
                cnt = _count_jsonl_lines(diff_log)
                if cnt < min_routes:
                    violations.append(f"EVIDENCE_MISSING: Track 06 diff records={cnt} < required {min_routes}")
            except Exception as e:
                violations.append(f"EVIDENCE_MISSING: Track 06 corrupt diff jsonl: {e}")
        rp, jp = metrics.get("rust_port"), metrics.get("jvm_port")
        if not rp or not jp or rp == jp:
            violations.append(f"EVIDENCE_MISSING: Track 06 requires distinct live rust_port ({rp}) and jvm_port ({jp})")

    elif track_id == 7:  # Structured fuzzing
        min_cases = 100 if fast_mode else 200
        fuzz_cases = int(metrics.get("fuzz_cases") or 0)
        if fuzz_cases < min_cases:
            violations.append(f"EVIDENCE_MISSING: Track 07 fuzz_cases={fuzz_cases} < required {min_cases}")
        if result.get("seed") is None:
            violations.append("EVIDENCE_MISSING: Track 07 requires recorded random seed")
        if int(metrics.get("status_404_405_count") or 0) > 0:
            violations.append(
                f"EVIDENCE_MISSING: Track 07 hit {metrics.get('status_404_405_count')} 404/405 router rejections (wrong endpoint)"
            )
        if metrics.get("memory_canary_ok") is not True or int(metrics.get("memory_rejected_count") or 0) <= 0:
            violations.append(
                "EVIDENCE_MISSING: Track 07 requires memory_canary_ok=True and memory_rejected_count > 0 (proves DTO reached validate_memory_file_name)"
            )

    elif track_id == 8:  # Concurrency & race
        if int(metrics.get("concurrent_workers") or 0) < 8:
            violations.append("EVIDENCE_MISSING: Track 08 requires concurrent_workers >= 8")

    elif track_id == 9:  # Metamorphic oracle
        if int(metrics.get("relations_checked") or 0) < 8:
            violations.append("EVIDENCE_MISSING: Track 09 requires all 8 metamorphic relations checked")

    elif track_id == 10:  # Chaos & fault injection
        if int(metrics.get("faults_injected") or 0) < 4:
            violations.append("EVIDENCE_MISSING: Track 10 requires >= 4 distinct faults injected")
        if "orphan_processes_after" not in metrics:
            violations.append("EVIDENCE_MISSING: Track 10 requires orphan_processes_after RAII check")

    elif track_id == 11:  # Mutation testing (anti-fake-test canaries across ALL 3 engines!)
        total_mutants = int(metrics.get("mutants_generated") or 0)
        if total_mutants <= 0:
            violations.append("EVIDENCE_MISSING: Track 11 mutants_generated must be > 0 (0-mutant run rejected)")
        rust_m = metrics.get("rust")
        if not isinstance(rust_m, dict) or not rust_m or int(rust_m.get("mutants_generated") or 0) <= 0:
            violations.append("EVIDENCE_MISSING: Track 11 requires non-empty rust cargo-mutants with mutants_generated > 0")
        pit = metrics.get("pitest")
        if not isinstance(pit, dict) or not pit:
            violations.append("EVIDENCE_MISSING: Track 11 requires non-empty pitest engine report")
        else:
            p_gen = int(pit.get("mutants_generated") or 0)
            if p_gen <= 0:
                violations.append("EVIDENCE_MISSING: Track 11 pitest generated 0 mutants (check Gradle PITest config)")
            elif int(pit.get("mutants_covered") or 0) == 0:
                violations.append(
                    "INFRA_SUSPECT_PITEST_NO_COVERAGE: PITest generated mutants but 0 had coverage (check jvmPath/JUnit 6)"
                )
        stryker = metrics.get("stryker")
        if not isinstance(stryker, dict) or not stryker:
            violations.append("EVIDENCE_MISSING: Track 11 requires non-empty stryker engine report")
        else:
            s_gen = int(stryker.get("mutants_generated") or 0)
            s_killed = int(stryker.get("killed") or 0)
            s_survived = int(stryker.get("survived") or 0)
            if s_gen <= 0:
                violations.append("EVIDENCE_MISSING: Track 11 stryker generated 0 mutants (check vitest-runner plugin)")
            if s_killed == 0 and s_survived > 0:
                violations.append(
                    "INFRA_SUSPECT_VITEST_FILTER_MISMATCH: Stryker reported killed=0 & survived>0 (Vitest 5 filter bug #6210 canary)"
                )

    elif track_id == 12:  # Soak & leak monitor
        soak_log = next((p for p in evidence_files if p.name.endswith(".jsonl")), None)
        if soak_log is None or not soak_log.is_file():
            violations.append("EVIDENCE_MISSING: Track 12 requires soak_samples.jsonl")
        else:
            try:
                cnt = _count_jsonl_lines(soak_log)
                if cnt < 10:
                    violations.append(f"EVIDENCE_MISSING: Track 12 soak samples={cnt} < required 10")
            except Exception as e:
                violations.append(f"EVIDENCE_MISSING: Track 12 corrupt soak jsonl: {e}")
        for key in ("rss_slope_mb_per_100", "handle_slope_per_100", "wal_bytes_end"):
            if key not in metrics:
                violations.append(f"EVIDENCE_MISSING: Track 12 missing required metric '{key}'")

    elif track_id == 13:  # Dynamic A11y
        if "axe_rules_checked" not in metrics or int(metrics.get("axe_rules_checked") or 0) <= 0:
            violations.append("EVIDENCE_MISSING: Track 13 requires axe_rules_checked > 0")

    elif track_id == 14:  # Visual & golden pixel diff
        pngs = [p for p in evidence_files if p.suffix.lower() == ".png"]
        if not pngs:
            violations.append("EVIDENCE_MISSING: Track 14 requires at least one captured PNG screenshot")
        for png in pngs:
            ok_png, reason = _is_valid_nonblank_png(png)
            if not ok_png:
                violations.append(f"EVIDENCE_MISSING: {reason}")

    elif track_id == 15:  # Layout physics
        if int(metrics.get("viewports_tested") or 0) < 2:
            violations.append("EVIDENCE_MISSING: Track 15 requires viewports_tested >= 2")

    elif track_id == 16:  # Perf profiler
        if "rust_startup_ms" not in metrics:
            violations.append("EVIDENCE_MISSING: Track 16 requires rust_startup_ms")
        if metrics.get("android_mode") not in {"device_gfxinfo", "robolectric_fallback"}:
            violations.append(
                f"EVIDENCE_MISSING: Track 16 invalid android_mode={metrics.get('android_mode')!r}"
            )

    elif track_id == 17:  # AI Agent evals (pass@k & pass^k)
        for key in ("pass_at_k", "pass_pow_k", "trials_k", "transcript_grade_avg"):
            if key not in metrics:
                violations.append(f"EVIDENCE_MISSING: Track 17 missing metric '{key}'")
        if int(metrics.get("trials_k") or 0) < 3:
            violations.append("EVIDENCE_MISSING: Track 17 requires trials_k >= 3 for pass@k/pass^k")
        if status == "PASS" and float(metrics.get("pass_at_k") or 0.0) < 0.5:
            violations.append(
                f"EVIDENCE_MISSING: Track 17 status=PASS contradicts low pass_at_k={metrics.get('pass_at_k')}"
            )
        if metrics.get("grader_calibration_ok") is not True:
            violations.append("EVIDENCE_MISSING: Track 17 requires grader_calibration_ok=True")

    elif track_id == 18:  # Security / SAST / CVE / Secret / Localhost
        for key in ("secret_files_scanned", "sast_rules_checked", "cargo_audit_status", "pnpm_audit_status"):
            if key not in metrics:
                violations.append(f"EVIDENCE_MISSING: Track 18 missing metric '{key}'")

    elif track_id == 19:  # Git history forensics
        if int(metrics.get("commits_analyzed") or 0) < 20:
            violations.append("EVIDENCE_MISSING: Track 19 requires commits_analyzed >= 20")

    elif track_id == 20:  # Doc drift forensics
        if int(metrics.get("canonical_docs_checked") or 0) < 10:
            violations.append("EVIDENCE_MISSING: Track 20 requires canonical_docs_checked >= 10")
        if int(metrics.get("env_vars_discovered") or 0) <= 0:
            violations.append("EVIDENCE_MISSING: Track 20 requires env_vars_discovered > 0")

    elif track_id == 21:  # DB migration & WAL crash recovery
        if int(metrics.get("dbs_checked") or 0) < 3:
            violations.append("EVIDENCE_MISSING: Track 21 requires dbs_checked >= 3")
        if status == "PASS" and metrics.get("integrity_all_ok") is not True:
            violations.append("EVIDENCE_MISSING: Track 21 status=PASS contradicts integrity_all_ok != True")
        if status == "PASS" and int(metrics.get("fk_violations") or 0) != 0:
            violations.append("EVIDENCE_MISSING: Track 21 status=PASS contradicts fk_violations != 0")
        if status == "PASS" and metrics.get("crash_recovery_ok") is not True:
            violations.append("EVIDENCE_MISSING: Track 21 status=PASS contradicts crash_recovery_ok != True")

    return len(violations) == 0, violations


def verify_result_file(path: Path) -> tuple[bool, list[str]]:
    if not path.is_file():
        return False, [f"EVIDENCE_MISSING: result.json not found at {path}"]
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception as e:
        return False, [f"EVIDENCE_MISSING: invalid JSON in {path}: {e}"]
    return verify_track_result(data)


def main() -> int:
    if len(sys.argv) < 2:
        print("Usage: python tools/qa_runners/evidence_gate_v3.py <result.json>")
        return 1
    ok, violations = verify_result_file(Path(sys.argv[1]))
    if ok:
        print(f"EVIDENCE_GATE_V3 PASS: {sys.argv[1]}")
        return 0
    print(f"EVIDENCE_GATE_V3 REJECT ({len(violations)} violations):")
    for v in violations:
        print(f"  - {v}")
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
