import type { BaseColorInput } from "../../core/colorCatalog";
import {
  resolveInkSlots,
  type CompiledPackSurface,
  type ResolvedStyleColors,
} from "../../core/stylePack";
import {
  readNumberTuning,
  sanitizeTuningValues,
  type StyleTuningSchema,
  type StyleTuningValues,
} from "../../core/styleTuning";
import type { SurfaceSlot, SurfaceSlotSpec } from "../../core/surfaceEngine";

/**
 * Mio 流体画框（`mio_fluid`）原风微调与 OS 自治声明：
 * 唯一毛玻璃基调，收口为 3 项光学微调 + 2 项聊天/动效自治开关。
 */
export const FLUID_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "float_range",
    key: "surface_opacity",
    label: "表面不透明度",
    description: "调节毛玻璃卡片与侧栏的透光比例",
    section: "surface",
    min: 0.45,
    max: 1.0,
    step: 0.01,
    defaultValue: 0.7,
  },
  {
    kind: "float_range",
    key: "surface_blur",
    label: "背景模糊强度",
    description: "调节透光槽位的高斯模糊半径（内嵌槽始终保持零模糊）",
    section: "surface",
    min: 4,
    max: 32,
    step: 1,
    defaultValue: 20,
    unit: "px",
  },
  {
    kind: "float_range",
    key: "border_strength",
    label: "描边对比强度",
    description: "调节卡片与面板发丝描边的可见度",
    section: "surface",
    min: 0,
    max: 1.0,
    step: 0.05,
    defaultValue: 1.0,
  },
  {
    kind: "boolean",
    key: "show_message_bubble",
    label: "消息气泡卡片",
    description: "以独立毛玻璃气泡包裹用户与助手消息正文",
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

function clamp(v: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, v));
}

function mixPct(baseVar: string, opacity: number): string {
  const pct = Math.round(clamp(opacity, 0.25, 1) * 100);
  if (pct >= 100) return baseVar;
  return `color-mix(in srgb, ${baseVar} ${pct}%, transparent)`;
}

function resolveFluidStroke(
  borderStrength: number,
  isDark: boolean,
  lightPct: number,
  darkAlpha: number,
): string {
  if (borderStrength <= 0.01) return "transparent";
  if (isDark) {
    const a = Math.round(darkAlpha * borderStrength * 1000) / 1000;
    return `rgba(255, 255, 255, ${a})`;
  }
  return `color-mix(in srgb, var(--mio-border) ${Math.round(lightPct * borderStrength)}%, transparent)`;
}

function resolveFluidSemanticStroke(
  borderStrength: number,
  colorVar: string,
  basePct: number,
): string {
  if (borderStrength <= 0.01) return "transparent";
  return `color-mix(in srgb, ${colorVar} ${Math.round(basePct * borderStrength)}%, transparent)`;
}

/**
 * 毛玻璃 21 槽光学配方单一真相源（内嵌/内容槽焊死零模糊，12 个透光槽支持壁纸模糊与 Route B 实底回落）。
 */
