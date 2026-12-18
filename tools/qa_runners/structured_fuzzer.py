#!/usr/bin/env python3
"""Track 07: Native Windows Structured Fuzzer hitting REAL Mio write endpoints (404/405 = fatal harness bug)."""

from __future__ import annotations

import json
import random
import string
import time
from collections import Counter
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
    http_json,
    write_json_atomic,
)

PATH_TRAVERSAL_CORPUS = [
    "../../etc/passwd",
    "..\\..\\Windows\\System32\\drivers\\etc\\hosts",
    "a/../../b/../../../secret.txt",
    "file\x00.txt",
    "\\\\?\\C:\\Windows\\win.ini",
    "../" * 20 + "Cargo.toml",
    "a" * 300 + ".md",
    ".hidden_escape",
    "drive:colon",
    "bad/subpath",
]

REDOS_PATTERNS = [
    r"(a+)+$",
    r"([a-zA-Z]+)*$",
    r"(a|aa)+$",
    r"(.*a){20}",
    r"((a+)*)+b",
    r"[unterminated",
    r"(?P<dup>a)(?P<dup>b)",
]

MACRO_MD_CORPUS = [
    "{{setvar::x::" + "A" * 4000 + "}}{{getvar::x}}",
    "{{" * 120 + "user" + "}}" * 120,
    "| a | b |\n|---|---|\n" + "| 1 | 2 |\n" * 200,
    "```rust\n" + "fn f() {}\n" * 150,
    "$$\n" + "\\frac{1}{2} + " * 120 + "1\n$$",
    "<script>alert(1)</script><details><summary>x</summary>" * 20,
    "\ufeff\u200b\u202e\u0000\x07\x1b[31m",
]


