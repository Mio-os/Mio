#!/usr/bin/env python3
"""Per-file Kotlin rule scanners (S1-S9) for Mio's Android CPU-Socket StyleKit & Color Funnel gate."""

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

S6_DIMENSIONS: tuple[str, ...] = (
    "s6_shapes",
    "s6_motion",
    "s6_icons",
    "s6_fonts",
    "s6_animated_visibility",
)

# Unified zero-baseline raw Material3 & Material3 Expressive controls (112 primitives; MaterialShapes explicitly excluded).
RAW_M3_CONTROLS = frozenset(
    {
        # Original 16 core controls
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
        # Original 12 extended controls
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
        # Task A7 & audit additions (20 M3 primitives)
        "FilledIconButton",
        "Scaffold",
        "ModalNavigationDrawer",
        "BasicAlertDialog",
        "TopAppBar",
        "CenterAlignedTopAppBar",
        "MediumTopAppBar",
        "LargeTopAppBar",
        "DropdownMenu",
        "DropdownMenuItem",
        "ExposedDropdownMenuBox",
        "PrimaryScrollableTabRow",
        "ScrollableTabRow",
        "Tab",
        "DatePickerDialog",
        "DatePicker",
        "TimePicker",
        "Snackbar",
        "SwipeToDismissBox",
        "ListItem",
        # Wave 4 complete M3 1.5.0 & Expressive primitive seal (64 primitives)
        "ElevatedButton",
        "FloatingActionButton",
        "SmallFloatingActionButton",
        "LargeFloatingActionButton",
        "ExtendedFloatingActionButton",
        "IconToggleButton",
        "FilledIconToggleButton",
        "FilledTonalIconToggleButton",
        "OutlinedIconToggleButton",
        "TriStateCheckbox",
        "RangeSlider",
        "VerticalDivider",
        "LoadingIndicator",
        "CircularWavyProgressIndicator",
        "LinearWavyProgressIndicator",
        "ButtonGroup",
        "ToggleButton",
        "ElevatedToggleButton",
        "OutlinedToggleButton",
        "TonalToggleButton",
        "SplitButtonLayout",
        "LeadingButton",
        "TrailingButton",
        "SegmentedButton",
        "SuggestionChip",
        "ElevatedAssistChip",
        "ElevatedFilterChip",
        "ElevatedSuggestionChip",
        "HorizontalFloatingToolbar",
        "VerticalFloatingToolbar",
        "FloatingToolbarWithFab",
        "LargeFlexibleTopAppBar",
        "MediumFlexibleTopAppBar",
        "BottomAppBar",
        "NavigationBar",
        "NavigationBarItem",
        "ShortNavigationBar",
        "ShortNavigationBarItem",
        "NavigationRail",
        "NavigationRailItem",
        "WideNavigationRail",
        "WideNavigationRailItem",
        "ModalWideNavigationRail",
        "NavigationDrawerItem",
        "PermanentNavigationDrawer",
        "DismissibleNavigationDrawer",
        "SearchBar",
        "DockedSearchBar",
        "ExpandedFullScreenSearchBar",
        "ExpandedDockedSearchBar",
        "DropdownMenuPopup",
        "ExposedDropdownMenu",
        "PrimaryTabRow",
        "SecondaryTabRow",
        "SecondaryScrollableTabRow",
        "LeadingIconTab",
        "SnackbarHost",
        "TooltipBox",
        "PlainTooltip",
        "RichTooltip",
        "Badge",
        "BadgedBox",
        "BottomSheetScaffold",
        "PullToRefreshBox",
    }
)