export function buildFluidGlassOpticalSlots(
  opacity: number,
  blurPx: number,
  borderStrength: number,
  isDark: boolean,
): {
  frameBorder: string;
  fallbackGrainOpacity: number;
  slots: Record<SurfaceSlot, Omit<SurfaceSlotSpec, "shadow">>;
} {
  const darkShift = isDark ? -0.06 : 0;
  const stroke = resolveFluidStroke(borderStrength, isDark, 78, 0.085);
  const softStroke = resolveFluidStroke(borderStrength, isDark, 72, 0.055);
  const accentStroke = resolveFluidSemanticStroke(borderStrength, "var(--mio-accent)", 58);
  const successStroke = resolveFluidSemanticStroke(borderStrength, "var(--mio-success)", 46);
  const dangerStroke = resolveFluidSemanticStroke(borderStrength, "var(--mio-danger)", 46);
  const glassBase = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
  const panelBlur = Math.round(blurPx * 1.2);
  const cardBlur = Math.round(blurPx);
  const floatBlur = Math.round(blurPx * 1.3);
  const assistantBlur = Math.round(blurPx * 0.9);
  const userBlur = Math.round(blurPx * 0.7);
  const pillBlur = Math.round(blurPx * 0.8);

  const insetBg = mixPct("var(--mio-bg)", clamp(opacity - 0.24 + (isDark ? -0.1 : 0), 0.3, 0.88));
  const thinkingBg = mixPct(
    "var(--mio-surface-low)",
    clamp(opacity - 0.14 + (isDark ? -0.08 : 0), 0.35, 0.92),
  );
  const codeBg = mixPct("var(--mio-bg)", clamp(opacity - 0.1 + (isDark ? -0.08 : 0), 0.35, 0.92));
  const detailsBg = mixPct("var(--mio-surface)", clamp(opacity - 0.06 + darkShift, 0.42, 0.92));
  const dialogBg = "color-mix(in srgb, var(--mio-surface) 96%, transparent)";
  const floatGlassBg = mixPct(
    "var(--mio-surface)",
    clamp(opacity + 0.12 + (isDark ? -0.04 : 0), 0.48, 0.98),
  );
  const cardBg = mixPct(glassBase, clamp(opacity + darkShift, 0.38, 0.98));
  const cardSelectedBg = `color-mix(in srgb, var(--mio-accent-soft) ${isDark ? 32 : 42}%, ${cardBg})`;
  const snackbarSuccessBg = `color-mix(in srgb, var(--mio-success) ${isDark ? 18 : 12}%, var(--mio-surface))`;
  const snackbarErrorBg = `color-mix(in srgb, var(--mio-danger-soft) ${isDark ? 68 : 82}%, var(--mio-surface))`;

  return {
    frameBorder: stroke,
    fallbackGrainOpacity: 0.028,
    slots: {
      assistantBubble: {
        bg: mixPct(glassBase, clamp(opacity + 0.04 + (isDark ? -0.08 : 0), 0.4, 0.98)),
        opaqueBg: "var(--mio-assistant-bubble)",
        blurPx: assistantBlur,
        saturatePct: 148,
        border: stroke,
        grainOpacity: 0,
      },
      userBubble: {
        bg: mixPct("var(--mio-user-bubble)", clamp(opacity + 0.14 + darkShift, 0.48, 0.98)),
        opaqueBg: "var(--mio-user-bubble)",
        blurPx: userBlur,
        saturatePct: 150,
        border: resolveFluidSemanticStroke(borderStrength, "var(--mio-accent)", 26),
        grainOpacity: 0,
      },
      composer: {
        bg: floatGlassBg,
        opaqueBg: "var(--mio-surface)",
        blurPx: floatBlur,
        saturatePct: 165,
        border: stroke,
        grainOpacity: 0,
      },
      thinking: { bg: thinkingBg, opaqueBg: thinkingBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      summary: { bg: insetBg, opaqueBg: insetBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      codeBlock: { bg: codeBg, opaqueBg: codeBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      details: { bg: detailsBg, opaqueBg: detailsBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      imageBlock: { bg: insetBg, opaqueBg: insetBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      snackbarSuccess: {
        bg: snackbarSuccessBg,
        opaqueBg: snackbarSuccessBg,
        blurPx: floatBlur,
        saturatePct: 155,
        border: successStroke,
        grainOpacity: 0,
      },
      snackbarError: {
        bg: snackbarErrorBg,
        opaqueBg: snackbarErrorBg,
        blurPx: floatBlur,
        saturatePct: 155,
        border: dangerStroke,
        grainOpacity: 0,
      },
      bottomBar: {
        bg: floatGlassBg,
        opaqueBg: "var(--mio-surface)",
        blurPx: floatBlur,
        saturatePct: 160,
        border: stroke,
        grainOpacity: 0,
      },
      foldedBox: { bg: insetBg, opaqueBg: insetBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      foldedBoxDialog: {
        bg: floatGlassBg,
        opaqueBg: "var(--mio-surface)",
        blurPx: floatBlur,
        saturatePct: 165,
        border: stroke,
        grainOpacity: 0,
      },
      pill: {
        bg: mixPct(glassBase, clamp(opacity + 0.08 + darkShift, 0.42, 0.98)),
        opaqueBg: "var(--mio-surface-elevated)",
        blurPx: pillBlur,
        saturatePct: 145,
        border: stroke,
        grainOpacity: 0,
      },
      card: {
        bg: cardBg,
        opaqueBg: glassBase,
        blurPx: cardBlur,
        saturatePct: 150,
        border: stroke,
        grainOpacity: 0,
      },
      cardSelected: {
        bg: cardSelectedBg,
        opaqueBg: `color-mix(in srgb, var(--mio-accent-soft) ${isDark ? 36 : 48}%, ${glassBase})`,
        blurPx: cardBlur,
        saturatePct: 150,
        border: accentStroke,
        grainOpacity: 0,
      },
      controlRaised: {
        bg: mixPct(glassBase, clamp(opacity - 0.08 + darkShift, 0.35, 0.96)),
        opaqueBg: "var(--mio-surface-low)",
        blurPx: panelBlur,
        saturatePct: 160,
        border: stroke,
        grainOpacity: 0,
      },
      controlInset: { bg: insetBg, opaqueBg: insetBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      dialogSurface: {
        bg: dialogBg,
        opaqueBg: "var(--mio-surface)",
        blurPx: floatBlur,
        saturatePct: 165,
        border: stroke,
        grainOpacity: 0,
      },
      dialogInset: { bg: insetBg, opaqueBg: insetBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      badge: {
        bg: "var(--mio-surface-container)",
        opaqueBg: "var(--mio-surface-container)",
        blurPx: 0,
        border: "transparent",
        grainOpacity: 0,
      },
    },
  };
}

/** `ColorPolicy: "full"`：全量透传并解析 148 槽统一色彩契约（48 M3 + 8 文字 + 68 扩展 + 15 代码高亮 + 5 纯色流色 + 4 文字墨水）。 */
export function resolveFluidColors(
  baseInput: BaseColorInput,
  _tuning: StyleTuningValues,
): ResolvedStyleColors {
  const { palette: p, scheme, textColors, extendColors, isDark, flow, ink, codeHighlight } = baseInput;
  return {
    colorScheme: { ...scheme },
    textColors: { ...textColors },
    extendColors: { ...extendColors },
    bg: p.bg,
    surface: p.surface,
    surfaceLow: p.surfaceLow,
    surfaceContainer: p.surfaceContainer,
    surfaceElevated: p.surfaceHigh,
    border: p.border,
    outline: p.outline,
    text: p.text,
    textMuted: p.textMuted,
    accent: p.primary,
    accentFg: p.onPrimary,
    accentSoft: p.primaryContainer,
    accentSoftFg: p.onPrimaryContainer,
    userBubble: p.primaryContainer,
    userBubbleFg: p.onPrimaryContainer,
    assistantBubble: isDark ? p.surfaceContainer : p.surface,
    danger: p.danger,
    dangerFg: p.onDanger,
    dangerSoft: p.dangerContainer,
    success: p.success,
    scrim: isDark ? "rgba(0, 0, 0, 0.52)" : "rgba(0, 0, 0, 0.32)",
    ambientGradientScrim: isDark ? "rgba(0, 0, 0, 0.34)" : "rgba(24, 20, 16, 0.14)",
    ambientImageScrim: isDark ? "rgba(0, 0, 0, 0.42)" : "rgba(24, 20, 16, 0.18)",
    switchThumb: "#FFFFFF",
    swatchRing: "color-mix(in srgb, var(--mio-text) 12%, transparent)",
    swatchInkFg: "#FFFFFF",
    previewScrim: "color-mix(in srgb, var(--mio-text) 6%, transparent)",
    folderTrough: isDark
      ? "color-mix(in srgb, #000000 26%, var(--mio-bg))"
      : "color-mix(in srgb, var(--mio-text) 13%, var(--mio-surface-container))",
    flow: { ...flow },
    ink: resolveInkSlots(ink, isDark, p.text, p.textMuted, false),
    codeHighlight: { ...codeHighlight },
    packVars: {},
  };
}

/** 编译 Mio 流体画框 21 槽毛玻璃表面（内嵌与内容槽焊死零模糊与零阴影）。 */
export function compileFluidSurface(
  _resolvedColors: ResolvedStyleColors,
  isDark: boolean,
  rawTuning: StyleTuningValues,
): CompiledPackSurface {
  const tuning = sanitizeTuningValues(FLUID_TUNING_SCHEMA, rawTuning);
  const opacity = readNumberTuning(tuning, "surface_opacity", 0.7);
  const blurPx = readNumberTuning(tuning, "surface_blur", 20);
  const borderStrength = readNumberTuning(tuning, "border_strength", 1.0);
  const optical = buildFluidGlassOpticalSlots(opacity, blurPx, borderStrength, isDark);
  const s = optical.slots;
  const cardShadow = "var(--mio-highlight-top), var(--mio-shadow-card)";
  const floatShadow = "var(--mio-highlight-top), var(--mio-shadow-float)";

  return {
    canvasMode: "ambient",
    fallbackGrainOpacity: optical.fallbackGrainOpacity,
    frameBorder: optical.frameBorder,
    userBubbleUsesAccentFill: false,
    slots: {
      assistantBubble: { ...s.assistantBubble, shadow: cardShadow },
      userBubble: { ...s.userBubble, shadow: cardShadow },
      composer: { ...s.composer, shadow: floatShadow },
      thinking: { ...s.thinking, blurPx: 0, shadow: "none" },
      summary: { ...s.summary, blurPx: 0, shadow: "none" },
      codeBlock: { ...s.codeBlock, blurPx: 0, shadow: "none" },
      details: { ...s.details, blurPx: 0, shadow: "none" },
      imageBlock: { ...s.imageBlock, blurPx: 0, shadow: "none" },
      snackbarSuccess: { ...s.snackbarSuccess, shadow: floatShadow },
      snackbarError: { ...s.snackbarError, shadow: floatShadow },
      bottomBar: { ...s.bottomBar, shadow: floatShadow },
      foldedBox: { ...s.foldedBox, blurPx: 0, shadow: "none" },
      foldedBoxDialog: { ...s.foldedBoxDialog, shadow: floatShadow },
      pill: { ...s.pill, shadow: "var(--mio-highlight-top), var(--mio-shadow-pill)" },
      card: { ...s.card, shadow: cardShadow },
      cardSelected: { ...s.cardSelected, shadow: cardShadow },
      controlRaised: { ...s.controlRaised, shadow: "var(--mio-highlight-top)" },
      controlInset: { ...s.controlInset, blurPx: 0, shadow: "none" },
      dialogSurface: { ...s.dialogSurface, shadow: floatShadow },
      dialogInset: { ...s.dialogInset, blurPx: 0, shadow: "none" },
      badge: { ...s.badge, blurPx: 0, shadow: "none" },
    },
  };
}
