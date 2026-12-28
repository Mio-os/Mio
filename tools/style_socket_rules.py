#!/usr/bin/env python3
"""Per-file Kotlin rule scanners (S1-S7b) for Mio's Android CPU-Socket StyleKit gate."""

from __future__ import annotations

import re
import sys
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import dimens_gate as dg  # noqa: E402
from style_socket_lexer import (  # noqa: E402
    compute_preview_lines,
    find_clip_before_surface_lines,
    skip_balanced,
    split_top_level_args,
    strip_kotlin_comments_only,
)

RATCHET_DIMENSIONS: tuple[str, ...] = (
    "s1_extended",
    "s6_shapes",
    "s6_motion",
    "s6_icons",
    "s6_fonts",
    "s6_animated_visibility",
)

RAW_M3_CONTROLS_CORE = frozenset(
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

RAW_M3_CONTROLS_EXTENDED = frozenset(
    {
        "TextButton",
        "IconButton",
        "FilledTonalIconButton",
        "OutlinedIconButton",
        "Surface",
        "HorizontalDivider",
        "CircularProgressIndicator",
        "LinearProgressIndicator",
        "ContainedLoadingIndicator",
        "Checkbox",
        "RadioButton",
        "TextField",
    }
)

RAW_M3_CONTROLS = RAW_M3_CONTROLS_CORE | RAW_M3_CONTROLS_EXTENDED

M3_IMPORT_LINE_RE = re.compile(
    r"^\s*import\s+androidx\.compose\.material3\.(\*|[A-Za-z_][A-Za-z0-9_]*)(?:\s+as\s+([A-Za-z_][A-Za-z0-9_]*))?",
    re.MULTILINE,
)
NON_M3_EXPLICIT_IMPORT_RE = re.compile(
    r"^\s*import\s+(?!androidx\.compose\.material3\.)(?:[A-Za-z_][A-Za-z0-9_]*\.)+([A-Za-z_][A-Za-z0-9_]*)\s*$",
    re.MULTILINE,
)
FQ_M3_CORE_RE = re.compile(
    r"\bandroidx\.compose\.material3\.(" + "|".join(sorted(RAW_M3_CONTROLS_CORE)) + r")\s*[({]"
)
FQ_M3_EXT_RE = re.compile(
    r"\bandroidx\.compose\.material3\.(" + "|".join(sorted(RAW_M3_CONTROLS_EXTENDED)) + r")\s*[({]"
)
IMPORT_OR_PKG_LINE_RE = re.compile(r"^\s*(?:import|package)\s+")
FUN_NAME_DECL_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|override|inline|suspend)\s+)*fun\b"
)

STYLE_LEAK_RE = re.compile(
    r"\b(?:ID_NEUMORPHISM|ID_LIQUID_GLASS|ID_CLASSIC|ID_FLOATING|ID_M3E|ID_ORIGINAL"
    r"|NEUMORPHISM_STYLE_KIT_ID|LIQUID_GLASS_STYLE_KIT_ID|FLOATING_STYLE_KIT_ID"
    r"|CLASSIC_STYLE_KIT_ID|M3E_STYLE_KIT_ID|LEGACY_CLASSIC_STYLE_KIT_ID"
    r"|ID_CLEAN|ID_GRAIN|ID_GLASS|ID_TONAL"
    r"|rememberMonolithColors|rememberLiquidGlassColors"
    r"|liquidGlassNavBar|liquidGlassInteractiveLens|liquidGlassTouchGlow"
    r"|rememberGlassLensLift|navUsesChromaticLens)\b"
    r"|\.(?:isMonolith|isLiquidGlass|isGlass)\b"
    r"|\b(?:SurfaceBaseKind|CanvasThemeMode|ControlSkin|GroupCardVariant|MioControlTheme)\.[A-Za-z_][A-Za-z0-9_]*\b"
    r"|\bSurfaceSlot\.(?:UserBubble|AssistantBubble)\b"
)
BADGE_CONTENT_CALL_RE = re.compile(r"\bbadgeContentColor\s*\(")
ON_PRIMARY_RE = re.compile(r"\bonPrimary\b")
SOLID_SURFACE_BYPASS_RE = re.compile(r"\bsolidStyle\s*\(")

