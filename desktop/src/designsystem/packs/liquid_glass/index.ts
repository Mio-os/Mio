import type { StylePack } from "../../core/stylePack";
import {
  buildLiquidGlassCssVars,
  compileLiquidGlassSurface,
  deriveLiquidGlassPalette,
  LIQUID_GLASS_TUNING_SCHEMA,
  resolveLiquidGlassColors,
  type LiquidGlassTokens,
} from "./liquidGlassPalette";
import { LIQUID_GLASS_CHAT_STAGE } from "./chatStage/LiquidGlassChatStage";
import { LIQUID_GLASS_CHROME } from "./chrome";
import { LIQUID_GLASS_COMPOSITES } from "./composites";
import { LIQUID_GLASS_CONTROLS } from "./controls";
import { FloatingIslandsDesktopShell } from "./FloatingIslandsDesktopShell";
import { LIQUID_GLASS_ICON_PACK } from "./icons";
import {
  LIQUID_GLASS_CONTROL_PINS,
  LIQUID_GLASS_DARK_PINS,
  LIQUID_GLASS_LIGHT_PINS,
} from "./liquidGlassPins";
import { LiquidGlassPreviewCard } from "./LiquidGlassPreviewCard";

export {
  buildLiquidGlassCssVars,
  compileLiquidGlassSurface,
  deriveLiquidGlassPalette,
  FloatingIslandsDesktopShell,
  LIQUID_GLASS_CHAT_STAGE,
  LIQUID_GLASS_CHROME,
  LIQUID_GLASS_COMPOSITES,
  LIQUID_GLASS_CONTROL_PINS,
  LIQUID_GLASS_CONTROLS,
  LIQUID_GLASS_DARK_PINS,
  LIQUID_GLASS_ICON_PACK,
  LIQUID_GLASS_LIGHT_PINS,
  LIQUID_GLASS_TUNING_SCHEMA,
  LiquidGlassPreviewCard,
  resolveLiquidGlassColors,
  type LiquidGlassTokens,
};

/** 内置风格包 #3：液态玻璃（`ColorPolicy: "accent_and_tint"`，无色光学水晶悬浮岛 + 暗色真 OLED `#000000`）。 */
export const liquidGlassPack: StylePack = {
  id: "mio_liquid_glass",
  label: "液态玻璃",
  description: "无色光学水晶悬浮岛、超椭圆连续圆角、0.5px 缩进发丝线与高对比内容层",
  colorPolicy: "accent_and_tint",
  capabilities: ["wallpaper", "ink_pack"],
  tuningSchema: LIQUID_GLASS_TUNING_SCHEMA,
  chromeMeta: {
    topBarHeightPx: 52,
    frameOuterRadiusPx: 18,
    bleedsLiveContent: true,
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
    baselines: {
      touchTargetMinPx: 44,
      dialogMinWidthPx: 280,
      pageSideInsetPx: 16,
      anchorGapPx: 6,
      viewportEdgeGapPx: 12,
      avatarSizePx: 40,
      chatAvatarSizePx: 24,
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
      fastMs: 140,
      normalMs: 200,
      slowMs: 300,
    },
    cornerCurve: "squircle",
    groupCardVariant: "single_hairline_inset",
  },
  controlPins: LIQUID_GLASS_CONTROL_PINS,
  lightPins: LIQUID_GLASS_LIGHT_PINS,
  darkPins: LIQUID_GLASS_DARK_PINS,
  resolveColors: resolveLiquidGlassColors,
  compileSurfaces: compileLiquidGlassSurface,
  controls: LIQUID_GLASS_CONTROLS,
  composites: LIQUID_GLASS_COMPOSITES,
  chrome: LIQUID_GLASS_CHROME,
  chatStage: LIQUID_GLASS_CHAT_STAGE,
  iconPack: LIQUID_GLASS_ICON_PACK,
  PreviewCard: LiquidGlassPreviewCard,
};