_ALIAS_IDENT_PAT = r"(?:[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`)"
M3_IMPORT_LINE_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*material3\s*\.\s*(\*|[A-Za-z_][A-Za-z0-9_]*)(?:\s+as\s+(" + _ALIAS_IDENT_PAT + r"))?",
    re.MULTILINE,
)
M3_PKG_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*material3\s+as\s+(" + _ALIAS_IDENT_PAT + r")(?![A-Za-z0-9_.])",
    re.MULTILINE,
)
NON_M3_EXPLICIT_IMPORT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?!androidx\s*\.\s*compose\s*\.\s*material3\s*\.)(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)+([A-Za-z_][A-Za-z0-9_]*)\s*(?=$|;)",
    re.MULTILINE,
)
FQ_M3_RE = re.compile(
    r"\bandroidx\s*\.\s*compose\s*\.\s*material3\s*\.\s*(" + "|".join(sorted(RAW_M3_CONTROLS)) + r")\s*[({]"
)
UI_WINDOW_IMPORT_LINE_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*ui\s*\.\s*window\s*\.\s*(\*|[A-Za-z_][A-Za-z0-9_]*)(?:\s+as\s+(" + _ALIAS_IDENT_PAT + r"))?",
    re.MULTILINE,
)
NON_UI_WINDOW_EXPLICIT_IMPORT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?!androidx\s*\.\s*compose\s*\.\s*ui\s*\.\s*window\s*\.)(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)+([A-Za-z_][A-Za-z0-9_]*)\s*(?=$|;)",
    re.MULTILINE,
)
FQ_UI_WINDOW_DIALOG_RE = re.compile(
    r"\bandroidx\s*\.\s*compose\s*\.\s*ui\s*\.\s*window\s*\.\s*Dialog\s*[({]"
)
FQ_UI_WINDOW_POPUP_RE = re.compile(
    r"\bandroidx\s*\.\s*compose\s*\.\s*ui\s*\.\s*window\s*\.\s*Popup\s*[({]"
)
TOAST_MAKE_TEXT_RE = re.compile(r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))Toast\s*\.\s*makeText\s*\(")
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
SOLID_STYLE_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*solidStyle\s+as\s+(" + _ALIAS_IDENT_PAT + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
SURFACE_STYLE_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*SurfaceStyle\s+as\s+(" + _ALIAS_IDENT_PAT + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
SURFACE_FILL_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*SurfaceFill\s+as\s+(" + _ALIAS_IDENT_PAT + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
SURFACE_FILL_VARIANT_NAMES = ("Solid", "Grain", "Gradient", "Image", "Glass")
SURFACE_FILL_VARIANT_STATIC_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*SurfaceFill\s*\.\s*(\*|"
    + "|".join(SURFACE_FILL_VARIANT_NAMES)
    + r")(?![A-Za-z0-9_])(?:\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r"))?",
    re.MULTILINE,
)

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
S5_L1_L2B_LEAK_RE = re.compile(
    r"\b(?:AndroidColorSource|AndroidColorCatalogFacade|MioBuiltInStylePacks"
    r"|DebugStylePackController|ReleaseDevStylePackController)\b"
    r"|\bcom\s*\.\s*mine\s*\.\s*mio\s*\.\s*core\s*\.\s*color\b"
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
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*(?:CircleShape|RoundedCornerShape|CutCornerShape|AbsoluteRoundedCornerShape)\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S6_BARE_MOTION_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.])|\bandroidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*core\s*\.\s*)(?:tween|spring)\s*(?:<[^>]+>\s*)?\("
)
S6_IMPORT_MOTION_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*core\s*\.\s*(?:tween|spring)\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S6_ANON_MOTION_RE = re.compile(r"\bStyleMotionTokens\s*\(")
S6_INFINITE_REPEATABLE_RE = re.compile(r"\binfiniteRepeatable\s*(?:<[^>]+>\s*)?\(")
S6_ICONS_RE = re.compile(r"\bAppIcons\s*\.\s*[A-Za-z_][A-Za-z0-9_]*")
S6_IMPORT_ICON_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*AppIcons(?:\s*\.\s*(?:\*|[A-Za-z_][A-Za-z0-9_]*)|\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S6_FONTS_RE = re.compile(
    r"\bFontFamily\s*(?:\.\s*Companion)?\s*\.\s*(?:Monospace|SansSerif|Serif|Default|Cursive)\b"
)
S6_IMPORT_FONT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*FontFamily(?:\s*\.\s*(?:Companion(?:\s*\.\s*(?:\*|Monospace|SansSerif|Serif|Default|Cursive)|\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r")?|\*|Monospace|SansSerif|Serif|Default|Cursive)|\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S6_ANIMATED_VISIBILITY_RE = re.compile(r"(?<![A-Za-z0-9_])AnimatedVisibility\s*\(")
S6_IMPORT_ANIMATED_VISIBILITY_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*AnimatedVisibility\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S6_ANIMATED_CONTENT_RE = re.compile(r"(?<![A-Za-z0-9_])AnimatedContent\s*(?:<[^>]+>\s*)?\(")
S6_IMPORT_ANIMATED_CONTENT_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*AnimatedContent\s+as\s+"
    + _ALIAS_IDENT_PAT
    + r"(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S6_ANIMATE_AS_STATE_RE = re.compile(
    r"(?<![A-Za-z0-9_.`])(animateFloatAsState|animateDpAsState|animateColorAsState|animateIntAsState|animateOffsetAsState|animateSizeAsState)\s*\("
)
S6_ANIMATE_CONTENT_SIZE_RE = re.compile(r"\.\s*animateContentSize\s*\(")
S6_CROSSFADE_RE = re.compile(r"(?<![A-Za-z0-9_.`])Crossfade\s*(?:<[^>]+>\s*)?\(")
S6_MODIFIER_BLUR_RE = re.compile(r"\.\s*blur\s*\(")
S6_ENTER_ARG_RE = re.compile(r"^enter\s*=")
S6_EXIT_ARG_RE = re.compile(r"^exit\s*=")
S6_TRANSITION_SPEC_ARG_RE = re.compile(r"^transitionSpec\s*=")
S6_TRANSITION_CALL_RE = re.compile(
    r"(?:(?<![A-Za-z0-9_.`])|\bandroidx\s*\.\s*compose\s*\.\s*animation\s*\.\s*)("
    r"fadeIn|fadeOut|scaleIn|scaleOut"
    r"|expandVertically|shrinkVertically|expandHorizontally|shrinkHorizontally"
    r"|expandIn|shrinkOut"
    r"|slideInVertically|slideOutVertically|slideInHorizontally|slideOutHorizontally"
    r"|slideIn|slideOut"
    r")\s*([({])"
)
S6_NAMED_ARG_RE = re.compile(r"^(?:[A-Za-z_][A-Za-z0-9_]*|`[^`\n]+`)\s*=")
S6_ANIMATION_SPEC_ARG_RE = re.compile(r"^animationSpec\s*=")
GEOMETRIC_PRIMITIVE_RE = re.compile(r"//\s*geometric-primitive:\s*\S")

# S7 / S7b dual-module Release 0-byte isolation (:client:stylepacks + :client:designsystem)
S7_PROD_FORBIDDEN_RE = re.compile(
    r"\b(?:dev_brutalist|dev_eink|DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*"
    r"|DebugIdePreviewFixtureImpl|ide_preview_fixture)\b"
    r"|\bpacks\s*\.\s*debug\s*\.\s*Dev[A-Za-z0-9_]*"
)
S7_RELEASE_AVAILABLE_FALSE_RE = re.compile(
    r"\boverride\s+val\s+isAvailable\s*:\s*Boolean\s*=\s*false\b"
)
S7_RELEASE_AVAILABLE_TRUE_RE = re.compile(
    r"\bisAvailable\s*(?::\s*Boolean)?\s*=\s*true\b"
)
S7_RELEASE_FORBIDDEN_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bStylePackRegistry\s*\.\s*register\b"), "StylePackRegistry.register"),
    (re.compile(r"\bMioStyleKits\s*\.\s*register\b"), "MioStyleKits.register"),
    (re.compile(r"\bStylePack\s*\("), "StylePack(...)"),
    (re.compile(r"\bregister\s*\("), "register(...)"),
    (re.compile(r"\b(?:DevBrutalist|DevEink)[A-Za-z0-9_]*\b"), "DevBrutalist*/DevEink*"),
)
S7_RELEASE_PREVIEW_FORBIDDEN_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bStylePack\s*\("), "StylePack(...)"),
    (re.compile(r"\bDebugIdePreviewFixtureImpl\b"), "DebugIdePreviewFixtureImpl"),
    (re.compile(r"\b(?:lightColorScheme|darkColorScheme)\s*\("), "lightColorScheme/darkColorScheme"),
    (re.compile(r"\b(?:ExtendColors|CodeHighlightColors)\s*\("), "ExtendColors/CodeHighlightColors"),
    (re.compile(r"(?<![A-Za-z0-9_])Color\s*\("), "Color(...)"),
)
S7_DEBUG_PREVIEW_LEADING_GUARD_RE = re.compile(r"^\{\s*check\s*\(\s*inspectionMode\s*\)")
S7_RELEASE_PREVIEW_LEADING_THROW_RE = re.compile(r"^(?:=\s*|\{\s*)throw\s+IllegalStateException\s*\(")
S7_RELEASE_NOOP_BODY_RE = re.compile(r"^(?:=\s*Unit|\{\s*(?:return\s*)?\})$")
S7_RELEASE_FACTORY_BODY_RE = re.compile(
    r"^(?:=\s*ReleaseDevStylePackController|\{\s*return\s+ReleaseDevStylePackController\s*\})$"
)
S7B_SHARED_TEST_FORBIDDEN_RE = re.compile(
    r"\b(?:DevBrutalist[A-Za-z0-9_]*|DevEink[A-Za-z0-9_]*|DebugIdePreviewFixtureImpl)\b"
    r"|\bpacks\s*\.\s*debug\s*\.\s*Dev[A-Za-z0-9_]*"
)

# S8a / S8b / S8c color funnel & MaterialTheme.colorScheme guards
S8A_RESET_FOR_TEST_DEF_ALLOW = frozenset(
    {
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StyleSystemBootstrap.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackRegistry.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/DevStylePackController.kt",
        "android/client/stylepacks/src/debug/java/com/mine/mio/core/designsystem/theme/style/packs/debug/DebugStylePackController.kt",
        "android/client/stylepacks/src/release/java/com/mine/mio/core/designsystem/theme/style/packs/debug/ReleaseDevStylePackController.kt",
        "android/client/contentui/src/main/java/com/mine/mio/core/contentui/render/MarkdownImageAspectCache.kt",
    }
)
S8A_RESET_FOR_TEST_RE = re.compile(r"\bresetForTest\b")
S8_IMPORT_OR_PKG_STMT_RE = re.compile(
    r"(?:^|(?<=;))[ \t]*(?:import|package)\s+[^;\n]+(?:\n[ \t]+as\s+" + _ALIAS_IDENT_PAT + r")?",
    re.MULTILINE,
)
S8A_COLOR_CATALOG_EXACT_ALLOW = frozenset(
    {
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/ColorCatalogFacade.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StyleSystemBootstrap.kt",
        "android/client/color/src/main/java/com/mine/mio/core/color/AndroidColorCatalogFacade.kt",
        "android/app/src/main/java/com/mine/mio/di/AppModules.kt",
    }
)
S8A_SETTINGS_PREFIX = "android/feature/settings/src/main/java/com/mine/mio/feature/settings/"
S8A_COLOR_SOURCE_EXACT_ALLOW = frozenset(
    {
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/ColorSource.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StyleSystemBootstrap.kt",
        "android/client/color/src/main/java/com/mine/mio/core/color/AndroidColorSource.kt",
        "android/app/src/main/java/com/mine/mio/MioApp.kt",
    }
)
S8A_BOOTSTRAP_DEF = (
    "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StyleSystemBootstrap.kt"
)
S8A_BOOTSTRAP_INIT_ALLOW = frozenset(
    {
        S8A_BOOTSTRAP_DEF,
        "android/app/src/main/java/com/mine/mio/MioApp.kt",
    }
)
S8A_BOOTSTRAP_COLOR_SOURCE_ALLOW = frozenset(
    {
        S8A_BOOTSTRAP_DEF,
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/Theme.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/ProvideMioStyleHost.kt",
    }
)
S8A_BOOTSTRAP_ANY_EXACT_ALLOW = S8A_BOOTSTRAP_INIT_ALLOW | S8A_BOOTSTRAP_COLOR_SOURCE_ALLOW
S8A_CATALOG_RE = re.compile(r"\b(?:ColorCatalogFacade|LocalColorCatalogFacade)\b")
S8A_COLOR_SOURCE_RE = re.compile(r"\bColorSource\b")
S8A_BOOTSTRAP_RE = re.compile(r"\bStyleSystemBootstrap\b")
S8A_BOOTSTRAP_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*StyleSystemBootstrap\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S8A_BOOTSTRAP_STATIC_IMPORT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:[A-Za-z_][A-Za-z0-9_]*\s*\.\s*)*StyleSystemBootstrap\s*\.\s*(\*|[A-Za-z_][A-Za-z0-9_]*)",
    re.MULTILINE,
)
S8_MATERIAL_THEME_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*material3\s*\.\s*MaterialTheme\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S8_MATERIAL_THEME_STATIC_CS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*compose\s*\.\s*material3\s*\.\s*MaterialTheme\s*\.\s*(?:\*|colorScheme)(?![A-Za-z0-9_])",
    re.MULTILINE,
)


