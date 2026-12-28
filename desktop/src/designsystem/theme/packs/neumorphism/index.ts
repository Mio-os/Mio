import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "../../layers";
import { createPreferenceSuspensions, type CssPinMap, type StylePack } from "../../stylePack";
import {
  buildMonolithCssVars,
  buildMonolithSlotSpecs,
  compileNeumorphismSurface,
  deriveMonolithPalette,
  MONOLITH_ELEVATION_SHADOW_MAP,
  NEUMORPHISM_TUNING_SCHEMA,
  transformNeumorphismPalette,
  type MonolithTokens,
} from "./monolithPalette";
import { MonolithDesktopShell } from "./MonolithDesktopShell";
import {
  NEUMORPHISM_CONTROLS,
  NeumorphismButton,
  NeumorphismSegmentedPill,
  NeumorphismTactileSwitch,
} from "./NeumorphismControls";
import { NeumorphismPreviewCard } from "./NeumorphismPreviewCard";

export {
  buildMonolithCssVars,
  buildMonolithSlotSpecs,
  compileNeumorphismSurface,
  deriveMonolithPalette,
  MONOLITH_ELEVATION_SHADOW_MAP,
  MonolithDesktopShell,
  NEUMORPHISM_CONTROLS,
  NEUMORPHISM_TUNING_SCHEMA,
  NeumorphismButton,
  NeumorphismPreviewCard,
  NeumorphismSegmentedPill,
  NeumorphismTactileSwitch,
  transformNeumorphismPalette,
  type MonolithTokens,
};

const NEUMORPHISM_MODE_PINS: CssPinMap = {
  "--mio-canvas-bg": "var(--mio-neu-base)",
  "--mio-surface-opaque-bg": "var(--mio-neu-base)",
  "--mio-surface-opaque-border": "transparent",
  "--mio-surface-opaque-float-shadow": "var(--mio-neu-shadow-float)",
  "--mio-surface-opaque-pill-shadow": "var(--mio-neu-shadow-float)",
  "--mio-modal-bg": "var(--mio-neu-base)",
  "--mio-modal-bg-image": "var(--mio-neu-bevel-raised)",
  "--mio-modal-border": "transparent",
  "--mio-modal-shadow": "var(--mio-neu-shadow-float)",
};

/** 内置风格包 #2：纯新拟态（同色哑光母板 + 双影微浮雕 + 暂挂自定义壁纸）。 */
export const neumorphismPack: StylePack = {
  id: "mio_neumorphism",
  label: "纯新拟态",
  description: "同色一体哑光母板、双影微浮雕、2px 物理蚀刻缝与 5px 指示灯",
  tuningSchema: NEUMORPHISM_TUNING_SCHEMA,
  legacyV3Migration: {
    expectedBaseKind: "monolith",
    fieldMap: {
      borderOpacity: "bevel_strength",
    },
  },
  suspensions: createPreferenceSuspensions({ suspendWallpaper: true }),
  chromeMeta: {
    topBarHeightPx: TOP_BAR_HEIGHT_PX,
    frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    bleedsLiveContent: false,
    shellVariant: "monolith_slab",
  },
  tokens: {
    density: 1.08,
    radii: {
      xs: 10,
      sm: 12,
      md: 15,
      lg: 18,
      xl: 20,
      pill: 9999,
    },
    spacing: {
      "2xs": 2,
      xs: 4,
      sm: 7,
      md: 9,
      compact: 11,
      base: 14,
      lg: 18,
      xl: 22,
      "2xl": 26,
    },
    icons: {
      xs: 14,
      sm: 16,
      md: 18,
      lg: 20,
      xl: 22,
    },
    controls: {
      xs: 28,
      sm: 34,
      md: 38,
      lg: 42,
    },
    overlays: {
      dialogIdealSm: 384,
      dialogIdealMd: 468,
      dialogIdealLg: 608,
      dialogIdealMaxH: 720,
      popoverIdealSm: 264,
      popoverIdealMd: 308,
      popoverIdealLg: 368,
      popoverIdealMaxH: 420,
    },
    borders: {
      hairline: 1,
      strong: 2,
    },
    typography: {
      fontFamily: '"Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, sans-serif',
      monoFontFamily: '"Cascadia Code", "JetBrains Mono", Consolas, monospace',
      scale: {
        "2xs": 10.5,
        xs: 11.5,
        sm: 12.5,
        base: 13,
        md: 14.5,
        lg: 16,
        xl: 20,
        "2xl": 24,
      },
    },
    motion: {
      paradigm: "smooth",
      pressFeedback: "flip_inset",
      popoverTransition: "fade",
      colorTransitionMs: 200,
      easeOut: "cubic-bezier(0.23, 1, 0.32, 1)",
      pressDurationMs: 135,
      pressScale: 0.985,
      viewFadeDurationMs: 150,
    },
    cornerCurve: "circular",
    groupCardVariant: "single_etched",
  },
  lightPins: NEUMORPHISM_MODE_PINS,
  darkPins: NEUMORPHISM_MODE_PINS,
  paletteTransform: transformNeumorphismPalette,
  compileSurfaces: compileNeumorphismSurface,
  controls: NEUMORPHISM_CONTROLS,
  chrome: Object.freeze({
    DesktopShell: MonolithDesktopShell,
  }),
  PreviewCard: NeumorphismPreviewCard,
};
