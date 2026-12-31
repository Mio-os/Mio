import type { BaseColorInput } from "../../core/colorCatalog";
import {
  resolveInkSlots,
  type CompiledPackSurface,
  type CssPinMap,
  type ResolvedStyleColors,
} from "../../core/stylePack";
import {
  readNumberTuning,
  sanitizeTuningValues,
  type StyleTuningSchema,
  type StyleTuningValues,
} from "../../core/styleTuning";
import {
  clampLuma,
  mixRgb,
  parseHexRgb,
  rgbaStr,
  rgbToHex,
  srgbPerceptualLuma,
  type OpticalPaletteInput,
} from "../../core/surfaceLighting";
import { deriveTextColors } from "../../core/textColors";

/**
 * 纯新拟态（`mio_neumorphism`）包内自持色学与光学表面编译器（`ColorPolicy: "accent_and_tint"`）：
 * - 由当前主题色板派生唯一哑光母板底色：亮色钳位 `L ∈ [0.88, 0.925]` 禁纯白，
 *   暗色钳位 `L ∈ [0.155, 0.22]` 禁纯黑；全表面槽统一收口于母板色、杜绝外部底色穿透；
 * - 声明 1 项微调参数 `bevel_strength`（0..1.0，默认 1.0），控制 135° 斜面高光微描边强度。
 */
export const NEUMORPHISM_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "float_range",
    key: "bevel_strength",
    label: "斜面浮雕强度",
    description: "调节 135° 斜面微高光描边与一体压模立体感强度",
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
    description: "以双影微浮雕气泡包裹用户与助手消息正文",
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

export interface MonolithTokens {
  base: string;
  baseLuma: number;
  shadowLight: string;
  shadowDark: string;
  rimLight: string;
  rimDark: string;
  etchDark: string;
  etchLight: string;
}

export function deriveMonolithPalette(
  palette: OpticalPaletteInput,
  isDark: boolean,
): MonolithTokens {
  const rawBase = isDark
    ? parseHexRgb(palette.surfaceHigh)
    : mixRgb(parseHexRgb(palette.surfaceHigh), parseHexRgb(palette.surfaceContainer), 0.35);
  const baseRgb = isDark ? clampLuma(rawBase, 0.155, 0.22) : clampLuma(rawBase, 0.88, 0.925);
  const baseLuma = Math.round(srgbPerceptualLuma(baseRgb) * 1000) / 1000;

  if (isDark) {
    const lightTint = mixRgb(baseRgb, { r: 255, g: 255, b: 255 }, 0.24);
    const darkTint = mixRgb(baseRgb, { r: 0, g: 0, b: 0 }, 0.78);
    return {
      base: rgbToHex(baseRgb),
      baseLuma,
      shadowLight: rgbaStr(lightTint, 0.3),
      shadowDark: rgbaStr(darkTint, 0.78),
      rimLight: "rgba(255, 255, 255, 0.085)",
      rimDark: "rgba(0, 0, 0, 0.38)",
      etchDark: "rgba(0, 0, 0, 0.48)",
      etchLight: "rgba(255, 255, 255, 0.065)",
    };
  }

  const darkShadowRgb = mixRgb(baseRgb, { r: 24, g: 26, b: 32 }, 0.32);
  const rimDarkRgb = mixRgb(baseRgb, { r: 20, g: 22, b: 28 }, 0.34);
  const etchDarkRgb = mixRgb(baseRgb, { r: 20, g: 22, b: 28 }, 0.36);
  return {
    base: rgbToHex(baseRgb),
    baseLuma,
    shadowLight: "rgba(255, 255, 255, 0.84)",
    shadowDark: rgbaStr(darkShadowRgb, 0.54),
    rimLight: "rgba(255, 255, 255, 0.64)",
    rimDark: rgbaStr(rimDarkRgb, 0.22),
    etchDark: rgbaStr(etchDarkRgb, 0.38),
    etchLight: "rgba(255, 255, 255, 0.78)",
  };
}