def _import_lineno(text: str, m: re.Match[str]) -> int:
    kw_pos = text.find("import", m.start())
    pos = kw_pos if kw_pos >= 0 else m.start()
    return text.count("\n", 0, pos) + 1


def _find_bare_transitions(text: str) -> list[tuple[int, str]]:
    """Find Compose Enter/Exit transition calls missing an explicit `animationSpec` argument."""
    hits: list[tuple[int, str]] = []
    for tm in S6_TRANSITION_CALL_RE.finditer(text):
        name, delim = tm.group(1), tm.group(2)
        if delim == "{":
            hits.append((tm.start(), f"{name} {{...}}"))
            continue
        args_end = skip_balanced(text, tm.end() - 1, "(", ")")
        if args_end is None:
            continue
        top_args = split_top_level_args(text[tm.end() : args_end - 1])
        has_spec = any(S6_ANIMATION_SPEC_ARG_RE.match(a) for a in top_args) or (
            bool(top_args)
            and not S6_NAMED_ARG_RE.match(top_args[0])
            and not top_args[0].startswith("{")
        )
        if not has_spec:
            label = f"{name}()" if not top_args else f"{name}(...)"
            hits.append((tm.start(), label))
    return hits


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


def _resolve_active_ui_window_names(clean: str, symbol: str) -> set[str]:
    explicit_syms: set[str] = set()
    has_wildcard = False
    for m in UI_WINDOW_IMPORT_LINE_RE.finditer(clean):
        sym, alias = m.group(1), m.group(2)
        if sym == "*":
            has_wildcard = True
        elif sym == symbol:
            explicit_syms.add(alias or sym)
    if not has_wildcard:
        return explicit_syms
    shadowed = {m.group(1) for m in NON_UI_WINDOW_EXPLICIT_IMPORT_RE.finditer(clean)}
    return ({symbol} - shadowed) | explicit_syms


def _resolve_active_ui_window_dialog_names(clean: str) -> set[str]:
    return _resolve_active_ui_window_names(clean, "Dialog")


def _resolve_active_ui_window_popup_names(clean: str) -> set[str]:
    return _resolve_active_ui_window_names(clean, "Popup")


