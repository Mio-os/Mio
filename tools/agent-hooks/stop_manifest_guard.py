#!/usr/bin/env python3
"""Antigravity Stop hook: physically block premature victory when an active manifest still has passes=false."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent


def evaluate_stop(payload: dict, root: Path = ROOT) -> dict[str, str]:
    # Only gate normal model stop attempts; never trap errors, user cancel, or already-continued loops
    reason = str(payload.get("terminationReason") or "NO_TOOL_CALL")
    if reason != "NO_TOOL_CALL":
        return {}
    if payload.get("continuationActive"):
        return {}

    active_dir = root / "docs" / "exec-plans" / "active"
    if not active_dir.is_dir():
        return {}

    unmet: list[str] = []
    for mf in sorted(active_dir.glob("*manifest*.json")):
        try:
            data = json.loads(mf.read_text(encoding="utf-8"))
        except Exception:
            continue
        items = data.get("items", [])
        pending = [it for it in items if not it.get("passes", False)]
        if pending:
            ids = ", ".join(str(it.get("id", "?")) for it in pending[:10])
            more = f" (+{len(pending) - 10} more)" if len(pending) > 10 else ""
            unmet.append(
                f"{mf.relative_to(root).as_posix()}: {len(pending)}/{len(items)} items still passes=false ({ids}{more})"
            )

    if not unmet:
        return {}

    return {
        "decision": "continue",
        "reason": (
            "Stop Hook 物理拦截提前交差：仍有未归零的全量清单项——"
            + " ; ".join(unmet)
            + "。请继续逐项完成并实测验证后再宣布完工。"
        ),
    }


def main() -> None:
    try:
        payload = json.loads(sys.stdin.read() or "{}")
    except Exception:
        print("{}")
        return
    print(json.dumps(evaluate_stop(payload, ROOT), ensure_ascii=False))


if __name__ == "__main__":
    main()
