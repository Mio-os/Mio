#!/usr/bin/env python3
"""Mechanical code-hygiene gate (hygieneGate) for Mio.

Prevents recurring small detail regressions across Rust & Kotlin:
  H1. Kotlin `runCatching { ... }.onSuccess { ... }` without `.onFailure` / `.getOr*` / `.exceptionOrNull()`
      or explicit `// best-effort:` rationale (prevents silent error swallowing).
  H2. Kotlin typed empty `catch (x: Type) {}` with neither handling nor rationale comment.
  H3. Rust `core-rs/crates/` production `.stderr(Stdio::null())` dropping subprocess crash diagnostics.
  H4. Android `feature/**/*ViewModel.kt` combining Repository flows into `loaded = false` skeleton state
      without `.catch` / `.onStart` / resilient fallback.
"""

from __future__ import annotations

import re
from pathlib import Path

KOTLIN_ROOTS = ("app", "feature", "core", "client", "platform")
TYPED_EMPTY_CATCH_RE = re.compile(r"\bcatch\s*\(\s*[A-Za-z_][A-Za-z0-9_]*\s*:\s*[^)]+\)\s*\{\s*\}")
RS_STDERR_NULL_RE = re.compile(r"\.stderr\s*\(\s*(?:std::process::)?Stdio::null\(\s*\)\s*\)")


def _find_matching_brace(text: str, open_pos: int) -> int:
    depth = 0
    in_str: str | None = None
    in_line_comment = False
    in_block_comment = False
    i = open_pos
    n = len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
            i += 1
            continue
        if in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 2
                continue
            i += 1
            continue
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == in_str:
                in_str = None
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_block_comment = True
            i += 2
            continue
        if ch in ('"', "'"):
            in_str = ch
            i += 1
            continue
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _iter_prod_kotlin(root: Path):
    for top in KOTLIN_ROOTS:
        base = root / top
        if not base.is_dir():
            continue
        for p in sorted(base.rglob("*.kt")):
            parts = p.parts
            if "build" in parts or "test" in parts or "androidTest" in parts or "jvmTest" in parts:
                continue
            yield p


def _check_kotlin_run_catching(rel: str, text: str, errors: list[str]) -> None:
    idx = 0
    while True:
        pos = text.find("runCatching", idx)
        if pos < 0:
            break
        idx = pos + len("runCatching")
        if pos > 0 and (text[pos - 1].isalnum() or text[pos - 1] == "_"):
            continue
        j = idx
        while j < len(text) and text[j] in " \t\r\n":
            j += 1
        if j >= len(text) or text[j] != "{":
            continue
        close_rc = _find_matching_brace(text, j)
        if close_rc < 0:
            continue

        # Follow chained calls `.onSuccess { ... }`, `.onFailure { ... }`, `.getOr...`, etc.
        cursor = close_rc + 1
        chain_names: list[str] = []
        chain_end = cursor
        while True:
            k = cursor
            while k < len(text) and text[k] in " \t\r\n":
                k += 1
            if k >= len(text) or text[k] != ".":
                break
            m = re.match(r"\.\s*([A-Za-z_][A-Za-z0-9_]*)", text[k:])
            if not m:
                break
            name = m.group(1)
            chain_names.append(name)
            after_name = k + m.end()
            while after_name < len(text) and text[after_name] in " \t\r\n":
                after_name += 1
            if after_name < len(text) and text[after_name] == "(":
                depth = 0
                q = after_name
                while q < len(text):
                    if text[q] == "(":
                        depth += 1
                    elif text[q] == ")":
                        depth -= 1
                        if depth == 0:
                            after_name = q + 1
                            break
                    q += 1
                while after_name < len(text) and text[after_name] in " \t\r\n":
                    after_name += 1
            if after_name < len(text) and text[after_name] == "{":
                end_blk = _find_matching_brace(text, after_name)
                if end_blk < 0:
                    break
                cursor = end_blk + 1
            else:
                cursor = after_name
            chain_end = cursor

        if "onSuccess" in chain_names:
            handled = any(
                n == "onFailure"
                or n.startswith("getOr")
                or n in ("exceptionOrNull", "fold", "recover", "recoverCatching")
                for n in chain_names
            )
            if not handled:
                line_start = text.rfind("\n", 0, pos) + 1
                prev_line_start = text.rfind("\n", 0, max(0, line_start - 1)) + 1
                context = text[prev_line_start:chain_end]
                if "best-effort:" not in context:
                    ln = text[:pos].count("\n") + 1
                    errors.append(
                        f"hygieneGate[H1]: {rel}:{ln} `runCatching {{ ... }}.onSuccess` 缺少 `.onFailure` / 诊断日志（禁止静默吞错；确属尽力而为请标注 `// best-effort: <原因>`）"
                    )


def _check_kotlin_empty_catch(rel: str, text: str, errors: list[str]) -> None:
    for m in TYPED_EMPTY_CATCH_RE.finditer(text):
        ln = text[: m.start()].count("\n") + 1
        errors.append(
            f"hygieneGate[H2]: {rel}:{ln} 出现无日志且无说明注释的空 `catch` 块（禁止静默吞错）"
        )


def _check_rust_stderr_null(root: Path, errors: list[str]) -> None:
    crates_dir = root / "core-rs" / "crates"
    if not crates_dir.is_dir():
        return
    for p in sorted(crates_dir.rglob("*.rs")):
        if "target" in p.parts or "tests" in p.parts:
            continue
        raw = p.read_text(encoding="utf-8")
        prod = raw.split("#[cfg(test)]", 1)[0]
        rel = p.relative_to(root).as_posix()
        for m in RS_STDERR_NULL_RE.finditer(prod):
            line_start = prod.rfind("\n", 0, m.start()) + 1
            line_end = prod.find("\n", m.end())
            line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
            if "best-effort:" in line:
                continue
            ln = prod[: m.start()].count("\n") + 1
            errors.append(
                f"hygieneGate[H3]: {rel}:{ln} 核心 crate 禁止 `.stderr(Stdio::null())` 丢弃子进程错误输出（请捕获有界 stderr 附入诊断）"
            )


def _check_viewmodel_skeleton_combine(rel: str, text: str, errors: list[str]) -> None:
    if not (rel.startswith("feature/") and rel.endswith("ViewModel.kt")):
        return
    if "combine(" in text and "loaded = false" in text and re.search(r"\b\w*Repo\.", text):
        has_guard = (
            ".onStart" in text
            or ".catch" in text
            or "resilient" in text.lower()
            or "combine-guarded:" in text
        )
        if not has_guard:
            errors.append(
                f"hygieneGate[H4]: {rel} 将远端 Repository 流接入含 `loaded = false` 骨架屏的 `combine(...)` 却未设置 `.catch` / `.onStart` / resilient 兜底（防止单流异常拖死整页）"
            )


def run_hygiene_gate(root: Path) -> list[str]:
    errors: list[str] = []
    for p in _iter_prod_kotlin(root):
        rel = p.relative_to(root).as_posix()
        text = p.read_text(encoding="utf-8")
        _check_kotlin_run_catching(rel, text, errors)
        _check_kotlin_empty_catch(rel, text, errors)
        _check_viewmodel_skeleton_combine(rel, text, errors)
    _check_rust_stderr_null(root, errors)
    return errors