def _scan_s3_surface_bypasses(
    clean_unwrapped: str,
    clean_norm: str,
    rel: str,
    preview_lines: set[int],
    import_or_pkg_lines: set[int],
) -> list[str]:
    """Detect retired `solidStyle(` and direct `SurfaceStyle(...SurfaceFill.Solid(...))` bypasses."""
    errors: list[str] = []

    # 1) Retired solidStyle( (including aliases and FQ calls)
    solid_style_aliases = {m.group(1) for m in SOLID_STYLE_ALIAS_RE.finditer(clean_unwrapped)}
    solid_style_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))solidStyle\s*\("]
    if solid_style_aliases:
        solid_style_parts.append(
            r"(?<![A-Za-z0-9_.`])(?:" + "|".join(re.escape(a) for a in sorted(solid_style_aliases)) + r")\s*\("
        )
    solid_style_re = re.compile("|".join(solid_style_parts))
    for m in solid_style_re.finditer(clean_norm):
        lineno = clean_norm.count("\n", 0, m.start()) + 1
        idx = lineno - 1
        if idx not in preview_lines and idx not in import_or_pkg_lines:
            errors.append(
                f"[S3 surface-bypass] {rel}:{lineno} ({' '.join(m.group(0).split())} — use LocalSurfaceEngine.current.surface(SurfaceSlot.*) or theme/style/ semantic helpers)"
            )

    # 2) Direct SurfaceStyle(...) and SurfaceFill.<Variant>(...) constructions
    sf_aliases = {m.group(1) for m in SURFACE_FILL_ALIAS_RE.finditer(clean_unwrapped)}
    fill_ctors: set[str] = set()
    for m in SURFACE_FILL_VARIANT_STATIC_RE.finditer(clean_unwrapped):
        sym, alias = m.group(1), m.group(2)
        if sym == "*":
            fill_ctors.update(SURFACE_FILL_VARIANT_NAMES)
        elif sym in SURFACE_FILL_VARIANT_NAMES:
            fill_ctors.add(alias or sym)

    variant_pat = "|".join(SURFACE_FILL_VARIANT_NAMES)
    any_fill_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))SurfaceFill\s*\.\s*(?:" + variant_pat + r")\s*\("]
    solid_fill_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))SurfaceFill\s*\.\s*Solid\s*\("]
    if sf_aliases:
        alias_pat = "|".join(re.escape(a) for a in sorted(sf_aliases))
        any_fill_parts.append(
            r"(?<![A-Za-z0-9_.`])(?:" + alias_pat + r")\s*\.\s*(?:" + variant_pat + r")\s*\("
        )
        solid_fill_parts.append(
            r"(?<![A-Za-z0-9_.`])(?:" + alias_pat + r")\s*\.\s*Solid\s*\("
        )
    if fill_ctors:
        any_fill_parts.append(
            r"(?<![A-Za-z0-9_.`])(?:" + "|".join(re.escape(c) for c in sorted(fill_ctors)) + r")\s*\("
        )
    any_fill_re = re.compile("|".join(any_fill_parts))
    solid_fill_re = re.compile("|".join(solid_fill_parts))

    ss_aliases = {m.group(1) for m in SURFACE_STYLE_ALIAS_RE.finditer(clean_unwrapped)}
    ss_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))SurfaceStyle\s*\("]
    if ss_aliases:
        ss_parts.append(
            r"(?<![A-Za-z0-9_.`])(?:" + "|".join(re.escape(a) for a in sorted(ss_aliases)) + r")\s*\("
        )
    ss_call_re = re.compile("|".join(ss_parts))

    flagged_spans: list[tuple[int, int]] = []
    for m in ss_call_re.finditer(clean_norm):
        lineno = clean_norm.count("\n", 0, m.start()) + 1
        idx = lineno - 1
        if idx in preview_lines or idx in import_or_pkg_lines:
            continue
        args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
        if args_end is None:
            continue
        args_text = clean_norm[m.end() : args_end - 1]
        flagged_spans.append((m.start(), args_end))
        label = "SurfaceStyle(SurfaceFill.Solid(...))" if solid_fill_re.search(args_text) else "SurfaceStyle(...)"
        errors.append(
            f"[S3 surface-bypass] {rel}:{lineno} (direct {label} — use LocalSurfaceEngine.current.surface(SurfaceSlot.*) or theme/style/ semantic helpers)"
        )

    # 3) Standalone SurfaceFill.<Variant>(...) outside already-flagged SurfaceStyle(...) spans
    #    (catches `.copy(fill = SurfaceFill.Solid/Gradient(...))` and variable extraction bypasses while allowing `is SurfaceFill.Solid ->` reads)
    for m in any_fill_re.finditer(clean_norm):
        if any(s <= m.start() < e for s, e in flagged_spans):
            continue
        lineno = clean_norm.count("\n", 0, m.start()) + 1
        idx = lineno - 1
        if idx in preview_lines or idx in import_or_pkg_lines:
            continue
        snippet = " ".join(m.group(0).rstrip("(").split())
        errors.append(
            f"[S3 surface-bypass] {rel}:{lineno} (direct {snippet}(...) — use LocalSurfaceEngine.current.surface(SurfaceSlot.*) or theme/style/ semantic helpers)"
        )

    return errors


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
    include_s1: bool | None = None,
    include_s2_s3: bool | None = None,
    include_s1_s3: bool = True,
    include_s4: bool = True,
    include_s6: bool = True,
) -> tuple[list[str], dict[str, list[str]]]:
    """Scan a single Kotlin file and return `(hard_errors, s6_hits)`."""
    run_s1 = include_s1_s3 if include_s1 is None else include_s1
    run_s2_s3 = include_s1_s3 if include_s2_s3 is None else include_s2_s3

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
    s6_hits: dict[str, list[str]] = {d: [] for d in S6_DIMENSIONS}

    if run_s1:
        m3_names = _resolve_active_m3_names(clean_unwrapped, RAW_M3_CONTROLS)
        m3_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.`])(" + "|".join(re.escape(n) for n in sorted(m3_names)) + r")\s*[({]")
            if m3_names
            else None
        )
        m3_pkg_aliases = {m.group(1) for m in M3_PKG_ALIAS_RE.finditer(clean_unwrapped)}
        m3_pkg_alias_re = (
            re.compile(
                r"(?<![A-Za-z0-9_.`])("
                + "|".join(re.escape(a) for a in sorted(m3_pkg_aliases))
                + r")\s*\.\s*("
                + "|".join(sorted(RAW_M3_CONTROLS))
                + r")\s*[({]"
            )
            if m3_pkg_aliases
            else None
        )
        for m in FQ_M3_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                hard.append(
                    f"[S1 raw-m3] {rel}:{lineno} (androidx.compose.material3.{m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                )
        if m3_pkg_alias_re is not None:
            for m in m3_pkg_alias_re.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                    hard.append(
                        f"[S1 raw-m3] {rel}:{lineno} ({m.group(1)}.{m.group(2)} — use Mio* / Editor* / SurfaceSlot socket)"
                    )
        if m3_call_re is not None:
            for m in m3_call_re.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                    hard.append(
                        f"[S1 raw-m3] {rel}:{lineno} ({m.group(1)} — use Mio* / Editor* / SurfaceSlot socket)"
                    )

        dlg_names = _resolve_active_ui_window_dialog_names(clean_unwrapped)
        dlg_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.`])(" + "|".join(re.escape(n) for n in sorted(dlg_names)) + r")\s*[({]")
            if dlg_names
            else None
        )
        for m in FQ_UI_WINDOW_DIALOG_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                hard.append(
                    f"[S1 raw-dialog] {rel}:{lineno} (androidx.compose.ui.window.Dialog — use MioDialog / MioSurfaceDialog to preserve LocalNavForeground guard)"
                )
        if dlg_call_re is not None:
            for m in dlg_call_re.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                    hard.append(
                        f"[S1 raw-dialog] {rel}:{lineno} ({m.group(1)} — use MioDialog / MioSurfaceDialog to preserve LocalNavForeground guard)"
                    )

        popup_names = _resolve_active_ui_window_popup_names(clean_unwrapped)
        popup_call_re = (
            re.compile(r"(?<![A-Za-z0-9_.`])(" + "|".join(re.escape(n) for n in sorted(popup_names)) + r")\s*[({]")
            if popup_names
            else None
        )
        for m in FQ_UI_WINDOW_POPUP_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                hard.append(
                    f"[S1 raw-popup] {rel}:{lineno} (androidx.compose.ui.window.Popup — use AppPopover to preserve dismiss/focus/LocalNavForeground contract)"
                )
        if popup_call_re is not None:
            for m in popup_call_re.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                    hard.append(
                        f"[S1 raw-popup] {rel}:{lineno} ({m.group(1)} — use AppPopover to preserve dismiss/focus/LocalNavForeground contract)"
                    )

        for m in TOAST_MAKE_TEXT_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            if (lineno - 1) not in preview_lines and (lineno - 1) not in import_or_pkg_lines:
                hard.append(
                    f"[S1 raw-toast] {rel}:{lineno} (Toast.makeText — use rememberAppSnackbarState() / AppSnackbar to honor StylePack)"
                )

    if run_s2_s3:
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

        hard.extend(
            _scan_s3_surface_bypasses(
                clean_unwrapped, clean_norm, rel, preview_lines, import_or_pkg_lines
            )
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
        for m in S6_IMPORT_SHAPE_ALIAS_RE.finditer(clean_unwrapped):
            lineno = _import_lineno(clean_unwrapped, m)
            s6_hits["s6_shapes"].append(
                f"[S6 s6_shapes] {rel}:{lineno} (alias shape import — consume MaterialTheme.mioShapes.* instead of aliasing CircleShape/RoundedCornerShape/CutCornerShape/AbsoluteRoundedCornerShape)"
            )
        for m in S6_IMPORT_MOTION_ALIAS_RE.finditer(clean_unwrapped):
            lineno = _import_lineno(clean_unwrapped, m)
            s6_hits["s6_motion"].append(
                f"[S6 s6_motion] {rel}:{lineno} (alias tween/spring import — use mioTween / mioSpring / motion.tweenSpec / motion.springSpec)"
            )
        for m in S6_IMPORT_ICON_RE.finditer(clean_unwrapped):
            lineno = _import_lineno(clean_unwrapped, m)
            s6_hits["s6_icons"].append(
                f"[S6 s6_icons] {rel}:{lineno} (static/alias AppIcons import — resolve via LocalMioIconPack.current.resolve(MioIconKey.*))"
            )
        for m in S6_IMPORT_FONT_RE.finditer(clean_unwrapped):
            lineno = _import_lineno(clean_unwrapped, m)
            s6_hits["s6_fonts"].append(
                f"[S6 s6_fonts] {rel}:{lineno} (static/alias FontFamily import — consume MaterialTheme.typography / MaterialTheme.mioCodeFontFamily)"
            )
        for m in S6_IMPORT_ANIMATED_VISIBILITY_ALIAS_RE.finditer(clean_unwrapped):
            lineno = _import_lineno(clean_unwrapped, m)
            s6_hits["s6_animated_visibility"].append(
                f"[S6 s6_animated_visibility] {rel}:{lineno} (alias AnimatedVisibility import — import directly so enter=/exit= spec audit is enforced)"
            )
        for m in S6_IMPORT_ANIMATED_CONTENT_ALIAS_RE.finditer(clean_unwrapped):
            lineno = _import_lineno(clean_unwrapped, m)
            s6_hits["s6_animated_visibility"].append(
                f"[S6 s6_animated_visibility] {rel}:{lineno} (alias AnimatedContent import — import directly so transitionSpec= audit is enforced)"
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
            s6_hits["s6_shapes"].append(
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
            s6_hits["s6_motion"].append(
                f"[S6 s6_motion] {rel}:{lineno} ({' '.join(m.group(0).rstrip('(').split())} — use mioTween / mioSpring / motion.tweenSpec / motion.springSpec)"
            )

        for m in S6_ANON_MOTION_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            s6_hits["s6_motion"].append(
                f"[S6 s6_motion] {rel}:{lineno} (StyleMotionTokens(...) — read LocalMioStyleKit.current.tokens.motion instead of instantiating StyleMotionTokens)"
            )

        for m in S6_ICONS_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            s6_hits["s6_icons"].append(
                f"[S6 s6_icons] {rel}:{lineno} ({' '.join(m.group(0).split())} — resolve via LocalMioIconPack.current.resolve(MioIconKey.*))"
            )

        for m in S6_FONTS_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            s6_hits["s6_fonts"].append(
                f"[S6 s6_fonts] {rel}:{lineno} ({' '.join(m.group(0).split())} — consume MaterialTheme.typography / MaterialTheme.mioCodeFontFamily)"
            )

        av_spans: list[tuple[int, int]] = []
        for m in S6_ANIMATED_VISIBILITY_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            av_spans.append((m.start(), args_end))
            top_args = split_top_level_args(clean_norm[m.end() : args_end - 1])
            enter_args = [a for a in top_args if S6_ENTER_ARG_RE.match(a)]
            exit_args = [a for a in top_args if S6_EXIT_ARG_RE.match(a)]
            if not (enter_args and exit_args):
                s6_hits["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{lineno} (AnimatedVisibility missing explicit enter=/exit= leaks default spring into Instant/reducedMotion)"
                )
                continue
            bare_transitions: list[str] = []
            for arg in enter_args + exit_args:
                for _, label in _find_bare_transitions(arg):
                    if label not in bare_transitions:
                        bare_transitions.append(label)
            if bare_transitions:
                s6_hits["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{lineno} (AnimatedVisibility bare {', '.join(bare_transitions)} without animationSpec leaks default spring into Instant/reducedMotion — pass mioTween/mioSpring or EnterTransition.None/ExitTransition.None)"
                )

        for m in S6_ANIMATED_CONTENT_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            top_args = split_top_level_args(clean_norm[m.end() : args_end - 1])
            spec_args = [a for a in top_args if S6_TRANSITION_SPEC_ARG_RE.match(a)]
            if not spec_args:
                s6_hits["s6_animated_visibility"].append(
                    f"[S6 s6_animated_visibility] {rel}:{lineno} (AnimatedContent missing explicit transitionSpec= leaks default fade/scale tween into Instant/reducedMotion)"
                )

        # Also catch standalone bare transition calls (e.g. `val enter = fadeIn(initialAlpha = 0.3f)` or `AnimatedContent`) outside AnimatedVisibility(...)
        for pos, label in _find_bare_transitions(clean_norm):
            if any(s <= pos < e for s, e in av_spans):
                continue
            lineno = clean_norm.count("\n", 0, pos) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            s6_hits["s6_animated_visibility"].append(
                f"[S6 s6_animated_visibility] {rel}:{lineno} (bare {label} without animationSpec leaks default spring into Instant/reducedMotion — pass mioTween/mioSpring or snap())"
            )

        # Catch bare animate*AsState / animateContentSize / Crossfade missing explicit animationSpec
        for m in S6_ANIMATE_AS_STATE_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            top_args = split_top_level_args(clean_norm[m.end() : args_end - 1])
            has_spec = any(S6_ANIMATION_SPEC_ARG_RE.match(a) for a in top_args) or (
                len(top_args) >= 2 and not S6_NAMED_ARG_RE.match(top_args[1])
            )
            if not has_spec:
                s6_hits["s6_motion"].append(
                    f"[S6 s6_motion] {rel}:{lineno} ({m.group(1)} missing explicit animationSpec leaks default spring into Instant/reducedMotion)"
                )

        for m in S6_ANIMATE_CONTENT_SIZE_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            top_args = split_top_level_args(clean_norm[m.end() : args_end - 1])
            has_spec = any(S6_ANIMATION_SPEC_ARG_RE.match(a) for a in top_args) or (
                bool(top_args) and not S6_NAMED_ARG_RE.match(top_args[0])
            )
            if not has_spec:
                s6_hits["s6_motion"].append(
                    f"[S6 s6_motion] {rel}:{lineno} (animateContentSize missing explicit animationSpec leaks default spring into Instant/reducedMotion)"
                )

        for m in S6_CROSSFADE_RE.finditer(clean_norm):
            lineno = clean_norm.count("\n", 0, m.start()) + 1
            idx = lineno - 1
            if idx in preview_lines or idx in import_or_pkg_lines:
                continue
            args_end = skip_balanced(clean_norm, m.end() - 1, "(", ")")
            if args_end is None:
                continue
            top_args = split_top_level_args(clean_norm[m.end() : args_end - 1])
            has_spec = any(S6_ANIMATION_SPEC_ARG_RE.match(a) for a in top_args) or (
                len(top_args) >= 3 and not S6_NAMED_ARG_RE.match(top_args[2])
            )
            if not has_spec:
                s6_hits["s6_motion"].append(
                    f"[S6 s6_motion] {rel}:{lineno} (Crossfade missing explicit animationSpec leaks default tween into Instant/reducedMotion)"
                )

        # Catch bare Modifier.blur(...) bypassing LocalSurfaceEngine.current.allowsBlur / Modifier.styleBlur
        if rel.replace("\\", "/") != "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/SurfaceModifier.kt":
            for m in S6_MODIFIER_BLUR_RE.finditer(clean_norm):
                lineno = clean_norm.count("\n", 0, m.start()) + 1
                idx = lineno - 1
                if idx in preview_lines or idx in import_or_pkg_lines:
                    continue
                s6_hits["s6_shapes"].append(
                    f"[S6 raw-blur] {rel}:{lineno} (bare .blur(...) bypasses StylePack zero-blur policy — use Modifier.styleBlur(...))"
                )

    return hard, s6_hits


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
    """Enforce S5 style core purity inside `:client:designsystem` `theme/style/` and `theme/*.kt` (strict 0 allowlist)."""
    src = normalize_newlines(src)
    clean = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(src))
    no_comments = strip_kotlin_comments_only(src)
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
    for m in S5_L1_L2B_LEAK_RE.finditer(clean):
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({' '.join(m.group(0).split())} — L2A designsystem core must remain blind to L1 color / L2B stylepacks implementations)"
        )
    for m in S5_BUILTIN_PACK_REF_RE.finditer(clean):
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({' '.join(m.group(0).split())} — built-in packs live exclusively in :client:stylepacks, forbidden in L2A core)"
        )
    for m in CONCRETE_PACK_PROP_RE.finditer(clean):
        tok = " ".join(m.group(0).split())
        lineno = clean.count("\n", 0, m.start()) + 1
        errors.append(
            f"[S5 style-core-leak] {rel}:{lineno} ({tok} — concrete pack property forbidden in style core)"
        )
    for m in S5_CONCRETE_ID_CONST_RE.finditer(clean):
        tok = m.group(0)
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
    """Enforce S7: zero touchstone pack or debug IDE preview impl references in non-debug/non-test source sets."""
    no_comments = strip_kotlin_comments_only(normalize_newlines(src))
    return [
        f"[S7 release-isolation] {rel}:{no_comments.count(chr(10), 0, m.start()) + 1} ({' '.join(m.group(0).split())} — debug touchstone pack / IDE preview impl must never appear in non-debug source sets)"
        for m in S7_PROD_FORBIDDEN_RE.finditer(no_comments)
    ]


def _extract_object_body(clean: str, obj_name: str) -> str | None:
    """Extract the unique `{ ... }` body of a named Kotlin `object` declaration."""
    matches = list(re.finditer(rf"\bobject\s+{re.escape(obj_name)}\b", clean))
    if len(matches) != 1:
        return None
    j = matches[0].end()
    n = len(clean)
    while j < n:
        ch = clean[j]
        if ch == "{":
            end = skip_balanced(clean, j, "{", "}")
            return clean[j + 1 : end - 1] if end is not None else None
        if ch == "(":
            nxt = skip_balanced(clean, j, "(", ")")
            if nxt is None:
                return None
            j = nxt
            continue
        if ch == "<":
            nxt = skip_balanced(clean, j, "<", ">")
            if nxt is None:
                return None
            j = nxt
            continue
        if ch in ";}":
            return None
        j += 1
    return None


_EXPR_NEXT_DECL_RE = re.compile(
    r"[ \t]*(?:@|\}|(?:public|private|internal|protected|override|inline|suspend|open|final|abstract|operator|infix|tailrec|external|const|lateinit)\b|(?:fun|val|var|object|class|interface|companion|init)\b)"
)


def _extract_fun_body_span(scope: str, fun_name: str) -> str | None:
    """Extract the unique body (block `{...}` or expression `= ...`) of a named top-level function within `scope`."""
    # Find matches at brace depth 0 within `scope` to avoid matching nested local functions.
    matches: list[re.Match[str]] = []
    for m in re.finditer(rf"\bfun\s+{re.escape(fun_name)}\s*\(", scope):
        prefix = scope[: m.start()]
        if prefix.count("{") - prefix.count("}") == 0:
            matches.append(m)
    if len(matches) != 1:
        return None
    m = matches[0]
    paren_end = skip_balanced(scope, m.end() - 1, "(", ")")
    if paren_end is None:
        return None
    k = _skip_ws(scope, paren_end)
    if k < len(scope) and scope[k] == ":":
        k = _skip_kotlin_type(scope, k + 1)
        k = _skip_ws(scope, k)
    if k >= len(scope):
        return None
    if scope[k] == "{":
        body_end = skip_balanced(scope, k, "{", "}")
        return scope[k : body_end].strip() if body_end is not None else None
    if scope[k] == "=":
        p = k + 1
        n = len(scope)
        paren_d = brace_d = bracket_d = 0
        while p < n:
            ch = scope[p]
            if ch == "(":
                paren_d += 1
            elif ch == ")":
                paren_d = max(0, paren_d - 1)
            elif ch == "{":
                brace_d += 1
            elif ch == "}":
                if brace_d == 0 and paren_d == 0 and bracket_d == 0:
                    break
                brace_d = max(0, brace_d - 1)
            elif ch == "[":
                bracket_d += 1
            elif ch == "]":
                bracket_d = max(0, bracket_d - 1)
            elif ch == "\n" and paren_d == 0 and brace_d == 0 and bracket_d == 0:
                if _EXPR_NEXT_DECL_RE.match(scope, p + 1):
                    break
            p += 1
        return scope[k:p].strip()
    return None


def verify_s7_release_stub(stub_path: Path, rel: str) -> list[str]:
    """Verify the `:client:stylepacks` Release no-op `ReleaseDevStylePackController.kt` stub exists, registers nothing, and exports only the no-op singleton."""
    if not stub_path.is_file():
        return [f"[S7 release-isolation] missing required Release stub `{rel}`"]
    clean = unwrap_simple_backtick_idents(
        dg.strip_kotlin_comments_and_strings(normalize_newlines(stub_path.read_text(encoding="utf-8")))
    )
    errors: list[str] = []
    if S7_RELEASE_AVAILABLE_TRUE_RE.search(clean):
        errors.append(f"[S7 release-isolation] `{rel}` must never declare `isAvailable = true`")
    obj_body = _extract_object_body(clean, "ReleaseDevStylePackController")
    if obj_body is None:
        errors.append(
            f"[S7 release-isolation] `{rel}` must declare a unique `object ReleaseDevStylePackController`"
        )
    else:
        if not S7_RELEASE_AVAILABLE_FALSE_RE.search(obj_body):
            errors.append(
                f"[S7 release-isolation] `{rel}` `ReleaseDevStylePackController` must declare `override val isAvailable: Boolean = false`"
            )
        set_body = _extract_fun_body_span(obj_body, "setEnabled")
        if set_body is None or not S7_RELEASE_NOOP_BODY_RE.match(set_body):
            errors.append(
                f"[S7 release-isolation] `{rel}` `ReleaseDevStylePackController.setEnabled` must be a strict no-op (`= Unit` or `{{}}`)"
            )
    factory_body = _extract_fun_body_span(clean, "createDevStylePackController")
    if factory_body is None or not S7_RELEASE_FACTORY_BODY_RE.match(factory_body):
        errors.append(
            f"[S7 release-isolation] `{rel}` `createDevStylePackController()` must unconditionally return `ReleaseDevStylePackController`"
        )
    for pat, label in S7_RELEASE_FORBIDDEN_PATTERNS:
        if pat.search(clean):
            errors.append(f"[S7 release-isolation] `{rel}` must never invoke `{label}`")
    return errors


def verify_s7_debug_preview_fixture(fixture_path: Path, rel: str) -> list[str]:
    """Verify `:client:designsystem` Debug `IdePreviewStyleFixture.kt` guards both entrypoints as the leading statement with `check(inspectionMode)`."""
    if not fixture_path.is_file():
        return [f"[S7 release-isolation] missing required Debug IDE preview fixture `{rel}`"]
    clean = unwrap_simple_backtick_idents(
        dg.strip_kotlin_comments_and_strings(normalize_newlines(fixture_path.read_text(encoding="utf-8")))
    )
    obj_body = _extract_object_body(clean, "IdePreviewStyleFixture")
    if obj_body is None:
        return [
            f"[S7 release-isolation] `{rel}` must declare a unique `object IdePreviewStyleFixture`"
        ]
    errors: list[str] = []
    for fn_name in ("resolveBaseColorInput", "previewStylePack"):
        body = _extract_fun_body_span(obj_body, fn_name)
        if body is None or not S7_DEBUG_PREVIEW_LEADING_GUARD_RE.match(body):
            errors.append(
                f"[S7 release-isolation] `{rel}` `IdePreviewStyleFixture.{fn_name}` must start immediately with `check(inspectionMode)`"
            )
    return errors


def verify_s7_release_preview_stub(stub_path: Path, rel: str) -> list[str]:
    """Verify `:client:designsystem` Release `IdePreviewStyleFixture.kt` stub unconditionally throws as its leading statement and holds zero palette/pack code."""
    if not stub_path.is_file():
        return [f"[S7 release-isolation] missing required Release IDE preview stub `{rel}`"]
    clean = unwrap_simple_backtick_idents(
        dg.strip_kotlin_comments_and_strings(normalize_newlines(stub_path.read_text(encoding="utf-8")))
    )
    errors: list[str] = []
    obj_body = _extract_object_body(clean, "IdePreviewStyleFixture")
    if obj_body is None:
        errors.append(
            f"[S7 release-isolation] `{rel}` must declare a unique `object IdePreviewStyleFixture`"
        )
    else:
        for fn_name in ("resolveBaseColorInput", "previewStylePack"):
            body = _extract_fun_body_span(obj_body, fn_name)
            if body is None or not S7_RELEASE_PREVIEW_LEADING_THROW_RE.match(body):
                errors.append(
                    f"[S7 release-isolation] `{rel}` `IdePreviewStyleFixture.{fn_name}` must unconditionally `throw IllegalStateException(...)` as its leading statement"
                )
    for pat, label in S7_RELEASE_PREVIEW_FORBIDDEN_PATTERNS:
        if pat.search(clean):
            errors.append(f"[S7 release-isolation] `{rel}` must never contain `{label}`")
    return errors


def scan_s7b_shared_test(src: str, rel: str) -> list[str]:
    """Enforce S7b: non-debug test sourceSets (`src/test/`, `src/testRelease/`, `src/androidTest/`, `src/androidTestRelease/`) must never reference debug-only touchstone or IDE preview impl symbols.

    Strips comments and string literals so runtime absence assertions like
    `Class.forName("...DevBrutalistPackKt")` or `Class.forName("...DebugIdePreviewFixtureImpl")`
    in `testRelease` remain allowed while any compile-time symbol/import reference is rejected.
    """
    clean = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(normalize_newlines(src)))
    return [
        f"[S7b shared-test-isolation] {rel}:{clean.count(chr(10), 0, m.start()) + 1} ({' '.join(m.group(0).split())} — move debug touchstone / IDE preview impl tests into src/testDebug/)"
        for m in S7B_SHARED_TEST_FORBIDDEN_RE.finditer(clean)
    ]


