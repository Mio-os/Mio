#!/usr/bin/env python3
"""Kotlin lexical & structural helpers for Mio's `styleSocketGate`."""

from __future__ import annotations

import re

CLIP_CALL_START_RE = re.compile(r"\.clip\s*\(")
INTERMEDIATE_MODIFIER_RE = re.compile(r"^\s*\.[A-Za-z_][A-Za-z0-9_]*\b")
FOLLOWING_SURFACE_RE = re.compile(r"^\s*\.surface\s*\(")
NAMED_ARG_PREFIX_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*\s*=")
NAMED_STYLE_ARG_RE = re.compile(r"^style\s*=")
WITHOUT_OUTER_SHADOWS_RE = re.compile(r"\.withoutOuterShadows\s*\(\s*\)")

SIMPLE_BACKTICK_IDENT_RE = re.compile(r"`([A-Za-z_][A-Za-z0-9_]*)`")
KOTLIN_HARD_KEYWORDS = frozenset(
    {
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun",
        "if", "import", "in", "interface", "is", "null", "object", "package",
        "return", "super", "this", "throw", "true", "try", "typealias", "typeof",
        "val", "var", "when", "where", "while",
    }
)
FUN_KEYWORD_RE = re.compile(r"(?<![A-Za-z0-9_.`])fun(?![A-Za-z0-9_`])")
_EXPR_BEFORE_FUN_CHARS = frozenset("=(,:+-*/&|?>")
IDENT_TOKEN_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`")

PREVIEW_ANNOT_RE = re.compile(r"@Preview\b")
FUN_DECL_RE = re.compile(r"\bfun\b")
NON_FUN_DECL_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|abstract|final|open|sealed|data|inner|value|enum|annotation|expect|actual)\s+)*(?:class|interface|object)\b"
)
_EXPR_CONT_ENDINGS = ("=", "(", ",", ".", "+", "-", "*", "/", "&&", "||", "?:")
_MAX_MODIFIER_CHAIN_HOPS = 32


def normalize_newlines(src: str) -> str:
    return src.replace("\r\n", "\n").replace("\r", "\n")


def strip_kotlin_comments_only(src: str) -> str:
    """Strip Kotlin line/block comments while preserving string/char/backtick literals and line numbers."""
    src = normalize_newlines(src)
    n = len(src)
    out: list[str] = []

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

    def copy_backtick_ident(i: int) -> int:
        out.append("`")
        i += 1
        while i < n and src[i] != "\n":
            ch = src[i]
            out.append(ch)
            i += 1
            if ch == "`":
                break
        return i

    def copy_char(i: int) -> int:
        out.append("'")
        i += 1
        while i < n:
            ch = src[i]
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif ch == "'":
                out.append("'")
                i += 1
                break
            else:
                out.append(ch)
                i += 1
        return i

    def copy_raw_string(i: int) -> int:
        out.append('"""')
        i += 3
        while i < n:
            if src[i] == '"':
                j = i
                while j < n and src[j] == '"':
                    j += 1
                run = j - i
                out.append(src[i:j])
                i = j
                if run >= 3:
                    break
                continue
            if src[i] == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i = scan_code(i + 2, stop_on_close_brace=True)
                continue
            out.append(src[i])
            i += 1
        return i

    def copy_string(i: int) -> int:
        out.append('"')
        i += 1
        while i < n:
            ch = src[i]
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif ch == '"':
                out.append('"')
                i += 1
                break
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i = scan_code(i + 2, stop_on_close_brace=True)
                continue
            else:
                out.append(ch)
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
            if ch == "`":
                i = copy_backtick_ident(i)
                continue
            if ch == '"' and i + 2 < n and src[i + 1] == '"' and src[i + 2] == '"':
                i = copy_raw_string(i)
                continue
            if ch == '"':
                i = copy_string(i)
                continue
            if ch == "'":
                i = copy_char(i)
                continue
            if stop_on_close_brace:
                if ch == "{":
                    brace_depth += 1
                elif ch == "}":
                    brace_depth -= 1
                    out.append("}")
                    i += 1
                    if brace_depth == 0:
                        return i
                    continue
            out.append(ch)
            i += 1
        return i

    scan_code(0, stop_on_close_brace=False)
    return "".join(out)


