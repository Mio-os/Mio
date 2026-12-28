#!/usr/bin/env python3
"""Android CPU-Socket StyleKit mechanical gate (`styleSocketGate`).

Enforces that ALL Android production UI modules outside `android/client/designsystem/`
and `android/client/datastore/` plug into standardized motherboard sockets instead of
bypassing StyleKits with raw Material3 controls or concrete style branches:

  - S1 (Raw Material3 Controls): Blocks unsocketed Material3 calls in files that
    import `androidx.compose.material3.*`:
      Switch / SingleChoiceSegmentedButtonRow / MultiChoiceSegmentedButtonRow /
      FilterChip / InputChip / AssistChip / Slider / AlertDialog / ModalBottomSheet /
      Card / OutlinedCard / ElevatedCard / Button / FilledTonalButton /
      OutlinedButton / OutlinedTextField.
  - S2 (Concrete Style Branching): Blocks concrete StyleKit IDs or SurfaceBaseKind
    branches (`ID_NEUMORPHISM`, `ID_LIQUID_GLASS`, `ID_CLASSIC`, `ID_FLOATING`,
    `ID_M3E`, `M3E_STYLE_KIT_ID`, `ID_TONAL`, `ID_ORIGINAL`,
    `.isMonolith`, `.isLiquidGlass`, `.isGlass`, `SurfaceBaseKind.*`) outside
    `@Preview` functions.
  - S3 (Direct solidStyle Bypass): Blocks `solidStyle(...)` outside
    `android/client/designsystem/` (must consume `LocalSurfaceEngine.current.surface(SurfaceSlot.*, ...)`).
  - S4 (Clip Before Surface): Blocks `.clip(...)` (with optional `.graphicsLayer(...)` /
    `.graphicsLayer { ... }`) immediately before `.surface(...)` unless the first
    argument to `.surface(...)` calls `.withoutOuterShadows()`.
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

CODE_ROOTS = ("android/app", "android/feature", "android/client")
EXEMPT_PREFIXES = (
    "android/client/designsystem/",
    "android/client/datastore/",
    "android/client/renderengine/",
)
TEST_SOURCE_DIR_RE = re.compile(
    r"(^|/)src/(?:test[^/]*|androidTest[^/]*|commonTest|jvmTest|androidUnitTest|androidInstrumentedTest)/"
)

RAW_M3_CONTROLS = frozenset(
    {
        "Switch",
        "SingleChoiceSegmentedButtonRow",
        "MultiChoiceSegmentedButtonRow",
        "FilterChip",
        "InputChip",
        "AssistChip",
        "Slider",
        "AlertDialog",
        "ModalBottomSheet",
        "OutlinedCard",
        "ElevatedCard",
        "Card",
        "FilledTonalButton",
        "OutlinedButton",
        "Button",
        "OutlinedTextField",
    }
)
M3_IMPORT_LINE_RE = re.compile(
    r"^\s*import\s+androidx\.compose\.material3\.(\*|[A-Za-z_][A-Za-z0-9_]*)(?:\s+as\s+([A-Za-z_][A-Za-z0-9_]*))?",
    re.MULTILINE,
)
FQ_M3_CONTROL_RE = re.compile(
    r"\bandroidx\.compose\.material3\.(" + "|".join(sorted(RAW_M3_CONTROLS)) + r")\s*[({]"
)
FUN_NAME_DECL_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|override|inline)\s+)*fun\b"
)
STYLE_LEAK_RE = re.compile(
    r"\b(?:ID_NEUMORPHISM|ID_LIQUID_GLASS|ID_CLASSIC|ID_FLOATING|ID_M3E|ID_ORIGINAL"
    r"|NEUMORPHISM_STYLE_KIT_ID|LIQUID_GLASS_STYLE_KIT_ID|FLOATING_STYLE_KIT_ID|CLASSIC_STYLE_KIT_ID|M3E_STYLE_KIT_ID"
    r"|ID_CLEAN|ID_GRAIN|ID_GLASS|ID_TONAL"
    r"|rememberMonolithColors|rememberLiquidGlassColors)\b"
    r"|\.(?:isMonolith|isLiquidGlass|isGlass)\b"
    r"|\bSurfaceBaseKind\.[A-Za-z_][A-Za-z0-9_]*\b"
)
SOLID_SURFACE_BYPASS_RE = re.compile(
    r"\bsolidStyle\s*\("
)
CLIP_CALL_START_RE = re.compile(r"\.clip\s*\(")
GRAPHICS_LAYER_START_RE = re.compile(r"^\s*\.graphicsLayer\b")
FOLLOWING_SURFACE_RE = re.compile(r"^\s*\.surface\s*\(")
WITHOUT_OUTER_SHADOWS_RE = re.compile(r"\.withoutOuterShadows\s*\(\s*\)")


def _skip_balanced(text: str, open_idx: int, open_ch: str, close_ch: str) -> int | None:
    depth = 1
    i = open_idx + 1
    n = len(text)
    while i < n and depth > 0:
        ch = text[i]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
        i += 1
    return i if depth == 0 else None


def _first_call_arg(args: str) -> str:
    paren = 0
    brace = 0
    bracket = 0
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
            return args[:idx]
    return args


def _find_clip_before_surface_lines(clean: str) -> list[int]:
    """Return 1-based line numbers where `.clip(...)` (plus optional `.graphicsLayer(...)`/`{...}`) precedes `.surface(...)` without `.withoutOuterShadows()` in its first argument."""
    hit_lines: list[int] = []
    n = len(clean)
    for m in CLIP_CALL_START_RE.finditer(clean):
        i = _skip_balanced(clean, m.end() - 1, "(", ")")
        if i is None:
            continue
        while True:
            gl = GRAPHICS_LAYER_START_RE.match(clean[i:])
            if not gl:
                break
            j = i + gl.end()
            while j < n and clean[j].isspace():
                j += 1
            if j < n and clean[j] == "(":
                next_i = _skip_balanced(clean, j, "(", ")")
            elif j < n and clean[j] == "{":
                next_i = _skip_balanced(clean, j, "{", "}")
            else:
                break
            if next_i is None:
                i = n
                break
            i = next_i
        surf = FOLLOWING_SURFACE_RE.match(clean[i:])
        if not surf:
            continue
        args_open = i + surf.end() - 1
        args_end = _skip_balanced(clean, args_open, "(", ")")
        if args_end is None:
            continue
        first_arg = _first_call_arg(clean[args_open + 1 : args_end - 1])
        if not WITHOUT_OUTER_SHADOWS_RE.search(first_arg):
            hit_lines.append(clean.count("\n", 0, m.start()) + 1)
    return hit_lines

PREVIEW_ANNOT_RE = re.compile(r"@Preview\b")
FUN_DECL_RE = re.compile(r"\bfun\b")
NON_FUN_DECL_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|abstract|final|open|sealed|data|inner|value|enum|annotation|expect|actual)\s+)*(?:class|interface|object)\b"
)
_EXPR_CONT_ENDINGS = ("=", "(", ",", ".", "+", "-", "*", "/", "&&", "||", "?:")


def _compute_preview_lines(clean_lines: list[str]) -> set[int]:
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


def scan_kotlin_source(src: str, rel: str = "<input>.kt") -> list[str]:
    """Return all S1/S2/S3 CPU-socket violation strings for a single Kotlin file."""
    clean = dg.strip_kotlin_comments_and_strings(src)
    lines = clean.splitlines()
    preview_lines = _compute_preview_lines(lines)

    imported_names: set[str] = set()
    has_m3_wildcard = False
    for m in M3_IMPORT_LINE_RE.finditer(clean):
        sym, alias = m.group(1), m.group(2)
        if sym == "*":
            has_m3_wildcard = True
        elif sym in RAW_M3_CONTROLS:
            imported_names.add(alias or sym)

    active_names = (RAW_M3_CONTROLS | imported_names) if has_m3_wildcard else imported_names
    active_call_re = (
        re.compile(r"(?<![A-Za-z0-9_.])(" + "|".join(sorted(active_names)) + r")\s*[({]")
        if active_names
        else None
    )
    offenders: list[str] = []

    for idx, line in enumerate(lines):
        if idx in preview_lines:
            continue
        lineno = idx + 1

        if not FUN_NAME_DECL_RE.match(line):
            for m in FQ_M3_CONTROL_RE.finditer(line):
                offenders.append(
                    f"[S1 raw-m3] {rel}:{lineno} (androidx.compose.material3.{m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                )
            if active_call_re is not None:
                for m in active_call_re.finditer(line):
                    offenders.append(
                        f"[S1 raw-m3] {rel}:{lineno} ({m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                    )

        for m in STYLE_LEAK_RE.finditer(line):
            offenders.append(
                f"[S2 style-leak] {rel}:{lineno} ({m.group(0)} — read capability pins instead of concrete style)"
            )

        for m in SOLID_SURFACE_BYPASS_RE.finditer(line):
            offenders.append(
                f"[S3 surface-bypass] {rel}:{lineno} ({m.group(0)} — use LocalSurfaceEngine.current.surface(SurfaceSlot.*))"
            )

    for lineno in _find_clip_before_surface_lines(clean):
        if (lineno - 1) not in preview_lines:
            offenders.append(
                f"[S4 clip-before-surface] {rel}:{lineno} (.clip(...) before .surface(...) amputates outer shadows; apply .surface(...) first)"
            )

    return offenders


def is_exempt_path(rel: str) -> bool:
    if TEST_SOURCE_DIR_RE.search(rel) or rel.startswith("android/app/baselineprofile/"):
        return True
    if any(rel.startswith(prefix) for prefix in EXEMPT_PREFIXES):
        return True
    return False


def run_style_socket_gate(root: Path = ROOT) -> list[str]:
    offenders: list[str] = []
    for top in CODE_ROOTS:
        top_dir = root / top
        if not top_dir.is_dir():
            offenders.append(f"styleSocketGate: 扫描根目录缺失 `{top}`（防空转 fail-closed）")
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
    offenders = run_style_socket_gate(ROOT)
    if not offenders:
        print(
            "styleSocketGate ✓ 全仓 Android 生产业务模块 100% 走 CPU 风格插槽"
            "（零裸 M3 控件绕过、零具体风格 ID/基底特判、零 solidStyle(...) 绕过）"
        )
        return 0
    for item in offenders[:60]:
        print(f"styleSocketGate ✗ {item}", file=sys.stderr)
    print(
        f"styleSocketGate：发现 {len(offenders)} 处破坏 CPU 风格插槽边界——"
        "业务模块必须统一消费 android/client/designsystem 的 Mio* / Editor* / LocalSurfaceEngine 插槽与能力引脚，"
        "参见 android/client/designsystem/theme/style/SurfaceModifier.kt 与 MioControls.kt",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