def scan_s8a_color_facade_and_bootstrap(src: str, rel: str) -> list[str]:
    """Enforce S8a: strict production allowlists for ColorCatalogFacade, ColorSource, StyleSystemBootstrap, and production-wide 0-tolerance for resetForTest."""
    rel_norm = rel.replace("\\", "/")
    clean = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(normalize_newlines(src)))
    errors: list[str] = []

    if rel_norm not in S8A_RESET_FOR_TEST_DEF_ALLOW:
        for m in S8A_RESET_FOR_TEST_RE.finditer(clean):
            lineno = clean.count("\n", 0, m.start()) + 1
            errors.append(
                f"[S8a reset-for-test-in-prod] {rel}:{lineno} (resetForTest is test-only and strictly forbidden in production code)"
            )

    if rel_norm not in S8A_COLOR_CATALOG_EXACT_ALLOW and not rel_norm.startswith(S8A_SETTINGS_PREFIX):
        for m in S8A_CATALOG_RE.finditer(clean):
            lineno = clean.count("\n", 0, m.start()) + 1
            errors.append(
                f"[S8a color-catalog-leak] {rel}:{lineno} ({m.group(0)} — ColorCatalogFacade is restricted to :feature:settings and :app DI)"
            )

    if rel_norm not in S8A_COLOR_SOURCE_EXACT_ALLOW:
        for m in S8A_COLOR_SOURCE_RE.finditer(clean):
            lineno = clean.count("\n", 0, m.start()) + 1
            errors.append(
                f"[S8a color-source-leak] {rel}:{lineno} ({m.group(0)} — ColorSource is restricted to L1/L2A contract and :app bootstrap)"
            )

    if rel_norm != S8A_BOOTSTRAP_DEF:
        aliases = {m.group(1) for m in S8A_BOOTSTRAP_ALIAS_RE.finditer(clean)}
        recv_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))StyleSystemBootstrap"]
        for alias in sorted(aliases):
            recv_parts.append(r"(?<![A-Za-z0-9_.`])" + re.escape(alias))
        recv_pat = "(?:" + "|".join(recv_parts) + ")"

        in_any_allow = rel_norm in S8A_BOOTSTRAP_ANY_EXACT_ALLOW or rel_norm.startswith(S8A_SETTINGS_PREFIX)
        if not in_any_allow:
            for m in S8A_BOOTSTRAP_RE.finditer(clean):
                lineno = clean.count("\n", 0, m.start()) + 1
                errors.append(
                    f"[S8a bootstrap-leak] {rel}:{lineno} (StyleSystemBootstrap — forbidden outside :app/Theme/ProvideMioStyleHost/:feature:settings)"
                )
        else:
            for m in S8A_BOOTSTRAP_STATIC_IMPORT_RE.finditer(clean):
                sym = m.group(1)
                lineno = _import_lineno(clean, m)
                if sym in ("*", "resetForTest"):
                    errors.append(
                        f"[S8a bootstrap-reset-in-prod] {rel}:{lineno} (StyleSystemBootstrap.{sym} static/wildcard import forbidden in production)"
                    )
                elif sym == "initialize" and rel_norm not in S8A_BOOTSTRAP_INIT_ALLOW:
                    errors.append(
                        f"[S8a bootstrap-init-leak] {rel}:{lineno} (StyleSystemBootstrap.initialize restricted to MioApp.kt)"
                    )
                elif sym == "colorSource" and rel_norm not in S8A_BOOTSTRAP_COLOR_SOURCE_ALLOW:
                    errors.append(
                        f"[S8a bootstrap-color-source-leak] {rel}:{lineno} (StyleSystemBootstrap.colorSource restricted to Theme.kt / ProvideMioStyleHost.kt)"
                    )
                elif sym == "colorCatalog" and not rel_norm.startswith(S8A_SETTINGS_PREFIX):
                    errors.append(
                        f"[S8a bootstrap-color-catalog-leak] {rel}:{lineno} (StyleSystemBootstrap.colorCatalog restricted to :feature:settings)"
                    )
                elif sym == "devController" and not rel_norm.startswith(S8A_SETTINGS_PREFIX):
                    errors.append(
                        f"[S8a bootstrap-dev-controller-leak] {rel}:{lineno} (StyleSystemBootstrap.devController restricted to :feature:settings)"
                    )

            member_re = re.compile(
                recv_pat + r"\s*(?:\.|::)\s*(resetForTest|initialize|colorSource|colorCatalog|devController)\b"
            )
            for m in member_re.finditer(clean):
                member = m.group(1)
                lineno = clean.count("\n", 0, m.start()) + 1
                if member == "resetForTest":
                    errors.append(
                        f"[S8a bootstrap-reset-in-prod] {rel}:{lineno} (StyleSystemBootstrap.{member} is test-only and strictly forbidden in production)"
                    )
                elif member == "initialize" and rel_norm not in S8A_BOOTSTRAP_INIT_ALLOW:
                    errors.append(
                        f"[S8a bootstrap-init-leak] {rel}:{lineno} (StyleSystemBootstrap.initialize is strictly restricted to MioApp.kt)"
                    )
                elif member == "colorSource" and rel_norm not in S8A_BOOTSTRAP_COLOR_SOURCE_ALLOW:
                    errors.append(
                        f"[S8a bootstrap-color-source-leak] {rel}:{lineno} (StyleSystemBootstrap.colorSource is strictly restricted to Theme.kt / ProvideMioStyleHost.kt)"
                    )
                elif member == "colorCatalog" and not rel_norm.startswith(S8A_SETTINGS_PREFIX):
                    errors.append(
                        f"[S8a bootstrap-color-catalog-leak] {rel}:{lineno} (StyleSystemBootstrap.colorCatalog is strictly restricted to :feature:settings)"
                    )
                elif member == "devController" and not rel_norm.startswith(S8A_SETTINGS_PREFIX):
                    errors.append(
                        f"[S8a bootstrap-dev-controller-leak] {rel}:{lineno} (StyleSystemBootstrap.devController is strictly restricted to :feature:settings)"
                    )

    return errors


