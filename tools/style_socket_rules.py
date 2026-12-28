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
    mask_fun_decl_names,
    normalize_newlines,
    skip_balanced,
    split_top_level_args,
    strip_kotlin_comments_only,
    unwrap_simple_backtick_idents,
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

_ALIAS_IDENT_PAT = r"(?:[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`)"
M3_IMPORT_LINE_RE = re.compile(
    r"^\s*import\s+androidx\.compose\.material3\.(\*|[A-Za-z_][A-Za-z0-9_]*)(?:\s+as\s+(" + _ALIAS_IDENT_PAT + r"))?",
    re.MULTILINE,
)
NON_M3_EXPLICIT_IMPORT_RE = re.compile(
    r"^\s*import\s+(?!androidx\.compose\.material3\.)(?:[A-Za-z_][A-Za-z0-9_]*\.)+([A-Za-z_][A-Za-z0-9_]*)\s*$",
    re.MULTILINE,
)
FQ_M3_CORE_RE = re.compile(
    r"\bandroidx\s*\.\s*compose\s*\.\s*material3\s*\.\s*(" + "|".join(sorted(RAW_M3_CONTROLS_CORE)) + r")\s*[({]"
)
FQ_M3_EXT_RE = re.compile(
    r"\bandroidx\s*\.\s*compose\s*\.\s*material3\s*\.\s*(" + "|".join(sorted(RAW_M3_CONTROLS_EXTENDED)) + r")\s*[({]"
)
IMPORT_OR_PKG_LINE_RE = re.compile(r"^\s*(?:import|package)\s+")

CONCRETE_PACK_PROP_RE = re.compile(
    r"\b(?:StylePackRegistry|MioStyleKits)\s*\.\s*(?:Original|Floating|Neumorphism|LiquidGlass|M3e)\b"
)
S5_BUILTIN_PACK_REF_RE = re.compile(
    r"\b(?:MioOriginalPack|NeumorphismPack|LiquidGlassPack|M3ePack)\b"
    r"|\bpacks\s*\.\s*(?:original|neumorphism|liquidglass|m3e)\b"
)
S5_STRING_ID_LIT_RE = re.compile(
    r'"(?:mio_floating|mio_neumorphism|mio_liquid_glass|mio_m3e|mio_classic|dev_brutalist|dev_eink)"'
)

