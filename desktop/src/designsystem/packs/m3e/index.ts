import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "../../core/layers";
import { DEFAULT_PREFERENCE_SUSPENSIONS, type StylePack } from "../../core/stylePack";
import { M3E_CONTROLS } from "./M3eControls";
import { M3eDesktopShell } from "./M3eDesktopShell";
import { M3ePreviewCard } from "./M3ePreviewCard";
import { compileM3eSurface, resolveM3eColors } from "./m3eSurface";

export { compileM3eSurface, M3E_CONTROLS, M3eDesktopShell, M3ePreviewCard, resolveM3eColors };

/** 内置风格包 #4：Material 3 Expressive（`ColorPolicy: "full"`，弹簧动效、相连分段形变与正交色调阶梯）。 */
export const m3ePack: StylePack = {
  id: "mio_m3e",
  label: "Material 3 Expressive",
  description: "Google 原生弹性物理、相连分段形变、强调排版与明快色调层级",
  colorPolicy: "full",
  tuningSchema: [],
  suspensions: DEFAULT_PREFERENCE_SUSPENSIONS,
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
  controlPins: Object.freeze({
    "--mio-switch-w": "46px",
    "--mio-switch-h": "26px",
    "--mio-switch-pad": "3px",
    "--mio-switch-thumb-size": "20px",
    "--mio-switch-track-bg": "var(--mio-surface-container)",
    "--mio-switch-track-checked-bg": "var(--mio-accent)",
    "--mio-btn-primary-shadow": "0 2px 6px color-mix(in srgb, var(--mio-accent) 28%, transparent)",
    "--mio-btn-primary-active-shadow": "none",
    "--mio-modal-scrim-backdrop": "none",
    "--mio-lock-scrim-backdrop": "none",
    "--mio-lock-orb-blur": "0px",
    "--mio-lock-capsule-recessed-filter": "none",
  }),
  resolveColors: resolveM3eColors,
  compileSurfaces: compileM3eSurface,
  controls: M3E_CONTROLS,
  chrome: Object.freeze({
    DesktopShell: M3eDesktopShell,
  }),
  PreviewCard: M3ePreviewCard,
};
