#!/usr/bin/env python3
"""Android Kotlin dimension-slot mechanical gate (`dimensGate`).

Enforces Mio's 4-tier dimension boundary across production Kotlin files:
  - Scans `android/app/`, `android/client/`, `android/feature/`, `android/platform/` (excluding tests, baselineprofile,
    vendored markdown/MCU trees, and canonical token definition files).
  - Full template-aware Kotlin lexer strips line comments, nested block comments,
    char literals, regular strings, and raw strings (including 4+ trailing quotes
    and nested `${...}` template expressions) while preserving line numbers.
  - Rejects bare non-zero `.dp`, `.sp`, and `Dp(...)` literals inside production
    functions, class bodies, and inline lambdas (including `.5.dp`, `1_000.dp`,
    `12f.dp`, `(-12).dp`, `Dp(value = 12f)`).
  - Allows named `val` dimension definitions at file top level, top-level `object`
    bodies, and `companion object` bodies (without inline `{` blocks), plus `@Preview`
    functions (block-body and expression-body).
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

CODE_ROOTS = ("android/app", "android/client", "android/feature", "android/platform")
EXEMPT_PREFIXES = (
    "android/client/renderengine/src/main/java/org/intellij/markdown/",
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/icon/imagevector/",
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
)
EXEMPT_FILES = frozenset(
    {
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Dimens.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/MioStyleKit.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceSpecPacks.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Type.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Shape.kt",
    }
)
TEST_SOURCE_DIR_RE = re.compile(
    r"(^|/)src/(?:test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/"
)

_NUM = r"(?:\d[\d_]*(?:\.\d[\d_]*)?|\.\d[\d_]*)"
UNIT_LIT_RE = re.compile(
    rf"(?<![\w.])(\d[\d_]*(?:\.\d[\d_]*)?)[fFlLdD]?\.(?:dp|sp)\b"
    rf"|(?<![\w])(\.\d[\d_]*)[fFlLdD]?\.(?:dp|sp)\b"
    rf"|\(\s*[+-]?\s*({_NUM})[fFlLdD]?\s*\)\.(?:dp|sp)\b"
    rf"|\bDp\(\s*(?:value\s*=\s*)?[+-]?({_NUM})[fFdD]?\s*\)"
)
CONST_DECL_RE = re.compile(
    r"^\s*(?:(?:private|internal|public)\s+)?(?:const\s+)?val\s+[A-Za-z][A-Za-z0-9_]*\s*(?::\s*(?:Dp|TextUnit)\s*)?="
)
PREVIEW_ANNOT_RE = re.compile(r"@Preview\b")
NON_FUN_DECL_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|abstract|final|open|sealed|data|inner|value|enum|annotation|expect|actual)\s+)*(?:class|interface|object)\b"
)
FUN_DECL_RE = re.compile(r"\bfun\b")
COMPANION_OBJ_RE = re.compile(r"^\s*(?:(?:public|private|internal)\s+)?companion\s+object\b")
TOP_OBJECT_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|data)\s+)*object\s+[A-Za-z_][A-Za-z0-9_]*\b"
)
DECL_START_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|protected|abstract|final|open|sealed|data|inner|value|enum|annotation|expect|actual|override|suspend|inline|tailrec|operator|infix|external|const|lateinit|vararg)\s+)*(?:fun|class|interface|object|companion|val|var|typealias)\b"
)
_EXPR_CONT_ENDINGS = ("=", "(", ",", ".", "+", "-", "*", "/", "&&", "||", "?:")


def strip_kotlin_comments_and_strings(src: str) -> str:
    """Strip Kotlin comments and string/char literals while preserving newlines and `${...}` code."""
    src = src.replace("\r\n", "\n").replace("\r", "\n")
    n = len(src)
    out: list[str] = []

    def skip_backtick_ident(i: int) -> int:
        out.append("`")
        i += 1
        while i < n and src[i] != "\n":
            ch = src[i]
            out.append(ch)
            i += 1
            if ch == "`":
                break
        return i

    def skip_line_comment(i: int) -> int:
        while i < n and src[i] != "\n":
            out.append(" ")
            i += 1
        return i

    def skip_block_comment(i: int) -> int:
        depth = 1
        out.append("  ")
        i += 2
        while i < n and depth > 0:
            if src[i] == "/" and i + 1 < n and src[i + 1] == "*":
                depth += 1
                out.append("  ")
                i += 2
            elif src[i] == "*" and i + 1 < n and src[i + 1] == "/":
                depth -= 1
                out.append("  ")
                i += 2
            else:
                out.append("\n" if src[i] == "\n" else " ")
                i += 1
        return i

    def skip_char(i: int) -> int:
        out.append("'")
        i += 1
        while i < n:
            ch = src[i]
            if ch == "\\" and i + 1 < n:
                out.append(" \n" if src[i + 1] == "\n" else "  ")
                i += 2
            elif ch == "'":
                out.append("'")
                i += 1
                break
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1
        return i

    def skip_raw_string(i: int) -> int:
        out.append('"""')
        i += 3
        while i < n:
            ch = src[i]
            if ch == '"':
                j = i
                while j < n and src[j] == '"':
                    j += 1
                run = j - i
                if run >= 3:
                    out.append(" " * (run - 3) + '"""')
                    i = j
                    break
                out.append(" " * run)
                i = j
                continue
            if ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("  ")
                i = scan_code(i + 2, stop_on_close_brace=True)
                continue
            out.append("\n" if ch == "\n" else " ")
            i += 1
        return i

    def skip_string(i: int) -> int:
        out.append('"')
        i += 1
        while i < n:
            ch = src[i]
            if ch == "\\" and i + 1 < n:
                out.append(" \n" if src[i + 1] == "\n" else "  ")
                i += 2
            elif ch == '"':
                out.append('"')
                i += 1
                break
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("  ")
                i = scan_code(i + 2, stop_on_close_brace=True)
                continue
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1
        return i

    def scan_code(i: int, stop_on_close_brace: bool = False) -> int:
        brace_depth = 1 if stop_on_close_brace else 0
        while i < n:
            ch = src[i]
            nxt = src[i + 1] if i + 1 < n else ""
            if ch == "/" and nxt == "/":
                i = skip_line_comment(i)
                continue
            if ch == "/" and nxt == "*":
                i = skip_block_comment(i)
                continue
            if ch == '"' and i + 2 < n and src[i + 1] == '"' and src[i + 2] == '"':
                i = skip_raw_string(i)
                continue
            if ch == '"':
                i = skip_string(i)
                continue
            if ch == "'":
                i = skip_char(i)
                continue
            if ch == "`":
                i = skip_backtick_ident(i)
                continue
            if stop_on_close_brace:
                if ch == "{":
                    brace_depth += 1
                    out.append("{")
                    i += 1
                    continue
                if ch == "}":
                    brace_depth -= 1
                    if brace_depth == 0:
                        # Replace template-closing brace with space so file brace depth stays unaffected
                        out.append(" ")
                        return i + 1
                    out.append("}")
                    i += 1
                    continue
            out.append(ch)
            i += 1
        return i

    scan_code(0, stop_on_close_brace=False)
    return "".join(out)