STYLE_LEAK_RE = re.compile(
    r"\b(?:ID_NEUMORPHISM|ID_LIQUID_GLASS|ID_CLASSIC|ID_FLOATING|ID_M3E|ID_ORIGINAL"
    r"|NEUMORPHISM_STYLE_KIT_ID|LIQUID_GLASS_STYLE_KIT_ID|FLOATING_STYLE_KIT_ID"
    r"|CLASSIC_STYLE_KIT_ID|M3E_STYLE_KIT_ID|LEGACY_CLASSIC_STYLE_KIT_ID"
    r"|ID_CLEAN|ID_GRAIN|ID_GLASS|ID_TONAL"
    r"|rememberMonolithColors|rememberLiquidGlassColors"
    r"|liquidGlassNavBar|liquidGlassInteractiveLens|liquidGlassTouchGlow"
    r"|rememberGlassLensLift|navUsesChromaticLens)\b"
    r"|\.\s*(?:isMonolith|isLiquidGlass|isGlass)\b"
    r"|\b(?:SurfaceBaseKind|CanvasThemeMode|ControlSkin|GroupCardVariant|MioControlTheme)\s*\.\s*[A-Za-z_][A-Za-z0-9_]*\b"
    r"|\bSurfaceSlot\s*\.\s*(?:UserBubble|AssistantBubble)\b"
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
S5_FORBIDDEN_CORE_RE = re.compile(
    r"\b(?:rememberMonolithColors|rememberLiquidGlassColors"
    r"|MonolithPalette|LiquidGlassPalette|DevEinkPalette|DevBrutalistPalette"
    r"|DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*)\b"
    r"|\bpacks\s*\.\s*debug\b"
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

# Interface @Composable default body parser tokens
INTERFACE_KW_RE = re.compile(r"\binterface\s+([A-Za-z_][A-Za-z0-9_]*)")
COMPOSABLE_ANNOT_RE = re.compile(r"@(?:androidx\s*\.\s*compose\s*\.\s*runtime\s*\.\s*)?Composable\b")
ANY_ANNOT_HEAD_RE = re.compile(r"@(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*[A-Za-z_][A-Za-z0-9_]*")
FUN_MODIFIER_RE = re.compile(
    r"\b(?:public|private|internal|protected|override|suspend|inline|operator|infix|tailrec|external|open|final|abstract)\b"
)
IDENT_OR_BACKTICK_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`")

# S6 visual primitive purity
S6_SHAPES_RE = re.compile(
    r"\bCircleShape\b|\b(?:RoundedCornerShape|CutCornerShape|AbsoluteRoundedCornerShape)\s*\("
)
S6_IMPORT_SHAPE_ALIAS_RE = re.compile(
    r"^\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*(?:CircleShape|RoundedCornerShape|CutCornerShape|AbsoluteRoundedCornerShape)\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])"
)
S6_BARE_MOTION_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.])|\bandroidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*core\s*\.\s*)(?:tween|spring)\s*(?:<[^>]+>\s*)?\("
)
S6_IMPORT_MOTION_ALIAS_RE = re.compile(
    r"^\s*import\s+androidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*core\s*\.\s*(?:tween|spring)\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])"
)
S6_ANON_MOTION_RE = re.compile(r"\bStyleMotionTokens\s*\(")
S6_INFINITE_REPEATABLE_RE = re.compile(r"\binfiniteRepeatable\s*(?:<[^>]+>\s*)?\(")
S6_ICONS_RE = re.compile(r"\bAppIcons\s*\.\s*[A-Za-z_][A-Za-z0-9_]*")
S6_IMPORT_ICON_RE = re.compile(
    r"^\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\.)*AppIcons(?:\.(?:\*|[A-Za-z_][A-Za-z0-9_]*)|\s+as\s+" + _ALIAS_IDENT_PAT + r")(?![A-Za-z0-9_])"
)
S6_FONTS_RE = re.compile(
    r"\bFontFamily\s*(?:\.\s*Companion)?\s*\.\s*(?:Monospace|SansSerif|Serif|Default|Cursive)\b"
)
S6_IMPORT_FONT_RE = re.compile(
    r"^\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\.)*FontFamily(?:\.(?:Companion(?:\.(?:\*|Monospace|SansSerif|Serif|Default|Cursive)|\s+as\s+" + _ALIAS_IDENT_PAT + r")?|\*|Monospace|SansSerif|Serif|Default|Cursive)|\s+as\s+" + _ALIAS_IDENT_PAT + r")(?![A-Za-z0-9_])"
)
S6_ANIMATED_VISIBILITY_RE = re.compile(r"(?<![A-Za-z0-9_])AnimatedVisibility\s*\(")
S6_IMPORT_ANIMATED_VISIBILITY_ALIAS_RE = re.compile(
    r"^\s*import\s+androidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*AnimatedVisibility\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])"
)
S6_ENTER_ARG_RE = re.compile(r"^enter\s*=")
S6_EXIT_ARG_RE = re.compile(r"^exit\s*=")
S6_BARE_TRANSITION_RE = re.compile(
    r"(?<![A-Za-z0-9_])("
    r"fadeIn|fadeOut|scaleIn|scaleOut"
    r"|expandVertically|shrinkVertically|expandHorizontally|shrinkHorizontally"
    r"|slideInVertically|slideOutVertically|slideInHorizontally|slideOutHorizontally"
    r"|slideIn|slideOut"
    r")\s*(?:\(\s*\)|\{)"
)
GEOMETRIC_PRIMITIVE_RE = re.compile(r"//\s*geometric-primitive:\s*\S")
S5_REGISTRY_SUFFIX = "theme/style/StylePackRegistry.kt"
S5_KIT_SUFFIX = "theme/style/MioStyleKit.kt"

# S7 / S7b isolation
S7_PROD_FORBIDDEN_RE = re.compile(
    r"\b(?:dev_brutalist|dev_eink|DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*)\b"
    r"|\bpacks\s*\.\s*debug\s*\.\s*Dev[A-Za-z0-9_]*"
)
S7_RELEASE_AVAILABLE_FALSE_RE = re.compile(r"\bconst\s+val\s+isAvailable\s*:\s*Boolean\s*=\s*false\b")
S7_RELEASE_FORBIDDEN_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bStylePackRegistry\s*\.\s*register\b"), "StylePackRegistry.register"),
    (re.compile(r"\bMioStyleKits\s*\.\s*register\b"), "MioStyleKits.register"),
    (re.compile(r"\bStylePack\s*\("), "StylePack(...)"),
    (re.compile(r"\bregister\s*\("), "register(...)"),
)
S7B_SHARED_TEST_FORBIDDEN_RE = re.compile(
    r"\b(?:DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*)\b"
    r"|\bpacks\s*\.\s*debug\s*\.\s*Dev[A-Za-z0-9_]*"
)


def _find_infinite_repeatable_spans(clean: str) -> list[tuple[int, int]]:
    spans: list[tuple[int, int]] = []
    for m in S6_INFINITE_REPEATABLE_RE.finditer(clean):
        end = skip_balanced(clean, m.end() - 1, "(", ")")
        if end is not None:
            spans.append((m.start(), end))
    return spans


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
    src = normalize_newlines(src)
    clean = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(src))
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
    src = normalize_newlines(src)
    clean = dg.strip_kotlin_comments_and_strings(src)
    no_comments = strip_kotlin_comments_only(src)
    clean_unwrapped = unwrap_simple_backtick_idents(clean)
    clean_norm = mask_fun_decl_names(clean_unwrapped)
    raw_lines = src.splitlines()
    clean_lines = clean_unwrapped.splitlines()
    preview_lines = compute_preview_lines(clean_lines)
    import_or_pkg_lines = {
        idx for idx, ln in enumerate(clean_lines) if IMPORT_OR_PKG_LINE_RE.match(ln)
    }

    hard: list[str] = []
    ratchet: dict[str, list[str]] = {d: [] for d in RATCHET_DIMENSIONS}

    if include_s1_s3:
        core_names = _resolve_active_m3_names(clean_unwrapped, RAW_M3_CONTROLS_CORE)
        ext_names = _resolve_active_m3_names(clean_unwrapped, RAW_M3_CONTROLS_EXTENDED)
        core_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.`])(" + "|".join(re.escape(n) for n in sorted(core_names)) + r")\s*[({]")
            if core_names
            else None
        )
        ext_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.`])(" + "|".join(re.escape(n) for n in sorted(ext_names)) + r")\s*[({]")
            if ext_names
            else None
        )

        for m in FQ_M3_CORE_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                hard.append(
                    f"[S1 raw-m3] {rel}:{lineno} (androidx.compose.material3.{m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                )
        if core_call_re is not None:
            for m in core_call_re.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                    hard.append(
                        f"[S1 raw-m3] {rel}:{lineno} ({m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                    )
        for m in FQ_M3_EXT_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                ratchet["s1_extended"].append(
                    f"[S1 raw-m3-extended] {rel}:{lineno} (androidx.compose.material3.{m.group(1)} — use Mio* / SurfaceSlot socket)"
                )
        if ext_call_re is not None:
            for m in ext_call_re.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                    ratchet["s1_extended"].append(
                        f"[S1 raw-m3-extended] {rel}:{lineno} ({m.group(1)} — use Mio* / SurfaceSlot socket)"
                    )

        for pat in (STYLE_LEAK_RE, CONCRETE_PACK_PROP_RE, S5_BUILTIN_PACK_REF_RE):
            for m in pat.finditer(clean_unwrapped):
                lineno = clean_unwrapped.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines:
                    hard.append(
                        f"[S2 style-leak] {rel}:{lineno} ({' '.join(m.group(0).split())} — read capability pins / sockets instead of concrete style)"
                    )

        for m in S5_STRING_ID_LIT_RE.finditer(no_comments):
            lineno = no_comments.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines:
                hard.append(
                    f"[S2 style-leak] {rel}:{lineno} ({m.group(0)} — concrete style ID literal forbidden in business modules)"
                )

        for m in SOLID_SURFACE_BYPASS_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines:
                hard.append(
                    f"[S3 surface-bypass] {rel}:{lineno} ({m.group(0)} — use LocalSurfaceEngine.current.surface(SurfaceSlot.*))"
                )

        for m in BADGE_CONTENT_CALL_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) in preview_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is not None and ON_PRIMARY_RE.search(clean_norm[m.end() : args_end - 1]):
                hard.append(
                    f"[S2 style-leak] {rel}:{lineno} (badgeContentColor(...onPrimary...) — use onPrimaryContainer to prevent light-mode white-on-white badge)"
                )

    if include_s4:
        for lineno in find_clip_before_surface_lines(clean_unwrapped):
            if (lineno - 1) not in preview_lines:
                hard.append(
                    f"[S4 clip-before-surface] {rel}:{lineno} (.clip(...) before .surface(...) amputates outer shadows; apply .surface(...) first)"
                )

    if include_s6:
        for idx in sorted(import_or_pkg_lines):
            ln = clean_lines[idx]
            if S6_IMPORT_SHAPE_ALIAS_RE.match(ln):
                ratchet["s6_shapes"].append(
                    f"[S6 s6_shapes] {rel}:{idx + 1} (alias shape import — consume MaterialTheme.mioShapes.* instead of aliasing CircleShape/RoundedCornerShape/CutCornerShape/AbsoluteRoundedCornerShape)"
                )
            if S6_IMPORT_MOTION_ALIAS_RE.match(ln):
                ratchet["s6_motion"].append(
                    f"[S6 s6_motion] {rel}:{idx + 1} (alias tween/spring import — use mioTween / mioSpring / motion.tweenSpec / motion.springSpec)"
                )
            if S6_IMPORT_ICON_RE.match(ln):
                ratchet["s6_icons"].append(
                    f"[S6 s6_icons] {rel}:{idx + 1} (static/alias AppIcons import — resolve via LocalMioIconPack.current.resolve(MioIconKey.*))"
                )
            if S6_IMPORT_FONT_RE.match(ln):
                ratchet["s6_fonts"].append(
                    f"[S6 s6_fonts] {rel}:{idx + 1} (static/alias FontFamily import — consume MaterialTheme.typography / MaterialTheme.mioCodeFontFamily)"
                )
            if S6_IMPORT_ANIMATED_VISIBILITY_ALIAS_RE.match(ln):
                ratchet["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{idx + 1} (alias AnimatedVisibility import — import directly so enter=/exit= spec audit is enforced)"
                )

        for m in S6_SHAPES_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            cur_raw = raw_lines[idx] if idx < len(raw_lines) else ""
            prev_raw = raw_lines[idx - 1] if idx > 0 and (idx - 1) < len(raw_lines) else ""
            if GEOMETRIC_PRIMITIVE_RE.search(cur_raw) or GEOMETRIC_PRIMITIVE_RE.search(prev_raw):
                continue
            ratchet["s6_shapes"].append(
                f"[S6 s6_shapes] {rel}:{lineno} ({m.group(0).rstrip('(').strip()} — consume MaterialTheme.mioShapes.* or mark `// geometric-primitive: <reason>`)"
            )

        inf_spans = _find_infinite_repeatable_spans(clean_norm)
        for m in S6_BARE_MOTION_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            if any(s <= m.start() < e for s, e in inf_spans):
                continue
            ratchet["s6_motion"].append(
                f"[S6 s6_motion] {rel}:{lineno} ({' '.join(m.group(0).rstrip('(').split())} — use mioTween / mioSpring / motion.tweenSpec / motion.springSpec)"
            )

        for m in S6_ANON_MOTION_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            ratchet["s6_motion"].append(
                f"[S6 s6_motion] {rel}:{lineno} (StyleMotionTokens(...) — read LocalMioStyleKit.current.tokens.motion instead of instantiating StyleMotionTokens)"
            )

        for m in S6_ICONS_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            ratchet["s6_icons"].append(
                f"[S6 s6_icons] {rel}:{lineno} ({' '.join(m.group(0).split())} — resolve via LocalMioIconPack.current.resolve(MioIconKey.*))"
            )

        for m in S6_FONTS_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            ratchet["s6_fonts"].append(
                f"[S6 s6_fonts] {rel}:{lineno} ({' '.join(m.group(0).split())} — consume MaterialTheme.typography / MaterialTheme.mioCodeFontFamily)"
            )

        for m in S6_ANIMATED_VISIBILITY_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            top_args = split_top_level_args(clean_norm[m.end() : args_end - 1])
            enter_args = [a for a in top_args if S6_ENTER_ARG_RE.match(a)]
            exit_args = [a for a in top_args if S6_EXIT_ARG_RE.match(a)]
            if not (enter_args and exit_args):
                ratchet["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{lineno} (AnimatedVisibility missing explicit enter=/exit= leaks default spring into Instant/reducedMotion)"
                )
                continue
            bare_transitions: list[str] = []
            for arg in enter_args + exit_args:
                for tm in S6_BARE_TRANSITION_RE.finditer(arg):
                    label = (
                        f"{tm.group(1)} {{...}}"
                        if tm.group(0).rstrip().endswith("{")
                        else f"{tm.group(1)}()"
                    )
                    if label not in bare_transitions:
                        bare_transitions.append(label)
            if bare_transitions:
                ratchet["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{lineno} (AnimatedVisibility bare {', '.join(bare_transitions)} without animationSpec leaks default spring into Instant/reducedMotion — pass mioTween/mioSpring or EnterTransition.None/ExitTransition.None)"
                )

    return hard, ratchet


