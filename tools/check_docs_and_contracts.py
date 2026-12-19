#!/usr/bin/env python3
"""Deterministic docGate + contractGate + fullSurfaceGate + astGate + hygieneGate for Mio.

Usage:
    python tools/check_docs_and_contracts.py                 # run all 5 gates
    python tools/check_docs_and_contracts.py --docs          # docGate only
    python tools/check_docs_and_contracts.py --contracts     # contractGate + fullSurfaceGate
    python tools/check_docs_and_contracts.py --full-surface  # fullSurfaceGate only
    python tools/check_docs_and_contracts.py --ast           # astGate only
    python tools/check_docs_and_contracts.py --hygiene       # hygieneGate + astGate
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

from ast_gate import run_ast_gate
from full_contract_coverage_gate import verify_full_surface
from hygiene_gate import run_hygiene_gate
from schema_contract_gate import verify_core_dto_fields, verify_sqlite_column_golden

ROOT = Path(__file__).resolve().parent.parent
CODEGEN_DIR = ROOT / "tools" / "codegen"
if str(CODEGEN_DIR) not in sys.path:
    sys.path.insert(0, str(CODEGEN_DIR))

from generate_provider_catalog import verify_provider_catalog  # noqa: E402
DOCS = ROOT / "docs"
ALLOWED_DOCS_TOP = {
    "README.md",
    "INDEX.json",
    "QUALITY_SCORE.md",
    "architecture",
    "specs",
    "adr",
    "guides",
    "plans",
    "exec-plans",
}
CANONICAL_SECTIONS = ("architecture", "specs", "guides")
HEADER_RE = re.compile(
    r"^>\s*\*\*状态\*\*：CANONICAL\s*·\s*\*\*最后核对\*\*：\d{4}-\d{2}-\d{2}\s*·\s*\*\*覆盖范围\*\*：.+$"
)
MD_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")


def strip_fenced_code(text: str) -> str:
    out: list[str] = []
    in_fence = False
    for line in text.splitlines():
        if line.lstrip().startswith("```"):
            in_fence = not in_fence
            continue
        if not in_fence:
            out.append(line)
    return "\n".join(out)


def extract_links(md_path: Path) -> list[str]:
    text = strip_fenced_code(md_path.read_text(encoding="utf-8"))
    links: list[str] = []
    for raw in MD_LINK_RE.findall(text):
        target = raw.strip().split()[0].strip("<>")
        if not target or target.startswith(("#", "http://", "https://", "mailto:")):
            continue
        links.append(target.split("#", 1)[0])
    return [l for l in links if l]


def run_doc_gate() -> list[str]:
    errors: list[str] = []

    if (ROOT / "design").exists():
        errors.append("docGate: 旧目录 `design/` 不允许复辟，请全部收口到根目录 `docs/`")

    claude_md = ROOT / "CLAUDE.md"
    if not claude_md.is_file():
        errors.append("docGate: 缺少根 `CLAUDE.md`")
    else:
        line_count = len(claude_md.read_text(encoding="utf-8").splitlines())
        if line_count > 150:
            errors.append(f"docGate: `CLAUDE.md` 超过 150 行上限（当前 {line_count} 行）")

    if not DOCS.is_dir():
        errors.append("docGate: 缺少根目录 `docs/`")
        return errors

    for entry in DOCS.iterdir():
        if entry.name not in ALLOWED_DOCS_TOP:
            errors.append(f"docGate: `docs/` 顶层出现未登记条目 `{entry.name}`")

    index_file = DOCS / "INDEX.json"
    readme_file = DOCS / "README.md"
    if not index_file.is_file() or not readme_file.is_file():
        errors.append("docGate: 缺少 `docs/INDEX.json` 或 `docs/README.md`")
        return errors

    index_data = json.loads(index_file.read_text(encoding="utf-8"))
    indexed_paths: set[str] = set()
    for item in index_data.get("canonicalDocs", []):
        rel = item["path"]
        indexed_paths.add(rel)
        if not (ROOT / rel).is_file():
            errors.append(f"docGate: `docs/INDEX.json` 登记了不存在的文档 `{rel}`")
        for prefix in item.get("codePrefixes", []):
            if not (ROOT / prefix).exists():
                errors.append(
                    f"docGate: `docs/INDEX.json` 中 `{rel}` 的代码锚点不存在：`{prefix}`"
                )

    readme_links = {
        (readme_file.parent / t).resolve() for t in extract_links(readme_file)
    }

    canonical_files: set[str] = set()
    for sec in CANONICAL_SECTIONS:
        sec_dir = DOCS / sec
        if not sec_dir.is_dir():
            errors.append(f"docGate: 缺少权威目录 `docs/{sec}/`")
            continue
        for md in sorted(sec_dir.glob("*.md")):
            rel = md.relative_to(ROOT).as_posix()
            canonical_files.add(rel)
            top_lines = md.read_text(encoding="utf-8").splitlines()[:6]
            if not any(HEADER_RE.match(line.strip()) for line in top_lines):
                errors.append(f"docGate: `{rel}` 缺少标准权威头部元数据")
            if rel not in indexed_paths:
                errors.append(f"docGate: `{rel}` 未登记到 `docs/INDEX.json`")
            if md.resolve() not in readme_links:
                errors.append(f"docGate: `{rel}` 未在 `docs/README.md` 中索引")

    for extra in sorted(indexed_paths - canonical_files):
        errors.append(f"docGate: `docs/INDEX.json` 包含非权威目录路径 `{extra}`")

    adr_dir = DOCS / "adr"
    adr_readme = adr_dir / "README.md"
    if adr_readme.is_file():
        adr_links = {(adr_dir / t).resolve() for t in extract_links(adr_readme)}
        for adr in sorted(adr_dir.glob("*.md")):
            if adr.name == "README.md":
                continue
            if adr.resolve() not in adr_links:
                errors.append(f"docGate: ADR `{adr.name}` 未在 `docs/adr/README.md` 索引")

    # Verify zero broken relative links across root docs & docs/**/*.md
    md_files = [
        p
        for p in [ROOT / "CLAUDE.md", ROOT / "ARCHITECTURE.md", ROOT / "CHANGELOG.md"]
        if p.is_file()
    ] + sorted(DOCS.rglob("*.md"))
    for md in md_files:
        for target in extract_links(md):
            resolved = (md.parent / target).resolve()
            if not resolved.exists():
                rel_md = md.relative_to(ROOT).as_posix()
                errors.append(f"docGate: `{rel_md}` 存在断链 `{target}`")

    return errors


def extract_block(text: str, marker: str) -> str:
    idx = text.find(marker)
    if idx < 0:
        return ""
    start = text.find("{", idx)
    if start < 0:
        return ""
    depth = 0
    for i in range(start, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return text[start : i + 1]
    return ""


def compare_sets(
    label: str, expected: set[str], actual: set[str], errors: list[str]
) -> None:
    missing = sorted(expected - actual)
    extra = sorted(actual - expected)
    if missing or extra:
        errors.append(
            f"contractGate: {label} 不一致 — 缺失={missing}, 多余={extra}"
        )


def run_contract_gate() -> list[str]:
    errors: list[str] = []
    contract_file = DOCS / "specs" / "contracts.json"
    if not contract_file.is_file():
        return ["contractGate: 缺少 `docs/specs/contracts.json`"]

    spec = json.loads(contract_file.read_text(encoding="utf-8"))
    exp_core = set(spec["nodeCapabilities"]["core"])
    exp_plat = set(spec["nodeCapabilities"]["platform"])
    exp_all_caps = exp_core | exp_plat
    exp_scopes = set(spec["invalidateScopes"])
    exp_errs = set(spec["errorCodes"])
    exp_backends = set(spec["wireEnums"]["sandboxBackend"])
    exp_terminals = set(spec["wireEnums"]["terminalKind"])

    # 1. Rust: core-rs/crates/mio-model/src/protocol.rs
    rs_proto = (ROOT / "core-rs/crates/mio-model/src/protocol.rs").read_text(
        encoding="utf-8"
    )
    rs_caps = set(
        re.findall(r'pub const [A-Z0-9_]+:\s*&str\s*=\s*"([^"]+)";', extract_block(rs_proto, "pub mod capabilities"))
    )
    rs_scopes = set(
        re.findall(r'pub const [A-Z0-9_]+:\s*&str\s*=\s*"([^"]+)";', extract_block(rs_proto, "pub mod invalidate_scopes"))
    )
    rs_errs = set(
        re.findall(r'pub const [A-Z0-9_]+:\s*&str\s*=\s*"([^"]+)";', extract_block(rs_proto, "pub mod error_codes"))
    )
    rs_terms = set(
        re.findall(r'pub const [A-Z0-9_]+:\s*&str\s*=\s*"([^"]+)";', extract_block(rs_proto, "pub mod terminal_kind"))
    )
    compare_sets("Rust capabilities", exp_all_caps, rs_caps, errors)
    compare_sets("Rust invalidate_scopes", exp_scopes, rs_scopes, errors)
    compare_sets("Rust error_codes", exp_errs, rs_errs, errors)
    compare_sets("Rust terminal_kind", exp_terminals, rs_terms, errors)

    # 2. Kotlin/JVM: ServerProtocol.kt & ServerEvents.kt
    kt_proto = (
        ROOT
        / "core/server-api/src/main/java/com/mine/mio/core/server/api/ServerProtocol.kt"
    ).read_text(encoding="utf-8")
    kt_events = (
        ROOT
        / "core/server-api/src/main/java/com/mine/mio/core/server/api/ServerEvents.kt"
    ).read_text(encoding="utf-8")
    kt_caps = set(
        re.findall(r'const val [A-Z0-9_]+\s*=\s*"([^"]+)"', extract_block(kt_proto, "object ServerCapabilities"))
    )
    kt_errs = set(
        re.findall(r'const val [A-Z0-9_]+\s*=\s*"([^"]+)"', extract_block(kt_proto, "object ApiErrorCodes"))
    )
    kt_scopes = set(
        re.findall(r'const val [A-Z0-9_]+\s*=\s*"([^"]+)"', extract_block(kt_events, "object InvalidateScopes"))
    )
    compare_sets("Kotlin ServerCapabilities", exp_all_caps, kt_caps, errors)
    compare_sets("Kotlin ApiErrorCodes", exp_errs, kt_errs, errors)
    compare_sets("Kotlin InvalidateScopes", exp_scopes, kt_scopes, errors)

    # 3. Desktop TS: desktop/src/api/capabilities.ts
    ts_caps_txt = (ROOT / "desktop/src/api/capabilities.ts").read_text(encoding="utf-8")
    m_core = re.search(r"export type CoreNodeCapability\s*=([^;]+);", ts_caps_txt, re.S)
    m_plat = re.search(
        r"export type PlatformNodeCapability\s*=([^;]+);", ts_caps_txt, re.S
    )
    ts_core = set(re.findall(r'"([^"]+)"', m_core.group(1))) if m_core else set()
    ts_plat = set(re.findall(r'"([^"]+)"', m_plat.group(1))) if m_plat else set()
    ts_list = set(
        re.findall(r'\{\s*id:\s*"([^"]+)",\s*group:', ts_caps_txt)
    )
    ts_backends = set(
        re.findall(
            r'"([^"]+)":\s*"',
            extract_block(ts_caps_txt, "const SANDBOX_BACKEND_LABELS"),
        )
    )
    compare_sets("Desktop CoreNodeCapability", exp_core, ts_core, errors)
    compare_sets("Desktop PlatformNodeCapability", exp_plat, ts_plat, errors)
    compare_sets("Desktop NODE_CAPABILITY_LIST", exp_all_caps, ts_list, errors)
    compare_sets("Desktop SANDBOX_BACKEND_LABELS", exp_backends, ts_backends, errors)

    # 4. Rust background job state lowercase guard
    rs_proc = (ROOT / "core-rs/crates/mio-tools/src/process.rs").read_text(
        encoding="utf-8"
    )
    snap_fn = extract_block(rs_proc, "pub fn snapshot_jobs")
    found_states = set(
        re.findall(r'"(running|finished|failed|cancelled|RUNNING|COMPLETED|FAILED|CANCELLED)"', snap_fn)
    )
    compare_sets(
        "Rust snapshot_jobs backgroundJobState",
        set(spec["wireEnums"]["backgroundJobState"]),
        found_states,
        errors,
    )

    # 5. Single-source agentLimits constants across Rust / JVM / Desktop
    _verify_agent_limits(spec.get("agentLimits", {}), errors)

    # 6. Core SQLite table parity across Rust DDL and Kotlin Room @Entity
    _verify_sqlite_tables(spec.get("sqliteTables", {}), errors)

    # 7. Core DTO field-level parity (99 fields) & SQLite column-level golden parity (238 columns)
    verify_core_dto_fields(ROOT, spec.get("coreDtoFields", {}), errors)
    verify_sqlite_column_golden(ROOT, errors)

    return errors


def _parse_int_expr(expr: str) -> int | None:
    cleaned = expr.strip().replace("_", "").rstrip("LlUu")
    if re.fullmatch(r"\d+", cleaned):
        return int(cleaned)
    m = re.fullmatch(r"(\d+)\s*\*\s*(\d+)", cleaned)
    if m:
        return int(m.group(1)) * int(m.group(2))
    return None


def _assert_const(
    label: str,
    rel_path: str,
    pattern: str,
    expected: int,
    errors: list[str],
) -> None:
    path = ROOT / rel_path
    if not path.is_file():
        errors.append(f"contractGate: 限值锚点文件缺失 `{rel_path}` ({label})")
        return
    txt = path.read_text(encoding="utf-8")
    m = re.search(pattern, txt)
    if not m:
        errors.append(f"contractGate: `{rel_path}` 未找到限值定义 `{label}`")
        return
    actual = _parse_int_expr(m.group(1))
    if actual != expected:
        errors.append(
            f"contractGate: 限值漂移 `{label}` ({rel_path}) — 期望 {expected}，实际 {actual}"
        )


def _verify_agent_limits(limits: dict[str, int], errors: list[str]) -> None:
    if not limits:
        errors.append("contractGate: `docs/specs/contracts.json` 缺少 `agentLimits` 段")
        return
    checks = [
        ("Rust DEFAULT_CONTEXT_WINDOW_TOKENS", "core-rs/crates/mio-prompt/src/compression.rs", r"DEFAULT_CONTEXT_WINDOW_TOKENS:\s*i32\s*=\s*([0-9_]+)", limits["defaultContextWindowTokens"]),
        ("Kotlin DEFAULT_CONTEXT_TOKENS", "core/model/src/main/java/com/mine/mio/core/model/ModelInfo.kt", r"const val DEFAULT_CONTEXT_TOKENS\s*=\s*([0-9_]+)", limits["defaultContextWindowTokens"]),
        ("Desktop DEFAULT_CONTEXT_WINDOW_TOKENS", "desktop/src/api/capabilities.ts", r"export const DEFAULT_CONTEXT_WINDOW_TOKENS\s*=\s*([0-9_]+)", limits["defaultContextWindowTokens"]),
        ("Rust compressor defaultPrecompactPercent", "core-rs/crates/mio-kernel/src/compressor.rs", r'compressPrecompactPercent",\s*([0-9_]+)\)', limits["defaultPrecompactPercent"]),
        ("Rust sessions_db defaultPrecompactPercent", "core-rs/crates/mio-db/src/sessions_db.rs", r'"compressPrecompactPercent":\s*([0-9_]+)', limits["defaultPrecompactPercent"]),
        ("Rust runner/target defaultPrecompactPercent", "core-rs/crates/mio-kernel/src/runner/target.rs", r'compressPrecompactPercent"[\s\S]{0,80}?\.unwrap_or\(([0-9_]+)\)', limits["defaultPrecompactPercent"]),
        ("Kotlin DEFAULT_COMPRESS_PRECOMPACT_PERCENT", "core/model/src/main/java/com/mine/mio/core/model/Assistant.kt", r"const val DEFAULT_COMPRESS_PRECOMPACT_PERCENT\s*=\s*([0-9_]+)", limits["defaultPrecompactPercent"]),
        ("Desktop GlobalConfig precompact default", "desktop/src/features/settings/GlobalConfigSection.tsx", r"compressPrecompactPercent\s*\?\?\s*([0-9_]+)", limits["defaultPrecompactPercent"]),
        ("Desktop SessionCompressTab precompact default", "desktop/src/features/chat/composer/sessionConfig/SessionCompressTab.tsx", r"compressPrecompactPercent\s*\?\?\s*([0-9_]+)", limits["defaultPrecompactPercent"]),
        ("Rust compressor defaultTriggerPercent", "core-rs/crates/mio-kernel/src/compressor.rs", r'compressTriggerPercent",\s*([0-9_]+)\)', limits["defaultTriggerPercent"]),
        ("Rust sessions_db defaultTriggerPercent", "core-rs/crates/mio-db/src/sessions_db.rs", r'"compressTriggerPercent":\s*([0-9_]+)', limits["defaultTriggerPercent"]),
        ("Rust runner/target defaultTriggerPercent", "core-rs/crates/mio-kernel/src/runner/target.rs", r'compressTriggerPercent"[\s\S]{0,80}?\.unwrap_or\(([0-9_]+)\)', limits["defaultTriggerPercent"]),
        ("Rust runner/ports defaultTriggerPercent", "core-rs/crates/mio-kernel/src/runner/ports.rs", r'compressTriggerPercent"[\s\S]{0,80}?\.unwrap_or\(([0-9_]+)\)', limits["defaultTriggerPercent"]),
        ("Kotlin DEFAULT_COMPRESS_TRIGGER_PERCENT", "core/model/src/main/java/com/mine/mio/core/model/Assistant.kt", r"const val DEFAULT_COMPRESS_TRIGGER_PERCENT\s*=\s*([0-9_]+)", limits["defaultTriggerPercent"]),
        ("Desktop GlobalConfig trigger default", "desktop/src/features/settings/GlobalConfigSection.tsx", r"compressTriggerPercent\s*\?\?\s*([0-9_]+)", limits["defaultTriggerPercent"]),
        ("Desktop SessionCompressTab trigger default", "desktop/src/features/chat/composer/sessionConfig/SessionCompressTab.tsx", r"compressTriggerPercent\s*\?\?\s*([0-9_]+)", limits["defaultTriggerPercent"]),
        ("Rust SPILL_THRESHOLD_CHARS", "core-rs/crates/mio-kernel/src/tool_spills.rs", r"SPILL_THRESHOLD_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["spillThresholdChars"]),
        ("Kotlin OUTPUT_CAP_CHARS", "core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillHook.kt", r"const val OUTPUT_CAP_CHARS\s*=\s*([0-9_]+)", limits["spillThresholdChars"]),
        ("Rust SPILL_HEAD_CHARS", "core-rs/crates/mio-kernel/src/tool_spills.rs", r"SPILL_HEAD_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["spillHeadChars"]),
        ("Kotlin OUTPUT_HEAD_CHARS", "core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillHook.kt", r"const val OUTPUT_HEAD_CHARS\s*=\s*([0-9_]+)", limits["spillHeadChars"]),
        ("Rust SPILL_TAIL_CHARS", "core-rs/crates/mio-kernel/src/tool_spills.rs", r"SPILL_TAIL_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["spillTailChars"]),
        ("Kotlin OUTPUT_TAIL_CHARS", "core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillHook.kt", r"const val OUTPUT_TAIL_CHARS\s*=\s*([0-9_]+)", limits["spillTailChars"]),
        ("Rust MAX_SUBAGENT_DEPTH", "core-rs/crates/mio-kernel/src/subagent.rs", r"MAX_SUBAGENT_DEPTH:\s*i32\s*=\s*([0-9_]+)", limits["maxSubagentDepth"]),
        ("Kotlin AgentToolCore.MAX_DEPTH", "core/tools/src/main/java/com/mine/mio/core/tools/local/AgentToolCore.kt", r"const val MAX_DEPTH\s*=\s*([0-9_]+)", limits["maxSubagentDepth"]),
        ("Rust MAX_CONCURRENT_SUBAGENTS_PER_PARENT", "core-rs/crates/mio-kernel/src/subagent.rs", r"MAX_CONCURRENT_SUBAGENTS_PER_PARENT:\s*usize\s*=\s*([0-9_]+)", limits["maxConcurrentSubagentsPerParent"]),
        ("Kotlin AgentBackgroundJobs.MAX_ACTIVE_PER_SESSION", "core/tools/src/main/java/com/mine/mio/core/tools/local/AgentBackgroundJobs.kt", r"const val MAX_ACTIVE_PER_SESSION\s*=\s*([0-9_]+)", limits["maxConcurrentSubagentsPerParent"]),
        ("Rust MAX_PINNED_MEMORY_INJECTION_BYTES", "core-rs/crates/mio-knowledge/src/memory_format.rs", r"MAX_PINNED_MEMORY_INJECTION_BYTES:\s*usize\s*=\s*([0-9_*\s]+);", limits["pinnedMemoryTotalBudgetBytes"]),
        ("Kotlin MAX_PINNED_MEMORY_INJECTION_BYTES", "core/domain/src/main/java/com/mine/mio/core/domain/prompt/memory/MemoryPoolBuilder.kt", r"const val MAX_PINNED_MEMORY_INJECTION_BYTES\s*=\s*([0-9_*\s]+)", limits["pinnedMemoryTotalBudgetBytes"]),
        ("Rust DEFAULT_FIRST_BYTE_TIMEOUT", "core-rs/crates/mio-llm/src/retry.rs", r"DEFAULT_FIRST_BYTE_TIMEOUT:\s*Duration\s*=\s*Duration::from_secs\(([0-9_]+)\)", limits["llmFirstByteTimeoutSecs"]),
        ("Rust DEFAULT_STREAM_IDLE_TIMEOUT", "core-rs/crates/mio-llm/src/retry.rs", r"DEFAULT_STREAM_IDLE_TIMEOUT:\s*Duration\s*=\s*Duration::from_secs\(([0-9_]+)\)", limits["llmStreamIdleTimeoutSecs"]),
        ("Rust RetryPolicy.max_retries", "core-rs/crates/mio-llm/src/retry.rs", r"max_retries:\s*([0-9_]+),", limits["llmMaxRetries"]),
        ("Kotlin LlmRetryPolicy.MAX_RETRIES", "core/agent/src/main/java/com/mine/mio/core/agent/runtime/LlmRetryPolicy.kt", r"const val MAX_RETRIES\s*=\s*([0-9_]+)", limits["llmMaxRetries"]),
        ("Rust Claude FALLBACK_MAX_TOKENS", "core-rs/crates/mio-llm/src/format/claude.rs", r"FALLBACK_MAX_TOKENS:\s*i32\s*=\s*([0-9_]+)", limits["claudeFallbackMaxTokens"]),
        ("Kotlin Claude FALLBACK_MAX_TOKENS", "core/network/src/main/java/com/mine/mio/core/network/chat/ClaudeStreamFormat.kt", r"const val FALLBACK_MAX_TOKENS\s*=\s*([0-9_]+)", limits["claudeFallbackMaxTokens"]),
        ("Rust MAX_GREP_LINE_CHARS", "core-rs/crates/mio-tools/src/search.rs", r"MAX_GREP_LINE_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["grepMaxLineChars"]),
        ("Kotlin WorkEnvLimits.MAX_LINE_CHARS", "core/workenv/src/main/java/com/mine/mio/core/workenv/filecore/WorkEnvLimits.kt", r"const val MAX_LINE_CHARS:\s*Int\s*=\s*([0-9_]+)", limits["grepMaxLineChars"]),
    ]
    for label, rel, pat, expected in checks:
        _assert_const(label, rel, pat, expected, errors)


def _extract_rs_tables(rel_path: str) -> set[str]:
    txt = (ROOT / rel_path).read_text(encoding="utf-8").split("#[cfg(test)]", 1)[0]
    raw = set(
        re.findall(
            r"CREATE TABLE(?:\s+IF NOT EXISTS)?\s+[`\"]?([a-zA-Z0-9_]+)[`\"]?",
            txt,
            re.I,
        )
    )
    return {t for t in raw if t != "room_master_table" and not t.startswith("_mio_mig_")}


def _find_matching_paren(text: str, open_pos: int) -> int:
    depth = 0
    in_str = False
    i = open_pos
    while i < len(text):
        ch = text[i]
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                in_str = False
        else:
            if ch == '"':
                in_str = True
            elif ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


def _extract_kotlin_entity_tables(dir_rel: str, class_filter: set[str] | None = None) -> set[str]:
    out: set[str] = set()
    for p in sorted((ROOT / dir_rel).rglob("*.kt")):
        txt = p.read_text(encoding="utf-8")
        idx = 0
        while True:
            pos = txt.find("@Entity", idx)
            if pos < 0:
                break
            idx = pos + 7
            open_p = txt.find("(", idx)
            if open_p < 0 or txt[idx:open_p].strip():
                continue
            close_p = _find_matching_paren(txt, open_p)
            if close_p < 0:
                continue
            ann = txt[open_p + 1 : close_p]
            m_tbl = re.search(r'tableName\s*=\s*"([^"]+)"', ann)
            m_cls = re.search(
                r"\bdata\s+class\s+([A-Za-z0-9_]+)", txt[close_p + 1 : close_p + 160]
            )
            if m_tbl and m_cls:
                table, cls = m_tbl.group(1), m_cls.group(1)
                if class_filter is None or cls in class_filter:
                    out.add(table)
    return out


def _verify_sqlite_tables(tables_spec: dict[str, list[str]], errors: list[str]) -> None:
    if not tables_spec:
        errors.append("contractGate: `docs/specs/contracts.json` 缺少 `sqliteTables` 段")
        return

    # mio.db: Rust schema.rs vs Kotlin MioDatabase @Database(entities = [...])
    mio_db_txt = (
        ROOT / "core/database/src/commonMain/kotlin/com/mine/mio/core/database/db/MioDatabase.kt"
    ).read_text(encoding="utf-8")
    m_ent = re.search(r"entities\s*=\s*\[([^\]]+)\]", mio_db_txt, re.S)
    mio_classes = set(re.findall(r"([A-Za-z0-9_]+)::class", m_ent.group(1))) if m_ent else set()

    compare_sets("Rust mio.db tables", set(tables_spec["mio"]), _extract_rs_tables("core-rs/crates/mio-db/src/schema.rs"), errors)
    compare_sets(
        "Kotlin MioDatabase tables",
        set(tables_spec["mio"]),
        _extract_kotlin_entity_tables("core/database/src/commonMain/kotlin/com/mine/mio/core/database", mio_classes),
        errors,
    )
    compare_sets("Rust knowledge.db tables", set(tables_spec["knowledge"]), _extract_rs_tables("core-rs/crates/mio-knowledge/src/knowledge_schema.rs"), errors)
    compare_sets(
        "Kotlin knowledge.db tables",
        set(tables_spec["knowledge"]),
        _extract_kotlin_entity_tables("core/knowledge/src/commonMain/kotlin/com/mine/mio/core/knowledge/entity"),
        errors,
    )
    compare_sets("Rust memory.db tables", set(tables_spec["memory"]), _extract_rs_tables("core-rs/crates/mio-knowledge/src/memory_format.rs"), errors)
    compare_sets(
        "Kotlin memory.db tables",
        set(tables_spec["memory"]),
        _extract_kotlin_entity_tables("core/memory/src/commonMain/kotlin/com/mine/mio/core/memory/entity"),
        errors,
    )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--docs", action="store_true", help="Run docGate only")
    parser.add_argument("--contracts", action="store_true", help="Run contractGate + fullSurfaceGate")
    parser.add_argument("--hygiene", action="store_true", help="Run hygieneGate + astGate")
    parser.add_argument("--ast", action="store_true", help="Run astGate only")
    parser.add_argument("--full-surface", action="store_true", help="Run fullSurfaceGate only")
    args = parser.parse_args()

    run_all = not (args.docs or args.contracts or args.hygiene or args.ast or args.full_surface)
    all_errors: list[str] = []

    if run_all or args.docs:
        errs = run_doc_gate()
        if errs:
            all_errors.extend(errs)
        else:
            print("docGate ✓ 权威目录结构、元数据头、索引覆盖与零断链校验通过")

    if run_all or args.contracts:
        errs = run_contract_gate()
        if errs:
            all_errors.extend(errs)
        else:
            print(
                "contractGate ✓ Rust / Kotlin / Desktop 能力词典、SSE 作用域、错误码、线协议枚举、单源限值、7 大 DTO(99 字段)与 3 库 SQLite(26 表 238 列) 100% 对齐"
            )

    if run_all or args.contracts:
        cat_errs, cat_stats = verify_provider_catalog(ROOT)
        if cat_errs:
            all_errors.extend(cat_errs)
        else:
            print(
                f"catalogGate ✓ 单源离线提供商目录校验与双端代码生成对齐通过："
                f"{cat_stats['protocols']} 协议 · {cat_stats['presets']} 方言预设 · "
                f"{cat_stats['templates']} 模板 · {cat_stats['capabilities']} 建议能力条目 "
                f"(Kotlin {cat_stats['kotlinLines']}L / TS {cat_stats['tsLines']}L)"
            )

    if run_all or args.contracts or args.full_surface:
        fs_errs, stats = verify_full_surface(ROOT)
        if fs_errs:
            all_errors.extend(fs_errs)
        else:
            print(
                f"fullSurfaceGate ✓ 100% 全量覆盖对齐通过："
                f"{stats['rustModelTypes']}/{stats['rustModelTypes']} Rust DTO"
                f"（{stats['wireTsTypes']} 单源生成 TS，{stats['kotlinMappedTypes']} Kotlin AST 核验）· "
                f"{stats['rustRoutes']}/{stats['rustRoutes']} 路由（{stats['sharedDualCoreRoutes']} 双核互通）"
            )

    if run_all or args.hygiene or args.ast:
        ast_findings = run_ast_gate(ROOT)
        if ast_findings:
            for f in ast_findings:
                all_errors.append(f"astGate[{f['ruleId']}]: {f['file']}:{f['line']} {f['message']}")
        else:
            print("astGate ✓ 全仓 Rust / Kotlin / TypeScript Tree-sitter AST 规则与嵌套复杂度校验通过（0 违规）")

    if run_all or args.hygiene:
        errs = run_hygiene_gate(ROOT)
        if errs:
            all_errors.extend(errs)
        else:
            print("hygieneGate ✓ Kotlin 零静默吞错、Rust 核心与平台插头零丢弃子进程 stderr 校验通过")

    if all_errors:
        for e in all_errors:
            print(f"✗ {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
