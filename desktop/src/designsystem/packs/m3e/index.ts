import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "../../core/layers";
import type { StylePack } from "../../core/stylePack";
import { M3E_CHAT_STAGE } from "./chatStage/M3eChatStage";
import { M3E_CHROME, M3eDesktopShell } from "./chrome";
import { M3E_COMPOSITES } from "./composites";
import { M3E_CONTROLS } from "./controls";
import { M3E_ICON_PACK } from "./icons";
import { M3ePreviewCard } from "./M3ePreviewCard";
import { M3E_CONTROL_PINS, M3E_DARK_PINS, M3E_LIGHT_PINS } from "./m3ePins";
import { compileM3eSurface, M3E_TUNING_SCHEMA, resolveM3eColors } from "./m3eSurface";

export {
  compileM3eSurface,
  M3E_CHAT_STAGE,
  M3E_CHROME,
  M3E_COMPOSITES,
  M3E_CONTROL_PINS,
  M3E_CONTROLS,
  M3E_DARK_PINS,
  M3E_ICON_PACK,
  M3E_LIGHT_PINS,
  M3E_TUNING_SCHEMA,
  M3eDesktopShell,
  M3ePreviewCard,
  resolveM3eColors,
};

/**
 * 内置风格包 #4：Material 3 Expressive（148 / 148 全量原生自供，零 `Default*` 回落）：
 * - `ColorPolicy: "full"`、弹性弹簧动效、相连分段形变与正交色调阶梯；
 * - 完整自供 19 控件 + 15 复合组件 + 4 壳体 + 4 聊天主舞台 + 106 Material Symbols Rounded 图标。
 */
export const m3ePack: StylePack = {
  id: "mio_m3e",
  label: "Material 3 Expressive",
  description: "Google 原生弹性物理、相连分段形变、强调排版与明快色调层级",
  colorPolicy: "full",
  capabilities: ["wallpaper", "ink_pack"],
  tuningSchema: M3E_TUNING_SCHEMA,
  chromeMeta: {
    topBarHeightPx: TOP_BAR_HEIGHT_PX,
    frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    bleedsLiveContent: false,
  },
  tokens: {
    density: 1,
    radii: {
      xs: 8,
      sm: 12,
      md: 16,
      lg: 24,
      xl: 28,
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
      hairline: 1,
      strong: 2,
    },
    baselines: {
      touchTargetMinPx: 48,
      dialogMinWidthPx: 280,
      pageSideInsetPx: 16,
      anchorGapPx: 8,
      viewportEdgeGapPx: 12,
      avatarSizePx: 40,
      chatAvatarSizePx: 24,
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
      paradigm: "expressive",
      pressFeedback: "scale",
      popoverTransition: "morph_spring",
      colorTransitionMs: 220,
      easeOut: "cubic-bezier(0.22, 1.35, 0.36, 1)",
      pressDurationMs: 180,
      pressScale: 0.96,
      viewFadeDurationMs: 180,
      fastMs: 150,
      normalMs: 240,
      slowMs: 360,
    },
    cornerCurve: "circular",
    groupCardVariant: "split",
  },
  controlPins: M3E_CONTROL_PINS,
  lightPins: M3E_LIGHT_PINS,
  darkPins: M3E_DARK_PINS,
  resolveColors: resolveM3eColors,
  compileSurfaces: compileM3eSurface,
  controls: M3E_CONTROLS,
  composites: M3E_COMPOSITES,
  chrome: M3E_CHROME,
  chatStage: M3E_CHAT_STAGE,
  iconPack: M3E_ICON_PACK,
  PreviewCard: M3ePreviewCard,
};
