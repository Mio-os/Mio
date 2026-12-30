import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "../../core/layers";
import { DEFAULT_PREFERENCE_SUSPENSIONS, type StylePack } from "../../core/stylePack";
import {
  buildClippedCanvasPath,
  type CanvasClipGeometry,
  type ClipPillRect,
} from "./ClippedCanvasBackdrop";
import { FluidDesktopShell } from "./FluidDesktopShell";
import { FluidPreviewCard } from "./FluidPreviewCard";
import {
  compileFluidSurface,
  FLUID_TUNING_SCHEMA,
  resolveFluidColors,
} from "./fluidSurface";

export {
  buildClippedCanvasPath,
  compileFluidSurface,
  FLUID_TUNING_SCHEMA,
  FluidDesktopShell,
  FluidPreviewCard,
  resolveFluidColors,
  type CanvasClipGeometry,
  type ClipPillRect,
};

/** 内置风格包 #1：Mio 流体画框（`ColorPolicy: "full"`，唯一毛玻璃原风基调，3 项光学微调）。 */
export const fluidPack: StylePack = {
  id: "mio_fluid",
  label: "Mio 流体画框",
  description: "异形 S 曲线双凸耳画框、20px 柔和圆角与悬浮层级卡片",
  colorPolicy: "full",
  tuningSchema: FLUID_TUNING_SCHEMA,
  legacyV3Migration: {
    expectedBaseKind: "glass",
    fieldMap: {
      opacity: "surface_opacity",
      blurPx: "surface_blur",
      borderOpacity: "border_strength",
    },
  },
  suspensions: DEFAULT_PREFERENCE_SUSPENSIONS,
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
  controlPins: Object.freeze({
    "--mio-shell-wordmark-shadow": "drop-shadow(0 1px 4px rgba(0, 0, 0, 0.35))",
  }),
  resolveColors: resolveFluidColors,
  compileSurfaces: compileFluidSurface,
  chrome: Object.freeze({
    DesktopShell: FluidDesktopShell,
  }),
  PreviewCard: FluidPreviewCard,
};