def _skip_ws(text: str, k: int) -> int:
    n = len(text)
    while k < n and text[k].isspace():
        k += 1
    return k


def _skip_annotations_and_modifiers(text: str, k: int) -> int:
    n = len(text)
    while True:
        k = _skip_ws(text, k)
        if k >= n:
            return k
        am = ANY_ANNOT_HEAD_RE.match(text, k)
        if am:
            k = am.end()
            k_ws = _skip_ws(text, k)
            if k_ws < n and text[k_ws] == "(":
                end_p = skip_balanced(text, k_ws, "(", ")")
                k = end_p if end_p is not None else k_ws + 1
            continue
        mm = FUN_MODIFIER_RE.match(text, k)
        if mm:
            k = mm.end()
            continue
        return k


def _skip_kotlin_type(text: str, k: int) -> int:
    """Consume a single Kotlin type expression (including annotations, generics, nullability, and `->` function types)."""
    n = len(text)
    while True:
        k = _skip_ws(text, k)
        while k < n:
            if text[k] == "@":
                am = ANY_ANNOT_HEAD_RE.match(text, k)
                if not am:
                    break
                k = am.end()
                k_ws = _skip_ws(text, k)
                if k_ws < n and text[k_ws] == "(":
                    end_p = skip_balanced(text, k_ws, "(", ")")
                    if end_p is not None:
                        after_p = _skip_ws(text, end_p)
                        if after_p < n and (
                            text[after_p] == "("
                            or (text[after_p] == "@" and "\n" not in text[end_p:after_p])
                            or (
                                (im_a := IDENT_OR_BACKTICK_RE.match(text, after_p)) is not None
                                and im_a.group(0) != "where"
                            )
                        ):
                            k = end_p
                k = _skip_ws(text, k)
                continue
            if text.startswith("suspend", k) and (k + 7 == n or not (text[k + 7].isalnum() or text[k + 7] == "_")):
                k = _skip_ws(text, k + 7)
                continue
            break
        if k >= n:
            return k
        if text[k] == "(":
            end_p = skip_balanced(text, k, "(", ")")
            if end_p is None:
                return k
            k = end_p
        else:
            im = IDENT_OR_BACKTICK_RE.match(text, k)
            if not im:
                return k
            k = im.end()
            while k < n:
                if text[k] == "<":
                    end_lt = skip_balanced(text, k, "<", ">")
                    if end_lt is None:
                        return k
                    k = end_lt
                elif text[k] == ".":
                    dot_next = _skip_ws(text, k + 1)
                    if dot_next < n and text[dot_next] == "(":
                        break
                    k += 1
                    im2 = IDENT_OR_BACKTICK_RE.match(text, k)
                    if not im2:
                        break
                    k = im2.end()
                else:
                    break
        while k < n and text[k] == "?":
            k += 1
        look = _skip_ws(text, k)
        if look < n and text[look : look + 2] == "->":
            k = look + 2
            continue
        if look < n and text[look] == ".":
            k = look + 1
            continue
        return k


