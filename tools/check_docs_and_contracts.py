#!/usr/bin/env python3
"""Deterministic docGate + contractGate for Mio repository.

Usage:
    python tools/check_docs_and_contracts.py            # run all gates (doc + contract + hygiene)
    python tools/check_docs_and_contracts.py --docs     # docGate only
    python tools/check_docs_and_contracts.py --contracts # contractGate only
    python tools/check_docs_and_contracts.py --hygiene  # hygieneGate only
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

from codegen.generate_brand_icons import check_brand_icons_synced
from codegen.generate_provider_catalog import verify_provider_catalog
from hygiene_gate import run_hygiene_gate
from schema_contract_gate import verify_core_dto_fields, verify_sqlite_column_golden

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
ALLOWED_DOCS_TOP = {
    "specs",
    "adr",
    "guides",
}
CLAUDE_MAX_LINES = 100
RULE_MAX_BYTES = 24_000
GLOBAL_REDLINES_MAX_LINES = 30
DOMAIN_RULE_MAX_LINES = 60
SKILL_MD_MAX_LINES = 120
ALLOWED_RULE_TRIGGERS = {"always_on", "model_decision", "glob", "manual"}
ALLOWED_SKILL_PREFIXES = ("skill-", "plan-", "code-", "check-")
YAML_BLOCK_INDICATORS = {"|", "|-", "|+", ">", ">-", ">+"}
YAML_NULL_LITERALS = {"null", "~"}
SKILL_NAME_RE = re.compile(r"^[a-z0-9-]+$")
SKILL_BACKTICK_REF_RE = re.compile(r"`((?:skill|plan|code|check)-[a-z0-9-]+)`")
SKILL_LINK_REF_RE = re.compile(
    r"\((?:[^)\s]*/)?((?:skill|plan|code|check)-[a-z0-9-]+)/SKILL\.md\)"
)
MD_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
LEGACY_CORE_DIR = "core" + "-rs"
LEGACY_CORE_REF_RE = re.compile(
    r"(?<![A-Za-z0-9_-])" + re.escape(LEGACY_CORE_DIR) + r"(?:/|\\|(?![A-Za-z0-9_-]))",
    re.IGNORECASE,
)
LEGACY_FROZEN_ADR_RE = re.compile(r"^00(?:0[1-9]|10)-.*\.md$")
LEGACY_SCAN_SKIP_DIRS = {
    ".git",
    ".gradle",
    ".idea",
    ".kotlin",
    "__pycache__",
    "build",
    "node_modules",
    "out",
    "target",
}
LEGACY_SCAN_SKIP_REL_DIRS = {
    "desktop/dist",
    "desktop/src-tauri/gen",
    "website/dist",
}
LEGACY_SCAN_BINARY_EXTS = {
    ".a",
    ".aab",
    ".apk",
    ".bin",
    ".class",
    ".db",
    ".dll",
    ".dylib",
    ".exe",
    ".gif",
    ".gz",
    ".icns",
    ".ico",
    ".jar",
    ".jks",
    ".jpeg",
    ".jpg",
    ".keystore",
    ".mp3",
    ".mp4",
    ".o",
    ".otf",
    ".pdb",
    ".pdf",
    ".png",
    ".rlib",
    ".rmeta",
    ".so",
    ".sqlite",
    ".ttf",
    ".wav",
    ".webp",
    ".woff",
    ".woff2",
    ".zip",
}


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


def run_doc_gate(root: Path = ROOT) -> list[str]:
    errors: list[str] = []
    docs_dir = root / "docs"

    if (root / "design").exists():
        errors.append("docGate: 旧目录 `design/` 不允许复辟")

    _check_no_legacy_core_rs(root, errors)

    _validate_root_rules(root, errors)

    if not docs_dir.is_dir():
        errors.append("docGate: 缺少根目录 `docs/`")
        return errors

    for entry in sorted(docs_dir.iterdir()):
        if entry.name not in ALLOWED_DOCS_TOP:
            errors.append(
                f"docGate: `docs/` 仅允许保留 specs/adr/guides，发现多余条目 `{entry.name}`"
            )

    for required in ("specs/contracts.json", "specs/provider_catalog.json", "specs/sqlite_columns_golden.json", "guides/ops-and-build.md"):
        if not (docs_dir / required).is_file():
            errors.append(f"docGate: 缺少必需文件 `docs/{required}`")

    adr_dir = docs_dir / "adr"
    adr_readme = adr_dir / "README.md"
    if adr_readme.is_file():
        adr_links = {(adr_dir / t).resolve() for t in extract_links(adr_readme)}
        for adr in sorted(adr_dir.glob("*.md")):
            if adr.name == "README.md":
                continue
            if adr.resolve() not in adr_links:
                errors.append(f"docGate: ADR `{adr.name}` 未在 `docs/adr/README.md` 索引")

    # Validate .agents/rules/*.md and .agents/skills/*/SKILL.md + index sync
    rule_md_files = _validate_workspace_rules(root, errors)
    skill_md_files, actual_skills = _validate_workspace_skills(root, errors)
    _validate_skill_index_sync(root, actual_skills, errors)

    # Verify zero broken relative links across root docs, optional sub-AGENTS.md, rules, skills & docs/**/*.md
    skip_dirs = {"node_modules", "target", "build", ".git", ".gradle", "out"}
    sub_agents_files: list[Path] = []
    for sub_name in ("core", "desktop", "android", "website"):
        sub_dir = root / sub_name
        if sub_dir.is_dir():
            for p in sorted(sub_dir.rglob("AGENTS.md")):
                if not any(part in skip_dirs for part in p.relative_to(root).parts):
                    sub_agents_files.append(p)

    root_candidates = [
        root / "README.md",
        root / "AGENTS.md",
        root / "CLAUDE.md",
        root / "ARCHITECTURE.md",
        root / "website/README.md",
    ]
    seen_rel: set[str] = set()
    md_files: list[Path] = []
    for p in (
        root_candidates
        + sub_agents_files
        + rule_md_files
        + skill_md_files
        + sorted(docs_dir.rglob("*.md"))
    ):
        if not p.is_file():
            continue
        rel_key = p.relative_to(root).as_posix()
        if rel_key not in seen_rel:
            seen_rel.add(rel_key)
            md_files.append(p)

    for md in md_files:
        for target in extract_links(md):
            resolved = (md.parent / target).resolve()
            if not resolved.exists():
                rel_md = md.relative_to(root).as_posix()
                errors.append(f"docGate: `{rel_md}` 存在断链 `{target}`")

    return errors


def _decode_text_for_legacy_scan(raw: bytes) -> str | None:
    if raw.startswith((b"\xff\xfe", b"\xfe\xff")):
        try:
            return raw.decode("utf-16")
        except UnicodeDecodeError:
            return raw.decode("utf-16", errors="replace")
    if b"\x00" in raw:
        return None
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        return raw.decode("utf-8", errors="replace")


def _check_no_legacy_core_rs(root: Path, errors: list[str]) -> None:
    def _walk(dir_path: Path) -> None:
        try:
            entries = sorted(dir_path.iterdir(), key=lambda p: p.name)
        except OSError:
            return
        for entry in entries:
            name = entry.name
            rel = entry.relative_to(root).as_posix()
            if name.lower() == LEGACY_CORE_DIR and (entry.is_dir() or entry.is_symlink()):
                errors.append(
                    f"docGate: 旧目录/链接 `{rel}` 已统一收正为 `core/`，不允许复辟"
                )
                continue
            if entry.is_symlink():
                continue
            if entry.is_dir():
                if name in LEGACY_SCAN_SKIP_DIRS or rel in LEGACY_SCAN_SKIP_REL_DIRS:
                    continue
                _walk(entry)
                continue
            if not entry.is_file():
                continue
            if entry.suffix.lower() in LEGACY_SCAN_BINARY_EXTS:
                continue
            if rel.startswith("docs/adr/") and "/" not in rel[len("docs/adr/") :]:
                if LEGACY_FROZEN_ADR_RE.match(name):
                    continue
            try:
                raw = entry.read_bytes()
            except OSError:
                continue
            text = _decode_text_for_legacy_scan(raw)
            if text is None:
                continue
            for idx, line in enumerate(text.splitlines(), start=1):
                if LEGACY_CORE_REF_RE.search(line):
                    errors.append(
                        f"docGate: `{rel}:{idx}` 仍引用已退役路径 `{LEGACY_CORE_DIR}`（已统一收正为 `core/`）"
                    )
                    break

    _walk(root)


def _strip_frontmatter(text: str) -> str:
    lines = text.splitlines()
    if lines and lines[0].strip() == "---":
        end_idx = next((i for i in range(1, len(lines)) if lines[i].strip() == "---"), -1)
        if end_idx >= 1:
            return "\n".join(lines[end_idx + 1 :])
    return text


def _strip_yaml_inline_comment(val: str) -> str:
    s = val.strip()
    in_quote: str | None = None
    i = 0
    while i < len(s):
        ch = s[i]
        if in_quote == '"':
            if ch == "\\" and i + 1 < len(s):
                i += 2
                continue
            if ch == '"':
                in_quote = None
        elif in_quote == "'":
            if ch == "'" and i + 1 < len(s) and s[i + 1] == "'":
                i += 2
                continue
            if ch == "'":
                in_quote = None
        else:
            if ch in ('"', "'"):
                in_quote = ch
            elif ch == "#" and (i == 0 or s[i - 1].isspace()):
                return s[:i].rstrip()
        i += 1
    return s


def _strip_outer_quotes(val: str) -> str:
    s = val.strip()
    if len(s) >= 2 and s[0] == s[-1] and s[0] in ('"', "'"):
        return s[1:-1]
    return s


def _parse_yaml_description(
    fm_lines: list[str], start_idx: int, raw_after_colon: str
) -> tuple[bool, int]:
    val = _strip_yaml_inline_comment(raw_after_colon)
    is_unquoted_null = val.lower() in YAML_NULL_LITERALS
    is_block = val in YAML_BLOCK_INDICATORS
    if val and not is_unquoted_null and not is_block:
        return bool(_strip_outer_quotes(val).strip()), start_idx + 1

    j = start_idx + 1
    block_parts: list[str] = []
    while j < len(fm_lines) and (
        fm_lines[j].startswith(" ")
        or fm_lines[j].startswith("\t")
        or fm_lines[j].strip() == ""
    ):
        stripped = fm_lines[j].strip()
        if stripped and (is_block or not stripped.startswith("#")):
            block_parts.append(stripped)
        j += 1
    if is_unquoted_null:
        return False, j
    return len(block_parts) > 0, j


def _validate_root_rules(root: Path, errors: list[str]) -> None:
    claude_md = root / "CLAUDE.md"
    claude_raw_bytes: bytes | None = None
    if not claude_md.is_file():
        errors.append("docGate: 缺少根 `CLAUDE.md`")
    else:
        claude_raw_bytes = claude_md.read_bytes()
        if len(claude_raw_bytes) > RULE_MAX_BYTES:
            errors.append(
                f"docGate: `CLAUDE.md` 超过 24,000 UTF-8 字节上限（当前 {len(claude_raw_bytes)} 字节）"
            )
        line_count = len(claude_raw_bytes.decode("utf-8").splitlines())
        if line_count > CLAUDE_MAX_LINES:
            errors.append(
                f"docGate: `CLAUDE.md` 超过 {CLAUDE_MAX_LINES} 行上限（当前 {line_count} 行）"
            )

    agents_md = root / "AGENTS.md"
    if not os.path.lexists(agents_md):
        errors.append(
            "docGate: 缺少根 `AGENTS.md`（须为指向 `CLAUDE.md` 的符号链接、单行 `CLAUDE.md` 文本指针或与 `CLAUDE.md` 逐字节一致）"
        )
        return

    if agents_md.is_symlink():
        raw_target = os.readlink(agents_md)
        norm_target = raw_target.replace("\\", "/")
        if norm_target.startswith("./"):
            norm_target = norm_target[2:]
        points_to_claude = False
        if norm_target == "CLAUDE.md":
            points_to_claude = claude_md.is_file()
        elif claude_md.is_file() and Path(norm_target).name == "CLAUDE.md":
            try:
                points_to_claude = (
                    agents_md.resolve(strict=True) == claude_md.resolve(strict=True)
                )
            except OSError:
                points_to_claude = False
        if not points_to_claude:
            errors.append(
                f"docGate: `AGENTS.md` 符号链接必须指向 `CLAUDE.md`（当前目标 `{raw_target}`）"
            )
        return

    if not agents_md.is_file():
        errors.append("docGate: `AGENTS.md` 必须是文件或符号链接")
        return

    agents_bytes = agents_md.read_bytes()
    agents_text = agents_bytes.decode("utf-8", errors="replace")
    is_text_pointer = agents_text.strip() == "CLAUDE.md"
    is_byte_identical = claude_raw_bytes is not None and agents_bytes == claude_raw_bytes
    if not (is_text_pointer or is_byte_identical):
        errors.append(
            "docGate: `AGENTS.md` 内容与 `CLAUDE.md` 漂移（须为指向 `CLAUDE.md` 的符号链接、单行 `CLAUDE.md` 指针或与 `CLAUDE.md` 逐字节一致）"
        )


def _validate_workspace_rules(root: Path, errors: list[str]) -> list[Path]:
    agents_dir = root / ".agents"
    if not os.path.lexists(agents_dir):
        return []
    if not agents_dir.is_dir():
        errors.append("docGate: `.agents` 必须是有效目录")
        return []

    rules_root = agents_dir / "rules"
    if not os.path.lexists(rules_root) or not rules_root.is_dir():
        errors.append("docGate: `.agents/` 存在但缺少有效规则目录 `.agents/rules/`")
        return []

    collected: list[Path] = []
    for entry in sorted(rules_root.iterdir()):
        if entry.is_dir():
            errors.append(
                f"docGate: `.agents/rules/` 仅支持 1 层平铺，禁止嵌套子目录 `.agents/rules/{entry.name}/`"
            )
            continue
        if not entry.is_file() or entry.suffix.lower() != ".md":
            errors.append(
                f"docGate: `.agents/rules/` 仅允许放置 `.md` 规则文件，发现 `{entry.name}`"
            )
            continue
        collected.append(entry)
        _check_rule_file(entry, root, errors)
    if not collected:
        errors.append("docGate: `.agents/rules/` 不能为空，至少须包含 1 份 `.md` 规则文件")
    return collected


def _check_rule_file(rule_md: Path, root: Path, errors: list[str]) -> None:
    rel = rule_md.relative_to(root).as_posix()
    raw_bytes = rule_md.read_bytes()
    if len(raw_bytes) > RULE_MAX_BYTES:
        errors.append(
            f"docGate: `{rel}` 超过 24,000 UTF-8 字节上限（当前 {len(raw_bytes)} 字节）"
        )

    lines = raw_bytes.decode("utf-8").splitlines()
    max_lines = (
        GLOBAL_REDLINES_MAX_LINES
        if rule_md.name == "global-redlines.md"
        else DOMAIN_RULE_MAX_LINES
    )
    if len(lines) > max_lines:
        errors.append(
            f"docGate: `{rel}` 超过 {max_lines} 行上限（当前 {len(lines)} 行）"
        )

    if not lines or lines[0].strip() != "---":
        errors.append(f"docGate: `{rel}` 缺少顶部 YAML frontmatter (`---`)")
        return
    end_idx = next((i for i in range(1, len(lines)) if lines[i].strip() == "---"), -1)
    if end_idx < 0:
        errors.append(f"docGate: `{rel}` 的 YAML frontmatter 未闭合 (`---`)")
        return

    fm_lines = lines[1:end_idx]
    trigger_val: str | None = None
    has_desc = False
    globs_seen = False
    i = 0
    while i < len(fm_lines):
        raw = fm_lines[i]
        m_key = re.match(r"^([a-zA-Z0-9_-]+)\s*:\s*(.*)$", raw)
        if not m_key:
            i += 1
            continue
        key, raw_after = m_key.group(1), m_key.group(2)
        if key == "trigger":
            trigger_val = _strip_outer_quotes(_strip_yaml_inline_comment(raw_after))
            i += 1
            continue
        if key == "description":
            has_desc, i = _parse_yaml_description(fm_lines, i, raw_after)
            continue
        if key in ("globs", "glob"):
            globs_seen = True
            raw_val = _strip_yaml_inline_comment(raw_after)
            j = i + 1
            follow_lines: list[str] = []
            while j < len(fm_lines):
                nxt = fm_lines[j]
                if nxt.strip() == "":
                    j += 1
                    continue
                if not (
                    nxt.startswith(" ")
                    or nxt.startswith("\t")
                    or nxt.lstrip().startswith("-")
                ):
                    break
                if nxt.lstrip().startswith("#"):
                    j += 1
                    continue
                follow_lines.append(nxt)
                j += 1
            if follow_lines or raw_val.startswith("[") or raw_val.endswith("]"):
                errors.append(
                    f"docGate: `{rel}` 的 `{key}` 必须为单行逗号分隔标量字符串，禁止 YAML 数组或多行块"
                )
            elif (
                not raw_val
                or raw_val in YAML_BLOCK_INDICATORS
                or raw_val.lower() in YAML_NULL_LITERALS
            ):
                errors.append(
                    f"docGate: `{rel}` 的 `{key}` 必须为非空单行标量字符串"
                )
            else:
                unquoted = _strip_outer_quotes(raw_val)
                if not unquoted.strip():
                    errors.append(f"docGate: `{rel}` 的 `{key}` 不能为空")
                else:
                    for raw_seg in unquoted.split(","):
                        seg = _strip_outer_quotes(raw_seg).strip()
                        if not seg:
                            errors.append(f"docGate: `{rel}` 的 `{key}` 包含空路径段")
                            continue
                        if "\\" in seg:
                            errors.append(
                                f"docGate: `{rel}` 的 `{key}` 模式 `{seg}` 禁止包含反斜杠 `\\`"
                            )
                            continue
                        if "/" in seg and not seg.startswith("**/"):
                            errors.append(
                                f"docGate: `{rel}` 的 `{key}` 路径模式 `{seg}` 必须以 `**/` 开头"
                            )
            i = j
            continue
        i += 1

    if trigger_val is None:
        errors.append(f"docGate: `{rel}` frontmatter 缺少 `trigger` 字段")
    elif trigger_val not in ALLOWED_RULE_TRIGGERS:
        errors.append(
            f"docGate: `{rel}` frontmatter `trigger` ({trigger_val!r}) 非法，仅允许 {sorted(ALLOWED_RULE_TRIGGERS)}"
        )
    elif trigger_val == "model_decision" and not has_desc:
        errors.append(
            f"docGate: `{rel}` 使用 `trigger: model_decision` 时必须提供非空 `description`"
        )
    elif trigger_val == "glob" and not globs_seen:
        errors.append(
            f"docGate: `{rel}` 使用 `trigger: glob` 时必须提供非空单行 `globs`"
        )


def _validate_workspace_skills(root: Path, errors: list[str]) -> tuple[list[Path], set[str]]:
    skills_root = root / ".agents" / "skills"
    if not os.path.lexists(skills_root):
        return [], set()
    if not skills_root.is_dir():
        errors.append("docGate: `.agents/skills` 必须是有效目录")
        return [], set()
    collected: list[Path] = []
    actual_skills: set[str] = set()
    for entry in sorted(skills_root.iterdir()):
        if not entry.is_dir():
            errors.append(f"docGate: `.agents/skills/` 下不允许直接放置文件 `{entry.name}`")
            continue
        actual_skills.add(entry.name)
        skill_md = entry / "SKILL.md"
        if not skill_md.is_file():
            errors.append(f"docGate: 工作区技能 `.agents/skills/{entry.name}/` 缺少 `SKILL.md`")
            continue
        _check_skill_frontmatter(skill_md, entry.name, root, errors)
        collected.extend(sorted(entry.rglob("*.md")))
    if not actual_skills:
        errors.append("docGate: `.agents/skills/` 不能为空，至少须包含 1 个技能子目录")
    return collected, actual_skills


def _check_skill_frontmatter(skill_md: Path, expected_name: str, root: Path, errors: list[str]) -> None:
    rel = skill_md.relative_to(root).as_posix()
    lines = skill_md.read_text(encoding="utf-8").splitlines()
    if len(lines) > SKILL_MD_MAX_LINES:
        errors.append(
            f"docGate: `{rel}` 超过 {SKILL_MD_MAX_LINES} 行硬上限（当前 {len(lines)} 行）"
        )
    if not lines or lines[0].strip() != "---":
        errors.append(f"docGate: `{rel}` 缺少顶部 YAML frontmatter (`---`)")
        return
    end_idx = next((i for i in range(1, len(lines)) if lines[i].strip() == "---"), -1)
    if end_idx < 0:
        errors.append(f"docGate: `{rel}` 的 YAML frontmatter 未闭合 (`---`)")
        return
    fm_lines = lines[1:end_idx]
    name_val: str | None = None
    has_desc = False
    i = 0
    while i < len(fm_lines):
        raw = fm_lines[i]
        m_key = re.match(r"^([a-zA-Z0-9_-]+)\s*:\s*(.*)$", raw)
        if not m_key:
            i += 1
            continue
        key, raw_after = m_key.group(1), m_key.group(2)
        if key == "name":
            name_val = _strip_outer_quotes(_strip_yaml_inline_comment(raw_after))
            i += 1
            continue
        if key == "description":
            has_desc, i = _parse_yaml_description(fm_lines, i, raw_after)
            continue
        i += 1
    if name_val != expected_name:
        errors.append(f"docGate: `{rel}` frontmatter `name` ({name_val!r}) 必须与目录名 `{expected_name}` 一致")
    if not SKILL_NAME_RE.fullmatch(expected_name):
        errors.append(
            f"docGate: `{rel}` 技能名 `{expected_name}` 仅允许小写英文字母、数字与连字符 `-`"
        )
    elif not expected_name.startswith(ALLOWED_SKILL_PREFIXES):
        errors.append(
            f"docGate: `{rel}` 技能名 `{expected_name}` 必须以 {ALLOWED_SKILL_PREFIXES} 之一开头"
        )
    if not has_desc:
        errors.append(f"docGate: `{rel}` frontmatter 缺少非空 `description` 触发说明")


def _extract_indexed_skills(md_path: Path) -> set[str]:
    raw_text = md_path.read_text(encoding="utf-8")
    body = strip_fenced_code(_strip_frontmatter(raw_text))
    found = set(SKILL_BACKTICK_REF_RE.findall(body))
    found.update(SKILL_LINK_REF_RE.findall(body))
    return found


def _validate_skill_index_sync(root: Path, actual_skills: set[str], errors: list[str]) -> None:
    if not actual_skills:
        return

    router_md = root / ".agents" / "skills" / "skill-router" / "SKILL.md"
    if not router_md.is_file():
        errors.append("docGate: 缺少技能总控路由 `.agents/skills/skill-router/SKILL.md`")
    else:
        router_skills = _extract_indexed_skills(router_md)
        missing_in_router = sorted(actual_skills - router_skills)
        extra_in_router = sorted(router_skills - actual_skills)
        if missing_in_router:
            errors.append(
                f"docGate: `.agents/skills/skill-router/SKILL.md` 漏列已存在技能: {missing_in_router}"
            )
        if extra_in_router:
            errors.append(
                f"docGate: `.agents/skills/skill-router/SKILL.md` 存在未定义幽灵技能索引: {extra_in_router}"
            )

    claude_md = root / "CLAUDE.md"
    if claude_md.is_file():
        claude_skills = _extract_indexed_skills(claude_md)
        missing_in_claude = sorted(actual_skills - claude_skills)
        extra_in_claude = sorted(claude_skills - actual_skills)
        if missing_in_claude:
            errors.append(
                f"docGate: `CLAUDE.md` 漏列已存在技能: {missing_in_claude}"
            )
        if extra_in_claude:
            errors.append(
                f"docGate: `CLAUDE.md` 存在未定义幽灵技能索引: {extra_in_claude}"
            )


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

    # 1. Rust: core/crates/mio-model/src/protocol.rs
    rs_proto = (ROOT / "core/crates/mio-model/src/protocol.rs").read_text(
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
        / "android/api/protocol/src/main/java/com/mine/mio/core/server/api/ServerProtocol.kt"
    ).read_text(encoding="utf-8")
    kt_events = (
        ROOT
        / "android/api/protocol/src/main/java/com/mine/mio/core/server/api/ServerEvents.kt"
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
    rs_proc = (ROOT / "core/crates/mio-tools/src/process.rs").read_text(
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

    # 4.5 ToolCallStatus 10-state wire enum parity across Rust / Kotlin / Desktop TS
    exp_tool_statuses = set(spec["wireEnums"].get("toolCallStatus", []))
    if exp_tool_statuses:
        rs_chat = (ROOT / "core/crates/mio-model/src/chat.rs").read_text(encoding="utf-8")
        rs_tc_impl = extract_block(rs_chat, "impl ToolCallStatus")
        rs_tc_block = extract_block(rs_tc_impl, "pub fn as_db_str")
        rs_tc = set(re.findall(r'"([A-Z_]+)"', rs_tc_block))
        kt_part = (
            ROOT / "android/api/model/src/main/java/com/mine/mio/core/model/ChatMessagePart.kt"
        ).read_text(encoding="utf-8")
        kt_tc_block = extract_block(kt_part, "enum class ToolCallStatus")
        kt_tc = set(re.findall(r'@SerialName\("([A-Z_]+)"\)', kt_tc_block))
        ts_gen = (ROOT / "desktop/src/api/generated/mioModel.generated.ts").read_text(encoding="utf-8")
        m_tc = re.search(r"export type ToolCallStatus\s*=([^;]+);", ts_gen, re.S)
        ts_tc = set(re.findall(r'"([A-Z_]+)"', m_tc.group(1))) if m_tc else set()
        compare_sets("Rust ToolCallStatus", exp_tool_statuses, rs_tc, errors)
        compare_sets("Kotlin ToolCallStatus", exp_tool_statuses, kt_tc, errors)
        compare_sets("Desktop ToolCallStatus", exp_tool_statuses, ts_tc, errors)

    # 5. Single-source agentLimits constants across Rust / JVM / Desktop
    _verify_agent_limits(spec.get("agentLimits", {}), errors)

    # 6. Core SQLite table parity across Rust DDL and Kotlin Room @Entity
    _verify_sqlite_tables(spec.get("sqliteTables", {}), errors)

    # 7. Core DTO field-level parity (99 fields) & SQLite column-level golden parity (239 columns)
    verify_core_dto_fields(ROOT, spec.get("coreDtoFields", {}), errors)
    verify_sqlite_column_golden(ROOT, errors)

    # 8. Android static brand icon catalog drift check
    errors.extend(check_brand_icons_synced(ROOT))

    # 9. Single-source ProviderCatalog JSON -> Kotlin / TS generated catalog drift check
    pc_errors, _ = verify_provider_catalog(ROOT)
    errors.extend(pc_errors)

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
        ("Rust DEFAULT_CONTEXT_WINDOW_TOKENS", "core/crates/mio-prompt/src/compression.rs", r"DEFAULT_CONTEXT_WINDOW_TOKENS:\s*i32\s*=\s*([0-9_]+)", limits["defaultContextWindowTokens"]),
        ("Kotlin DEFAULT_CONTEXT_TOKENS", "android/api/model/src/main/java/com/mine/mio/core/model/ModelInfo.kt", r"const val DEFAULT_CONTEXT_TOKENS\s*=\s*([0-9_]+)", limits["defaultContextWindowTokens"]),
        ("Desktop DEFAULT_CONTEXT_WINDOW_TOKENS", "desktop/src/api/capabilities.ts", r"export const DEFAULT_CONTEXT_WINDOW_TOKENS\s*=\s*([0-9_]+)", limits["defaultContextWindowTokens"]),
        ("Rust compressor defaultPrecompactPercent", "core/crates/mio-kernel/src/compressor.rs", r'compressPrecompactPercent",\s*([0-9_]+)\)', limits["defaultPrecompactPercent"]),
        ("Rust sessions_db defaultPrecompactPercent", "core/crates/mio-db/src/sessions_db.rs", r'"compressPrecompactPercent":\s*([0-9_]+)', limits["defaultPrecompactPercent"]),
        ("Rust runner/target defaultPrecompactPercent", "core/crates/mio-kernel/src/runner/target.rs", r'compressPrecompactPercent"[\s\S]{0,80}?\.unwrap_or\(([0-9_]+)\)', limits["defaultPrecompactPercent"]),
        ("Kotlin DEFAULT_COMPRESS_PRECOMPACT_PERCENT", "android/api/model/src/main/java/com/mine/mio/core/model/Assistant.kt", r"const val DEFAULT_COMPRESS_PRECOMPACT_PERCENT\s*=\s*([0-9_]+)", limits["defaultPrecompactPercent"]),
        ("Desktop GlobalConfig precompact default", "desktop/src/features/settings/GlobalConfigSection.tsx", r"compressPrecompactPercent\s*\?\?\s*([0-9_]+)", limits["defaultPrecompactPercent"]),
        ("Desktop SessionCompressTab precompact default", "desktop/src/features/chat/composer/sessionConfig/SessionCompressTab.tsx", r"compressPrecompactPercent\s*\?\?\s*([0-9_]+)", limits["defaultPrecompactPercent"]),
        ("Rust compressor defaultTriggerPercent", "core/crates/mio-kernel/src/compressor.rs", r'compressTriggerPercent",\s*([0-9_]+)\)', limits["defaultTriggerPercent"]),
        ("Rust sessions_db defaultTriggerPercent", "core/crates/mio-db/src/sessions_db.rs", r'"compressTriggerPercent":\s*([0-9_]+)', limits["defaultTriggerPercent"]),
        ("Rust runner/target defaultTriggerPercent", "core/crates/mio-kernel/src/runner/target.rs", r'compressTriggerPercent"[\s\S]{0,80}?\.unwrap_or\(([0-9_]+)\)', limits["defaultTriggerPercent"]),
        ("Rust runner/ports defaultTriggerPercent", "core/crates/mio-kernel/src/runner/ports.rs", r'compressTriggerPercent"[\s\S]{0,80}?\.unwrap_or\(([0-9_]+)\)', limits["defaultTriggerPercent"]),
        ("Kotlin DEFAULT_COMPRESS_TRIGGER_PERCENT", "android/api/model/src/main/java/com/mine/mio/core/model/Assistant.kt", r"const val DEFAULT_COMPRESS_TRIGGER_PERCENT\s*=\s*([0-9_]+)", limits["defaultTriggerPercent"]),
        ("Desktop GlobalConfig trigger default", "desktop/src/features/settings/GlobalConfigSection.tsx", r"compressTriggerPercent\s*\?\?\s*([0-9_]+)", limits["defaultTriggerPercent"]),
        ("Desktop SessionCompressTab trigger default", "desktop/src/features/chat/composer/sessionConfig/SessionCompressTab.tsx", r"compressTriggerPercent\s*\?\?\s*([0-9_]+)", limits["defaultTriggerPercent"]),
        ("Rust SPILL_THRESHOLD_CHARS", "core/crates/mio-kernel/src/tool_spills.rs", r"SPILL_THRESHOLD_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["spillThresholdChars"]),
        ("Rust SPILL_HEAD_CHARS", "core/crates/mio-kernel/src/tool_spills.rs", r"SPILL_HEAD_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["spillHeadChars"]),
        ("Rust SPILL_TAIL_CHARS", "core/crates/mio-kernel/src/tool_spills.rs", r"SPILL_TAIL_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["spillTailChars"]),
        ("Rust MAX_SUBAGENT_DEPTH", "core/crates/mio-kernel/src/subagent.rs", r"MAX_SUBAGENT_DEPTH:\s*i32\s*=\s*([0-9_]+)", limits["maxSubagentDepth"]),
        ("Rust MAX_CONCURRENT_SUBAGENTS_PER_PARENT", "core/crates/mio-kernel/src/subagent.rs", r"MAX_CONCURRENT_SUBAGENTS_PER_PARENT:\s*usize\s*=\s*([0-9_]+)", limits["maxConcurrentSubagentsPerParent"]),
        ("Rust MAX_PINNED_MEMORY_INJECTION_BYTES", "core/crates/mio-knowledge/src/memory_format.rs", r"MAX_PINNED_MEMORY_INJECTION_BYTES:\s*usize\s*=\s*([0-9_*\s]+);", limits["pinnedMemoryTotalBudgetBytes"]),
        ("Rust DEFAULT_FIRST_BYTE_TIMEOUT", "core/crates/mio-llm/src/retry.rs", r"DEFAULT_FIRST_BYTE_TIMEOUT:\s*Duration\s*=\s*Duration::from_secs\(([0-9_]+)\)", limits["llmFirstByteTimeoutSecs"]),
        ("Rust DEFAULT_STREAM_IDLE_TIMEOUT", "core/crates/mio-llm/src/retry.rs", r"DEFAULT_STREAM_IDLE_TIMEOUT:\s*Duration\s*=\s*Duration::from_secs\(([0-9_]+)\)", limits["llmStreamIdleTimeoutSecs"]),
        ("Rust RetryPolicy.max_retries", "core/crates/mio-llm/src/retry.rs", r"max_retries:\s*([0-9_]+),", limits["llmMaxRetries"]),
        ("Rust Claude FALLBACK_MAX_TOKENS", "core/crates/mio-llm/src/format/claude.rs", r"FALLBACK_MAX_TOKENS:\s*i32\s*=\s*([0-9_]+)", limits["claudeFallbackMaxTokens"]),
        ("Rust MAX_GREP_LINE_CHARS", "core/crates/mio-tools/src/search.rs", r"MAX_GREP_LINE_CHARS:\s*usize\s*=\s*([0-9_]+)", limits["grepMaxLineChars"]),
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


def _verify_sqlite_tables(tables_spec: dict[str, list[str]], errors: list[str]) -> None:
    if not tables_spec:
        errors.append("contractGate: `docs/specs/contracts.json` 缺少 `sqliteTables` 段")
        return

    compare_sets("Rust mio.db tables", set(tables_spec["mio"]), _extract_rs_tables("core/crates/mio-db/src/schema.rs"), errors)
    compare_sets("Rust knowledge.db tables", set(tables_spec["knowledge"]), _extract_rs_tables("core/crates/mio-knowledge/src/knowledge_schema.rs"), errors)
    compare_sets("Rust memory.db tables", set(tables_spec["memory"]), _extract_rs_tables("core/crates/mio-knowledge/src/memory_format.rs"), errors)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--docs", action="store_true", help="Run docGate only")
    parser.add_argument("--contracts", action="store_true", help="Run contractGate only")
    parser.add_argument("--hygiene", action="store_true", help="Run hygieneGate only")
    args = parser.parse_args()

    run_all = not args.docs and not args.contracts and not args.hygiene
    all_errors: list[str] = []

    if run_all or args.docs:
        errs = run_doc_gate()
        if errs:
            all_errors.extend(errs)
        else:
            print(
                "docGate ✓ 目录白名单（specs/adr/guides）、根规则/AGENTS.md、.agents/rules 与 skills 强校验、索引双向同步及零断链校验通过"
            )

    if run_all or args.contracts:
        errs = run_contract_gate()
        if errs:
            all_errors.extend(errs)
        else:
            print(
                "contractGate ✓ Rust / Kotlin / Desktop 能力词典、SSE 作用域、错误码、线协议枚举、单源限值、7 大 DTO(99 字段)、3 库 SQLite(26 表 239 列)、BrandIcon 与 ProviderCatalog 100% 对齐"
            )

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
