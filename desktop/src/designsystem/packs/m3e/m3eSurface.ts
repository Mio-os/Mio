import type { BaseColorInput } from "../../core/colorCatalog";
import {
  resolveInkSlots,
  type CompiledPackSurface,
  type ResolvedStyleColors,
} from "../../core/stylePack";
import type { StyleTuningSchema, StyleTuningValues } from "../../core/styleTuning";
import type { SurfaceSlotSpec } from "../../core/surfaceEngine";

export const M3E_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "boolean",
    key: "show_message_bubble",
    label: "消息气泡卡片",
    description: "以 Material 3 色调容器包裹用户与助手消息正文",
    section: "chat",
    defaultValue: true,
  },
  {
    kind: "boolean",
    key: "avatar_surge",
    label: "消息生成时的头像涌动",
    description: "助手流式回复时在头像外圈显示柔和脉动光环",
    section: "motion",
    defaultValue: true,
  },
] as const;

/**
 * Material 3 Expressive（`mio_m3e`）正交表面阶梯与色彩编译：
 * - 明暗双态严格满足 `lum(surface) > lum(bg)`（亮色采用 `surfaceLow` 暖底衬托 `#FFFFFF` 卡片；
 *   暗色严格单调阶梯：Tone 6 `controlInset` < Tone 10 `bg` < Tone 12 `controlRaised` < Tone 15 `card` < Tone 18 `dialogSurface`）；
 * - 用户气泡直接映射 `primaryContainer / onPrimaryContainer`，全 21 槽零毛玻璃模糊纯色调实底填充。
 */
export function resolveM3eColors(
  baseInput: BaseColorInput,
  _tuning: StyleTuningValues,
): ResolvedStyleColors {
  const { palette: p, scheme, textColors, extendColors, isDark, flow, ink, codeHighlight } = baseInput;
  const bg = p.surfaceLow;
  const surface = isDark ? p.surfaceContainer : p.surface;
  const surfaceLow = isDark ? p.surface : p.surfaceContainer;
  const surfaceContainer = isDark ? p.bg : p.surfaceHigh;
  const surfaceElevated = isDark ? p.surfaceHigh : p.surface;

  return {
    colorScheme: { ...scheme },
    textColors: { ...textColors },
    extendColors: { ...extendColors },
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
  const solid = (bg: string, border: string, shadow: string): SurfaceSlotSpec => ({
    bg,
    opaqueBg: bg,
    blurPx: 0,
    border,
    shadow,
    grainOpacity: 0,
  });

  const insetBorder = isDark ? "var(--mio-hairline)" : "transparent";
  const insetSlot = solid("var(--mio-surface-container)", insetBorder, "none");
  const floatSlot = solid("var(--mio-surface-elevated)", "var(--mio-hairline)", "var(--mio-shadow-float)");
  const lowBordered = solid("var(--mio-surface-low)", "var(--mio-hairline)", "none");

  return {
    canvasMode: "solid",
    frameBorder: "var(--mio-border)",
    userBubbleUsesAccentFill: false,
    slots: {
      assistantBubble: solid("var(--mio-assistant-bubble)", "var(--mio-hairline)", "none"),
      userBubble: solid("var(--mio-user-bubble)", "transparent", "none"),
      composer: floatSlot,
      thinking: lowBordered,
      summary: insetSlot,
      codeBlock: lowBordered,
      details: insetSlot,
      imageBlock: insetSlot,
      snackbarSuccess: solid(
        `color-mix(in srgb, var(--mio-success) ${isDark ? 18 : 12}%, var(--mio-surface-elevated))`,
        "color-mix(in srgb, var(--mio-success) 45%, transparent)",
        "var(--mio-shadow-float)",
      ),
      snackbarError: solid(
        "var(--mio-danger-soft)",
        "color-mix(in srgb, var(--mio-danger) 45%, transparent)",
        "var(--mio-shadow-float)",
      ),
      bottomBar: floatSlot,
      foldedBox: insetSlot,
      foldedBoxDialog: floatSlot,
      pill: solid("var(--mio-accent-soft)", "transparent", "var(--mio-shadow-pill)"),
      card: solid("var(--mio-surface)", "var(--mio-hairline)", "var(--mio-shadow-card)"),
      cardSelected: solid(
        `color-mix(in srgb, var(--mio-accent-soft) ${isDark ? 42 : 52}%, var(--mio-surface))`,
        "color-mix(in srgb, var(--mio-accent) 55%, transparent)",
        "var(--mio-shadow-card)",
      ),
      controlRaised: solid("var(--mio-surface-low)", "transparent", "none"),
      controlInset: insetSlot,
      dialogSurface: floatSlot,
      dialogInset: insetSlot,
      badge: solid("var(--mio-surface-container)", "transparent", "none"),
    },
  };
}