# S5 style core purity
S5_PSEUDO_ENUM_RE = re.compile(
    r"\b(?:SurfaceBaseKind|CanvasThemeMode|ControlSkin|GroupCardVariant|MioControlTheme)\b"
)
S5_CONCRETE_ID_CONST_RE = re.compile(
    r"\b(?:ID_NEUMORPHISM|ID_LIQUID_GLASS|ID_CLASSIC|ID_FLOATING|ID_M3E|ID_ORIGINAL"
    r"|NEUMORPHISM_STYLE_KIT_ID|LIQUID_GLASS_STYLE_KIT_ID|FLOATING_STYLE_KIT_ID"
    r"|CLASSIC_STYLE_KIT_ID|M3E_STYLE_KIT_ID|LEGACY_CLASSIC_STYLE_KIT_ID"
    r"|ID_CLEAN|ID_GRAIN|ID_GLASS|ID_TONAL)\b"
)
S5_BUILTIN_PACK_REF_RE = re.compile(
    r"\b(?:MioOriginalPack|NeumorphismPack|LiquidGlassPack|M3ePack)\b"
    r"|\bpacks\.(?:original|neumorphism|liquidglass|m3e)\b"
)
S5_FORBIDDEN_CORE_RE = re.compile(
    r"\b(?:rememberMonolithColors|rememberLiquidGlassColors"
    r"|MonolithPalette|LiquidGlassPalette|DevEinkPalette|DevBrutalistPalette"
    r"|DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*)\b"
    r"|\bpacks\.debug\b"
)
S5_STRING_ID_LIT_RE = re.compile(
    r'"(?:mio_floating|mio_neumorphism|mio_liquid_glass|mio_m3e|mio_classic|dev_brutalist|dev_eink)"'
)
S5_KIT_ALLOWED_IDS = frozenset({"ID_FLOATING", "ID_NEUMORPHISM", "ID_LIQUID_GLASS", "ID_M3E"})
S5_REGISTRY_ALLOWED_IDS = frozenset(
    {
        "ID_FLOATING",
        "ID_NEUMORPHISM",
        "ID_LIQUID_GLASS",
        "ID_M3E",
        "FLOATING_STYLE_KIT_ID",
        "NEUMORPHISM_STYLE_KIT_ID",
        "LIQUID_GLASS_STYLE_KIT_ID",
        "M3E_STYLE_KIT_ID",
        "LEGACY_CLASSIC_STYLE_KIT_ID",
    }
)
INTERFACE_DECL_RE = re.compile(r"\binterface\s+([A-Za-z_][A-Za-z0-9_]*)[^{]*\{")
COMPOSABLE_FUN_RE = re.compile(
    r"@Composable\b"
    r"(?:\s*@[A-Za-z_][A-Za-z0-9_]*(?:\([^)]*\))?)*"
    r"\s*(?:(?:public|internal|override|suspend|inline)\s+)*"
    r"fun\s+(?:<[^>]+>\s*)?([A-Za-z_][A-Za-z0-9_]*)\s*\("
)

# S6 visual primitive purity
S6_SHAPES_RE = re.compile(r"\bCircleShape\b|\bRoundedCornerShape\s*\(")
S6_BARE_MOTION_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.])|\bandroidx\.compose\.animation\.core\.)(?:tween|spring)\s*(?:<[^>]+>\s*)?\("
)
S6_ANON_MOTION_RE = re.compile(
    r"\bStyleMotionTokens\s*\([^)]*\)\s*\.\s*(?:tweenSpec|springSpec)\s*(?:<[^>]+>\s*)?\("
)
S6_INFINITE_REPEATABLE_RE = re.compile(r"\binfiniteRepeatable\s*(?:<[^>]+>\s*)?\(")
S6_ICONS_RE = re.compile(r"\bAppIcons\.[A-Za-z_][A-Za-z0-9_]*")
S6_FONTS_RE = re.compile(r"\bFontFamily\.(?:Monospace|SansSerif|Serif|Default)\b")
S6_ANIMATED_VISIBILITY_RE = re.compile(r"(?<![A-Za-z0-9_])AnimatedVisibility\s*\(")
S6_ENTER_ARG_RE = re.compile(r"^enter\s*=")
S6_EXIT_ARG_RE = re.compile(r"^exit\s*=")
GEOMETRIC_PRIMITIVE_MARKER = "// geometric-primitive:"

