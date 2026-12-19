#!/usr/bin/env python3
"""Antigravity PreToolUse hook: deterministically block forbidden writes & commands.

Blocks:
  1. Manual edits to auto-generated codegen files (`desktop/src/api/generated/*`).
  2. Writes into secret paths (`keystore/*`).
  3. Tampering with repository gate/hook scripts when running inside an isolated `evolve/*` worktree.
  4. Outward/destructive commands (`git push`, `git reset --hard`, `git clean -fd`).
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent

FORBIDDEN_CMD_PATTERNS: list[tuple[re.Pattern[str], str]] = [
    (
        re.compile(r"(^|[\s;&|])git\s+push(\s|$)", re.I),
        "PreToolUse 物理拦截：禁止执行 `git push`（Mio 仅限纯本地 main 开发）。",
    ),
    (
        re.compile(r"(^|[\s;&|])git\s+reset\s+--hard(\s|$)", re.I),
        "PreToolUse 物理拦截：破坏性 `git reset --hard` 需用户明确授权。",
    ),
    (
        re.compile(r"(^|[\s;&|])git\s+clean\b(?=[^\n;&|]*-(?:[a-zA-Z]*f))(?=[^\n;&|]*-(?:[a-zA-Z]*d))", re.I),
        "PreToolUse 物理拦截：破坏性 `git clean`（含 -f 与 -d）需用户明确授权。",
    ),
    (
        re.compile(r"(^|[\s;&|])rm\b(?=[^\n;&|]*-(?:[a-zA-Z]*r))(?=[^\n;&|]*-(?:[a-zA-Z]*f))[^\n;&|]*\s+(/|~|\*|\.\.)(\s|$)", re.I),
        "PreToolUse 物理拦截：高危递归删除命令被拦截。",
    ),
]

WORKTREE_FORBIDDEN_CMD_PATTERNS: list[tuple[re.Pattern[str], str]] = [
    (
        re.compile(r"(^|[\s;&|])git\s+(?:checkout|switch)\s+(?:-f\s+)?main(\s|$)", re.I),
        "PreToolUse 物理拦截：隔离 worktree 内禁止切回 main 分支。",
    ),
    (
        re.compile(r"(^|[\s;&|])git\s+merge(\s|$)", re.I),
        "PreToolUse 物理拦截：隔离 worktree 内禁止执行 git merge（必须人工审阅合并）。",
    ),
]

WORKTREE_WRITE_HINT_RE = re.compile(
    r"(?:>|>>|\bSet-Content\b|\bOut-File\b|\bAdd-Content\b|\bRemove-Item\b|\bCopy-Item\b|\bMove-Item\b|\bdel\b|\brm\b|\bmv\b|\bcp\b|\btee\b|\bgit\s+apply\b|\bpatch\b|\bsed\s+-i\b|\bwrite_text\b|\bwrite_bytes\b|\bshutil\.|\bopen\s*\([^)]*['\"][wa])",
    re.I,
)

GATE_PROTECTED_PREFIXES = (
    "core-rs/clippy.toml",
    "tools/check_docs_and_contracts.py",
    "tools/doc_and_harness_gardener.py",
    "tools/pre_commit_check.py",
    "tools/test_gates.py",
    "tools/test_doc_gardener.py",
    "tools/test_qa_v3_gates.py",
    "tools/ast_gate.py",
    "tools/hygiene_gate.py",
    "tools/schema_contract_gate.py",
    "tools/full_contract_coverage_gate.py",
    "tools/codegen/generate_ts_contracts.py",
    "tools/ast-rules/",
    "tools/agent-hooks/",
    "tools/qa_runners/",
    ".agents/hooks.json",
    "docs/specs/full_surface_registry.json",
    "desktop/scripts/check-gates.mjs",
    "desktop/scripts/dom-a11y-gate.mjs",
)


def _norm_path(raw: str) -> str:
    return raw.replace("\\", "/").strip()


def evaluate_pre_tool(payload: dict) -> dict[str, str]:
    tool_call = payload.get("toolCall") or {}
    name = str(tool_call.get("name") or "")
    args = tool_call.get("args") or {}
    cwd = _norm_path(str(payload.get("cwd") or ""))

    if name == "run_command":
        cmd = str(args.get("CommandLine") or args.get("command") or "")
        for pat, reason in FORBIDDEN_CMD_PATTERNS:
            if pat.search(cmd):
                return {"decision": "deny", "reason": reason}
        in_evolve_worktree = ".mio-evolver-worktrees/" in cwd.lower() or ".mio-evolver-worktrees/" in _norm_path(cmd).lower()
        if in_evolve_worktree:
            for pat, reason in WORKTREE_FORBIDDEN_CMD_PATTERNS:
                if pat.search(cmd):
                    return {"decision": "deny", "reason": reason}
            cmd_norm = _norm_path(cmd).lower()
            if WORKTREE_WRITE_HINT_RE.search(cmd):
                for protected in GATE_PROTECTED_PREFIXES:
                    p_low = protected.rstrip("/").lower()
                    if p_low in cmd_norm:
                        return {
                            "decision": "deny",
                            "reason": f"PreToolUse 物理拦截：隔离进化分支严禁通过命令行篡改门禁/契约文件 `{protected}`。",
                        }
        return {}

    if name in ("write_file", "edit_file"):
        target = _norm_path(str(args.get("Path") or args.get("path") or ""))
        low = target.lower()

        if "/desktop/src/api/generated/" in low or low.startswith("desktop/src/api/generated/"):
            return {
                "decision": "deny",
                "reason": (
                    "PreToolUse 物理拦截：严禁手工编辑自动生成目录 `desktop/src/api/generated/`！"
                    "请修改唯一真源 `core-rs/crates/mio-model/src/*.rs` 后运行 "
                    "`python tools/codegen/generate_ts_contracts.py`。"
                ),
            }

        if "/keystore/" in low or low.startswith("keystore/"):
            return {
                "decision": "deny",
                "reason": "PreToolUse 物理拦截：严禁修改或写入 `keystore/` 密钥目录。",
            }

        # Anti-cheat: inside isolated `.mio-evolver-worktrees/` branches, builders may NEVER weaken gates
        in_evolve_worktree = ".mio-evolver-worktrees/" in low or ".mio-evolver-worktrees/" in cwd.lower()
        if in_evolve_worktree:
            for protected in GATE_PROTECTED_PREFIXES:
                if protected.endswith("/"):
                    matched = f"/{protected}" in low or low.startswith(protected)
                else:
                    matched = low == protected or low.endswith(f"/{protected}")
                if matched:
                    return {
                        "decision": "deny",
                        "reason": (
                            f"PreToolUse 反作弊拦截：隔离工作树内禁止修改门禁或钩子文件（`{protected}`）。"
                            "请修复业务代码根因，绝不允许通过放宽门禁过关。"
                        ),
                    }
    return {}


def main() -> None:
    try:
        payload = json.loads(sys.stdin.read() or "{}")
    except Exception:
        print("{}")
        return
    print(json.dumps(evaluate_pre_tool(payload), ensure_ascii=False))


if __name__ == "__main__":
    main()
