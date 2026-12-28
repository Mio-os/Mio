import type { MioPalette } from "../../presets";
import type { SlotElevation } from "../../styleKits";
import type { CompiledPackSurface, CssPinMap, ResolvedPackPalette } from "../../stylePack";
import {
  readNumberTuning,
  sanitizeTuningValues,
  type StyleTuningSchema,
  type StyleTuningValues,
} from "../../styleTuning";
import type { SurfaceMaterialSlotSpec, SurfaceSlot } from "../../surfaceEngine";
import {
  clampLuma,
  mixRgb,
  parseHexRgb,
  rgbaStr,
  rgbToHex,
  srgbPerceptualLuma,
  type OpticalPaletteInput,
} from "../../surfaceLighting";

/**
 * 纯新拟态（`mio_neumorphism`）包内自持色学与光学表面编译器：
 * - 由当前主题色板派生唯一哑光母板底色：亮色钳位 `L ∈ [0.88, 0.925]` 禁纯白，
 *   暗色钳位 `L ∈ [0.155, 0.22]` 禁纯黑；
 * - 声明 1 项微调参数 `bevel_strength`（0..1.0，默认 1.0），控制 135° 斜面高光微描边强度。
 */
export const NEUMORPHISM_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "float_range",
    key: "bevel_strength",
    label: "斜面浮雕强度",
    description: "调节 135° 斜面微高光描边与一体压模立体感强度",
    min: 0,
    max: 1.0,
    step: 0.05,
    defaultValue: 1.0,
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

export const MONOLITH_ELEVATION_SHADOW_MAP: Record<SlotElevation, string> = {
  none: "none",
  inset: "var(--mio-neu-shadow-inset)",
  subtle: "var(--mio-neu-shadow-sm)",
  card: "var(--mio-neu-shadow-card)",
  float: "var(--mio-neu-shadow-float)",
  pill: "var(--mio-neu-shadow-sm)",
};

/**
 * 纯新拟态母板色学派生器：
 * 亮色从 `mix(surfaceHigh, surfaceContainer, 0.35)` 起步并钳位至 `L ∈ [0.88, 0.925]`，
 * 暗色从 `surfaceHigh` 起步并钳位至 `L ∈ [0.155, 0.22]`，保证任意自定义 M3 种子色双影清晰不发灰。
 */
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

/** 过渡期兼容：编译纯新拟态 9 槽纯光学配方（供 `surfaceBaseProfiles.ts` 复用）。 */
export function buildMonolithSlotSpecs(
  borderOpacity: number,
): Record<SurfaceSlot, SurfaceMaterialSlotSpec> {
  const hasBevel = borderOpacity > 0.01;
  const raisedBgImage = hasBevel ? "var(--mio-neu-bevel-raised)" : undefined;
  const insetBgImage = hasBevel ? "var(--mio-neu-bevel-inset)" : undefined;
  const baseSpec: SurfaceMaterialSlotSpec = {
    bg: "var(--mio-neu-base)",
    opaqueBg: "var(--mio-neu-base)",
    blurPx: 0,
    border: "transparent",
    grainOpacity: 0,
    raisedBgImage,
    insetBgImage,
  };
  return {
    panel: { ...baseSpec },
    card: { ...baseSpec },
    float: { ...baseSpec },
    inset: { ...baseSpec },
    assistantBubble: { ...baseSpec },
    userBubble: { ...baseSpec },
    pill: { ...baseSpec },
    thinking: { ...baseSpec },
    codeBlock: { ...baseSpec },
  };
}

export function transformNeumorphismPalette(
  basePalette: MioPalette,
  isDark: boolean,
  rawTuning: StyleTuningValues,
): ResolvedPackPalette {
  const tuning = sanitizeTuningValues(NEUMORPHISM_TUNING_SCHEMA, rawTuning);
  const bevelStrength = readNumberTuning(tuning, "bevel_strength", 1.0);
  const neu = deriveMonolithPalette(basePalette, isDark);
  return {
    bg: neu.base,
    surface: neu.base,
    surfaceLow: neu.base,
    surfaceContainer: neu.base,
    surfaceElevated: neu.base,
    border: neu.etchDark,
    packVars: buildMonolithCssVars(neu, bevelStrength),
  };
}

export function compileNeumorphismSurface(
  _resolvedPalette: ResolvedPackPalette,
  _isDark: boolean,
  rawTuning: StyleTuningValues,
): CompiledPackSurface {
  const tuning = sanitizeTuningValues(NEUMORPHISM_TUNING_SCHEMA, rawTuning);
  const bevelStrength = readNumberTuning(tuning, "bevel_strength", 1.0);
  const hasBevel = bevelStrength > 0.01;
  const raisedBgImage = hasBevel ? "var(--mio-neu-bevel-raised)" : undefined;
  const insetBgImage = hasBevel ? "var(--mio-neu-bevel-inset)" : undefined;

  const makeSlot = (shadow: string, bgImage: string | undefined) => ({
    bg: "var(--mio-neu-base)",
    opaqueBg: "var(--mio-neu-base)",
    blurPx: 0,
    border: "transparent",
    shadow,
    grainOpacity: 0,
    bgImage,
  });

  return {
    canvasMode: "monolith",
    frameBorder: "var(--mio-neu-rim-dark)",
    userBubbleFg: "var(--mio-text)",
    userBubbleUsesAccentFill: false,
    slots: {
      panel: makeSlot("var(--mio-neu-shadow-sm)", raisedBgImage),
      card: makeSlot("var(--mio-neu-shadow-card)", raisedBgImage),
      float: makeSlot("var(--mio-neu-shadow-float)", raisedBgImage),
      inset: makeSlot("var(--mio-neu-shadow-inset)", insetBgImage),
      assistantBubble: makeSlot("var(--mio-neu-shadow-card)", raisedBgImage),
      userBubble: makeSlot("var(--mio-neu-shadow-card)", raisedBgImage),
      pill: makeSlot("var(--mio-neu-shadow-sm)", raisedBgImage),
      thinking: makeSlot("var(--mio-neu-shadow-inset)", insetBgImage),
      codeBlock: makeSlot("var(--mio-neu-shadow-inset)", insetBgImage),
    },
  };
}
