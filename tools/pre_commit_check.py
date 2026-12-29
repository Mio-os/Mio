#!/usr/bin/env python3
"""Fast local pre-commit physical gate for Mio (runs in ~2-5s).

Enforces:
  1. Never stage secrets/cache or retired zero-baseline files (`keystore/`, `.env*`, `local.properties`, `__pycache__/`, `*.pyc`, `*.tsbuildinfo`, `desktop/scripts/style-pack-baseline.json`, `tools/style_socket_baseline.json`).
  2. Hard line limits + 85% early yellow warnings on staged source files:
     - prod .kt/.ts/.tsx/.css <= 600 (warn > 510)
     - prod .rs <= 800 excluding #[cfg(test)] (warn > 680)
     - test files <= 800
  3. Full `docGate` + `contractGate` + `hygieneGate`.
  4. Gate self-tests (`tools/test_gates.py`) when any `tools/*.py` file is staged.
  5. Desktop architecture gates when any `desktop/src/` or `desktop/scripts/` gate file is staged.
  6. Android `styleSocketGate` and `popoverGate` when any Android `.kt` or gate script is staged.
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUST_TEST_MOD_RE = re.compile(r"#\[cfg\((?:test|all\([^)]*\btest\b[^)]*\))\)\]")
TEST_SOURCE_DIR_RE = re.compile(
    r"(^|/)src/(?:test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/"
)
DESKTOP_GATE_SCRIPTS = frozenset(
    {
        "desktop/scripts/check-gates.mjs",
        "desktop/scripts/stylePackGates.mjs",
        "desktop/scripts/stylePurityScanner.mjs",
        "desktop/scripts/devPackIsolationGate.mjs",
        "desktop/scripts/devStylePackStripPlugin.mjs",
        "desktop/scripts/verify-release-strip.mjs",
    }
)
RETIRED_BASELINE_PATHS = frozenset(
    {
        "desktop/scripts/style-pack-baseline.json",
        "tools/style_socket_baseline.json",
    }
)
PROD_RS_WARN_THRESHOLD = 680   # 85% of 800
PROD_UI_WARN_THRESHOLD = 510   # 85% of 600
LINE_EXEMPT_PREFIXES = (
    "android/client/renderengine/src/main/java/org/intellij/markdown/",
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
    "desktop/src/api/generated/",
)


def staged_files(root: Path = ROOT) -> list[str]:
    proc = subprocess.run(
        ["git", "diff", "--cached", "--name-only", "--diff-filter=ACMR"],
        cwd=root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=True,
    )
    return [line.strip().replace("\\", "/") for line in proc.stdout.splitlines() if line.strip()]


ENV_ALLOWED_NAMES = frozenset({".env.example", ".env.sample", ".env.template"})


def check_forbidden_paths(files: list[str], errors: list[str]) -> None:
    for raw in files:
        rel = raw.replace("\\", "/")
        name = rel.rsplit("/", 1)[-1]
        if rel.startswith("keystore/") or "/keystore/" in rel:
            errors.append(f"pre-commit: 严禁将密钥目录 `{rel}` 提交入库！")
        if name == "local.properties":
            errors.append(f"pre-commit: 严禁将本机环境配置 `{rel}` 提交入库！")
        if (name == ".env" or name.startswith(".env.")) and name not in ENV_ALLOWED_NAMES:
            errors.append(f"pre-commit: 严禁将敏感环境变量文件 `{rel}` 提交入库！")
        if "__pycache__/" in rel or rel.endswith(".pyc"):
            errors.append(f"pre-commit: 禁止将 Python 字节码缓存 `{rel}` 提交入库")
        if rel.endswith(".tsbuildinfo"):
            errors.append(f"pre-commit: 禁止将 TypeScript 增量构建缓存 `{rel}` 提交入库")
        if rel.lower() in RETIRED_BASELINE_PATHS:
            errors.append(
                f"pre-commit: 已退役基线文件 `{rel}` 禁止重新提交入库（双端已全面零基线 0 容忍，严禁基线复辟！）"
            )


def check_staged_line_limits(
    files: list[str],
    errors: list[str],
    warnings: list[str] | None = None,
    root: Path = ROOT,
) -> None:
    for raw in files:
        rel = raw.replace("\\", "/")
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
            bool(TEST_SOURCE_DIR_RE.search(rel))
            or "/test/" in rel
            or "/tests/" in rel
            or rel.startswith("android/app/baselineprofile/")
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


def needs_desktop_gates(files: list[str]) -> bool:
    for raw in files:
        rel = raw.replace("\\", "/")
        if rel.startswith("desktop/src/") or rel in DESKTOP_GATE_SCRIPTS:
            return True
    return False


def needs_android_style_socket_gate(files: list[str]) -> bool:
    for raw in files:
        rel = raw.replace("\\", "/")
        if rel.startswith("tools/style_socket_") and rel.endswith(".py"):
            return True
        if rel.endswith(".kt") and rel.startswith(
            ("android/app/", "android/feature/", "android/client/", "android/platform/", "android/api/")
        ):
            return True
    return False


def needs_android_popover_gate(files: list[str]) -> bool:
    for raw in files:
        rel = raw.replace("\\", "/")
        if rel in ("tools/popover_gate.py", "tools/style_socket_lexer.py", "tools/dimens_gate.py"):
            return True
        if rel.endswith(".kt") and rel.startswith(
            ("android/app/", "android/feature/", "android/client/", "android/platform/", "android/api/")
        ):
            return True
    return False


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

    # Always run docGate + contractGate + hygieneGate (~0.5s)
    res = subprocess.run(
        [sys.executable, str(ROOT / "tools" / "check_docs_and_contracts.py")],
        cwd=ROOT,
    )
    if res.returncode != 0:
        return res.returncode

    # If any gate/tool script changed, run positive & negative gate self-tests (~0.2s)
    if any(f.startswith("tools/") and f.endswith(".py") for f in files):
        res_tests = subprocess.run(
            [sys.executable, str(ROOT / "tools" / "test_gates.py")],
            cwd=ROOT,
        )
        if res_tests.returncode != 0:
            return res_tests.returncode

    # If desktop/src/ or desktop gate scripts changed, run Desktop architecture gates (~0.3s)
    if needs_desktop_gates(files):
        res_desk = subprocess.run(
            ["node", str(ROOT / "desktop" / "scripts" / "check-gates.mjs")],
            cwd=ROOT / "desktop",
        )
        if res_desk.returncode != 0:
            return res_desk.returncode

    # If Android Kotlin code changed, run CPU-socket style gate (~0.3s)
    if needs_android_style_socket_gate(files):
        res_sock = subprocess.run(
            [sys.executable, str(ROOT / "tools" / "style_socket_gate.py")],
            cwd=ROOT,
        )
        if res_sock.returncode != 0:
            return res_sock.returncode

    # If Android Kotlin code or popover gate changed, run popover adoption gate (~0.2s)
    if needs_android_popover_gate(files):
        res_pop = subprocess.run(
            [sys.executable, str(ROOT / "tools" / "popover_gate.py")],
            cwd=ROOT,
        )
        if res_pop.returncode != 0:
            return res_pop.returncode

    # Best-effort automatic Cargo debug cache ceiling guard (never blocks commit, keeps D: safe)
    subprocess.run(
        [sys.executable, str(ROOT / "tools" / "prune_dev_cache.py")],
        cwd=ROOT,
        check=False,
    )

    print(f"pre-commit ✓ 已放行（{len(files)} 个暂存文件全部通过物理卡口）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