def find_static_material_theme_color_scheme_imports(src: str) -> list[int]:
    """Return 1-based line numbers of forbidden static `MaterialTheme.colorScheme` / `MaterialTheme.*` imports (strict 0 tolerance)."""
    clean_unwrapped = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(normalize_newlines(src)))
    return [_import_lineno(clean_unwrapped, m) for m in S8_MATERIAL_THEME_STATIC_CS_RE.finditer(clean_unwrapped)]


def find_material_theme_color_scheme_lines(src: str) -> list[int]:
    """Find all non-@Preview production line numbers referencing `MaterialTheme.colorScheme` (incl. aliases, FQ, multiline, backticks, semicolon-separated statements)."""
    clean_unwrapped = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(normalize_newlines(src)))
    clean_lines = clean_unwrapped.splitlines()
    preview_lines = compute_preview_lines(clean_lines)
    import_stmt_spans = [(m.start(), m.end()) for m in S8_IMPORT_OR_PKG_STMT_RE.finditer(clean_unwrapped)]

    aliases = {m.group(1) for m in S8_MATERIAL_THEME_ALIAS_RE.finditer(clean_unwrapped)}
    recv_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))MaterialTheme"]
    for alias in sorted(aliases):
        recv_parts.append(r"(?<![A-Za-z0-9_.`])" + re.escape(alias))
    cs_re = re.compile("(?:" + "|".join(recv_parts) + r")\s*\.\s*colorScheme\b")

    hits: list[int] = []
    for m in cs_re.finditer(clean_unwrapped):
        if any(s <= m.start() < e for s, e in import_stmt_spans):
            continue
        lineno = clean_unwrapped.count("\n", 0, m.start()) + 1
        if (lineno - 1) not in preview_lines:
            hits.append(lineno)
    return hits


