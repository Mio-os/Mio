import {
  argbFromHex,
  Blend,
  Hct,
  hexFromArgb,
  MaterialDynamicColors,
  SchemeExpressive,
  SchemeFidelity,
  SchemeNeutral,
  SchemeTonalSpot,
  SchemeVibrant,
  type DynamicScheme,
} from "@material/material-color-utilities";
import type { MioPalette } from "./presets";

export interface ResolvedCodeHighlightColors {
  readonly fg: string;
  readonly comment: string;
  readonly keyword: string;
  readonly string: string;
  readonly number: string;
  readonly function: string;
  readonly type: string;
  readonly operator: string;
  readonly punctuation: string;
  readonly property: string;
  readonly tag: string;
  readonly link: string;
}

export type M3SchemeVariant = "tonal_spot" | "vibrant" | "expressive" | "fidelity" | "neutral";

export interface SavedCustomTheme {
  id: string;
  name: string;
  seedHex: string;
  variant: M3SchemeVariant;
}

export const M3_VARIANT_OPTIONS: readonly { readonly value: M3SchemeVariant; readonly label: string }[] =
  Object.freeze([
    { value: "tonal_spot", label: "M3 标准" },
    { value: "vibrant", label: "鲜活" },
    { value: "expressive", label: "表现力" },
    { value: "fidelity", label: "忠实原色" },
    { value: "neutral", label: "极简中性" },
  ]);

const MDC = new MaterialDynamicColors();
const HEX6_RE = /^#[0-9a-fA-F]{6}$/;

function buildScheme(hct: Hct, isDark: boolean, variant: M3SchemeVariant): DynamicScheme {
  switch (variant) {
    case "vibrant":
      return new SchemeVibrant(hct, isDark, 0);
    case "expressive":
      return new SchemeExpressive(hct, isDark, 0);
    case "fidelity":
      return new SchemeFidelity(hct, isDark, 0);
    case "neutral":
      return new SchemeNeutral(hct, isDark, 0);
    case "tonal_spot":
    default:
      return new SchemeTonalSpot(hct, isDark, 0);
  }
}

export function assertValidSeedHex(hex: string): string {
  const clean = hex.trim();
  if (!HEX6_RE.test(clean)) {
    throw new Error(`Invalid M3 seed hex color: "${hex}" (expected #RRGGBB)`);
  }
  return clean.toUpperCase();
}

/**
 * 使用 Google 官方 `@material/material-color-utilities`（HCT 色彩空间）
 * 从任意合法 `#RRGGBB` 种子色生成完整的亮色 / 暗色 Material 3 语义色槽（零静默回退色）。
 */
export function generateM3Palette(
  seedHex: string,
  isDark: boolean,
  variant: M3SchemeVariant = "tonal_spot",
): MioPalette {
  const safeHex = assertValidSeedHex(seedHex);
  const hct = Hct.fromInt(argbFromHex(safeHex));
  const scheme = buildScheme(hct, isDark, variant);
  const c = (dc: ReturnType<MaterialDynamicColors["primary"]>) => hexFromArgb(dc.getArgb(scheme));

  return {
    bg: c(MDC.surface()),
    surface: isDark ? c(MDC.surfaceContainer()) : c(MDC.surfaceContainerLowest()),
    surfaceLow: c(MDC.surfaceContainerLow()),
    surfaceContainer: isDark ? hexFromArgb(scheme.neutralPalette.tone(15)) : c(MDC.surfaceContainer()),
    surfaceHigh: c(MDC.surfaceContainerHigh()),
    surfaceHighest: c(MDC.surfaceContainerHighest()),
    text: c(MDC.onSurface()),
    textMuted: c(MDC.onSurfaceVariant()),
    primary: c(MDC.primary()),
    onPrimary: c(MDC.onPrimary()),
    primaryContainer: c(MDC.primaryContainer()),
    onPrimaryContainer: c(MDC.onPrimaryContainer()),
    secondaryContainer: c(MDC.secondaryContainer()),
    onSecondaryContainer: c(MDC.onSecondaryContainer()),
    border: c(MDC.outlineVariant()),
    outline: c(MDC.outline()),
    danger: c(MDC.error()),
    onDanger: c(MDC.onError()),
    dangerContainer: c(MDC.errorContainer()),
    success: harmonizeToneHex(0xff2e7d5b, argbFromHex(safeHex), isDark ? 78 : 42),
  };
}

function harmonizeToneHex(sourceArgb: number, seedArgb: number, targetTone: number): string {
  const blended = Hct.fromInt(Blend.harmonize(sourceArgb, seedArgb));
  blended.tone = targetTone;
  return hexFromArgb(blended.toInt()).toUpperCase();
}

/**
 * 基于 MCU `Blend.harmonize` 与 HCT 对比度阶梯，为任意色板生成和谐且满足可读性的 12 槽代码块语法高亮色板。
 */
export function buildHarmonizedCodeHighlight(
  palette: MioPalette,
  isDark: boolean,
): ResolvedCodeHighlightColors {
  const seedArgb = argbFromHex(assertValidSeedHex(palette.primary));
  const tone = isDark ? 78 : 40;
  const mutedTone = isDark ? 72 : 44;
  return Object.freeze({
    fg: palette.text,
    comment: palette.textMuted,
    keyword: harmonizeToneHex(0xff7c3aed, seedArgb, tone),
    string: harmonizeToneHex(0xff15803d, seedArgb, tone),
    number: harmonizeToneHex(0xffb45309, seedArgb, tone),
    function: harmonizeToneHex(0xff1d4ed8, seedArgb, tone),
    type: harmonizeToneHex(0xff0f766e, seedArgb, tone),
    operator: harmonizeToneHex(0xff475569, seedArgb, mutedTone),
    punctuation: palette.textMuted,
    property: harmonizeToneHex(0xff4338ca, seedArgb, tone),
    tag: harmonizeToneHex(0xffbe123c, seedArgb, tone),
    link: harmonizeToneHex(0xff0369a1, seedArgb, tone),
  });
}

export function previewM3Swatches(
  seedHex: string,
  variant: M3SchemeVariant = "tonal_spot",
): [string, string, string, string] {
  const light = generateM3Palette(seedHex, false, variant);
  return [light.primary, light.primaryContainer, light.bg, light.secondaryContainer];
}

/**
 * 基于 Google M3 HCT 真实主色调色板，返回不含死黑中性底的 7 阶彩色阶（由深到浅），
 * 供桌面端实体层叠色卡直接展示。
 */
export function buildM3ChromaticRamp(
  seedHex: string,
  variant: M3SchemeVariant = "tonal_spot",
): readonly [string, string, string, string, string, string, string] {
  const safeHex = assertValidSeedHex(seedHex);
  const hct = Hct.fromInt(argbFromHex(safeHex));
  const lightScheme = buildScheme(hct, false, variant);
  const light = generateM3Palette(safeHex, false, variant);
  const dark = generateM3Palette(safeHex, true, variant);
  const midPrimary = hexFromArgb(lightScheme.primaryPalette.tone(60)).toUpperCase();
  return [
    dark.onPrimary.toUpperCase(),
    dark.primaryContainer.toUpperCase(),
    light.primary.toUpperCase(),
    midPrimary,
    dark.primary.toUpperCase(),
    light.primaryContainer.toUpperCase(),
    light.bg.toUpperCase(),
  ];
}