# S7 / S7b isolation
S7_PROD_FORBIDDEN_RE = re.compile(
    r"\b(?:dev_brutalist|dev_eink|DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*)\b"
    r"|\bpacks\.debug\.Dev[A-Za-z0-9_]*"
)
S7_RELEASE_AVAILABLE_FALSE_RE = re.compile(
    r"\bconst\s+val\s+isAvailable\s*:\s*Boolean\s*=\s*false\b"
)
S7_RELEASE_REGISTER_RE = re.compile(r"\bStylePackRegistry\s*\.\s*register\b")
S7B_SHARED_TEST_FORBIDDEN_RE = re.compile(
    r"\b(?:DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*)\b"
    r"|\bpacks\.debug\.Dev[A-Za-z0-9_]*"
)


def _find_infinite_repeatable_spans(clean: str) -> list[tuple[int, int]]:
    spans: list[tuple[int, int]] = []
    for m in S6_INFINITE_REPEATABLE_RE.finditer(clean):
        end = skip_balanced(clean, m.end() - 1, "(", ")")
        if end is not None:
            spans.append((m.start(), end))
    return spans


def _line_start_offsets(lines: list[str]) -> list[int]:
    offsets: list[int] = []
    pos = 0
    for line in lines:
        offsets.append(pos)
        pos += len(line) + 1
    return offsets


def _resolve_active_m3_names(clean: str, controls: frozenset[str]) -> set[str]:
    explicit_m3: set[str] = set()
    has_wildcard = False
    for m in M3_IMPORT_LINE_RE.finditer(clean):
        sym, alias = m.group(1), m.group(2)
        if sym == "*":
            has_wildcard = True
        elif sym in controls:
            explicit_m3.add(alias or sym)
    if not has_wildcard:
        return explicit_m3
    shadowed_by_non_m3 = {m.group(1) for m in NON_M3_EXPLICIT_IMPORT_RE.finditer(clean)}
    return (controls - shadowed_by_non_m3) | explicit_m3


def scan_s4_only(src: str, rel: str) -> list[str]:
    clean = dg.strip_kotlin_comments_and_strings(src)
    preview_lines = compute_preview_lines(clean.splitlines())
    return [
        f"[S4 clip-before-surface] {rel}:{lineno} (.clip(...) before .surface(...) amputates outer shadows; apply .surface(...) first)"
        for lineno in find_clip_before_surface_lines(clean)
        if (lineno - 1) not in preview_lines
    ]


