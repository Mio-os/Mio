#!/usr/bin/env python3
"""Configure Git to use versioned repository hooks under tools/git-hooks."""

from __future__ import annotations

import os
import stat
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HOOKS_DIR = ROOT / "tools" / "git-hooks"


def main() -> int:
    pre_commit = HOOKS_DIR / "pre-commit"
    if pre_commit.is_file():
        mode = pre_commit.stat().st_mode
        os.chmod(pre_commit, mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
    subprocess.run(
        ["git", "config", "core.hooksPath", "tools/git-hooks"],
        cwd=ROOT,
        check=True,
    )
    print("✓ Git hooksPath 已绑定至 tools/git-hooks（后续每次 git commit 自动触发物理卡口）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