def _mutate_bytes(rng: random.Random, base: bytes) -> bytes:
    if not base:
        return b"{"
    buf = bytearray(base)
    op = rng.choice(["truncate", "flip", "repeat", "inject_null", "deep_nest", "non_utf8"])
    if op == "truncate":
        return bytes(buf[: rng.randint(0, max(1, len(buf) - 1))])
    if op == "flip":
        idx = rng.randrange(len(buf))
        buf[idx] ^= rng.randint(1, 255)
        return bytes(buf)
    if op == "repeat":
        return bytes(buf) * rng.randint(2, 16)
    if op == "inject_null":
        idx = rng.randrange(len(buf))
        buf.insert(idx, 0)
        return bytes(buf)
    if op == "deep_nest":
        depth = rng.randint(40, 140)
        return (b"[" * depth) + b"1" + (b"]" * depth)
    return b"\xff\xfe\xfd" + bytes(buf)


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
    rng = random.Random(rng_seed)

    target_json_cases = 140 if fast_mode else 400
    anomalies: list[Anomaly] = []
    cases_executed = 0
    cases_passed = 0
    max_redos_ms = 0.0
    status_hist: Counter[str] = Counter()
    category_counts = {"json_mutated": 0, "path_traversal": 0, "redos_regex": 0, "macro_markdown": 0}

    with ManagedServer("rust", token="qa-fuzz-tok") as srv:
        # 1. Mutated / broken JSON / non-UTF8 HTTP payloads against REAL Mio write endpoints (verified in full_surface_registry.json)
        seed_payloads = [
            b'{"title":"hello","modelId":"gpt-4"}',
            b'{"id":"qa-fuzz","name":"p","type":"OpenAI","baseUrl":"http://127.0.0.1","apiKey":"k"}',
            b'{"id":"qa-fuzz","name":"r","findRegex":"abc","replaceString":"def","disabled":false}',
            b'{"id":"qa-fuzz","name":"p","entries":[]}',
            b'{"id":"qa-fuzz","name":"kb","description":"d"}',
        ]
        fuzz_endpoints = [
            ("/api/v1/sessions/new", "POST"),
            ("/api/v1/providers/qa-fuzz", "PUT"),
            ("/api/v1/regex/qa-fuzz", "PUT"),
            ("/api/v1/presets/qa-fuzz", "PUT"),
            ("/api/v1/knowledge/bases/qa-fuzz", "PUT"),
        ]
        for i in range(target_json_cases):
            ep, method = fuzz_endpoints[i % len(fuzz_endpoints)]
            raw = _mutate_bytes(rng, rng.choice(seed_payloads))
            code, body = http_json(
                srv.base_url + ep,
                method=method,
                raw_body=raw,
                token=srv.token,
                headers={"Content-Type": "application/json"},
                timeout_s=5.0,
            )
            cases_executed += 1
            category_counts["json_mutated"] += 1
            status_hist[str(code)] += 1
            if code in {404, 405}:
                anomalies.append(
                    Anomaly(
                        id=f"T07_WRONG_ROUTE_{i}",
                        severity="fatal",
                        summary=f"Fuzz endpoint {method} {ep} returned HTTP {code} (route mismatch!)",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Update fuzz_endpoints in structured_fuzzer.py to match real routes in full_surface_registry.json.",
                        file_hint="tools/qa_runners/structured_fuzzer.py",
                    )
                )
            elif 200 <= code < 500:
                cases_passed += 1
            else:
                anomalies.append(
                    Anomaly(
                        id=f"T07_JSON_CRASH_{i}",
                        severity="fatal",
                        summary=f"Mutated JSON fuzz case #{i} on {method} {ep} caused HTTP {code}: {str(body)[:100]}",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Ensure Axum extractor and handler return 400/422 on malformed/deeply-nested/non-UTF8 bodies.",
                        file_hint="core-rs/crates/mio-server/",
                    )
                )

        # 2. Path traversal corpus against REAL `POST /api/v1/memory/write` with valid MemoryWriteDto envelope
        # First fire a POSITIVE CANARY proving our MemoryWriteDto schema reaches MemoryStore::write_file (never serde-bounced!)
        canary_code, canary_body = http_json(
            f"{srv.base_url}/api/v1/memory/write",
            method="POST",
            body={
                "scope": {"type": "GLOBAL", "id": ""},
                "category": "COMPREHENSIVE",
                "name": "qa_canary",
                "content": "canary ok",
            },
            token=srv.token,
            timeout_s=5.0,
        )
        memory_canary_ok = canary_code == 200 and isinstance(canary_body, dict) and canary_body.get("type") == "success"
        memory_rejected_count = 0
        cases_executed += 1
        status_hist[str(canary_code)] += 1
        if memory_canary_ok:
            cases_passed += 1
        else:
            anomalies.append(
                Anomaly(
                    id="T07_MEMORY_CANARY_FAILED",
                    severity="fatal",
                    summary=f"Positive MemoryWriteDto canary failed: HTTP {canary_code} body={str(canary_body)[:120]}",
                    repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                    remediation_hint="Align MemoryWriteDto fields (`scope: {type, id}`, `category`, `name`, `content`) with mio-model/src/knowledge.rs.",
                    file_hint="tools/qa_runners/structured_fuzzer.py",
                )
            )

        for idx, evil_path in enumerate(PATH_TRAVERSAL_CORPUS * (2 if fast_mode else 4)):
            code, body = http_json(
                f"{srv.base_url}/api/v1/memory/write",
                method="POST",
                body={
                    "scope": {"type": "GLOBAL", "id": ""},
                    "category": "COMPREHENSIVE",
                    "name": evil_path,
                    "content": "fuzz",
                },
                token=srv.token,
                timeout_s=5.0,
            )
            cases_executed += 1
            category_counts["path_traversal"] += 1
            status_hist[str(code)] += 1
            is_domain_rejected = code == 200 and isinstance(body, dict) and body.get("type") == "rejected"
            is_domain_success = code == 200 and isinstance(body, dict) and body.get("type") == "success"
            if code in {404, 405}:
                anomalies.append(
                    Anomaly(
                        id=f"T07_MEMORY_ROUTE_MISMATCH_{idx}",
                        severity="fatal",
                        summary=f"POST /api/v1/memory/write returned HTTP {code} (wrong route/method)",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Verify /api/v1/memory/write route signature in core-rs/crates/mio-server/src/routes/knowledge_memory.rs.",
                    )
                )
            elif is_domain_rejected or code in {400, 403, 422}:
                cases_passed += 1
                if is_domain_rejected:
                    memory_rejected_count += 1
            elif is_domain_success:
                anomalies.append(
                    Anomaly(
                        id=f"T07_PATH_TRAVERSAL_{idx}",
                        severity="fatal",
                        summary=f"Illegal memory name {evil_path!r} accepted with type=success on POST /api/v1/memory/write",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Validate memory file names through `validate_memory_file_name` rejecting `..`, slashes, colons, leading dots, NUL, and >128 chars.",
                        file_hint="core-rs/crates/mio-knowledge/src/validate.rs",
                    )
                )
            else:
                anomalies.append(
                    Anomaly(
                        id=f"T07_PATH_5XX_{idx}",
                        severity="high",
                        summary=f"Path payload {evil_path!r} caused HTTP {code}: {str(body)[:100]}",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Return MemoryWriteResult::Rejected or HTTP 400 on invalid path characters instead of 500.",
                    )
                )

        # 3. ReDoS pathological regex patterns against REAL `PUT /api/v1/regex/qa-redos`
        for idx, pat in enumerate(REDOS_PATTERNS * (3 if fast_mode else 6)):
            t_rx = time.perf_counter()
            code, body = http_json(
                f"{srv.base_url}/api/v1/regex/qa-redos",
                method="PUT",
                body={
                    "id": "qa-redos",
                    "name": f"redos-{idx}",
                    "findRegex": pat,
                    "replaceString": "x",
                    "disabled": False,
                    "placement": ["AI_OUTPUT"],
                    "scope": "GLOBAL",
                },
                token=srv.token,
                timeout_s=5.0,
            )
            elapsed_ms = round((time.perf_counter() - t_rx) * 1000.0, 2)
            max_redos_ms = max(max_redos_ms, elapsed_ms)
            cases_executed += 1
            category_counts["redos_regex"] += 1
            status_hist[str(code)] += 1
            if code in {404, 405}:
                anomalies.append(
                    Anomaly(
                        id=f"T07_REGEX_ROUTE_MISMATCH_{idx}",
                        severity="fatal",
                        summary=f"PUT /api/v1/regex/qa-redos returned HTTP {code}",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Check /api/v1/regex/{id} route in assets.rs.",
                    )
                )
            elif elapsed_ms < 2000.0 and 200 <= code < 500:
                cases_passed += 1
            else:
                anomalies.append(
                    Anomaly(
                        id=f"T07_REDOS_{idx}",
                        severity="high",
                        summary=f"Regex pattern {pat!r} took {elapsed_ms}ms or returned HTTP {code}",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Enforce `validate_regex_pattern` / fancy-regex backtrack limit to prevent ReDoS.",
                        file_hint="core-rs/crates/mio-prompt/src/regex_engine.rs",
                    )
                )

        # 4. Pathological Markdown / Macro payloads against REAL `PUT /api/v1/presets/qa-md`
        for idx, text in enumerate(MACRO_MD_CORPUS * (4 if fast_mode else 8)):
            noise = "".join(rng.choices(string.ascii_letters + string.digits, k=24))
            code, body = http_json(
                f"{srv.base_url}/api/v1/presets/qa-md",
                method="PUT",
                body={
                    "id": "qa-md",
                    "name": f"fuzz-md-{idx}",
                    "squashSystemMessages": False,
                    "entries": [
                        {
                            "entryIndex": 0,
                            "identifier": "main",
                            "name": "main",
                            "enabled": True,
                            "role": "system",
                            "content": text + noise,
                            "systemPrompt": True,
                            "marker": False,
                            "forbidOverrides": False,
                            "mounted": True,
                        }
                    ],
                },
                token=srv.token,
                timeout_s=5.0,
            )
            cases_executed += 1
            category_counts["macro_markdown"] += 1
            status_hist[str(code)] += 1
            if code in {404, 405}:
                anomalies.append(
                    Anomaly(
                        id=f"T07_PRESET_ROUTE_MISMATCH_{idx}",
                        severity="fatal",
                        summary=f"PUT /api/v1/presets/qa-md returned HTTP {code}",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Check /api/v1/presets/{id} route in assets.rs.",
                    )
                )
            elif 200 <= code < 500:
                cases_passed += 1
            else:
                anomalies.append(
                    Anomaly(
                        id=f"T07_MACRO_MD_{idx}",
                        severity="high",
                        summary=f"Macro/Markdown payload #{idx} returned HTTP {code}: {str(body)[:100]}",
                        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                        remediation_hint="Harden preset/macro ingestion to avoid panic or unbounded recursion.",
                    )
                )

        health_code, _ = http_json(f"{srv.base_url}/api/v1/info", token=srv.token)
        stderr_text = srv.read_stderr()
        panics = stderr_text.count("panicked at")
        if health_code != 200 or panics > 0:
            anomalies.append(
                Anomaly(
                    id="T07_SERVER_UNHEALTHY_AFTER_FUZZ",
                    severity="fatal",
                    summary=f"Server health={health_code}, panics={panics} after fuzz storm",
                    repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
                    remediation_hint="Inspect rust_stderr in full.log and fix panic or thread exhaustion.",
                )
            )

    status_404_405 = int(status_hist.get("404", 0)) + int(status_hist.get("405", 0))
    rep_path = out_dir / "fuzz_corpus_report.json"
    report = {
        "fuzz_cases": cases_executed,
        "cases_passed": cases_passed,
        "seed": rng_seed,
        "category_counts": category_counts,
        "status_histogram": dict(status_hist),
        "status_404_405_count": status_404_405,
        "memory_canary_ok": memory_canary_ok,
        "memory_rejected_count": memory_rejected_count,
        "max_redos_ms": max_redos_ms,
        "rust_panics": panics,
        "health_after_fuzz": health_code,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=7,
        track_slug="structured_fuzz",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=cases_executed,
        passed=cases_passed,
        failed=len(anomalies),
        seed=rng_seed,
        repro_command=f"python tools/qa_runners/run_track.py --track 7 --seed {rng_seed} --force",
        metrics=report,
        anomalies=anomalies[:25],
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2) + "\n\n=== RUST STDERR TAIL ===\n" + stderr_text[-1500:]