def unwrap_simple_backtick_idents(clean: str) -> str:
    """Unwrap simple non-keyword backticked Kotlin identifiers (`` `Button` `` -> ``Button``) while preserving hard keywords."""
    return SIMPLE_BACKTICK_IDENT_RE.sub(
        lambda m: m.group(0) if m.group(1) in KOTLIN_HARD_KEYWORDS else m.group(1),
        clean,
    )


def skip_balanced(text: str, open_idx: int, open_ch: str, close_ch: str) -> int | None:
    depth = 1
    i = open_idx + 1
    n = len(text)
    is_angle = open_ch == "<" and close_ch == ">"
    while i < n and depth > 0:
        if is_angle and text[i] == "-" and i + 1 < n and text[i + 1] == ">":
            i += 2
            continue
        ch = text[i]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
        i += 1
    return i if depth == 0 else None


def mask_fun_decl_names(clean: str) -> str:
    """Replace ONLY the declared function name identifier in `fun ... Name(` with spaces.

    Preserves receiver types, default parameter values, return types, and single-line `= ...`
    or `{ ... }` bodies so S1/S6 scanners still inspect the rest of the line.
    """
    chars = list(clean)
    n = len(clean)
    for m in FUN_KEYWORD_RE.finditer(clean):
        prev = m.start() - 1
        while prev >= 0 and clean[prev].isspace():
            prev -= 1
        if prev >= 0 and clean[prev] in _EXPR_BEFORE_FUN_CHARS:
            continue
        k = m.end()
        while k < n and clean[k].isspace():
            k += 1
        # `fun interface Foo` is an interface declaration, not a function declaration.
        if clean.startswith("interface", k) and (
            k + 9 == n or not (clean[k + 9].isalnum() or clean[k + 9] == "_")
        ):
            continue
        # Optional generic type parameters: `fun <T : Comparable<T>> ...`
        if k < n and clean[k] == "<":
            end_lt = skip_balanced(clean, k, "<", ">")
            if end_lt is None:
                continue
            k = end_lt
            while k < n and clean[k].isspace():
                k += 1
        # Scan optional receiver (`Receiver<...>.`) and final declared name up to `(`.
        last_ident: tuple[int, int] | None = None
        while k < n:
            ch = clean[k]
            if ch.isspace():
                k += 1
                continue
            if ch == "(":
                # Function-type receiver like `(Int) -> Unit.foo(` vs actual parameter list `(`.
                if last_ident is None:
                    paren_end = skip_balanced(clean, k, "(", ")")
                    if paren_end is not None:
                        look = paren_end
                        while look < n and clean[look].isspace():
                            look += 1
                        if look < n and (clean[look : look + 2] == "->" or clean[look] == "."):
                            k = paren_end
                            continue
                break
            if ch == "<":
                end_lt = skip_balanced(clean, k, "<", ">")
                if end_lt is None:
                    last_ident = None
                    break
                k = end_lt
                continue
            if ch in ".?":
                k += 1
                continue
            if clean[k : k + 2] == "->":
                k += 2
                continue
            im = IDENT_TOKEN_RE.match(clean, k)
            if im:
                last_ident = (im.start(), im.end())
                k = im.end()
                continue
            last_ident = None
            break
        if last_ident is not None and k < n and clean[k] == "(":
            start, end = last_ident
            for idx in range(start, end):
                if chars[idx] != "\n":
                    chars[idx] = " "
    return "".join(chars)


def split_top_level_args(args: str) -> list[str]:
    items: list[str] = []
    paren = brace = bracket = 0
    start = 0
    for idx, ch in enumerate(args):
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif ch == "," and paren == 0 and brace == 0 and bracket == 0:
            piece = args[start:idx].strip()
            if piece:
                items.append(piece)
            start = idx + 1
    tail = args[start:].strip()
    if tail:
        items.append(tail)
    return items


