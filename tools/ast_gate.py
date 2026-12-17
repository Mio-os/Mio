#!/usr/bin/env python3
"""True multi-language AST gate (ast-grep + ast-grep-py) for Mio.

Replaces fragile regex spot-checks with real Tree-sitter AST scanning across
Rust, Kotlin, TypeScript, and TSX:
  1. Executes declarative YAML rules in `tools/ast-rules/sgconfig.yml` via `sg scan`,
     filtering out Rust `#[cfg(test)]` modules using real AST ranges and honoring
     explicit `// best-effort:` / `// temp-dir-ok:` / `// ast-ok:` comments.
  2. Runs Tree-sitter structural checks via `ast_grep_py`:
     - Kotlin empty `catch (...) {}` blocks (AST-level, zero string/comment false positives).
     - Production control-flow nesting depth caps (Kotlin / Rust / TypeScript) to prevent
       10-level `if` pyramids from creeping back.

Usage:
  python tools/ast_gate.py                       # scan entire repository
  python tools/ast_gate.py --file <path>         # fast single-file scan (for PostToolUse hook)
  python tools/ast_gate.py --json                # machine-readable JSON output
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

from ast_grep_py import SgRoot

RUST_CFG_TEST_RE = re.compile(r"cfg\s*\(\s*(?:test|all\s*\([^)]*\btest\b)")

ROOT = Path(__file__).resolve().parent.parent
SG_CONFIG = ROOT / "tools" / "ast-rules" / "sgconfig.yml"

KT_PROD_ROOTS = ("app", "feature", "core", "client", "platform")
RS_PROD_ROOTS = ("core-rs/crates", "core-rs/platforms")
TS_PROD_ROOTS = ("desktop/src",)

VENDORED_EXEMPT_PREFIXES = (
    "client/renderengine/src/main/java/org/intellij/markdown/",
    "client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/",
)

# Calibrated control-flow nesting depth ceilings (blocks new 8-11 level pyramids)
MAX_NESTING_BY_LANG = {
    "kotlin": 6,
    "rust": 7,
    "typescript": 6,
    "tsx": 6,
}

CONTROL_NODE_KINDS = {
    "kotlin": {
        "if_expression",
        "when_expression",
        "for_statement",
        "while_statement",
        "do_while_statement",
        "try_expression",
    },
    "rust": {
        "if_expression",
        "match_expression",
        "for_expression",
        "while_expression",
        "loop_expression",
    },
    "typescript": {
        "if_statement",
        "switch_statement",
        "for_statement",
        "for_in_statement",
        "while_statement",
        "do_statement",
        "try_statement",
    },
    "tsx": {
        "if_statement",
        "switch_statement",
        "for_statement",
        "for_in_statement",
        "while_statement",
        "do_statement",
        "try_statement",
    },
}

FUNCTION_NODE_KINDS = {
    "kotlin": {"function_declaration"},
    "rust": {"function_item"},
    "typescript": {"function_declaration", "method_definition", "arrow_function", "function_expression"},
    "tsx": {"function_declaration", "method_definition", "arrow_function", "function_expression"},
}


def _find_sg_binary() -> str:
    for name in ("sg", "ast-grep"):
        found = shutil.which(name)
        if found:
            return found
    py_scripts = Path(sys.executable).parent / "Scripts"
    for name in ("sg.exe", "ast-grep.exe", "sg", "ast-grep"):
        cand = py_scripts / name
        if cand.is_file():
            return str(cand)
    raise RuntimeError("`ast-grep` (`sg`) CLI not found. Run: python -m pip install ast-grep-cli ast-grep-py")


def _rust_cfg_test_ranges(text: str) -> list[tuple[int, int]]:
    """Return 0-based (start_line, end_line) spans of Rust `#[cfg(test)]` items via AST."""
    root = SgRoot(text, "rust").root()
    spans: list[tuple[int, int]] = []
    for node in root.children():
        if node.kind() == "attribute_item" and RUST_CFG_TEST_RE.search(node.text()):
            nxt = node.next()
            while nxt is not None and nxt.kind() in ("attribute_item", "line_comment", "block_comment"):
                nxt = nxt.next()
            if nxt is not None:
                rng = nxt.range()
                spans.append((rng.start.line, rng.end.line))
    return spans


def _line_in_spans(line_0based: int, spans: list[tuple[int, int]]) -> bool:
    return any(s <= line_0based <= e for s, e in spans)


def _has_exception_comment(
    lines: list[str],
    start_line0: int,
    markers: tuple[str, ...],
    end_line0: int | None = None,
) -> bool:
    hi = end_line0 if end_line0 is not None else start_line0
    lo = max(0, start_line0 - 1)
    for idx in range(lo, min(len(lines), hi + 1)):
        low = lines[idx].lower()
        if any(m in low for m in markers):
            return True
    return False


def _run_sg_rules(root: Path, target_file: Path | None = None) -> list[dict]:
    sg_bin = _find_sg_binary()
    cmd = [sg_bin, "scan", "-c", str(root / "tools" / "ast-rules" / "sgconfig.yml"), "--json=compact"]
    if target_file is not None:
        try:
            rel_arg = target_file.resolve().relative_to(root.resolve()).as_posix()
        except ValueError:
            rel_arg = str(target_file)
        cmd.append(rel_arg)
    proc = subprocess.run(
        cmd,
        cwd=str(root),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode not in (0, 1):
        raise RuntimeError(f"sg scan failed (exit={proc.returncode}): {proc.stderr.strip()}")
    raw = proc.stdout.strip()
    if not raw:
        return []
    matches = json.loads(raw)

    findings: list[dict] = []
    file_cache: dict[str, tuple[list[str], list[tuple[int, int]]]] = {}
    for m in matches:
        rel = Path(m["file"]).as_posix()
        abs_path = (root / rel) if not Path(m["file"]).is_absolute() else Path(m["file"])
        try:
            rel = abs_path.resolve().relative_to(root.resolve()).as_posix()
        except ValueError:
            rel = abs_path.as_posix()
        rule_id = m["ruleId"]
        line0 = int(m["range"]["start"]["line"])
        end_line0 = int(m["range"]["end"]["line"])

        if rel not in file_cache:
            txt = abs_path.read_text(encoding="utf-8", errors="replace")
            spans = _rust_cfg_test_ranges(txt) if rel.endswith(".rs") else []
            file_cache[rel] = (txt.splitlines(), spans)
        lines, test_spans = file_cache[rel]

        # Skip matches inside Rust `#[cfg(test)]` modules accurately via AST ranges
        if rel.endswith(".rs") and _line_in_spans(line0, test_spans):
            continue

        # Honor explicit rationale markers where appropriate
        markers = ("ast-ok:",)
        if rule_id == "mio-rs-no-stderr-null":
            markers = ("best-effort:", "ast-ok:")
        elif rule_id == "mio-rs-no-temp-dir-in-crates":
            markers = ("temp-dir-ok:", "ast-ok:")
        if _has_exception_comment(lines, line0, markers, end_line0):
            continue

        findings.append(
            {
                "ruleId": rule_id,
                "file": rel,
                "line": line0 + 1,
                "message": m["message"].strip(),
                "snippet": m.get("text", "").strip().splitlines()[0][:100],
            }
        )
    return findings


def _check_kotlin_empty_catch(rel: str, text: str) -> list[dict]:
    root = SgRoot(text, "kotlin").root()
    lines = text.splitlines()
    out: list[dict] = []
    for node in root.find_all(kind="catch_block"):
        block = next((c for c in node.children() if c.kind() == "statements"), None)
        if block is not None and len(block.children()) > 0:
            continue
        # No statements inside catch block: allow only if an explicit comment explains why
        if "//" in node.text() or "/*" in node.text():
            continue
        line0 = node.range().start.line
        if _has_exception_comment(lines, line0, ("best-effort:", "ast-ok:")):
            continue
        out.append(
            {
                "ruleId": "mio-kt-no-empty-catch",
                "file": rel,
                "line": line0 + 1,
                "message": (
                    "[MIO-AST-KT-04] 禁止 Kotlin 空 catch {} 静默吞错。"
                    "请记录 MineLog.w(...) 并向用户/调用方返回明确状态，或写明 `// best-effort: <原因>`。"
                ),
                "snippet": node.text().strip().splitlines()[0][:100],
            }
        )
    return out


def _max_control_nesting(node, lang: str, current_depth: int, skip_spans: list[tuple[int, int]]) -> tuple[int, int]:
    """Return (max_depth, line_1based) inside `node`, flattening `else if` chains cleanly."""
    kind = node.kind()
    if lang == "rust" and skip_spans and _line_in_spans(node.range().start.line, skip_spans):
        return (current_depth, node.range().start.line + 1)

    ctrl_kinds = CONTROL_NODE_KINDS[lang]
    next_depth = current_depth
    best_depth = current_depth
    best_line = node.range().start.line + 1

    if kind in ctrl_kinds:
        # Don't charge extra nesting for `else if` chains (standard flat branch)
        parent = node.parent()
        is_else_if = False
        if kind in ("if_expression", "if_statement") and parent is not None:
            if parent.kind() == "else_clause":
                is_else_if = True
            elif (
                parent.kind() in ("if_expression", "if_statement")
                and node.prev() is not None
                and node.prev().text() == "else"
            ):
                is_else_if = True
            elif (
                parent.kind() == "control_structure_body"
                and parent.prev() is not None
                and parent.prev().text() == "else"
            ):
                is_else_if = True
        if not is_else_if:
            next_depth = current_depth + 1
            best_depth = next_depth

    for child in node.children():
        # Reset nesting counter inside nested lambdas/closures only if they are independent functions?
        # Keep counting inside lambdas within the same function to catch 10-level Kotlin/TS pyramids.
        cd, cl = _max_control_nesting(child, lang, next_depth, skip_spans)
        if cd > best_depth:
            best_depth, best_line = cd, cl
    return (best_depth, best_line)


def check_nesting_in_source(rel: str, text: str, lang: str, max_allowed: int | None = None) -> list[dict]:
    limit = max_allowed if max_allowed is not None else MAX_NESTING_BY_LANG[lang]
    lines = text.splitlines()
    root = SgRoot(text, lang).root()
    test_spans = _rust_cfg_test_ranges(text) if lang == "rust" else []
    findings: list[dict] = []

    fn_kinds = FUNCTION_NODE_KINDS[lang]
    # Walk top-level/member functions; avoid double-reporting nested functions inside a function
    for fn_kind in fn_kinds:
        for fn in root.find_all(kind=fn_kind):
            start_line0 = fn.range().start.line
            if lang == "rust" and _line_in_spans(start_line0, test_spans):
                continue
            # Skip anonymous inner arrow functions (parent function will already measure full depth)
            if fn_kind in ("arrow_function", "function_expression"):
                p = fn.parent()
                inside_fn = False
                while p is not None:
                    if p.kind() in fn_kinds:
                        inside_fn = True
                        break
                    p = p.parent()
                if inside_fn:
                    continue
            depth, peak_line = _max_control_nesting(fn, lang, 0, test_spans)
            if depth > limit:
                if _has_exception_comment(lines, start_line0, ("ast-ok:", "nesting-ok:")):
                    continue
                if _has_exception_comment(lines, peak_line - 1, ("ast-ok:", "nesting-ok:")):
                    continue
                findings.append(
                    {
                        "ruleId": f"mio-ast-{lang}-max-nesting",
                        "file": rel,
                        "line": peak_line,
                        "message": (
                            f"[MIO-AST-NESTING] 函数控制流嵌套达到 {depth} 层（上限 {limit} 层）。"
                            "请用卫语句早退（early return）、表驱动查表或拆出纯辅助函数拍平嵌套。"
                        ),
                        "snippet": lines[peak_line - 1].strip()[:100] if 0 < peak_line <= len(lines) else "",
                    }
                )
    return findings


def _classify_prod_file(rel: str) -> str | None:
    if any(rel.startswith(p) for p in VENDORED_EXEMPT_PREFIXES):
        return None
    if any(seg in rel.split("/") for seg in ("build", "target", "node_modules", "generated", "dist")):
        return None
    if rel.endswith(".kt"):
        if not any(rel.startswith(r + "/") for r in KT_PROD_ROOTS):
            return None
        if "/src/test/" in rel or "/src/androidTest/" in rel or "/src/jvmTest/" in rel:
            return None
        return "kotlin"
    if rel.endswith(".rs"):
        if not any(rel.startswith(r + "/") for r in RS_PROD_ROOTS):
            return None
        if "/tests/" in rel or rel.endswith("_test.rs"):
            return None
        return "rust"
    if rel.endswith(".ts") or rel.endswith(".tsx"):
        if not any(rel.startswith(r + "/") for r in TS_PROD_ROOTS):
            return None
        if rel.endswith((".test.ts", ".test.tsx", ".d.ts")):
            return None
        return "tsx" if rel.endswith(".tsx") else "typescript"
    return None


def _iter_prod_files(root: Path) -> list[tuple[Path, str, str]]:
    out: list[tuple[Path, str, str]] = []
    for base in (*KT_PROD_ROOTS, *RS_PROD_ROOTS, *TS_PROD_ROOTS):
        d = root / base
        if not d.is_dir():
            continue
        for p in sorted(d.rglob("*")):
            if not p.is_file():
                continue
            rel = p.relative_to(root).as_posix()
            lang = _classify_prod_file(rel)
            if lang is not None:
                out.append((p, rel, lang))
    return out


def run_ast_gate(root: Path = ROOT, target_file: Path | None = None) -> list[dict]:
    findings: list[dict] = []

    if target_file is not None:
        abs_target = target_file if target_file.is_absolute() else (root / target_file)
        if not abs_target.is_file():
            return []
        try:
            rel = abs_target.resolve().relative_to(root.resolve()).as_posix()
        except ValueError:
            return []
        lang = _classify_prod_file(rel)
        if lang is None:
            return []
        findings.extend(_run_sg_rules(root, abs_target))
        txt = abs_target.read_text(encoding="utf-8", errors="replace")
        if lang == "kotlin":
            findings.extend(_check_kotlin_empty_catch(rel, txt))
        findings.extend(check_nesting_in_source(rel, txt, lang))
        return findings

    # Full repo scan
    findings.extend(_run_sg_rules(root))
    for abs_p, rel, lang in _iter_prod_files(root):
        txt = abs_p.read_text(encoding="utf-8", errors="replace")
        if lang == "kotlin":
            findings.extend(_check_kotlin_empty_catch(rel, txt))
        findings.extend(check_nesting_in_source(rel, txt, lang))
    return findings


def main() -> int:
    parser = argparse.ArgumentParser(description="Mio multi-language Tree-sitter AST gate.")
    parser.add_argument("--file", type=Path, default=None, help="Scan a single file (fast mode for PostToolUse hook)")
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    args = parser.parse_args()

    findings = run_ast_gate(ROOT, args.file)
    if args.json:
        print(json.dumps({"ok": len(findings) == 0, "count": len(findings), "findings": findings}, ensure_ascii=False, indent=2))
    else:
        if not findings:
            scope = args.file.as_posix() if args.file else "全仓 Rust / Kotlin / TypeScript"
            print(f"astGate ✓ {scope} Tree-sitter AST 规则与嵌套复杂度校验通过（0 违规）")
        else:
            print(f"astGate ✗ 发现 {len(findings)} 处 AST 违规：", file=sys.stderr)
            for f in findings:
                print(f"  - {f['file']}:{f['line']} [{f['ruleId']}] {f['message']}", file=sys.stderr)
                if f.get("snippet"):
                    print(f"      code: {f['snippet']}", file=sys.stderr)
    return 0 if not findings else 1


if __name__ == "__main__":
    raise SystemExit(main())
