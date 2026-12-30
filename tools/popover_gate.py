#!/usr/bin/env python3
"""Android popover adoption mechanical gate (`popoverGate`).

Enforces that every production call to `DropdownMenu` or `MioDropdownMenu` (including
`as` aliases, backticked identifiers, wildcard imports, fully-qualified calls, multi-line
imports, and semicolon-chained imports) lives in a file that adopts `AppPopover` in
non-`@Preview` production code.

Reuses `dimens_gate.strip_kotlin_comments_and_strings` (full Kotlin string-template
`${...}` and nested raw-string lexer), `style_socket_lexer`, and
`style_socket_rules.compute_preview_lines` to eliminate:
  - `${\"\"\"a\"\"\"}` string-template lexer desynchronization bypasses;
  - `@Preview`-only `AppPopover(...)` fake adoption bypasses;
  - multi-line / semicolon-chained / backticked alias import bypasses.

Exemptions:
  - `android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/`
    (hosts `AppPopover`, `MioDropdownMenu`, `ModelSelectMenu`, `EditorFields`).
  - `ExposedDropdownMenu` (form dropdown managed by Material 3) and `*DropdownMenuItem`.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import dimens_gate as dg  # noqa: E402
from style_socket_lexer import (  # noqa: E402
    mask_fun_decl_names,
    normalize_newlines,
    skip_balanced,
    unwrap_simple_backtick_idents,
)
from style_socket_rules import compute_preview_lines  # noqa: E402

CODE_ROOTS = ("android/app", "android/api", "android/feature", "android/client", "android/platform")
EXEMPT_PREFIXES = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/",
)
TEST_SOURCE_DIR_RE = re.compile(
    r"(^|/)src/(?:test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/"
)
SOCKET_MENU_IMPL_PREFIXES = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/",
    "android/client/stylepacks/src/main/java/com/mine/mio/core/designsystem/theme/style/packs/",
    "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/",
)
SOCKET_MENU_FUN_RE = re.compile(
    r"\b(?:override\s+fun\s+DropdownMenu|internal\s+fun\s+DefaultMioDropdownMenu)\s*\("
)

_ALIAS_IDENT_PAT = r"(?:[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`)"
IMPORT_OR_PKG_DIRECTIVE_RE = re.compile(
    r"(?:^|(?<=;))\s*(?:package|import)\s+"
    r"[A-Za-z_][A-Za-z0-9_]*(?:\s*\.\s*(?:\*|[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`))*"
    r"(?:\s+as\s+" + _ALIAS_IDENT_PAT + r")?",
    re.MULTILINE,
)
MENU_ALIAS_IMPORT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)+(?:(?:Mio)?DropdownMenu|DropdownMenuPopup|ModelSelectMenu)\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
POPOVER_ALIAS_IMPORT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)+AppPopover\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
DIRECT_OR_FQ_MENU_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.`])|(?:\b[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)+)(?:(?:Mio)?DropdownMenu|DropdownMenuPopup|ModelSelectMenu)\s*[({]"
)
DIRECT_OR_FQ_POPOVER_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.`])|(?:\b[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)+)AppPopover\s*[({]"
)


def _blank_preserve_newlines(text: str) -> str:
    return "".join("\n" if ch == "\n" else " " for ch in text)


def is_exempt_path(rel: str) -> bool:
    rel_norm = rel.replace("\\", "/")
    if TEST_SOURCE_DIR_RE.search(rel_norm) or rel_norm.startswith("android/app/baselineprofile/"):
        return True
    return any(rel_norm.startswith(prefix) for prefix in EXEMPT_PREFIXES)


def is_socket_menu_impl_path(rel: str) -> bool:
    rel_norm = rel.replace("\\", "/")
    return any(rel_norm.startswith(prefix) for prefix in SOCKET_MENU_IMPL_PREFIXES)


def _blank_socket_menu_impls(clean: str) -> str:
    """Blank ONLY `override fun DropdownMenu` / `internal fun DefaultMioDropdownMenu` bodies."""
    chars = list(clean)
    n = len(clean)
    for m in SOCKET_MENU_FUN_RE.finditer(clean):
        open_paren = m.end() - 1
        after_params = skip_balanced(clean, open_paren, "(", ")")
        if after_params is None:
            continue
        i = after_params
        while i < n and clean[i] in " \t\n":
            i += 1
        if i < n and clean[i] == ":":
            i += 1
            while i < n and clean[i] not in "{=":
                i += 1
        if i < n and clean[i] == "{":
            end_idx = skip_balanced(clean, i, "{", "}")
            if end_idx is not None:
                for k in range(m.start(), end_idx):
                    if chars[k] != "\n":
                        chars[k] = " "
    return "".join(chars)


def scan_kotlin_source(src: str, rel: str = "<input>.kt") -> list[str]:
    """Return popoverGate violation messages for a single Kotlin file."""
    norm = normalize_newlines(src)
    clean = dg.strip_kotlin_comments_and_strings(norm)
    clean_unwrapped = unwrap_simple_backtick_idents(clean)
    if is_socket_menu_impl_path(rel):
        clean_unwrapped = _blank_socket_menu_impls(clean_unwrapped)
    clean_norm = mask_fun_decl_names(clean_unwrapped)
    clean_lines = clean_norm.splitlines()
    preview_lines = compute_preview_lines(clean_lines)

    # Blank @Preview functions first so neither menu calls nor fake AppPopover calls inside @Preview count.
    prod_lines = [
        "" if idx in preview_lines else ln for idx, ln in enumerate(clean_lines)
    ]
    prod_with_imports = "\n".join(prod_lines)
    prod_code = IMPORT_OR_PKG_DIRECTIVE_RE.sub(
        lambda m: _blank_preserve_newlines(m.group(0)),
        prod_with_imports,
    )

    menu_count = len(DIRECT_OR_FQ_MENU_RE.findall(prod_code))
    menu_aliases = {m.group(1) for m in MENU_ALIAS_IMPORT_RE.finditer(clean_unwrapped)}
    for alias in sorted(menu_aliases):
        pat = re.compile(r"(?<![A-Za-z0-9_.`])" + re.escape(alias) + r"\s*[({]")
        menu_count += len(pat.findall(prod_code))

    if menu_count == 0:
        return []

    popover_count = len(DIRECT_OR_FQ_POPOVER_RE.findall(prod_code))
    popover_aliases = {m.group(1) for m in POPOVER_ALIAS_IMPORT_RE.finditer(clean_unwrapped)}
    for alias in sorted(popover_aliases):
        pat = re.compile(r"(?<![A-Za-z0-9_.`])" + re.escape(alias) + r"\s*[({]")
        popover_count += len(pat.findall(prod_code))

    if popover_count >= menu_count:
        return []

    return [
        f"[popoverGate] {rel} (发现 {menu_count} 处 DropdownMenu / MioDropdownMenu / DropdownMenuPopup / ModelSelectMenu，仅配套 {popover_count} 处 AppPopover)"
    ]


def run_popover_gate(root: Path = ROOT) -> list[str]:
    """Scan all Android Kotlin roots and return all popoverGate violations (fail-closed)."""
    offenders: list[str] = []
    scanned = 0
    for top in CODE_ROOTS:
        top_dir = root / top
        if not top_dir.is_dir():
            offenders.append(f"popoverGate: 扫描根目录缺失 `{top}`（防空转 fail-closed）")
            continue
        for kt_file in sorted(top_dir.rglob("*.kt")):
            rel = kt_file.relative_to(root).as_posix()
            if "/build/" in f"/{rel}" or "/.gradle/" in f"/{rel}":
                continue
            scanned += 1
            if is_exempt_path(rel):
                continue
            offenders.extend(scan_kotlin_source(kt_file.read_text(encoding="utf-8"), rel))
    if scanned == 0 and not offenders:
        offenders.append(f"popoverGate: 未扫描到任何 .kt 文件（root={root}，防空转 fail-closed）")
    return offenders


def main() -> int:
    offenders = run_popover_gate(ROOT)
    if not offenders:
        print(
            "popoverGate ✓ 所有非 @Preview 生产代码中的 DropdownMenu / MioDropdownMenu 锚点均已配套 AppPopover"
        )
        return 0
    for item in offenders[:50]:
        print(f"popoverGate ✗ {item}", file=sys.stderr)
    print(
        f"popoverGate：发现 {len(offenders)} 处菜单绕过 AppPopover 收口——"
        "会同时丢掉「无焦点 / 外点与二次点即收（拦截层）/ 返回键归属」三件事，参见 tools/popover_gate.py",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