def _extract_surface_style_arg(top_args: list[str]) -> str:
    for arg in top_args:
        if NAMED_STYLE_ARG_RE.match(arg):
            return arg
    if top_args and not NAMED_ARG_PREFIX_RE.match(top_args[0]):
        return top_args[0]
    return ""


def find_clip_before_surface_lines(clean: str) -> list[int]:
    """Return 1-based lines where `.clip(...)` precedes `.surface(...)` on the same chain without `.withoutOuterShadows()` on `style`."""
    hit_lines: list[int] = []
    n = len(clean)
    for m in CLIP_CALL_START_RE.finditer(clean):
        i = skip_balanced(clean, m.end() - 1, "(", ")")
        if i is None:
            continue
        for _ in range(_MAX_MODIFIER_CHAIN_HOPS):
            surf = FOLLOWING_SURFACE_RE.match(clean[i:])
            if surf:
                args_open = i + surf.end() - 1
                args_end = skip_balanced(clean, args_open, "(", ")")
                if args_end is not None:
                    top_args = split_top_level_args(clean[args_open + 1 : args_end - 1])
                    style_arg = _extract_surface_style_arg(top_args)
                    if not WITHOUT_OUTER_SHADOWS_RE.search(style_arg):
                        hit_lines.append(clean.count("\n", 0, m.start()) + 1)
                break
            mod = INTERMEDIATE_MODIFIER_RE.match(clean[i:])
            if not mod:
                break
            j = i + mod.end()
            while j < n and clean[j].isspace():
                j += 1
            progressed = False
            if j < n and clean[j] == "(":
                nxt = skip_balanced(clean, j, "(", ")")
                if nxt is None:
                    break
                j = nxt
                progressed = True
                while j < n and clean[j].isspace():
                    j += 1
            if j < n and clean[j] == "{":
                nxt = skip_balanced(clean, j, "{", "}")
                if nxt is None:
                    break
                j = nxt
                progressed = True
            if not progressed:
                break
            i = j
    return hit_lines


def compute_preview_lines(clean_lines: list[str]) -> set[int]:
    """Return 0-based line indices inside `@Preview` functions."""
    preview_lines: set[int] = set()
    pending_preview = False
    preview_state = "NONE"  # NONE | HEADER | BLOCK | EXPR
    paren_depth = 0
    brace_depth = 0

    for idx, line in enumerate(clean_lines):
        trimmed = line.strip()
        if preview_state == "NONE":
            if PREVIEW_ANNOT_RE.search(trimmed):
                pending_preview = True
            if pending_preview:
                if FUN_DECL_RE.search(line):
                    pending_preview = False
                    preview_state = "HEADER"
                    paren_depth = 0
                    brace_depth = 0
                elif NON_FUN_DECL_RE.match(line):
                    pending_preview = False

        if preview_state != "NONE":
            preview_lines.add(idx)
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
                        paren_depth += 1
                    elif ch == ")":
                        paren_depth = max(0, paren_depth - 1)
                    elif ch == "{" and paren_depth == 0:
                        preview_state = "BLOCK"
                        brace_depth = 1
                    elif ch == "=" and paren_depth == 0:
                        preview_state = "EXPR"
                elif preview_state == "BLOCK":
                    if ch == "{":
                        brace_depth += 1
                    elif ch == "}":
                        brace_depth -= 1
                        if brace_depth <= 0:
                            preview_state = "NONE"
                            brace_depth = 0
                elif preview_state == "EXPR":
                    if ch == "(":
                        paren_depth += 1
                    elif ch == ")":
                        paren_depth = max(0, paren_depth - 1)
                    elif ch == "{":
                        brace_depth += 1
                    elif ch == "}":
                        brace_depth = max(0, brace_depth - 1)
                ci += 1
            if preview_state == "EXPR" and paren_depth == 0 and brace_depth == 0:
                if trimmed and not trimmed.endswith(_EXPR_CONT_ENDINGS):
                    preview_state = "NONE"

    return preview_lines
