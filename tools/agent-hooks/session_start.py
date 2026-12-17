#!/usr/bin/env python3
"""Antigravity SessionStart hook: surface active ExecPlans & unfinished manifests once per session."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
ACTIVE_DIR = ROOT / "docs" / "exec-plans" / "active"


def build_session_notice(root: Path = ROOT) -> dict:
    active_dir = root / "docs" / "exec-plans" / "active"
    if not active_dir.is_dir():
        return {}
    lines: list[str] = []
    for mf in sorted(active_dir.glob("*manifest*.json")):
        try:
            data = json.loads(mf.read_text(encoding="utf-8"))
        except Exception:
            continue
        items = data.get("items", [])
        pending = [it for it in items if not it.get("passes", False)]
        if pending:
            ids = ", ".join(str(it.get("id", "?")) for it in pending[:8])
            more = f" (+{len(pending) - 8} more)" if len(pending) > 8 else ""
            lines.append(
                f"Active manifest `{mf.relative_to(root).as_posix()}`: "
                f"{len(items) - len(pending)}/{len(items)} passed; pending: {ids}{more}."
            )
    if not lines:
        return {}
    msg = "[mio-harness SessionStart] " + " ".join(lines)
    return {"injectSteps": [{"systemMessage": {"systemMessage": msg}}]}


def main() -> None:
    try:
        _ = sys.stdin.read()
    except Exception:
        pass
    print(json.dumps(build_session_notice(ROOT), ensure_ascii=False))


if __name__ == "__main__":
    main()
