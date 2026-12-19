#!/usr/bin/env python3
"""Shared protocol, context-budgeted output, host telemetry, and RAII process/server helpers for Mio QA v3."""

from __future__ import annotations

import dataclasses
import hashlib
import json
import os
import queue
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import psutil

REPO_ROOT = Path(__file__).resolve().parent.parent.parent
DEFAULT_STATE_DIR = REPO_ROOT / "out" / "qa_v3"
DEFAULT_MAX_STDOUT_LINES = 40

# 21 Tracks across 7 camps mapped into the 4 anti-bias quota buckets:
#   static_security (10%) | logic_core (55%) | resilience_mutation_soak (20%) | ui_perf (15%)
TRACK_CATALOG: list[dict[str, Any]] = [
    {
        "id": 1,
        "slug": "static_gc",
        "name": "White-Box Static, AST, Hygiene & Entropy GC",
        "camp": "viewpoint",
        "quota_bucket": "static_security",
        "tiers": ["T0", "T1", "T2", "T3"],
        "risk_tier": "R0",
        "module": "tools.qa_runners.static_gc_runner",
        "watch_paths": ["core-rs/", "core/", "feature/", "client/", "desktop/src/", "docs/", "tools/"],
    },
    {
        "id": 2,
        "slug": "blackbox_spec",
        "name": "Black-Box Dual-Platform Spec & Equivalence Journeys",
        "camp": "viewpoint",
        "quota_bucket": "ui_perf",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.blackbox_spec_runner",
        "watch_paths": ["desktop/src/", "feature/", "core-rs/crates/mio-server/"],
    },
    {
        "id": 3,
        "slug": "graybox_oracle",
        "name": "Gray-Box 3-Way Oracle (RequestBody x SQLite x stderr)",
        "camp": "viewpoint",
        "quota_bucket": "ui_perf",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.graybox_oracle",
        "watch_paths": ["core-rs/crates/mio-prompt/", "core-rs/crates/mio-kernel/", "core-rs/crates/mio-server/", "desktop/src/"],
    },
    {
        "id": 4,
        "slug": "contract_dirty",
        "name": "Contract & 4-State Dirty-Input Dynamic Route Prober",
        "camp": "logic_core",
        "quota_bucket": "logic_core",
        "tiers": ["T1", "T2", "T3"],
        "risk_tier": "R2",
        "module": "tools.qa_runners.contract_dirty_prober",
        "watch_paths": ["core-rs/crates/mio-model/", "core-rs/crates/mio-server/", "core/server/", "docs/specs/"],
    },
    {
        "id": 5,
        "slug": "property_based",
        "name": "3-Tier Property-Based Testing (Rust proptest + JVM kotest-property + TS fast-check)",
        "camp": "logic_core",
        "quota_bucket": "logic_core",
        "tiers": ["T1", "T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.property_runner",
        "watch_paths": ["core-rs/crates/", "core/", "desktop/src/"],
    },
    {
        "id": 6,
        "slug": "differential_dual_core",
        "name": "Rust vs JVM Dual-Core Differential Oracle",
        "camp": "logic_core",
        "quota_bucket": "logic_core",
        "tiers": ["T1", "T2", "T3"],
        "risk_tier": "R2",
        "module": "tools.qa_runners.differential_dual_core",
        "watch_paths": ["core-rs/crates/mio-server/", "core-rs/crates/mio-kernel/", "core/server/", "core/domain/", "core/repository/"],
    },
    {
        "id": 7,
        "slug": "structured_fuzz",
        "name": "Structured Fuzzing (JSON/SSE/Markdown/Macro/Regex/Path + cargo-fuzz targets)",
        "camp": "logic_core",
        "quota_bucket": "logic_core",
        "tiers": ["T1", "T2", "T3"],
        "risk_tier": "R2",
        "module": "tools.qa_runners.structured_fuzzer",
        "watch_paths": ["core-rs/crates/mio-prompt/", "core-rs/crates/mio-tools/", "core-rs/crates/mio-server/", "core-rs/crates/mio-llm/"],
    },
    {
        "id": 8,
        "slug": "concurrency_race",
        "name": "Concurrency & Race Stress (WAL/Cancel/Switch/Snapshot)",
        "camp": "logic_core",
        "quota_bucket": "logic_core",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.concurrency_race_runner",
        "watch_paths": ["core-rs/crates/mio-db/", "core-rs/crates/mio-session/", "core-rs/crates/mio-kernel/", "core-rs/crates/mio-agent/"],
    },
    {
        "id": 9,
        "slug": "metamorphic_oracle",
        "name": "Metamorphic Relation Oracle (8 Non-Deterministic Invariants)",
        "camp": "logic_core",
        "quota_bucket": "logic_core",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.metamorphic_oracle",
        "watch_paths": ["core-rs/crates/mio-knowledge/", "core-rs/crates/mio-prompt/", "core-rs/crates/mio-kernel/", "core/domain/"],
    },
    {
        "id": 10,
        "slug": "chaos_fault",
        "name": "Chaos & Fault Injection with RAII Zero-Leak Verification",
        "camp": "resilience",
        "quota_bucket": "resilience_mutation_soak",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.chaos_fault_runner",
        "watch_paths": ["core-rs/crates/mio-llm/", "core-rs/crates/mio-tools/", "core-rs/crates/mio-kernel/", "core-rs/crates/mio-server/"],
    },
    {
        "id": 11,
        "slug": "mutation_audit",
        "name": "Incremental Mutation Testing (cargo-mutants + PITest Kotlin + Stryker >=10.1.1)",
        "camp": "resilience",
        "quota_bucket": "resilience_mutation_soak",
        "tiers": ["T1", "T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.mutation_auditor",
        "watch_paths": ["core-rs/crates/", "core/domain/", "core/repository/", "core/kernel/", "desktop/src/"],
    },
    {
        "id": 12,
        "slug": "soak_leak",
        "name": "Soak & Resource Leak Monitor (RSS / Windows Handles / SQLite WAL Slope)",
        "camp": "resilience",
        "quota_bucket": "resilience_mutation_soak",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.soak_leak_monitor",
        "watch_paths": ["core-rs/crates/mio-db/", "core-rs/crates/mio-server/", "core-rs/crates/mio-kernel/", "core-rs/crates/mio-session/"],
    },
    {
        "id": 13,
        "slug": "a11y_semantics",
        "name": "Dynamic A11y (axe-core via Python Playwright) + Static DOM + Compose Semantics",
        "camp": "ui_perf",
        "quota_bucket": "ui_perf",
        "tiers": ["T2", "T3"],
        "risk_tier": "R0",
        "module": "tools.qa_runners.a11y_semantics_runner",
        "watch_paths": ["desktop/src/", "feature/", "client/"],
    },
    {
        "id": 14,
        "slug": "visual_golden",
        "name": "Visual & Golden Pixel Regression Gate",
        "camp": "ui_perf",
        "quota_bucket": "ui_perf",
        "tiers": ["T2", "T3"],
        "risk_tier": "R0",
        "module": "tools.qa_runners.visual_diff_gate",
        "watch_paths": ["desktop/src/", "client/designsystem/", "feature/chat/"],
    },
    {
        "id": 15,
        "slug": "layout_physics",
        "name": "Layout & Interaction Physics Matrix (Viewport / Double-Click / Keyboard / Robolectric)",
        "camp": "ui_perf",
        "quota_bucket": "ui_perf",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.layout_gesture_runner",
        "watch_paths": ["desktop/src/", "feature/", "client/"],
    },
    {
        "id": 16,
        "slug": "perf_profiler",
        "name": "Rendering & Hardware Perf Profiler (Desktop CDP + Android gfxinfo/Fallback + Rust RSS)",
        "camp": "ui_perf",
        "quota_bucket": "ui_perf",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.perf_profiler",
        "watch_paths": ["desktop/src/", "feature/chat/", "client/contentui/", "core-rs/crates/mio-server/"],
    },
    {
        "id": 17,
        "slug": "agent_eval",
        "name": "AI Agent Behavioral Evals (pass@k vs pass^k + Transcript & Outcome Grading)",
        "camp": "agent_eval",
        "quota_bucket": "logic_core",
        "tiers": ["T2", "T3"],
        "risk_tier": "R1",
        "module": "tools.qa_runners.agent_eval_runner",
        "watch_paths": ["core-rs/crates/mio-agent/", "core-rs/crates/mio-tools/", "core-rs/crates/mio-prompt/", "core-rs/crates/mio-kernel/"],
    },
    {
        "id": 18,
        "slug": "security_audit",
        "name": "Security, SAST, Supply-Chain CVE, Localhost & Secret Scanner",
        "camp": "security",
        "quota_bucket": "static_security",
        "tiers": ["T0", "T1", "T2", "T3"],
        "risk_tier": "R2",
        "module": "tools.qa_runners.security_audit_runner",
        "watch_paths": ["core-rs/", "core/", "desktop/", "tools/", "feature/", "platform/"],
    },
    {
        "id": 19,
        "slug": "git_forensics",
        "name": "Git History & Bugfix Forensics (Churn x Complexity, Fix Clusters, Coupling, Aged Debt)",
        "camp": "forensics",
        "quota_bucket": "static_security",
        "tiers": ["T2", "T3"],
        "risk_tier": "R0",
        "module": "tools.qa_runners.git_forensics_runner",
        "watch_paths": ["core-rs/", "core/", "feature/", "client/", "desktop/src/"],
    },
    {
        "id": 20,
        "slug": "doc_drift_forensics",
        "name": "Macro Doc-Gardening & Spec-vs-Code Drift Forensics (INDEX, Paths, MIO_* Envs, Quality Score)",
        "camp": "forensics",
        "quota_bucket": "static_security",
        "tiers": ["T1", "T2", "T3"],
        "risk_tier": "R0",
        "module": "tools.qa_runners.doc_drift_runner",
        "watch_paths": ["docs/", "AGENTS.md", "ARCHITECTURE.md", "core-rs/", "core/", "desktop/"],
    },
    {
        "id": 21,
        "slug": "db_migration_integrity",
        "name": "All-5 SQLite DB Migration Idempotency, Dual-Core Ping-Pong & Hard-Kill WAL Crash Recovery",
        "camp": "resilience",
        "quota_bucket": "resilience_mutation_soak",
        "tiers": ["T2", "T3"],
        "risk_tier": "R2",
        "module": "tools.qa_runners.db_migration_runner",
        "watch_paths": ["core-rs/crates/mio-db/", "core-rs/crates/mio-knowledge/", "core/database/", "core/repository/"],
    },
]

TRACK_BY_ID: dict[int, dict[str, Any]] = {t["id"]: t for t in TRACK_CATALOG}
TRACK_BY_SLUG: dict[str, dict[str, Any]] = {t["slug"]: t for t in TRACK_CATALOG}

QUOTA_TARGETS: dict[str, float] = {
    "static_security": 0.10,
    "logic_core": 0.55,
    "resilience_mutation_soak": 0.20,
    "ui_perf": 0.15,
}


@dataclasses.dataclass
class Anomaly:
    id: str
    severity: str  # fatal | high | medium | low
    summary: str
    repro_command: str
    remediation_hint: str
    file_hint: str = ""
    evidence_ref: str = ""

    def to_dict(self) -> dict[str, Any]:
        return dataclasses.asdict(self)


@dataclasses.dataclass
class RunnerResult:
    track_id: int
    track_slug: str
    scope: str
    tier: str
    fast_mode: bool
    status: str  # PASS | FAIL | FLAKY | INFRA_ERROR | SKIPPED_CLEAN
    exit_code: int  # 0=PASS/SKIPPED, 2=real defect FAIL, 1=infra error
    duration_s: float
    cases_executed: int
    passed: int
    failed: int
    repro_command: str
    metrics: dict[str, Any] = dataclasses.field(default_factory=dict)
    anomalies: list[Anomaly] = dataclasses.field(default_factory=list)
    evidence_files: list[str] = dataclasses.field(default_factory=list)
    full_log_path: str = ""
    seed: int | None = None
    git_head: str = ""
    git_tree_sha: str = ""
    host_load: dict[str, Any] = dataclasses.field(default_factory=dict)
    timestamp: str = ""
    schema_version: int = 3

    def to_dict(self) -> dict[str, Any]:
        d = dataclasses.asdict(self)
        d["anomalies"] = [a.to_dict() if isinstance(a, Anomaly) else a for a in self.anomalies]
        return d


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def sample_host_load() -> dict[str, Any]:
    """Capture host CPU & memory load (Anthropic infrastructure-noise telemetry)."""
    vm = psutil.virtual_memory()
    return {
        "cpu_percent": round(psutil.cpu_percent(interval=0.1), 1),
        "ram_used_percent": round(vm.percent, 1),
        "available_ram_mb": round(vm.available / (1024 * 1024), 1),
        "logical_cpus": psutil.cpu_count(logical=True) or 1,
    }


def wait_for_quiet_host(
    max_wait_s: float = 15.0,
    cpu_cap: float = 85.0,
    min_ram_mb: float = 1024.0,
) -> tuple[dict[str, Any], bool]:
    """Anthropic infra-noise guard: wait briefly for noisy host contention to settle before timing-sensitive tracks."""
    deadline = time.perf_counter() + max_wait_s
    load = sample_host_load()
    while time.perf_counter() < deadline:
        if load["cpu_percent"] <= cpu_cap and load["available_ram_mb"] >= min_ram_mb:
            return load, False
        time.sleep(1.5)
        load = sample_host_load()
    tainted = (load["cpu_percent"] > cpu_cap) or (load["available_ram_mb"] < min_ram_mb)
    return load, tainted


def run_git(args: list[str], cwd: Path = REPO_ROOT) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=str(cwd),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return proc.stdout.strip()


def git_head_sha(cwd: Path = REPO_ROOT) -> str:
    return run_git(["rev-parse", "HEAD"], cwd) or "UNKNOWN"


def git_tree_sha(cwd: Path = REPO_ROOT) -> str:
    """Compute a workspace-sensitive tree fingerprint (HEAD tree + dirty diff hash)."""
    head_tree = run_git(["rev-parse", "HEAD^{tree}"], cwd) or "NO_TREE"
    status = run_git(["status", "--porcelain"], cwd)
    if not status:
        return head_tree
    diff = run_git(["diff", "HEAD"], cwd)
    h = hashlib.sha256((head_tree + "\n" + status + "\n" + diff).encode("utf-8", errors="replace")).hexdigest()[:16]
    return f"{head_tree[:12]}-dirty-{h}"


def git_changed_files(since_sha: str | None = None, cwd: Path = REPO_ROOT) -> list[str]:
    files: set[str] = set()
    if since_sha and since_sha != "UNKNOWN":
        out = run_git(["diff", "--name-only", f"{since_sha}..HEAD"], cwd)
        files.update(line.strip().replace("\\", "/") for line in out.splitlines() if line.strip())
    porcelain = run_git(["status", "--porcelain"], cwd)
    for line in porcelain.splitlines():
        if len(line) > 3:
            files.add(line[3:].strip().replace("\\", "/"))
    return sorted(files)


def write_json_atomic(path: Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + f".tmp.{os.getpid()}")
    tmp.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def append_jsonl(path: Path, record: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a", encoding="utf-8") as f:
        f.write(json.dumps(record, ensure_ascii=False) + "\n")


def save_result_and_log(result: RunnerResult, out_dir: Path, full_log: str) -> Path:
    """Persist result.json + sidecar full.log cleanly."""
    out_dir.mkdir(parents=True, exist_ok=True)
    log_path = out_dir / "full.log"
    log_path.write_text(full_log, encoding="utf-8", errors="replace")
    result.full_log_path = str(log_path.resolve())
    if not result.git_head:
        result.git_head = git_head_sha()
    if not result.git_tree_sha:
        result.git_tree_sha = git_tree_sha()
    if not result.host_load:
        result.host_load = sample_host_load()
    if not result.timestamp:
        result.timestamp = utc_now_iso()
    res_path = out_dir / "result.json"
    write_json_atomic(res_path, result.to_dict())
    return res_path


def format_budgeted_summary(result: RunnerResult, max_lines: int = DEFAULT_MAX_STDOUT_LINES) -> str:
    """G4 Context-Budgeted Output: strictly <= max_lines compact summary for LLM consumption."""
    lines = [
        f"[QA-v3 Track {result.track_id:02d}:{result.track_slug}] status={result.status} exit={result.exit_code} "
        f"scope={result.scope} tier={result.tier} fast={result.fast_mode} dur={result.duration_s:.2f}s",
        f"cases={result.cases_executed} passed={result.passed} failed={result.failed} seed={result.seed} "
        f"head={result.git_head[:10]} tree={result.git_tree_sha[:16]}",
        f"host_load={json.dumps(result.host_load, ensure_ascii=False)}",
        f"repro={result.repro_command}",
        f"full_log={result.full_log_path}",
    ]
    compact_metrics = json.dumps(result.metrics, ensure_ascii=False)
    if len(compact_metrics) > 220:
        compact_metrics = compact_metrics[:217] + "..."
    lines.append(f"metrics={compact_metrics}")
    lines.append(f"evidence_count={len(result.evidence_files)} anomalies={len(result.anomalies)}")
    for idx, anomaly in enumerate(result.anomalies[:8], 1):
        a = anomaly if isinstance(anomaly, dict) else anomaly.to_dict()
        lines.append(f"  !#{idx} [{a['severity']}] {a['id']}: {a['summary'][:120]}")
        lines.append(f"      repro: {a['repro_command'][:140]}")
        lines.append(f"      hint:  {a['remediation_hint'][:140]}")
    if len(result.anomalies) > 8:
        lines.append(f"  ... (+{len(result.anomalies) - 8} more anomalies in result.json)")
    if len(lines) > max_lines:
        lines = lines[: max_lines - 1] + [f"... (truncated to {max_lines} lines; inspect result.json)"]
    return "\n".join(lines)


def kill_process_tree(pid: int, timeout_s: float = 8.0) -> None:
    """Forcefully terminate a process and all descendants on Windows/POSIX and wait for release."""
    try:
        parent = psutil.Process(pid)
    except psutil.NoSuchProcess:
        return
    children = parent.children(recursive=True)
    targets = children + [parent]
    if os.name == "nt":
        subprocess.run(
            ["taskkill", "/F", "/T", "/PID", str(pid)],
            capture_output=True,
            check=False,
        )
    for proc in targets:
        try:
            proc.terminate()
        except psutil.NoSuchProcess:
            pass
    _, alive = psutil.wait_procs(targets, timeout=timeout_s)
    for proc in alive:
        try:
            proc.kill()
        except psutil.NoSuchProcess:
            pass
    psutil.wait_procs(alive, timeout=3.0)


def rmtree_windows_safe(path: Path, retries: int = 12, delay_s: float = 0.25) -> bool:
    """Wait for Windows SQLite WAL/SHM handle release before deleting temporary directories."""
    if not path.exists():
        return True
    for _ in range(retries):
        try:
            shutil.rmtree(path)
            return True
        except OSError:
            time.sleep(delay_s)
    return not path.exists()


def reap_orphan_qa_processes(marker: str = "mio_qa_v3_", exclude_pids: set[int] | None = None) -> int:
    """Reap any leaked temporary mio-server-rs / mio-server processes tagged with our QA marker."""
    excluded = exclude_pids or set()
    reaped = 0
    for proc in psutil.process_iter(["pid", "name", "cmdline"]):
        try:
            pid = proc.info["pid"]
            if pid in excluded or pid == os.getpid():
                continue
            cmdline = " ".join(proc.info.get("cmdline") or [])
            if marker in cmdline:
                kill_process_tree(pid, timeout_s=4.0)
                reaped += 1
        except (psutil.NoSuchProcess, psutil.AccessDenied):
            continue
    return reaped


def find_rust_server_binary(auto_build: bool = True) -> Path:
    """Locate the freshest compiled mio-server-rs binary, building debug if absent."""
    candidates: list[Path] = []
    cargo_target = os.environ.get("CARGO_TARGET_DIR")
    if cargo_target:
        candidates.extend([
            Path(cargo_target) / "debug" / "mio-server-rs.exe",
            Path(cargo_target) / "release" / "mio-server-rs.exe",
        ])
    candidates.extend([
        Path(r"D:\CodeCache\target\debug\mio-server-rs.exe"),
        Path(r"D:\CodeCache\target\release\mio-server-rs.exe"),
        REPO_ROOT / "core-rs" / "target" / "debug" / "mio-server-rs.exe",
        REPO_ROOT / "core-rs" / "target" / "release" / "mio-server-rs.exe",
    ])
    existing = [p for p in candidates if p.is_file()]
    if existing:
        existing.sort(key=lambda p: p.stat().st_mtime, reverse=True)
        return existing[0]
    if not auto_build:
        raise FileNotFoundError("mio-server-rs.exe not found; build with `cargo build -p mio-server --bin mio-server-rs`")
    proc = subprocess.run(
        ["cargo", "build", "-p", "mio-server", "--bin", "mio-server-rs"],
        cwd=str(REPO_ROOT / "core-rs"),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"Failed to build mio-server-rs:\n{proc.stderr[-2000:]}")
    return find_rust_server_binary(auto_build=False)


def find_jvm_server_launcher(auto_build: bool = True) -> Path:
    """Locate `:server:installDist` standalone launcher, building once if missing."""
    bat = REPO_ROOT / "server" / "build" / "install" / "mio-server" / "bin" / "mio-server.bat"
    if bat.is_file():
        return bat
    if not auto_build:
        raise FileNotFoundError("JVM mio-server.bat not found; build with `./gradlew :server:installDist`")
    gradlew = REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    proc = subprocess.run(
        [str(gradlew), ":server:installDist", "--console=plain"],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode != 0 or not bat.is_file():
        raise RuntimeError(f"Failed to build JVM server installDist:\n{proc.stdout[-1500:]}\n{proc.stderr[-1500:]}")
    return bat


class ManagedServer:
    """RAII isolated Mio server (Rust or JVM) on ephemeral --port 0 with strict Windows teardown."""

    def __init__(
        self,
        kind: str,  # "rust" | "jvm"
        token: str = "qa-v3-token",
        data_dir: Path | None = None,
        web_dir: Path | None = None,
        enable_tool_harness: bool = True,
        extra_env: dict[str, str] | None = None,
        timeout_s: float = 30.0,
    ) -> None:
        self.kind = kind
        self.token = token
        self._owns_dir = data_dir is None
        self.data_dir = data_dir or Path(tempfile.mkdtemp(prefix=f"mio_qa_v3_{kind}_"))
        self.web_dir = web_dir
        self.enable_tool_harness = enable_tool_harness
        self.extra_env = extra_env or {}
        self.timeout_s = timeout_s
        self.proc: subprocess.Popen[str] | None = None
        self.base_url: str = ""
        self.port: int = 0
        self.startup_ms: float = 0.0
        self.stderr_path: Path = self.data_dir / f"{kind}_stderr.log"
        self.stdout_path: Path = self.data_dir / f"{kind}_stdout.log"
        self._stderr_fh = None

    def __enter__(self) -> "ManagedServer":
        t0 = time.perf_counter()
        self.data_dir.mkdir(parents=True, exist_ok=True)
        env = os.environ.copy()
        env["MIO_HIDE_LOCK_PROFILE"] = "1"
        if self.enable_tool_harness:
            env["MIO_ENABLE_TOOL_HARNESS"] = "1"
        env.update(self.extra_env)

        if self.kind == "rust":
            exe = find_rust_server_binary(auto_build=True)
            cmd = [
                str(exe),
                "--host", "127.0.0.1",
                "--port", "0",
                "--data-dir", str(self.data_dir),
                "--token", self.token,
                "--name", f"mio_qa_v3_rust_{os.getpid()}",
            ]
            if self.web_dir is not None:
                cmd.extend(["--web-dir", str(self.web_dir)])
            else:
                cmd.append("--ready-json")
        elif self.kind == "jvm":
            launcher = find_jvm_server_launcher(auto_build=True)
            env["MIO_AUTO_RUNTIME"] = "0"
            cmd = [
                str(launcher),
                "--host", "127.0.0.1",
                "--port", "0",
                "--data-dir", str(self.data_dir),
                "--token", self.token,
                "--name", f"mio_qa_v3_jvm_{os.getpid()}",
                "--no-auto-runtime",
            ]
        else:
            raise ValueError(f"Unsupported server kind: {self.kind}")

        self._stderr_fh = self.stderr_path.open("w", encoding="utf-8", errors="replace")
        creation_flags = subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
        self.proc = subprocess.Popen(
            cmd,
            cwd=str(REPO_ROOT),
            stdout=subprocess.PIPE,
            stderr=self._stderr_fh,
            text=True,
            encoding="utf-8",
            errors="replace",
            env=env,
            creationflags=creation_flags,
        )

        deadline = time.perf_counter() + self.timeout_s
        captured: list[str] = []
        assert self.proc.stdout is not None
        line_q: queue.Queue[str | None] = queue.Queue()

        def _pump_stdout(stream: Any) -> None:
            try:
                for raw_line in iter(stream.readline, ""):
                    line_q.put(raw_line)
            finally:
                line_q.put(None)

        threading.Thread(target=_pump_stdout, args=(self.proc.stdout,), daemon=True).start()
        while time.perf_counter() < deadline:
            remaining = max(0.05, deadline - time.perf_counter())
            try:
                line = line_q.get(timeout=min(0.25, remaining))
            except queue.Empty:
                if self.proc.poll() is not None:
                    break
                continue
            if line is None:
                break
            captured.append(line)
            if line.startswith("MIO_READY "):
                payload = json.loads(line[len("MIO_READY ") :].strip())
                self.base_url = str(payload["baseUrl"]).rstrip("/")
                self.port = int(payload["port"])
                break
            m = re.search(r"listening on (https?://[^\s]+)", line)
            if m:
                self.base_url = m.group(1).rstrip("/")
                m_port = re.search(r":(\d+)$", self.base_url)
                self.port = int(m_port.group(1)) if m_port else 0
                break
        self.stdout_path.write_text("".join(captured), encoding="utf-8", errors="replace")
        if not self.base_url:
            err = self.read_stderr()
            self.close()
            raise RuntimeError(f"ManagedServer({self.kind}) failed to start within {self.timeout_s}s.\nstderr:\n{err[-2000:]}")

        # Verify /api/v1/info responds cleanly; fail loudly if unready
        wait_deadline = time.perf_counter() + 10.0
        ready_ok = False
        while time.perf_counter() < wait_deadline:
            code, _ = http_json(self.base_url + "/api/v1/info", token=self.token, timeout_s=2.0)
            if code == 200:
                ready_ok = True
                break
            time.sleep(0.1)
        if not ready_ok:
            err = self.read_stderr()
            self.close()
            raise RuntimeError(f"ManagedServer({self.kind}) bound {self.base_url} but /api/v1/info never returned 200.\nstderr:\n{err[-2000:]}")
        self.startup_ms = round((time.perf_counter() - t0) * 1000.0, 2)
        return self

    def read_stderr(self) -> str:
        if self._stderr_fh:
            try:
                self._stderr_fh.flush()
            except Exception:
                pass
        if self.stderr_path.is_file():
            return self.stderr_path.read_text(encoding="utf-8", errors="replace")
        return ""

    def close(self) -> None:
        if self.proc is not None:
            kill_process_tree(self.proc.pid)
            self.proc = None
        if self._stderr_fh is not None:
            try:
                self._stderr_fh.close()
            except Exception:
                pass
            self._stderr_fh = None
        if self._owns_dir and self.data_dir.exists():
            rmtree_windows_safe(self.data_dir)

    def __exit__(self, exc_type, exc, tb) -> None:
        self.close()


def http_json(
    url: str,
    method: str = "GET",
    body: Any = None,
    raw_body: bytes | None = None,
    token: str | None = None,
    headers: dict[str, str] | None = None,
    timeout_s: float = 10.0,
) -> tuple[int, Any]:
    """Perform an HTTP request returning (status_code, parsed_json_or_text). Never raises on 4xx/5xx."""
    req_headers: dict[str, str] = {"Accept": "application/json"}
    if token:
        req_headers["Authorization"] = f"Bearer {token}"
    if headers:
        req_headers.update(headers)
    data: bytes | None = raw_body
    if data is None and body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        req_headers.setdefault("Content-Type", "application/json")
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method.upper())
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=timeout_s) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            try:
                return resp.status, json.loads(raw) if raw.strip() else {}
            except json.JSONDecodeError:
                return resp.status, raw
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace") if e.fp else ""
        try:
            return e.code, json.loads(raw) if raw.strip() else {}
        except json.JSONDecodeError:
            return e.code, raw
    except Exception as e:
        return 0, f"CONNECTION_ERROR: {e}"
