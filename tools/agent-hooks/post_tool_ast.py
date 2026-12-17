#!/usr/bin/env python3
"""Antigravity PostToolUse hook: silent on clean edits, instant AST remediation on violations."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / "tools"))
from ast_gate import run_ast_gate  # noqa: E402


def evaluate_post_tool(payload: dict, root: Path = ROOT) -> dict[str, str]:
    if payload.get("error"):
        return {}
    tool_call = payload.get("toolCall") or {}
    name = str(tool_call.get("name") or "")
    if name not in ("write_file", "edit_file"):
        return {}
    args = tool_call.get("args") or {}
    raw_path = str(args.get("Path") or args.get("path") or "").strip()
    if not raw_path:
        return {}

    target = Path(raw_path)
    if not target.is_absolute():
        target = root / target
    if not target.is_file():
        return {}

    findings = run_ast_gate(root, target)
    if not findings:
        # Silent Success: preserve context tokens
        return {}

    lines = [
        f"Edit written to {raw_path}, BUT PostToolUse AST gate caught {len(findings)} violation(s) — FIX IMMEDIATELY:"
    ]
    for f in findings[:8]:
        lines.append(f"- {f['file']}:{f['line']} [{f['ruleId']}] {f['message']}")
    return {"overwriteResult": "\n".join(lines)}


def main() -> None:
    try:
        payload = json.loads(sys.stdin.read() or "{}")
    except Exception:
        print("{}")
        return
    print(json.dumps(evaluate_post_tool(payload, ROOT), ensure_ascii=False))


if __name__ == "__main__":
    main()