def _find_interface_composable_default_bodies(clean: str, rel: str) -> list[str]:
    """Detect any `@Composable fun` in any `interface` block with a default `{` or `=` body."""
    errors: list[str] = []
    n_all = len(clean)
    for m_iface in INTERFACE_KW_RE.finditer(clean):
        iface_name = m_iface.group(1)
        # Advance from interface header to its `{` body, skipping generics & supertypes.
        j = m_iface.end()
        body_open: int | None = None
        while j < n_all:
            ch = clean[j]
            if ch == "{":
                body_open = j
                break
            if ch == "<":
                nxt = skip_balanced(clean, j, "<", ">")
                if nxt is None:
                    break
                j = nxt
                continue
            if ch == "(":
                nxt = skip_balanced(clean, j, "(", ")")
                if nxt is None:
                    break
                j = nxt
                continue
            if ch in ";}" or (
                ch == "\n"
                and re.match(
                    r"\s*(?:@|package\b|import\b|class\b|interface\b|object\b|companion\b|fun\b|val\b|var\b|typealias\b|private\b|internal\b|public\b|protected\b|inline\b|open\b|abstract\b|final\b|sealed\b|data\b|enum\b|inner\b|value\b|annotation\b|expect\b|actual\b)",
                    clean[j + 1 :],
                )
            ):
                break
            j += 1
        if body_open is None:
            continue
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
                and ch == "@"
                and (pos == 0 or not (body[pos - 1].isalnum() or body[pos - 1] == "_"))
            ):
                cm = COMPOSABLE_ANNOT_RE.match(body, pos)
                if cm:
                    k = _skip_annotations_and_modifiers(body, cm.end())
                    if body.startswith("fun", k) and (k + 3 == n or not (body[k + 3].isalnum() or body[k + 3] == "_")):
                        k = _skip_ws(body, k + 3)
                        if k < n and body[k] == "<":
                            end_lt = skip_balanced(body, k, "<", ">")
                            if end_lt is None:
                                pos = cm.end()
                                continue
                            k = _skip_ws(body, end_lt)
                        # Scan optional receiver (`RowScope.` or `(() -> Unit).`) and function name up to `(`.
                        fn_name = "<anonymous>"
                        while k < n:
                            if body[k].isspace():
                                k += 1
                            elif body[k] == "(":
                                if fn_name == "<anonymous>":
                                    p_end = skip_balanced(body, k, "(", ")")
                                    if p_end is not None:
                                        after_p = _skip_ws(body, p_end)
                                        if after_p < n and (body[after_p : after_p + 2] == "->" or body[after_p] in ".?"):
                                            k = p_end
                                            continue
                                break
                            elif body[k] == "<":
                                end_lt = skip_balanced(body, k, "<", ">")
                                if end_lt is None:
                                    break
                                k = end_lt
                            elif body[k] in ".?":
                                k += 1
                            elif body[k : k + 2] == "->":
                                k += 2
                            else:
                                im = IDENT_OR_BACKTICK_RE.match(body, k)
                                if not im:
                                    break
                                fn_name = im.group(0)
                                k = im.end()
                        if k < n and body[k] == "(":
                            paren_end = skip_balanced(body, k, "(", ")")
                            if paren_end is not None:
                                k = _skip_ws(body, paren_end)
                                if k < n and body[k] == ":":
                                    k = _skip_kotlin_type(body, k + 1)
                                    k = _skip_ws(body, k)
                                if body.startswith("where", k) and (
                                    k + 5 == n or not (body[k + 5].isalnum() or body[k + 5] == "_")
                                ):
                                    k = _skip_ws(body, k + 5)
                                    while k < n:
                                        im_w = IDENT_OR_BACKTICK_RE.match(body, k)
                                        if not im_w:
                                            break
                                        k = _skip_ws(body, im_w.end())
                                        if k < n and body[k] == ":":
                                            k = _skip_kotlin_type(body, k + 1)
                                        k = _skip_ws(body, k)
                                        if k < n and body[k] == ",":
                                            k = _skip_ws(body, k + 1)
                                            continue
                                        break
                                if k < n and body[k] in "{=":
                                    lineno = clean.count("\n", 0, body_open + 1 + pos) + 1
                                    errors.append(
                                        f"[S5 composable-interface-default-body] {rel}:{lineno} "
                                        f"(`interface {iface_name}` `@Composable fun {fn_name}` must be abstract; default bodies trigger Compose K2 ComposableDefaultParamLowering crash)"
                                    )
                                    if body[k] == "{":
                                        end_b = skip_balanced(body, k, "{", "}")
                                        k = end_b if end_b is not None else k + 1
                                pos = k
                                continue
            pos += 1
    return errors