def scan_kotlin_source(src: str, rel: str = "<input>.kt") -> list[str]:
    """Return all bare `.dp`/`.sp`/`Dp(...)` offender strings for a single Kotlin file."""
    clean = strip_kotlin_comments_and_strings(src)
    offenders: list[str] = []

    scope_stack: list[str] = []  # "OBJECT" | "COMPANION" | "OTHER"
    pending_scope: str | None = None
    pending_scope_cont = False
    paren_depth = 0
    pending_const_rhs = False

    pending_preview = False
    preview_state = "NONE"  # NONE | HEADER | BLOCK | EXPR
    preview_paren_depth = 0
    preview_brace_depth = 0

    for idx, line in enumerate(clean.splitlines()):
        trimmed = line.strip()
        in_allowed_scope = (paren_depth == 0) and (
            (not scope_stack) or (scope_stack[-1] in ("OBJECT", "COMPANION"))
        )

        # 1. Track @Preview state machine
        if preview_state == "NONE":
            if PREVIEW_ANNOT_RE.search(trimmed):
                pending_preview = True
            if pending_preview:
                if FUN_DECL_RE.search(line):
                    pending_preview = False
                    preview_state = "HEADER"
                    preview_paren_depth = 0
                    preview_brace_depth = 0
                elif NON_FUN_DECL_RE.match(line):
                    pending_preview = False

        is_preview_line = preview_state != "NONE"
        if preview_state != "NONE":
            start_idx = 0
            if preview_state == "HEADER":
                m_fun = FUN_DECL_RE.search(line)
                if m_fun:
                    start_idx = m_fun.end()
            ci = start_idx
            while ci < len(line) and preview_state != "NONE":
                ch = line[ci]
                if preview_state == "HEADER":
                    if ch == "(":
                        preview_paren_depth += 1
                    elif ch == ")":
                        preview_paren_depth = max(0, preview_paren_depth - 1)
                    elif ch == "{" and preview_paren_depth == 0:
                        preview_state = "BLOCK"
                        preview_brace_depth = 1
                    elif ch == "=" and preview_paren_depth == 0:
                        preview_state = "EXPR"
                elif preview_state == "BLOCK":
                    if ch == "{":
                        preview_brace_depth += 1
                    elif ch == "}":
                        preview_brace_depth -= 1
                        if preview_brace_depth <= 0:
                            preview_state = "NONE"
                            preview_brace_depth = 0
                elif preview_state == "EXPR":
                    if ch == "(":
                        preview_paren_depth += 1
                    elif ch == ")":
                        preview_paren_depth = max(0, preview_paren_depth - 1)
                    elif ch == "{":
                        preview_brace_depth += 1
                    elif ch == "}":
                        preview_brace_depth = max(0, preview_brace_depth - 1)
                ci += 1
            if preview_state == "EXPR" and preview_paren_depth == 0 and preview_brace_depth == 0:
                if trimmed and not trimmed.endswith(_EXPR_CONT_ENDINGS):
                    preview_state = "NONE"

        # 2. Check top-level / object / companion object named val exemption (no inline `{` block or `;` chain)
        is_allowed_const_line = False
        if in_allowed_scope and "{" not in line and ";" not in line:
            if pending_const_rhs:
                if not trimmed:
                    pass
                elif (
                    not trimmed.startswith("@")
                    and not DECL_START_RE.match(line)
                    and not FUN_DECL_RE.search(line)
                ):
                    is_allowed_const_line = True
                    pending_const_rhs = trimmed.endswith("=")
                else:
                    pending_const_rhs = False
            elif CONST_DECL_RE.match(line) and not FUN_DECL_RE.search(line):
                is_allowed_const_line = True
                pending_const_rhs = trimmed.endswith("=")
            else:
                pending_const_rhs = False
        else:
            pending_const_rhs = False

        # 3. Check for bare non-zero .dp / .sp / Dp(...) literals
        if not is_preview_line and not is_allowed_const_line:
            hits: list[str] = []
            for m in UNIT_LIT_RE.finditer(line):
                raw_num = m.group(1) or m.group(2) or m.group(3) or m.group(4)
                if not raw_num:
                    continue
                try:
                    val = float(raw_num.replace("_", ""))
                except ValueError:
                    continue
                if val != 0.0:
                    hits.append(m.group(0))
            if hits:
                offenders.append(f"{rel}:{idx + 1} ({', '.join(hits)})")

        # 4. Update scope stack & paren depth for top-level objects & companion objects
        if pending_scope is not None and trimmed:
            is_cont = (
                paren_depth > 0
                or trimmed.startswith(("{", ":"))
                or (
                    pending_scope_cont
                    and not trimmed.startswith("@")
                    and not DECL_START_RE.match(line)
                )
            )
            if not is_cont:
                pending_scope = None
                pending_scope_cont = False

        if paren_depth == 0 and COMPANION_OBJ_RE.match(line) and not FUN_DECL_RE.search(line):
            pending_scope = "COMPANION"
            pending_scope_cont = trimmed.endswith((":", ",", "("))
        elif (
            paren_depth == 0
            and (not scope_stack)
            and TOP_OBJECT_RE.match(line)
            and not FUN_DECL_RE.search(line)
        ):
            pending_scope = "OBJECT"
            pending_scope_cont = trimmed.endswith((":", ",", "("))
        elif pending_scope is not None and trimmed:
            pending_scope_cont = trimmed.endswith((":", ",", "("))

        for ch in line:
            if ch == "(":
                paren_depth += 1
            elif ch == ")":
                paren_depth = max(0, paren_depth - 1)
            elif ch == ";" and paren_depth == 0:
                pending_scope = None
                pending_scope_cont = False
            elif ch == "{":
                if paren_depth == 0 and pending_scope is not None:
                    scope_stack.append(pending_scope)
                    pending_scope = None
                    pending_scope_cont = False
                else:
                    scope_stack.append("OTHER")
            elif ch == "}":
                if scope_stack:
                    scope_stack.pop()

    return offenders


