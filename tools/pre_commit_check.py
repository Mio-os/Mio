#!/usr/bin/env python3
"""Fast local pre-commit physical gate for Mio (runs in ~2-5s).

Enforces:
  1. Never stage secrets/cache (`keystore/`, `__pycache__/`, `*.pyc`, `desktop/tsconfig.tsbuildinfo`).
  2. Hard line limits on staged source files:
     - prod .kt/.ts/.tsx/.css <= 600
     - prod .rs <= 800 (excluding #[cfg(test)])
     - test files <= 800
  3. Full `docGate` + `contractGate` + `hygieneGate`.
  4. Desktop 18 architecture gates when any `desktop/src/` file is staged.
"""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LINE_EXEMPT_PREFIXES = (
    "client/renderengine/src/main/java/org/intellij/markdown/",
    "client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
)


def staged_files() -> list[str]:
    proc = subprocess.run(
        ["git", "diff", "--cached", "--name-only", "--diff-filter=ACM"],
        cwd=ROOT,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=True,
    )
    return [line.strip().replace("\\", "/") for line in proc.stdout.splitlines() if line.strip()]


def check_forbidden_paths(files: list[str], errors: list[str]) -> None:
    for rel in files:
        if rel.startswith("keystore/") or "/keystore/" in rel:
            errors.append(f"pre-commit: 严禁将密钥目录 `{rel}` 提交入库！")
        if "__pycache__/" in rel or rel.endswith(".pyc"):
            errors.append(f"pre-commit: 禁止将 Python 字节码缓存 `{rel}` 提交入库")
        if rel.endswith(".tsbuildinfo"):
            errors.append(f"pre-commit: 禁止将 TypeScript 增量构建缓存 `{rel}` 提交入库")


def check_staged_line_limits(files: list[str], errors: list[str]) -> None:
    for rel in files:
        if any(rel.startswith(p) for p in LINE_EXEMPT_PREFIXES):
            continue
        path = ROOT / rel
        if not path.is_file():
            continue
        suffix = path.suffix.lower()
        if suffix not in (".kt", ".rs", ".ts", ".tsx", ".css"):
            continue
        lines = path.read_text(encoding="utf-8", errors="ignore").splitlines()
        is_test = (
            "/test/" in rel
            or "/tests/" in rel
            or "/androidTest/" in rel
            or "/jvmTest/" in rel
            or rel.startswith("desktop/tests/")
        )
        if suffix == ".rs":
            if is_test:
                if len(lines) > 800:
                    errors.append(f"pre-commit[lineGate]: 测试 .rs 超 800 行硬门 ({len(lines)}): {rel}")
            else:
                prod_lines = len(lines)
                for idx, line in enumerate(lines):
                    if "#[cfg(test)]" in line:
                        prod_lines = idx
                        break
                if prod_lines > 800:
                    errors.append(f"pre-commit[lineGate]: 生产 .rs 超 800 行硬门 ({prod_lines}): {rel}")
        else:
            limit = 800 if is_test else 600
            if len(lines) > limit:
                errors.append(f"pre-commit[lineGate]: `{rel}` 超 {limit} 行硬门 ({len(lines)})")


def main() -> int:
    files = staged_files()
    if not files:
        return 0

    errors: list[str] = []
    check_forbidden_paths(files, errors)
    check_staged_line_limits(files, errors)

    if errors:
        for e in errors:
            print(f"✗ {e}", file=sys.stderr)
        return 1

    # Always run docGate + contractGate + hygieneGate (~0.5s)
    res = subprocess.run(
        [sys.executable, str(ROOT / "tools" / "check_docs_and_contracts.py")],
        cwd=ROOT,
    )
    if res.returncode != 0:
        return res.returncode

    # If desktop/src/ changed, run Desktop 18 architecture gates (~0.3s)
    if any(f.startswith("desktop/src/") for f in files):
        res_desk = subprocess.run(
            ["node", str(ROOT / "desktop" / "scripts" / "check-gates.mjs")],
            cwd=ROOT / "desktop",
        )
        if res_desk.returncode != 0:
            return res_desk.returncode

    print(f"pre-commit ✓ 已放行（{len(files)} 个暂存文件全部通过物理卡口）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
