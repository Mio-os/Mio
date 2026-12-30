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
import type { SurfaceSlot, SurfaceSlotSpec } from "../../core/surfaceEngine";
import {
  mixRgb,
  parseHexRgb,
  rgbToHex,
  type OpticalPaletteInput,
} from "../../core/surfaceLighting";

/**
 * 液态玻璃（`mio_liquid_glass`）包内自持色学与光学表面编译器（`ColorPolicy: "accent_and_tint"`）：
 * - 控制层无色高透水晶（暗色真 OLED `#000000` 画布衬托高可读炭灰卡）；
 * - 声明 3 项微调参数：`glass_opacity`（0.45..0.95 默认 0.68）、`glass_blur`（8..32 默认 22）、`rim_strength`（0..1.0 默认 1.0）。
 */
export const LIQUID_GLASS_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "float_range",
    key: "glass_opacity",
    label: "水晶层不透明度",
    description: "调节悬浮岛与控制层光学水晶的不透明比例",
    min: 0.45,
    max: 0.95,
    step: 0.01,
    defaultValue: 0.68,
  },
  {
    kind: "float_range",
    key: "glass_blur",
    label: "折射模糊半径",
    description: "调节悬浮控制层的实时背景模糊强度（正文内容卡始终保持零模糊）",
    min: 8,
    max: 32,
    step: 1,
    defaultValue: 22,
    unit: "px",
  },
  {
    kind: "float_range",
    key: "rim_strength",
    label: "高光边缘强度",
    description: "调节水晶折射高光边与 0.5px 缩进分隔线的可见度",
    min: 0,
    max: 1.0,
    step: 0.05,
    defaultValue: 1.0,
  },
] as const;

export interface LiquidGlassTokens {
  canvas: string;
  sheet: string;
  separator: string;
  codeBg: string;
  glassBg: string;
  glassBorder: string;
  glassRimTop: string;
  glassRimBottom: string;
  track: string;
  knob: string;
}

export function deriveLiquidGlassPalette(
  palette: OpticalPaletteInput,
  isDark: boolean,
): LiquidGlassTokens {
  if (isDark) {
    const sheetRgb = mixRgb({ r: 28, g: 28, b: 30 }, parseHexRgb(palette.surfaceContainer), 0.16);
    return {
      canvas: "#000000",
      sheet: rgbToHex(sheetRgb),
      separator: "rgba(84, 84, 88, 0.48)",
      codeBg: "#121214",
      glassBg: "rgba(38, 38, 42, 0.68)",
      glassBorder: "rgba(255, 255, 255, 0.11)",
      glassRimTop: "rgba(255, 255, 255, 0.18)",
      glassRimBottom: "rgba(255, 255, 255, 0.06)",
      track: "rgba(118, 118, 128, 0.24)",
      knob: "#3A3A3C",
    };
  }

  const canvasRgb = mixRgb({ r: 242, g: 242, b: 247 }, parseHexRgb(palette.surfaceContainer), 0.22);
  return {
    canvas: rgbToHex(canvasRgb),
    sheet: "#FFFFFF",
    separator: "rgba(60, 60, 67, 0.15)",
    codeBg: "#F4F4F8",
    glassBg: "rgba(255, 255, 255, 0.68)",
    glassBorder: "rgba(0, 0, 0, 0.065)",
    glassRimTop: "rgba(255, 255, 255, 0.92)",
    glassRimBottom: "rgba(255, 255, 255, 0.44)",
    track: "rgba(118, 118, 128, 0.12)",
    knob: "#FFFFFF",
  };
}

function scaleRim(color: string, rimStrength: number): string {
  if (rimStrength >= 0.99) return color;
  if (rimStrength <= 0.01) return "transparent";
  return `color-mix(in srgb, ${color} ${Math.round(rimStrength * 100)}%, transparent)`;
}

export function buildLiquidGlassCssVars(
  tokens: LiquidGlassTokens,
  isDark: boolean,
  rimStrength = 1,
): CssPinMap {
  const islandShadow = isDark
    ? "0 8px 24px rgba(0, 0, 0, 0.54), 0 1px 2px rgba(0, 0, 0, 0.35), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)"
    : "0 4px 18px rgba(0, 0, 0, 0.06), 0 1px 2px rgba(0, 0, 0, 0.04), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)";
  const floatShadow = isDark
    ? "0 16px 40px rgba(0, 0, 0, 0.65), 0 2px 6px rgba(0, 0, 0, 0.42), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)"
    : "0 14px 36px rgba(0, 0, 0, 0.1), 0 2px 6px rgba(0, 0, 0, 0.05), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)";
  const cardShadow = isDark
    ? "0 1px 2px rgba(0, 0, 0, 0.28)"
    : "0 1px 2px rgba(0, 0, 0, 0.035)";

  return {
    "--mio-lg-canvas": tokens.canvas,
    "--mio-lg-sheet": tokens.sheet,
    "--mio-lg-sep": tokens.separator,
    "--mio-lg-code-bg": tokens.codeBg,
    "--mio-lg-glass-border": scaleRim(tokens.glassBorder, rimStrength),
    "--mio-lg-glass-rim-top": scaleRim(tokens.glassRimTop, rimStrength),
    "--mio-lg-glass-rim-bottom": scaleRim(tokens.glassRimBottom, rimStrength),
    "--mio-lg-track": tokens.track,
    "--mio-lg-knob": tokens.knob,
    "--mio-lg-shadow-island": islandShadow,
    "--mio-lg-shadow-float": floatShadow,
    "--mio-lg-shadow-card": cardShadow,
  };
}

