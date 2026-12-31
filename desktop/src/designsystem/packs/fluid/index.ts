import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "../../core/layers";
import type { StylePack } from "../../core/stylePack";
import { FLUID_CHAT_STAGE } from "./chatStage/FluidChatStage";
import { FLUID_CHROME } from "./chrome";
import {
  buildClippedCanvasPath,
  type CanvasClipGeometry,
  type ClipPillRect,
} from "./ClippedCanvasBackdrop";
import { FLUID_COMPOSITES } from "./composites";
import { FLUID_CONTROLS } from "./controls";
import { FluidDesktopShell } from "./FluidDesktopShell";
import { FluidPreviewCard } from "./FluidPreviewCard";
import { FLUID_CONTROL_PINS, FLUID_DARK_PINS, FLUID_LIGHT_PINS } from "./fluidPins";
import {
  compileFluidSurface,
  FLUID_TUNING_SCHEMA,
  resolveFluidColors,
} from "./fluidSurface";
import { FLUID_ICON_PACK } from "./icons";

export {
  buildClippedCanvasPath,
  compileFluidSurface,
  FLUID_CHAT_STAGE,
  FLUID_CHROME,
  FLUID_COMPOSITES,
  FLUID_CONTROL_PINS,
  FLUID_CONTROLS,
  FLUID_DARK_PINS,
  FLUID_ICON_PACK,
  FLUID_LIGHT_PINS,
  FLUID_TUNING_SCHEMA,
  FluidDesktopShell,
  FluidPreviewCard,
  resolveFluidColors,
  type CanvasClipGeometry,
  type ClipPillRect,
};

/** 内置风格包 #1：Mio 流体画框（`ColorPolicy: "full"`，唯一毛玻璃原风基调，3 项光学微调 + 2 项聊天自治开关）。 */
export const fluidPack: StylePack = {
  id: "mio_fluid",
  label: "Mio 流体画框",
  description: "异形 S 曲线双凸耳画框、20px 柔和圆角与悬浮层级卡片",
  colorPolicy: "full",
  capabilities: ["wallpaper", "ink_pack"],
  tuningSchema: FLUID_TUNING_SCHEMA,
  chromeMeta: {
    topBarHeightPx: TOP_BAR_HEIGHT_PX,
    frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    bleedsLiveContent: false,
  },
  tokens: {
    density: 1,
    radii: {
      xs: 6,
      sm: 9,
      md: 12,
      lg: 16,
      xl: 20,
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
      touchTargetMinPx: 44,
      dialogMinWidthPx: 280,
      pageSideInsetPx: 16,
      anchorGapPx: 6,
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
      paradigm: "smooth",
      pressFeedback: "scale",
      popoverTransition: "fade",
      colorTransitionMs: 220,
      easeOut: "cubic-bezier(0.23, 1, 0.32, 1)",
      pressDurationMs: 160,
      pressScale: 0.97,
      viewFadeDurationMs: 165,
      fastMs: 140,
      normalMs: 200,
      slowMs: 300,
    },
    cornerCurve: "circular",
    groupCardVariant: "split",
  },
  controlPins: FLUID_CONTROL_PINS,
  lightPins: FLUID_LIGHT_PINS,
  darkPins: FLUID_DARK_PINS,
  resolveColors: resolveFluidColors,
  compileSurfaces: compileFluidSurface,
  controls: FLUID_CONTROLS,
  composites: FLUID_COMPOSITES,
  chrome: FLUID_CHROME,
  chatStage: FLUID_CHAT_STAGE,
  iconPack: FLUID_ICON_PACK,
  PreviewCard: FluidPreviewCard,
};