def scan_s5_style_core(src: str, rel: str) -> list[str]:
    """Enforce S5 style core purity inside `theme/style/` (excluding `packs/`) and `theme/*.kt`."""
    src = normalize_newlines(src)
    clean = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(src))
    no_comments = strip_kotlin_comments_only(src)
    rel_norm = rel.replace("\\", "/")
    is_registry = (
        rel_norm == S5_REGISTRY_SUFFIX
        or (rel_norm.endswith("/" + S5_REGISTRY_SUFFIX) and rel_norm.count("/theme/style/") == 1)
    )
    is_kit = (
        rel_norm == S5_KIT_SUFFIX
        or (rel_norm.endswith("/" + S5_KIT_SUFFIX) and rel_norm.count("/theme/style/") == 1)
    )
    errors: list[str] = []

    for m in S5_PSEUDO_ENUM_RE.finditer(clean):
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 pseudo-enum-revival] {rel}:{lineno} ({m.group(0)} — banned retired capability enum in style core)"
        )
    for m in S5_FORBIDDEN_CORE_RE.finditer(clean):
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({' '.join(m.group(0).split())} — forbidden concrete palette or debug pack ref in style core)"
        )
    if not is_registry:
        for m in S5_BUILTIN_PACK_REF_RE.finditer(clean):
            lineno = clean.count("\n", 0, m.start()) + 1
            errors.append(
                f"[S5 style-core-leak] {rel}:{lineno} ({' '.join(m.group(0).split())} — only StylePackRegistry.kt may reference built-in packs)"
            )
    for m in CONCRETE_PACK_PROP_RE.finditer(clean):
        tok = " ".join(m.group(0).split())
        if is_registry:
            continue
        if is_kit and tok.startswith("StylePackRegistry"):
            continue
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({tok} — concrete pack property forbidden in style core)"
        )
    for m in S5_CONCRETE_ID_CONST_RE.finditer(clean):
        tok = m.group(0)
        if is_registry and tok in S5_REGISTRY_ALLOWED_IDS:
            continue
        if is_kit and tok in S5_KIT_ALLOWED_IDS:
            continue
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({tok} — concrete style ID forbidden in style core)"
        )

    for m in S5_STRING_ID_LIT_RE.finditer(no_comments):
        lineno = no_comments.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({m.group(0)} — concrete style ID literal forbidden in style core)"
        )

    errors.extend(_find_interface_composable_default_bodies(clean, rel))
    return errors