# S9: Business & DesignSystem Hardcoded Color Literal Gate (strict line-level optical-color allowlist; zero whole-file bypass)
S9_OPTICAL_OWNER_ALLOWLIST = frozenset(
    {
        # Offscreen BlendMode.Clear / BlendMode.DstIn alpha punch-out & fade masks (RGB channels unused)
        "android/feature/chat/src/main/java/com/mine/mio/feature/chat/composer/ComposerDecorPill.kt",
        "android/feature/chat/src/main/java/com/mine/mio/feature/chat/message/AssistantAvatar.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/component/ScrollableSingleLineText.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/NinePatchShadowBake.kt",
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/NinePatchShadowFallback.kt",
        # Startup synthetic validator probes (never rendered to users)
        "android/client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/style/StylePackValidator.kt",
        # Pet sprite illustration palette
        "android/feature/pets/src/main/java/com/mine/mio/feature/pets/pack/BuiltInMioPack.kt",
        # Optical QR code black-on-white physical camera scanning requirement
        "android/feature/settings/src/main/java/com/mine/mio/feature/settings/component/NodeSecurityTotpSection.kt",
        # HSV color wheel hue/lightness mathematical spectrum
        "android/feature/settings/src/main/java/com/mine/mio/feature/settings/component/ThemeColorPickerControls.kt",
        # WCAG luminance contrast math against pure Black/White anchors
        "android/feature/settings/src/main/java/com/mine/mio/feature/settings/component/ThemeListColors.kt",
        "android/client/contentui/src/main/java/com/mine/mio/core/contentui/render/HtmlStyle.kt",
        # Headless WebView JPEG/RGB_565 bitmap canvas backdrop & AI vision coordinate grid (:platform:* has zero :client:* dep)
        "android/platform/browser/src/main/java/com/mine/mio/core/browser/BrowserScreenshot.kt",
        "android/platform/browser/src/main/java/com/mine/mio/core/browser/BrowserSessionCoordinator.kt",
    }
)
S9_OPTICAL_LINE_RE = re.compile(r"//\s*optical-color:\s*\S")
S9_RAW_ARGB_INT_RE = re.compile(r"\b0x(?:[0-9A-Fa-f]_?){7}[0-9A-Fa-f](?:[ULul]{0,2})\s*\.\s*toInt\s*\(")
S9_COLOR_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:androidx\s*\.\s*compose\s*\.\s*ui\s*\.\s*graphics|android\s*\.\s*graphics)\s*\.\s*Color\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S9_NAMED_COLOR_CONSTS = (
    "White",
    "Black",
    "Red",
    "Green",
    "Blue",
    "Yellow",
    "Cyan",
    "Magenta",
    "Gray",
    "DarkGray",
    "LightGray",
    "BLACK",
    "DKGRAY",
    "GRAY",
    "LTGRAY",
    "WHITE",
    "RED",
    "GREEN",
    "BLUE",
    "YELLOW",
    "CYAN",
    "MAGENTA",
)
S9_STATIC_COLOR_IMPORT_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+(?:androidx\s*\.\s*compose\s*\.\s*ui\s*\.\s*graphics|android\s*\.\s*graphics)\s*\.\s*Color\s*\.\s*(?:Companion\s*\.\s*)?"
    r"(\*|" + "|".join(S9_NAMED_COLOR_CONSTS) + r"|hsl|hsv|argb|rgb|parseColor|valueOf)(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S9_TO_COLOR_INT_RE = re.compile(r"\.\s*toColorInt\s*\(")
S9_TO_COLOR_INT_IMPORT_ALIAS_RE = re.compile(
    r"(?:^|(?<=;))\s*import\s+androidx\s*\.\s*core\s*\.\s*graphics\s*\.\s*toColorInt\s+as\s+("
    + _ALIAS_IDENT_PAT
    + r")(?![A-Za-z0-9_])",
    re.MULTILINE,
)
S9_EMBEDDED_CSS_HEX_RE = re.compile(
    r"\b(?:color|background(?:-color)?|border(?:-color)?|fill|stroke)\s*:\s*#[0-9A-Fa-f]{3,8}\b",
    re.IGNORECASE,
)


def scan_s9_hardcoded_colors(src: str, rel: str = "<input>.kt") -> list[str]:
    """Block hardcoded color literals (`Color(...)`, `Color.White/...`, `Color.hsl/parseColor`, `toColorInt`, `0xFFxxxxxx.toInt()`, CSS `#hex`) outside L1/L2B and line-annotated optical owners."""
    rel_norm = rel.replace("\\", "/")
    in_optical_allowlist = rel_norm in S9_OPTICAL_OWNER_ALLOWLIST
    norm_src = normalize_newlines(src)
    raw_lines = norm_src.splitlines()
    clean_unwrapped = unwrap_simple_backtick_idents(dg.strip_kotlin_comments_and_strings(norm_src))
    no_comments = strip_kotlin_comments_only(norm_src)
    clean_lines = clean_unwrapped.splitlines()
    preview_lines = compute_preview_lines(clean_lines)
    import_stmt_spans = [(m.start(), m.end()) for m in S8_IMPORT_OR_PKG_STMT_RE.finditer(clean_unwrapped)]

    def _is_line_optical_exempt(lineno: int) -> bool:
        if not in_optical_allowlist:
            return False
        idx = lineno - 1
        cur_raw = raw_lines[idx] if 0 <= idx < len(raw_lines) else ""
        if S9_OPTICAL_LINE_RE.search(cur_raw):
            return True
        prev_raw = raw_lines[idx - 1] if idx > 0 and (idx - 1) < len(raw_lines) else ""
        return bool(prev_raw.lstrip().startswith("//") and S9_OPTICAL_LINE_RE.search(prev_raw))

    errors: list[str] = []
    for m in S9_STATIC_COLOR_IMPORT_RE.finditer(clean_unwrapped):
        lineno = _import_lineno(clean_unwrapped, m)
        if _is_line_optical_exempt(lineno):
            continue
        errors.append(
            f"[S9 hardcoded-color] {rel}:{lineno} (static Color.{m.group(1)} import — consume MaterialTheme.styleColors / LocalSurfaceEngine instead of hardcoded color literal)"
        )

    aliases = {m.group(1) for m in S9_COLOR_ALIAS_RE.finditer(clean_unwrapped)}
    recv_parts = [r"(?:(?<![A-Za-z0-9_.`])|(?<=\.))Color"]
    for alias in sorted(aliases):
        recv_parts.append(r"(?<![A-Za-z0-9_.`])" + re.escape(alias))
    recv_pat = "(?:" + "|".join(recv_parts) + ")"
    named_pat = "|".join(S9_NAMED_COLOR_CONSTS)

    s9_re = re.compile(
        recv_pat
        + r"\s*(?:\(\s*(?:0x[0-9A-Fa-f_]+|(?:(?:red|green|blue|alpha|color)\s*=\s*)?\(*\s*-?(?:\d+|\.\d))"
        + r"|(?:\.\s*Companion)?\s*\.\s*(?:"
        + named_pat
        + r")\b|\.\s*(?:parseColor|hsl|hsv|argb|rgb|valueOf)\s*\()"
    )

    for m in s9_re.finditer(clean_unwrapped):
        if any(s <= m.start() < e for s, e in import_stmt_spans):
            continue
        lineno = clean_unwrapped.count("\n", 0, m.start()) + 1
        if (lineno - 1) in preview_lines or _is_line_optical_exempt(lineno):
            continue
        snippet = " ".join(m.group(0).split())
        errors.append(
            f"[S9 hardcoded-color] {rel}:{lineno} ({snippet} — consume MaterialTheme.styleColors / LocalSurfaceEngine instead of hardcoded color literal)"
        )

    for m in S9_RAW_ARGB_INT_RE.finditer(clean_unwrapped):
        if any(s <= m.start() < e for s, e in import_stmt_spans):
            continue
        lineno = clean_unwrapped.count("\n", 0, m.start()) + 1
        if (lineno - 1) in preview_lines or _is_line_optical_exempt(lineno):
            continue
        snippet = " ".join(m.group(0).split())
        errors.append(
            f"[S9 hardcoded-color] {rel}:{lineno} ({snippet} — raw ARGB integer color literal forbidden; resolve via active StylePack)"
        )

    to_color_int_aliases = {m.group(1) for m in S9_TO_COLOR_INT_IMPORT_ALIAS_RE.finditer(clean_unwrapped)}
    for m in S9_TO_COLOR_INT_IMPORT_ALIAS_RE.finditer(clean_unwrapped):
        lineno = _import_lineno(clean_unwrapped, m)
        if _is_line_optical_exempt(lineno):
            continue
        errors.append(
            f"[S9 hardcoded-color] {rel}:{lineno} (alias toColorInt import — consume MaterialTheme.styleColors / LocalSurfaceEngine instead of parsing raw color strings)"
        )

    tci_parts = [r"\.\s*toColorInt\s*\("]
    for alias in sorted(to_color_int_aliases):
        tci_parts.append(r"\.\s*" + re.escape(alias) + r"\s*\(")
    tci_re = re.compile("|".join(tci_parts))

    for m in tci_re.finditer(clean_unwrapped):
        if any(s <= m.start() < e for s, e in import_stmt_spans):
            continue
        lineno = clean_unwrapped.count("\n", 0, m.start()) + 1
        if (lineno - 1) in preview_lines or _is_line_optical_exempt(lineno):
            continue
        errors.append(
            f"[S9 hardcoded-color] {rel}:{lineno} (.toColorInt() — consume MaterialTheme.styleColors / LocalSurfaceEngine instead of parsing raw color strings)"
        )

    for m in S9_EMBEDDED_CSS_HEX_RE.finditer(no_comments):
        lineno = no_comments.count("\n", 0, m.start()) + 1
        if (lineno - 1) in preview_lines or _is_line_optical_exempt(lineno):
            continue
        snippet = " ".join(m.group(0).split())
        errors.append(
            f"[S9 hardcoded-color] {rel}:{lineno} ({snippet} — inject theme hex from MaterialTheme.styleColors instead of embedding raw CSS #hex)"
        )
    return errors
