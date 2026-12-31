import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "../../core/layers";
import type { StylePack } from "../../core/stylePack";
import { NEUMORPHISM_CHAT_STAGE } from "./chatStage/NeumorphismChatStage";
import { NEUMORPHISM_CHROME } from "./chrome";
import { NEUMORPHISM_COMPOSITES } from "./composites";
import { NEUMORPHISM_CONTROLS } from "./controls";
import { NEUMORPHISM_ICON_PACK } from "./icons";
import {
  buildMonolithCssVars,
  compileNeumorphismSurface,
  deriveMonolithPalette,
  NEUMORPHISM_TUNING_SCHEMA,
  resolveNeumorphismColors,
  type MonolithTokens,
} from "./monolithPalette";
import { MonolithDesktopShell } from "./MonolithDesktopShell";
import {
  NeumorphismButton,
  NeumorphismSegmentedPill,
  NeumorphismTactileSwitch,
} from "./NeumorphismControls";
import {
  NEUMORPHISM_CONTROL_PINS,
  NEUMORPHISM_DARK_PINS,
  NEUMORPHISM_LIGHT_PINS,
} from "./neumorphismPins";
import { NeumorphismPreviewCard } from "./NeumorphismPreviewCard";

export {
  buildMonolithCssVars,
  compileNeumorphismSurface,
  deriveMonolithPalette,
  MonolithDesktopShell,
  NEUMORPHISM_CHAT_STAGE,
  NEUMORPHISM_CHROME,
  NEUMORPHISM_COMPOSITES,
  NEUMORPHISM_CONTROL_PINS,
  NEUMORPHISM_CONTROLS,
  NEUMORPHISM_DARK_PINS,
  NEUMORPHISM_ICON_PACK,
  NEUMORPHISM_LIGHT_PINS,
  NEUMORPHISM_TUNING_SCHEMA,
  NeumorphismButton,
  NeumorphismPreviewCard,
  NeumorphismSegmentedPill,
  NeumorphismTactileSwitch,
  resolveNeumorphismColors,
  type MonolithTokens,
};

/** 内置风格包 #2：纯新拟态（148 / 148 全量独立原生自供，`ColorPolicy: "accent_and_tint"`，同色哑光母板 + 双影微浮雕）。 */
export const neumorphismPack: StylePack = {
  id: "mio_neumorphism",
  label: "纯新拟态",
  description: "同色一体哑光母板、双影微浮雕、2px 物理蚀刻缝与 5px 指示灯",
  colorPolicy: "accent_and_tint",
  capabilities: ["ink_pack"],
  tuningSchema: NEUMORPHISM_TUNING_SCHEMA,
  chromeMeta: {
    topBarHeightPx: TOP_BAR_HEIGHT_PX,
    frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    bleedsLiveContent: false,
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
    baselines: {
      touchTargetMinPx: 46,
      dialogMinWidthPx: 288,
      pageSideInsetPx: 18,
      anchorGapPx: 8,
      viewportEdgeGapPx: 14,
      avatarSizePx: 42,
      chatAvatarSizePx: 26,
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
      fastMs: 140,
      normalMs: 200,
      slowMs: 300,
    },
    cornerCurve: "circular",
    groupCardVariant: "single_etched",
  },
  controlPins: NEUMORPHISM_CONTROL_PINS,
  lightPins: NEUMORPHISM_LIGHT_PINS,
  darkPins: NEUMORPHISM_DARK_PINS,
  resolveColors: resolveNeumorphismColors,
  compileSurfaces: compileNeumorphismSurface,
  controls: NEUMORPHISM_CONTROLS,
  composites: NEUMORPHISM_COMPOSITES,
  chrome: NEUMORPHISM_CHROME,
  chatStage: NEUMORPHISM_CHAT_STAGE,
  iconPack: NEUMORPHISM_ICON_PACK,
  PreviewCard: NeumorphismPreviewCard,
};
