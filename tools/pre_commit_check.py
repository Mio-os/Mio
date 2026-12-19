#!/usr/bin/env python3
"""Fast local pre-commit physical gate for Mio (runs in ~2-5s).

Enforces:
  1. Never stage secrets/cache (`keystore/`, `__pycache__/`, `*.pyc`, `desktop/tsconfig.tsbuildinfo`).
  2. Hard line limits + 85% early yellow warnings on staged source files:
     - prod .kt/.ts/.tsx/.css <= 600 (warn > 510)
     - prod .rs <= 800 excluding #[cfg(test)] (warn > 680)
     - test files <= 800
  3. Full `docGate` + `contractGate` + `fullSurfaceGate` + `astGate` + `hygieneGate` + `docGardener` (live doc/plugin metric & agent parity).
  4. Gate self-tests (`tools/test_gates.py`) when any `tools/` or `.agents/` config/script is staged.
  5. Desktop 21 architecture & TS AST gates + DOM/a11y audit when any `desktop/src/` file is staged.
"""

from __future__ import annotations

import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUST_TEST_MOD_RE = re.compile(r"#\[cfg\((?:test|all\([^)]*\btest\b[^)]*\))\)\]")
PROD_RS_WARN_THRESHOLD = 680   # 85% of 800
PROD_UI_WARN_THRESHOLD = 510   # 85% of 600
LINE_EXEMPT_PREFIXES = (
    "client/renderengine/src/main/java/org/intellij/markdown/",
    "client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
    "desktop/src/api/generated/",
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


def check_staged_line_limits(
    files: list[str],
    errors: list[str],
    warnings: list[str] | None = None,
    root: Path = ROOT,
) -> None:
    for rel in files:
        if any(rel.startswith(p) for p in LINE_EXEMPT_PREFIXES):
            continue
        path = root / rel
        if not path.is_file():
            continue
        suffix = path.suffix.lower()
        if suffix not in (".kt", ".rs", ".ts", ".tsx", ".css"):
            continue
        raw = path.read_text(encoding="utf-8", errors="ignore")
        lines = raw.splitlines()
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
                    if RUST_TEST_MOD_RE.search(line):
                        prod_lines = idx
                        break
                if prod_lines > 800:
                    errors.append(f"pre-commit[lineGate]: 生产 .rs 超 800 行硬门 ({prod_lines}): {rel}")
                elif prod_lines > PROD_RS_WARN_THRESHOLD and warnings is not None:
                    warnings.append(
                        f"pre-commit[lineWarn]: 生产 .rs 已达 {prod_lines}/800 行（超 85% 预警线，建议尽早按职责拆分）: {rel}"
                    )
        else:
            limit = 800 if is_test else 600
            if len(lines) > limit:
                errors.append(f"pre-commit[lineGate]: `{rel}` 超 {limit} 行硬门 ({len(lines)})")
            elif not is_test and len(lines) > PROD_UI_WARN_THRESHOLD and warnings is not None:
                warnings.append(
                    f"pre-commit[lineWarn]: `{rel}` 已达 {len(lines)}/600 行（超 85% 预警线，建议尽早拆分）"
                )


def main() -> int:
    files = staged_files()
    if not files:
        return 0

    errors: list[str] = []
    warnings: list[str] = []
    check_forbidden_paths(files, errors)
    check_staged_line_limits(files, errors, warnings)

    for w in warnings:
        print(f"⚠ {w}", file=sys.stderr)

    if errors:
        for e in errors:
            print(f"✗ {e}", file=sys.stderr)
        return 1

    # Always run docGate + contractGate + fullSurfaceGate + astGate + hygieneGate + docGardener
    res = subprocess.run(
        [sys.executable, str(ROOT / "tools" / "check_docs_and_contracts.py")],
        cwd=ROOT,
    )
    if res.returncode != 0:
        return res.returncode

    gardener_cmd = [sys.executable, str(ROOT / "tools" / "doc_and_harness_gardener.py")]
    in_ci_or_evolve_wt = (
        bool(os.environ.get("CI"))
        or os.environ.get("MIO_SKIP_GLOBAL_PLUGINS", "").strip().lower() in {"1", "true", "yes"}
        or ".mio-evolver-worktrees" in ROOT.as_posix().lower()
    )
    if in_ci_or_evolve_wt:
        gardener_cmd.append("--repo-only")
    res_gardener = subprocess.run(gardener_cmd, cwd=ROOT)
    if res_gardener.returncode != 0:
        return res_gardener.returncode

    # If any gate/tool/hook file changed, run positive & negative gate self-tests
    if any((f.startswith("tools/") or f.startswith(".agents/")) and f.endswith((".py", ".yml", ".json")) for f in files):
        res_tests = subprocess.run(
            [sys.executable, str(ROOT / "tools" / "test_gates.py")],
            cwd=ROOT,
        )
        if res_tests.returncode != 0:
            return res_tests.returncode

    # If desktop/src/ changed, run Desktop 21 architecture & TS AST gates + DOM/a11y audit
    if any(f.startswith("desktop/src/") for f in files):
        res_desk = subprocess.run(
            ["node", str(ROOT / "desktop" / "scripts" / "check-gates.mjs")],
            cwd=ROOT / "desktop",
        )
        if res_desk.returncode != 0:
            return res_desk.returncode
        res_dom = subprocess.run(
            ["node", str(ROOT / "desktop" / "scripts" / "dom-a11y-gate.mjs")],
            cwd=ROOT / "desktop",
        )
        if res_dom.returncode != 0:
            return res_dom.returncode

    print(f"pre-commit ✓ 已放行（{len(files)} 个暂存文件全部通过物理卡口）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
