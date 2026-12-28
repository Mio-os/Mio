import { DEFAULT_PREFERENCE_SUSPENSIONS, type CssPinMap, type StylePack } from "../../stylePack";
import {
  buildLiquidGlassCssVars,
  buildLiquidGlassSlotSpecs,
  compileLiquidGlassSurface,
  deriveLiquidGlassPalette,
  LIQUID_GLASS_ELEVATION_SHADOW_MAP,
  LIQUID_GLASS_TUNING_SCHEMA,
  transformLiquidGlassPalette,
  type LiquidGlassTokens,
} from "./liquidGlassPalette";
import { FloatingIslandsDesktopShell } from "./FloatingIslandsDesktopShell";
import { LiquidGlassPreviewCard } from "./LiquidGlassPreviewCard";

export {
  buildLiquidGlassCssVars,
  buildLiquidGlassSlotSpecs,
  compileLiquidGlassSurface,
  deriveLiquidGlassPalette,
  FloatingIslandsDesktopShell,
  LIQUID_GLASS_ELEVATION_SHADOW_MAP,
  LIQUID_GLASS_TUNING_SCHEMA,
  LiquidGlassPreviewCard,
  transformLiquidGlassPalette,
  type LiquidGlassTokens,
};

const LIQUID_GLASS_MODE_PINS: CssPinMap = {
  "--mio-canvas-bg": "var(--mio-lg-canvas)",
  "--mio-surface-opaque-bg": "var(--mio-lg-sheet)",
  "--mio-surface-opaque-border": "var(--mio-lg-glass-border)",
  "--mio-surface-opaque-float-shadow": "var(--mio-lg-shadow-float)",
  "--mio-surface-opaque-pill-shadow": "var(--mio-lg-shadow-float)",
  "--mio-modal-bg": "var(--mio-lg-sheet)",
  "--mio-modal-bg-image": "none",
  "--mio-modal-border": "var(--mio-lg-glass-border)",
  "--mio-modal-shadow": "var(--mio-lg-shadow-float)",
};

/** 内置风格包 #3：液态玻璃（无色光学水晶悬浮岛 + 暗色真 OLED #000000 + 内容穿透顶栏）。 */
export const liquidGlassPack: StylePack = {
  id: "mio_liquid_glass",
  label: "液态玻璃",
  description: "无色光学水晶悬浮岛、超椭圆连续圆角、0.5px 缩进发丝线与高对比内容层",
  tuningSchema: LIQUID_GLASS_TUNING_SCHEMA,
  legacyV3Migration: {
    expectedBaseKind: "liquid_glass",
    fieldMap: {
      opacity: "glass_opacity",
      blurPx: "glass_blur",
      borderOpacity: "rim_strength",
    },
  },
  suspensions: DEFAULT_PREFERENCE_SUSPENSIONS,
  chromeMeta: {
    topBarHeightPx: 52,
    frameOuterRadiusPx: 18,
    bleedsLiveContent: true,
    shellVariant: "floating_islands",
  },
  tokens: {
    density: 0.96,
    radii: {
      xs: 6,
      sm: 10,
      md: 13,
      lg: 16,
      xl: 18,
      pill: 9999,
    },
    spacing: {
      "2xs": 2,
      xs: 4,
      sm: 6,
      md: 8,
      compact: 10,
      base: 12,
      lg: 16,
      xl: 20,
      "2xl": 24,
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
      sm: 32,
      md: 36,
      lg: 40,
    },
    overlays: {
      dialogIdealSm: 376,
      dialogIdealMd: 460,
      dialogIdealLg: 600,
      dialogIdealMaxH: 720,
      popoverIdealSm: 260,
      popoverIdealMd: 300,
      popoverIdealLg: 360,
      popoverIdealMaxH: 420,
    },
    borders: {
      hairline: 0.5,
      strong: 2,
    },
    typography: {
      fontFamily:
        '-apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI Variable Text", system-ui, sans-serif',
      monoFontFamily: '"SF Mono", "Cascadia Code", "JetBrains Mono", Consolas, monospace',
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
      paradigm: "expressive",
      pressFeedback: "scale",
      popoverTransition: "morph_spring",
      colorTransitionMs: 200,
      easeOut: "cubic-bezier(0.22, 1, 0.36, 1)",
      pressDurationMs: 140,
      pressScale: 0.97,
      viewFadeDurationMs: 160,
    },
    cornerCurve: "squircle",
    groupCardVariant: "single_hairline_inset",
  },
  lightPins: LIQUID_GLASS_MODE_PINS,
  darkPins: LIQUID_GLASS_MODE_PINS,
  paletteTransform: transformLiquidGlassPalette,
  compileSurfaces: compileLiquidGlassSurface,
  chrome: Object.freeze({
    DesktopShell: FloatingIslandsDesktopShell,
  }),
  PreviewCard: LiquidGlassPreviewCard,
};