function scaleRimColor(color: string, bevelStrength: number): string {
  if (bevelStrength >= 0.99) return color;
  if (bevelStrength <= 0.01) return "transparent";
  const pct = Math.round(bevelStrength * 100);
  return `color-mix(in srgb, ${color} ${pct}%, transparent)`;
}

export function buildMonolithCssVars(
  tokens: MonolithTokens,
  bevelStrength = 1,
): CssPinMap {
  return {
    "--mio-neu-base": tokens.base,
    "--mio-neu-shadow-light": tokens.shadowLight,
    "--mio-neu-shadow-dark": tokens.shadowDark,
    "--mio-neu-rim-light": scaleRimColor(tokens.rimLight, bevelStrength),
    "--mio-neu-rim-dark": scaleRimColor(tokens.rimDark, bevelStrength),
    "--mio-neu-etch-dark": tokens.etchDark,
    "--mio-neu-etch-light": tokens.etchLight,
    "--mio-neu-shadow-card":
      "-7px -7px 15px var(--mio-neu-shadow-light), 7px 7px 15px var(--mio-neu-shadow-dark)",
    "--mio-neu-shadow-sm":
      "-4px -4px 9px var(--mio-neu-shadow-light), 4px 4px 9px var(--mio-neu-shadow-dark)",
    "--mio-neu-shadow-float":
      "-10px -10px 22px var(--mio-neu-shadow-light), 10px 10px 22px var(--mio-neu-shadow-dark)",
    "--mio-neu-shadow-inset":
      "inset 4px 4px 9px var(--mio-neu-shadow-dark), inset -4px -4px 9px var(--mio-neu-shadow-light)",
    "--mio-neu-shadow-inset-sm":
      "inset 3px 3px 6px var(--mio-neu-shadow-dark), inset -3px -3px 6px var(--mio-neu-shadow-light)",
    "--mio-neu-bevel-raised":
      "linear-gradient(var(--mio-neu-base), var(--mio-neu-base)), linear-gradient(135deg, var(--mio-neu-rim-light), transparent 50%, var(--mio-neu-rim-dark))",
    "--mio-neu-bevel-inset":
      "linear-gradient(var(--mio-neu-base), var(--mio-neu-base)), linear-gradient(135deg, var(--mio-neu-rim-dark), transparent 50%, var(--mio-neu-rim-light))",
  };
}

export function resolveNeumorphismColors(
  baseInput: BaseColorInput,
  rawTuning: StyleTuningValues,
): ResolvedStyleColors {
  const { palette: p, scheme, extendColors, isDark, flow, ink, codeHighlight } = baseInput;
  const tuning = sanitizeTuningValues(NEUMORPHISM_TUNING_SCHEMA, rawTuning);
  const bevelStrength = readNumberTuning(tuning, "bevel_strength", 1.0);
  const neu = deriveMonolithPalette(p, isDark);

  const nextScheme = {
    ...scheme,
    background: neu.base,
    surface: neu.base,
    surfaceDim: neu.base,
    surfaceBright: neu.base,
    surfaceContainerLowest: neu.base,
    surfaceContainerLow: neu.base,
    surfaceContainer: neu.base,
    surfaceContainerHigh: neu.base,
    surfaceContainerHighest: neu.base,
  };
  const nextTextColors = deriveTextColors(nextScheme, extendColors);

  return {
    colorScheme: nextScheme,
    textColors: nextTextColors,
    extendColors: { ...extendColors },
    bg: neu.base,
    surface: neu.base,
    surfaceLow: neu.base,
    surfaceContainer: neu.base,
    surfaceElevated: neu.base,
    border: neu.etchDark,
    outline: p.outline,
    text: p.text,
    textMuted: p.textMuted,
    accent: p.primary,
    accentFg: p.onPrimary,
    accentSoft: p.primaryContainer,
    accentSoftFg: p.onPrimaryContainer,
    userBubble: neu.base,
    userBubbleFg: p.text,
    assistantBubble: neu.base,
    danger: p.danger,
    dangerFg: p.onDanger,
    dangerSoft: p.dangerContainer,
    success: p.success,
    scrim: isDark ? "rgba(0, 0, 0, 0.52)" : "rgba(0, 0, 0, 0.32)",
    ambientGradientScrim: isDark ? "rgba(0, 0, 0, 0.34)" : "rgba(24, 20, 16, 0.14)",
    ambientImageScrim: isDark ? "rgba(0, 0, 0, 0.42)" : "rgba(24, 20, 16, 0.18)",
    switchThumb: neu.base,
    swatchRing: "color-mix(in srgb, var(--mio-text) 12%, transparent)",
    swatchInkFg: "#FFFFFF",
    previewScrim: "color-mix(in srgb, var(--mio-text) 6%, transparent)",
    folderTrough: neu.base,
    flow: { ...flow },
    ink: resolveInkSlots(ink, isDark, p.text, p.textMuted, false),
    codeHighlight: { ...codeHighlight },
    packVars: buildMonolithCssVars(neu, bevelStrength),
  };
}

