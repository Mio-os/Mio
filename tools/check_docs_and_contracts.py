#!/usr/bin/env python3
"""Deterministic docGate + contractGate for Mio repository.

Usage:
    python tools/check_docs_and_contracts.py            # run both gates
    python tools/check_docs_and_contracts.py --docs     # docGate only
    python tools/check_docs_and_contracts.py --contracts # contractGate only
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
ALLOWED_DOCS_TOP = {
    "README.md",
    "INDEX.json",
    "architecture",
    "specs",
    "adr",
    "guides",
    "plans",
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

    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--docs", action="store_true", help="Run docGate only")
    parser.add_argument("--contracts", action="store_true", help="Run contractGate only")
    args = parser.parse_args()

    run_all = not args.docs and not args.contracts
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
                "contractGate ✓ Rust / Kotlin / Desktop 能力词典、SSE 作用域、错误码与线协议枚举 100% 对齐"
            )

    if all_errors:
        for e in all_errors:
            print(f"✗ {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