def scan_s7_prod_source(src: str, rel: str) -> list[str]:
    """Enforce S7: zero touchstone pack references in non-debug/non-test source sets."""
    no_comments = strip_kotlin_comments_only(normalize_newlines(src))
    return [
        f"[S7 release-isolation] {rel}:{no_comments.count(chr(10), 0, m.start()) + 1} ({' '.join(m.group(0).split())} — debug touchstone pack must never appear in non-debug source sets)"
        for m in S7_PROD_FORBIDDEN_RE.finditer(no_comments)
    ]


def verify_s7_release_stub(stub_path: Path, rel: str) -> list[str]:
    """Verify the Release no-op `DebugStylePackRegistry.kt` stub exists and registers nothing."""
    if not stub_path.is_file():
        return [f"[S7 release-isolation] missing required Release stub `{rel}`"]
    clean = unwrap_simple_backtick_idents(
        dg.strip_kotlin_comments_and_strings(normalize_newlines(stub_path.read_text(encoding="utf-8")))
    )
    errors: list[str] = []
    if not S7_RELEASE_AVAILABLE_FALSE_RE.search(clean):
        errors.append(f"[S7 release-isolation] `{rel}` must declare `const val isAvailable: Boolean = false`")
    for pat, label in S7_RELEASE_FORBIDDEN_PATTERNS:
        if pat.search(clean):
            errors.append(f"[S7 release-isolation] `{rel}` must never invoke `{label}`")
    return errors


def scan_s7b_shared_test(src: str, rel: str) -> list[str]:
    """Enforce S7b: non-debug test sourceSets (`src/test/`, `src/testRelease/`, `src/androidTest/`, `src/androidTestRelease/`) must never reference debug-only touchstone symbols.

    Strips comments and string literals so runtime absence assertions like
    `Class.forName("...DevBrutalistPackKt")` in `testRelease` remain allowed while
    any compile-time symbol/import reference (`DevBrutalist*`, `DevEink*`, `packs.debug.Dev*`)
    is rejected.
    """
    clean = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(normalize_newlines(src)))
    return [
        f"[S7b shared-test-isolation] {rel}:{clean.count(chr(10), 0, m.start()) + 1} ({' '.join(m.group(0).split())} — move debug touchstone tests into src/testDebug/)"
        for m in S7B_SHARED_TEST_FORBIDDEN_RE.finditer(clean)
    ]
