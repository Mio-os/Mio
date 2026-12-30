import type { BaseColorInput } from "../../core/colorCatalog";
import {
  resolveInkSlots,
  type CompiledPackSurface,
  type ResolvedStyleColors,
} from "../../core/stylePack";
import type { StyleTuningValues } from "../../core/styleTuning";

/**
 * Material 3 Expressive（`mio_m3e`）正交表面阶梯与色彩编译：
 * - 明暗双态严格满足 `lum(surface) > lum(bg)`（亮色采用 `surfaceLow` 暖底衬托 `#FFFFFF` 卡片；
 *   暗色严格单调阶梯：Tone 6 `inset` < Tone 10 `bg` < Tone 12 `panel` < Tone 15 `card` < Tone 18 `float`）；
 * - 用户气泡直接映射 `primaryContainer / onPrimaryContainer`，全 9 槽零毛玻璃模糊纯色调实底填充。
 */
export function resolveM3eColors(
  baseInput: BaseColorInput,
  _tuning: StyleTuningValues,
): ResolvedStyleColors {
  const { palette: p, isDark, flow, ink, codeHighlight } = baseInput;
  const bg = p.surfaceLow;
  const surface = isDark ? p.surfaceContainer : p.surface;
  const surfaceLow = isDark ? p.surface : p.surfaceContainer;
  const surfaceContainer = isDark ? p.bg : p.surfaceHigh;
  const surfaceElevated = isDark ? p.surfaceHigh : p.surface;

  return {
    bg,
    surface,
    surfaceLow,
    surfaceContainer,
    surfaceElevated,
    border: p.border,
    outline: p.outline,
    text: p.text,
    textMuted: p.textMuted,
    accent: p.primary,
    accentFg: p.onPrimary,
    accentSoft: p.secondaryContainer,
    accentSoftFg: p.onSecondaryContainer,
    userBubble: p.primaryContainer,
    userBubbleFg: p.onPrimaryContainer,
    assistantBubble: isDark ? p.surfaceHigh : p.surface,
    danger: p.danger,
    dangerFg: p.onDanger,
    dangerSoft: p.dangerContainer,
    success: p.success,
    scrim: isDark ? "rgba(0, 0, 0, 0.56)" : "rgba(0, 0, 0, 0.32)",
    ambientGradientScrim: isDark ? "rgba(0, 0, 0, 0.34)" : "rgba(24, 20, 16, 0.12)",
    ambientImageScrim: isDark ? "rgba(0, 0, 0, 0.42)" : "rgba(24, 20, 16, 0.16)",
    switchThumb: isDark ? p.surfaceHighest : "#FFFFFF",
    swatchRing: "color-mix(in srgb, var(--mio-text) 14%, transparent)",
    swatchInkFg: "#FFFFFF",
    previewScrim: "color-mix(in srgb, var(--mio-text) 6%, transparent)",
    folderTrough: isDark ? p.bg : p.surfaceContainer,
    flow: { ...flow },
    ink: resolveInkSlots(ink, isDark, p.text, p.textMuted, false),
    codeHighlight: { ...codeHighlight },
    packVars: {},
  };
}

export function compileM3eSurface(
  _resolvedColors: ResolvedStyleColors,
  isDark: boolean,
  _tuning: StyleTuningValues,
): CompiledPackSurface {
  return {
    canvasMode: "solid",
    frameBorder: "var(--mio-border)",
    userBubbleUsesAccentFill: false,
    slots: {
      panel: {
        bg: "var(--mio-surface-low)",
        opaqueBg: "var(--mio-surface-low)",
        blurPx: 0,
        border: "transparent",
        shadow: "none",
        grainOpacity: 0,
      },
      card: {
        bg: "var(--mio-surface)",
        opaqueBg: "var(--mio-surface)",
        blurPx: 0,
        border: "var(--mio-hairline)",
        shadow: "var(--mio-shadow-card)",
        grainOpacity: 0,
      },
      float: {
        bg: "var(--mio-surface-elevated)",
        opaqueBg: "var(--mio-surface-elevated)",
        blurPx: 0,
        border: "var(--mio-hairline)",
        shadow: "var(--mio-shadow-float)",
        grainOpacity: 0,
      },
      inset: {
        bg: "var(--mio-surface-container)",
        opaqueBg: "var(--mio-surface-container)",
        blurPx: 0,
        border: isDark ? "var(--mio-hairline)" : "transparent",
        shadow: "none",
        grainOpacity: 0,
      },
      assistantBubble: {
        bg: "var(--mio-assistant-bubble)",
        opaqueBg: "var(--mio-assistant-bubble)",
        blurPx: 0,
        border: "var(--mio-hairline)",
        shadow: "none",
        grainOpacity: 0,
      },
      userBubble: {
        bg: "var(--mio-user-bubble)",
        opaqueBg: "var(--mio-user-bubble)",
        blurPx: 0,
        border: "transparent",
        shadow: "none",
        grainOpacity: 0,
      },
      pill: {
        bg: "var(--mio-accent-soft)",
        opaqueBg: "var(--mio-accent-soft)",
        blurPx: 0,
        border: "transparent",
        shadow: "var(--mio-shadow-pill)",
        grainOpacity: 0,
      },
      thinking: {
        bg: "var(--mio-surface-low)",
        opaqueBg: "var(--mio-surface-low)",
        blurPx: 0,
        border: "var(--mio-hairline)",
        shadow: "none",
        grainOpacity: 0,
      },
      codeBlock: {
        bg: "var(--mio-surface-low)",
        opaqueBg: "var(--mio-surface-low)",
        blurPx: 0,
        border: "var(--mio-hairline)",
        shadow: "none",
        grainOpacity: 0,
      },
    },
  };
}