export function compileNeumorphismSurface(
  _resolvedColors: ResolvedStyleColors,
  _isDark: boolean,
  rawTuning: StyleTuningValues,
): CompiledPackSurface {
  const tuning = sanitizeTuningValues(NEUMORPHISM_TUNING_SCHEMA, rawTuning);
  const bevelStrength = readNumberTuning(tuning, "bevel_strength", 1.0);
  const hasBevel = bevelStrength > 0.01;
  const raisedBgImage = hasBevel ? "var(--mio-neu-bevel-raised)" : undefined;
  const insetBgImage = hasBevel ? "var(--mio-neu-bevel-inset)" : undefined;

  const makeSlot = (
    shadow: string,
    bgImage: string | undefined,
    border = "transparent",
  ) => ({
    bg: "var(--mio-neu-base)",
    opaqueBg: "var(--mio-neu-base)",
    blurPx: 0,
    border,
    shadow,
    grainOpacity: 0,
    bgImage,
  });

  const raisedCard = makeSlot("var(--mio-neu-shadow-card)", raisedBgImage);
  const raisedFloat = makeSlot("var(--mio-neu-shadow-float)", raisedBgImage);
  const raisedSm = makeSlot("var(--mio-neu-shadow-sm)", raisedBgImage);
  const insetSlot = makeSlot("var(--mio-neu-shadow-inset)", insetBgImage);

  return {
    canvasMode: "monolith",
    frameBorder: "var(--mio-neu-rim-dark)",
    userBubbleUsesAccentFill: false,
    slots: {
      assistantBubble: raisedCard,
      userBubble: raisedCard,
      composer: raisedFloat,
      thinking: insetSlot,
      summary: insetSlot,
      codeBlock: insetSlot,
      details: insetSlot,
      imageBlock: insetSlot,
      snackbarSuccess: makeSlot(
        "var(--mio-neu-shadow-float)",
        raisedBgImage,
        "color-mix(in srgb, var(--mio-success) 42%, transparent)",
      ),
      snackbarError: makeSlot(
        "var(--mio-neu-shadow-float)",
        raisedBgImage,
        "color-mix(in srgb, var(--mio-danger) 42%, transparent)",
      ),
      bottomBar: raisedFloat,
      foldedBox: insetSlot,
      foldedBoxDialog: raisedFloat,
      pill: raisedSm,
      card: raisedCard,
      cardSelected: makeSlot(
        "var(--mio-neu-shadow-inset)",
        insetBgImage,
        "color-mix(in srgb, var(--mio-accent) 45%, transparent)",
      ),
      controlRaised: raisedSm,
      controlInset: insetSlot,
      dialogSurface: raisedFloat,
      dialogInset: makeSlot("var(--mio-neu-shadow-inset-sm)", insetBgImage),
      badge: makeSlot("var(--mio-neu-shadow-inset-sm)", undefined),
    },
  };
}