def scan_business_file(
    src: str,
    rel: str = "<input>.kt",
    *,
    include_s1_s3: bool = True,
    include_s4: bool = True,
    include_s6: bool = True,
) -> tuple[list[str], dict[str, list[str]]]:
    """Scan a single Kotlin file and return `(hard_errors, ratchet_hits)`."""
    clean = dg.strip_kotlin_comments_and_strings(src)
    lines = clean.splitlines()
    raw_lines = src.splitlines()
    preview_lines = compute_preview_lines(lines)
    hard: list[str] = []
    ratchet: dict[str, list[str]] = {d: [] for d in RATCHET_DIMENSIONS}

    if include_s1_s3:
        core_names = _resolve_active_m3_names(clean, RAW_M3_CONTROLS_CORE)
        ext_names = _resolve_active_m3_names(clean, RAW_M3_CONTROLS_EXTENDED)
        core_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.])(" + "|".join(sorted(core_names)) + r")\s*[({]")
            if core_names
            else None
        )
        ext_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.])(" + "|".join(sorted(ext_names)) + r")\s*[({]")
            if ext_names
            else None
        )

        for idx, line in enumerate(lines):
            if idx in preview_lines:
                continue
            lineno = idx + 1
            if not FUN_NAME_DECL_RE.match(line):
                for m in FQ_M3_CORE_RE.finditer(line):
                    hard.append(
                        f"[S1 raw-m3] {rel}:{lineno} (androidx.compose.material3.{m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                    )
                if core_call_re is not None:
                    for m in core_call_re.finditer(line):
                        hard.append(
                            f"[S1 raw-m3] {rel}:{lineno} ({m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                        )
                for m in FQ_M3_EXT_RE.finditer(line):
                    ratchet["s1_extended"].append(
                        f"[S1 raw-m3-extended] {rel}:{lineno} (androidx.compose.material3.{m.group(1)} — use Mio* / SurfaceSlot socket)"
                    )
                if ext_call_re is not None:
                    for m in ext_call_re.finditer(line):
                        ratchet["s1_extended"].append(
                            f"[S1 raw-m3-extended] {rel}:{lineno} ({m.group(1)} — use Mio* / SurfaceSlot socket)"
                        )

            for m in STYLE_LEAK_RE.finditer(line):
                hard.append(
                    f"[S2 style-leak] {rel}:{lineno} ({m.group(0)} — read capability pins / sockets instead of concrete style)"
                )
            for m in SOLID_SURFACE_BYPASS_RE.finditer(line):
                hard.append(
                    f"[S3 surface-bypass] {rel}:{lineno} ({m.group(0)} — use LocalSurfaceEngine.current.surface(SurfaceSlot.*))"
                )

        for m in BADGE_CONTENT_CALL_RE.finditer(clean):
            lineno = clean.count("\n", 0, m.start()) + 1
            if (lineno - 1) in preview_lines:
                continue
            args_end = skip_balanced(clean, m.end() - 1, "(", ")")
            if args_end is not None and ON_PRIMARY_RE.search(clean[m.end() : args_end - 1]):
                hard.append(
                    f"[S2 style-leak] {rel}:{lineno} (badgeContentColor(...onPrimary...) — use onPrimaryContainer to prevent light-mode white-on-white badge)"
                )

    if include_s4:
        for lineno in find_clip_before_surface_lines(clean):
            if (lineno - 1) not in preview_lines:
                hard.append(
                    f"[S4 clip-before-surface] {rel}:{lineno} (.clip(...) before .surface(...) amputates outer shadows; apply .surface(...) first)"
                )

    if include_s6:
        inf_spans = _find_infinite_repeatable_spans(clean)
        offsets = _line_start_offsets(lines)
        for idx, line in enumerate(lines):
            if idx in preview_lines or IMPORT_OR_PKG_LINE_RE.match(line):
                continue
            lineno = idx + 1
            cur_raw = raw_lines[idx] if idx < len(raw_lines) else ""
            prev_raw = raw_lines[idx - 1] if idx > 0 and (idx - 1) < len(raw_lines) else ""

            if GEOMETRIC_PRIMITIVE_MARKER not in cur_raw and GEOMETRIC_PRIMITIVE_MARKER not in prev_raw:
                for m in S6_SHAPES_RE.finditer(line):
                    ratchet["s6_shapes"].append(
                        f"[S6 s6_shapes] {rel}:{lineno} ({m.group(0).rstrip('(')} — consume MaterialTheme.mioShapes.* or mark `// geometric-primitive: <reason>`)"
                    )

            if not FUN_NAME_DECL_RE.match(line):
                for m in S6_BARE_MOTION_RE.finditer(line):
                    abs_pos = offsets[idx] + m.start()
                    if any(s <= abs_pos < e for s, e in inf_spans):
                        continue
                    ratchet["s6_motion"].append(
                        f"[S6 s6_motion] {rel}:{lineno} ({m.group(0).rstrip('(')} — use mioTween / mioSpring / motion.tweenSpec / motion.springSpec)"
                    )
            for m in S6_ANON_MOTION_RE.finditer(line):
                ratchet["s6_motion"].append(
                    f"[S6 s6_motion] {rel}:{lineno} ({m.group(0).rstrip('(')} — read LocalMioStyleKit.current.tokens.motion instead of instantiating StyleMotionTokens(...))"
                )

            for m in S6_ICONS_RE.finditer(line):
                ratchet["s6_icons"].append(
                    f"[S6 s6_icons] {rel}:{lineno} ({m.group(0)} — resolve via LocalMioIconPack.current.resolve(MioIconKey.*))"
                )
            for m in S6_FONTS_RE.finditer(line):
                ratchet["s6_fonts"].append(
                    f"[S6 s6_fonts] {rel}:{lineno} ({m.group(0)} — consume MaterialTheme.typography / MaterialTheme.mioCodeFontFamily)"
                )

        for m in S6_ANIMATED_VISIBILITY_RE.finditer(clean):
            lineno = clean.count("\n", 0, m.start()) + 1
            if (lineno - 1) in preview_lines:
                continue
            line_text = lines[lineno - 1] if (lineno - 1) < len(lines) else ""
            if IMPORT_OR_PKG_LINE_RE.match(line_text) or FUN_NAME_DECL_RE.match(line_text):
                continue
            args_end = skip_balanced(clean, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            top_args = split_top_level_args(clean[m.end() : args_end - 1])
            if not (any(S6_ENTER_ARG_RE.match(a) for a in top_args) and any(S6_EXIT_ARG_RE.match(a) for a in top_args)):
                ratchet["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{lineno} (AnimatedVisibility missing explicit enter=/exit= leaks default spring into Instant/reducedMotion)"
                )

    return hard, ratchet


def _find_interface_composable_default_bodies(clean: str, rel: str) -> list[str]:
    """Detect any `@Composable fun` in an `interface` block with a default `{` or `=` body."""
    errors: list[str] = []
    for m_iface in INTERFACE_DECL_RE.finditer(clean):
        iface_name = m_iface.group(1)
        body_open = m_iface.end() - 1
        body_end = skip_balanced(clean, body_open, "{", "}")
        if body_end is None:
            continue
        body = clean[body_open + 1 : body_end - 1]
        n = len(body)
        brace_depth = paren_depth = pos = 0
        while pos < n:
            ch = body[pos]
            if ch == "{":
                brace_depth += 1
            elif ch == "}":
                brace_depth = max(0, brace_depth - 1)
            elif ch == "(":
                paren_depth += 1
            elif ch == ")":
                paren_depth = max(0, paren_depth - 1)
            elif (
                brace_depth == 0
                and paren_depth == 0
                and body.startswith("@Composable", pos)
                and (pos == 0 or not (body[pos - 1].isalnum() or body[pos - 1] == "_"))
            ):
                m_fun = COMPOSABLE_FUN_RE.match(body, pos)
                if m_fun:
                    fn_name = m_fun.group(1)
                    paren_end = skip_balanced(body, m_fun.end() - 1, "(", ")")
                    if paren_end is None:
                        pos = m_fun.end()
                        continue
                    k = paren_end
                    while k < n and body[k].isspace():
                        k += 1
                    has_body = False
                    if k < n and body[k] == ":":
                        k += 1
                        rd_p = rd_a = 0
                        while k < n:
                            c = body[k]
                            if c == "(":
                                rd_p += 1
                            elif c == ")":
                                rd_p = max(0, rd_p - 1)
                            elif c == "<":
                                rd_a += 1
                            elif c == ">":
                                rd_a = max(0, rd_a - 1)
                            elif rd_p == 0 and rd_a == 0:
                                if c in "{=":
                                    has_body = True
                                    break
                                if c == "\n":
                                    look = k + 1
                                    while look < n and body[look].isspace():
                                        look += 1
                                    if look < n and body[look] in "{=":
                                        has_body = True
                                        k = look
                                        break
                                    if look < n and body[look : look + 2] != "->" and body[look] not in ".?<":
                                        break
                            k += 1
                    elif k < n and body[k] in "{=":
                        has_body = True
                    if has_body:
                        lineno = clean.count("\n", 0, body_open + 1 + pos) + 1
                        errors.append(
                            f"[S5 composable-interface-default-body] {rel}:{lineno} "
                            f"(`interface {iface_name}` `@Composable fun {fn_name}` must be abstract; default bodies trigger Compose K2 ComposableDefaultParamLowering crash)"
                        )
                    pos = k
                    continue
            pos += 1
    return errors


def scan_s5_style_core(src: str, rel: str) -> list[str]:
    """Enforce S5 style core purity inside `theme/style/` (excluding `packs/`)."""
    clean = dg.strip_kotlin_comments_and_strings(src)
    no_comments = strip_kotlin_comments_only(src)
    basename = rel.rsplit("/", 1)[-1]
    errors: list[str] = []

    for idx, line in enumerate(clean.splitlines(), start=1):
        for m in S5_PSEUDO_ENUM_RE.finditer(line):
            errors.append(
                f"[S5 pseudo-enum-revival] {rel}:{idx} ({m.group(0)} — banned retired capability enum in style core)"
            )
        for m in S5_FORBIDDEN_CORE_RE.finditer(line):
            errors.append(
                f"[S5 style-core-leak] {rel}:{idx} ({m.group(0)} — forbidden concrete palette or debug pack ref in style core)"
            )
        if basename != "StylePackRegistry.kt":
            for m in S5_BUILTIN_PACK_REF_RE.finditer(line):
                errors.append(
                    f"[S5 style-core-leak] {rel}:{idx} ({m.group(0)} — only StylePackRegistry.kt may reference built-in packs)"
                )
        for m in S5_CONCRETE_ID_CONST_RE.finditer(line):
            tok = m.group(0)
            if basename == "StylePackRegistry.kt" and tok in S5_REGISTRY_ALLOWED_IDS:
                continue
            if basename == "MioStyleKit.kt" and tok in S5_KIT_ALLOWED_IDS:
                continue
            errors.append(
                f"[S5 style-core-leak] {rel}:{idx} ({tok} — concrete style ID forbidden in style core)"
            )

    for idx, line in enumerate(no_comments.splitlines(), start=1):
        for m in S5_STRING_ID_LIT_RE.finditer(line):
            errors.append(
                f"[S5 style-core-leak] {rel}:{idx} ({m.group(0)} — concrete style ID literal forbidden in style core)"
            )

    if re.match(r"^Mio[A-Za-z0-9_]*Renderer\.kt$", basename):
        errors.extend(_find_interface_composable_default_bodies(clean, rel))

    return errors


def scan_s7_prod_source(src: str, rel: str) -> list[str]:
    """Enforce S7: zero touchstone pack references in `src/main` or `src/release`."""
    no_comments = strip_kotlin_comments_only(src)
    return [
        f"[S7 release-isolation] {rel}:{idx} ({m.group(0)} — debug touchstone pack must never appear in src/main or src/release)"
        for idx, line in enumerate(no_comments.splitlines(), start=1)
        for m in S7_PROD_FORBIDDEN_RE.finditer(line)
    ]


def verify_s7_release_stub(stub_path: Path, rel: str) -> list[str]:
    """Verify the Release no-op `DebugStylePackRegistry.kt` stub exists and stays empty."""
    if not stub_path.is_file():
        return [f"[S7 release-isolation] missing required Release stub `{rel}`"]
    clean = dg.strip_kotlin_comments_and_strings(stub_path.read_text(encoding="utf-8"))
    errors: list[str] = []
    if not S7_RELEASE_AVAILABLE_FALSE_RE.search(clean):
        errors.append(
            f"[S7 release-isolation] `{rel}` must declare `const val isAvailable: Boolean = false`"
        )
    if S7_RELEASE_REGISTER_RE.search(clean):
        errors.append(
            f"[S7 release-isolation] `{rel}` must never call `StylePackRegistry.register`"
        )
    return errors


def scan_s7b_shared_test(src: str, rel: str) -> list[str]:
    """Enforce S7b: shared `src/test/` sources must never reference debug-only touchstone packs."""
    no_comments = strip_kotlin_comments_only(src)
    return [
        f"[S7b shared-test-isolation] {rel}:{idx} ({m.group(0)} — move debug touchstone tests into src/testDebug/)"
        for idx, line in enumerate(no_comments.splitlines(), start=1)
        for m in S7B_SHARED_TEST_FORBIDDEN_RE.finditer(line)
    ]