def is_exempt_path(rel: str) -> bool:
    if TEST_SOURCE_DIR_RE.search(rel) or rel.startswith("android/app/baselineprofile/"):
        return True
    if any(rel.startswith(prefix) for prefix in EXEMPT_PREFIXES):
        return True
    if rel in EXEMPT_FILES or rel.endswith("Dimens.kt"):
        return True
    return False


def run_dimens_gate(root: Path = ROOT) -> list[str]:
    offenders: list[str] = []
    for top in CODE_ROOTS:
        top_dir = root / top
        if not top_dir.is_dir():
            offenders.append(f"dimensGate: 扫描根目录缺失 `{top}`（防空转 fail-closed）")
            continue
        for kt_file in sorted(top_dir.rglob("*.kt")):
            rel = kt_file.relative_to(root).as_posix()
            if "/build/" in f"/{rel}" or "/.gradle/" in f"/{rel}":
                continue
            if is_exempt_path(rel):
                continue
            offenders.extend(scan_kotlin_source(kt_file.read_text(encoding="utf-8"), rel))
    return offenders


def main() -> int:
    offenders = run_dimens_gate(ROOT)
    if not offenders:
        print(
            "dimensGate ✓ 全仓生产 Kotlin 零裸写 .dp/.sp 魔法字面量"
            "（全局走 StyleKit/Dimens，组件私有走文件顶层/object/companion object 命名 private val）"
        )
        return 0
    for item in offenders[:50]:
        print(f"dimensGate ✗ 裸写尺寸字面量: {item}", file=sys.stderr)
    print(
        f"dimensGate：发现 {len(offenders)} 处生产函数体内裸写 .dp/.sp——"
        "全局共享量改用 MaterialTheme.mioSpacing/mioShapes/mioIcons/mioControls/mioBorders 或 Dimens，"
        "单组件专属几何提为文件顶层命名 private val（参见 Dimens.kt / MioStyleKit.kt）",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