function buildLiquidGlassSlotSpecs(
  opacity: number,
  blurPx: number,
  borderOpacity: number,
  isDark: boolean,
): Record<SurfaceSlot, Omit<SurfaceSlotSpec, "shadow">> {
  const glassStroke = borderOpacity <= 0.01 ? "transparent" : "var(--mio-lg-glass-border)";
  const contentStroke = borderOpacity <= 0.01 ? "transparent" : "var(--mio-lg-sep)";
  const glassPct = Math.round(Math.min(1, Math.max(0.45, opacity)) * 100);
  const glassFill = isDark
    ? `color-mix(in srgb, #26262a ${glassPct}%, transparent)`
    : `color-mix(in srgb, #ffffff ${glassPct}%, transparent)`;
  const floatPct = Math.min(94, glassPct + 12);
  const floatFill = isDark
    ? `color-mix(in srgb, #26262a ${floatPct}%, transparent)`
    : `color-mix(in srgb, #ffffff ${floatPct}%, transparent)`;
  const panelBlur = Math.round(blurPx);
  const floatBlur = Math.round(blurPx * 1.15);
  const pillBlur = Math.round(blurPx * 0.9);

  return {
    panel: {
      bg: glassFill,
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: panelBlur,
      saturatePct: 185,
      border: glassStroke,
      grainOpacity: 0,
    },
    card: {
      bg: "var(--mio-lg-sheet)",
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: 0,
      border: "transparent",
      grainOpacity: 0,
    },
    float: {
      bg: floatFill,
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: floatBlur,
      saturatePct: 185,
      border: glassStroke,
      grainOpacity: 0,
    },
    inset: {
      bg: "var(--mio-lg-code-bg)",
      opaqueBg: "var(--mio-lg-code-bg)",
      blurPx: 0,
      border: contentStroke,
      grainOpacity: 0,
    },
    assistantBubble: {
      bg: "var(--mio-lg-sheet)",
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: 0,
      border: "transparent",
      grainOpacity: 0,
    },
    userBubble: {
      bg: "var(--mio-accent)",
      opaqueBg: "var(--mio-accent)",
      blurPx: 0,
      border: "transparent",
      grainOpacity: 0,
    },
    pill: {
      bg: glassFill,
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: pillBlur,
      saturatePct: 185,
      border: glassStroke,
      grainOpacity: 0,
    },
    thinking: {
      bg: "var(--mio-lg-code-bg)",
      opaqueBg: "var(--mio-lg-code-bg)",
      blurPx: 0,
      border: contentStroke,
      grainOpacity: 0,
    },
    codeBlock: {
      bg: "var(--mio-lg-code-bg)",
      opaqueBg: "var(--mio-lg-code-bg)",
      blurPx: 0,
      border: contentStroke,
      grainOpacity: 0,
    },
  };
}

export function resolveLiquidGlassColors(
  baseInput: BaseColorInput,
  rawTuning: StyleTuningValues,
): ResolvedStyleColors {
  const { palette: p, isDark, flow, ink, codeHighlight } = baseInput;
  const tuning = sanitizeTuningValues(LIQUID_GLASS_TUNING_SCHEMA, rawTuning);
  const rimStrength = readNumberTuning(tuning, "rim_strength", 1.0);
  const lg = deriveLiquidGlassPalette(p, isDark);

  return {
    bg: lg.canvas,
    surface: lg.sheet,
    surfaceLow: lg.codeBg,
    surfaceContainer: lg.codeBg,
    surfaceElevated: lg.knob,
    border: lg.separator,
    outline: p.outline,
    text: p.text,
    textMuted: p.textMuted,
    accent: p.primary,
    accentFg: p.onPrimary,
    accentSoft: p.primaryContainer,
    accentSoftFg: p.onPrimaryContainer,
    userBubble: p.primary,
    userBubbleFg: p.onPrimary,
    assistantBubble: lg.sheet,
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
    folderTrough: lg.canvas,
    flow: { ...flow },
    ink: resolveInkSlots(ink, isDark, p.text, p.textMuted, false),
    codeHighlight: { ...codeHighlight },
    packVars: buildLiquidGlassCssVars(lg, isDark, rimStrength),
  };
}

export function compileLiquidGlassSurface(
  _resolvedColors: ResolvedStyleColors,
  isDark: boolean,
  rawTuning: StyleTuningValues,
): CompiledPackSurface {
  const tuning = sanitizeTuningValues(LIQUID_GLASS_TUNING_SCHEMA, rawTuning);
  const opacity = readNumberTuning(tuning, "glass_opacity", 0.68);
  const blurPx = readNumberTuning(tuning, "glass_blur", 22);
  const rimStrength = readNumberTuning(tuning, "rim_strength", 1.0);
  const matSlots = buildLiquidGlassSlotSpecs(opacity, blurPx, rimStrength, isDark);

  return {
    canvasMode: "ambient",
    frameBorder: "var(--mio-lg-glass-border)",
    userBubbleUsesAccentFill: true,
    slots: {
      panel: { ...matSlots.panel, shadow: "var(--mio-lg-shadow-island)" },
      card: { ...matSlots.card, blurPx: 0, shadow: "none" },
      float: { ...matSlots.float, shadow: "var(--mio-lg-shadow-float)" },
      inset: { ...matSlots.inset, blurPx: 0, shadow: "none" },
      assistantBubble: { ...matSlots.assistantBubble, blurPx: 0, shadow: "var(--mio-lg-shadow-card)" },
      userBubble: { ...matSlots.userBubble, blurPx: 0, shadow: "none" },
      pill: { ...matSlots.pill, shadow: "var(--mio-lg-shadow-island)" },
      thinking: { ...matSlots.thinking, blurPx: 0, shadow: "none" },
      codeBlock: { ...matSlots.codeBlock, blurPx: 0, shadow: "none" },
    },
  };
}
