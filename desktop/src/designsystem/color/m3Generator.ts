import { argbFromHex, Blend, Hct, hexFromArgb } from "@material/material-color-utilities";
import type {
  AppTextColors,
  ColorScheme48,
  ExtendColors,
  M3SchemeVariant,
  MioPalette,
  ResolvedCodeHighlightColors,
  SavedCustomTheme,
  ThemeColorMode,
  ThemeSpec,
} from "./types";
import { darkExtendColors, lightExtendColors } from "./extendColorsBaselines";
import { buildCustomDynamicScheme, dynamicSchemeToColorScheme48 } from "./mcu";

export type { M3SchemeVariant, ResolvedCodeHighlightColors, SavedCustomTheme };

export const M3_VARIANT_OPTIONS: readonly { readonly value: M3SchemeVariant; readonly label: string }[] =
  Object.freeze([
    { value: "tonal_spot", label: "M3 标准" },
    { value: "vibrant", label: "鲜活" },
    { value: "expressive", label: "表现力" },
    { value: "fruit_salad", label: "果盘撞色" },
    { value: "rainbow", label: "彩虹" },
    { value: "monochrome", label: "纯单色" },
    { value: "neutral", label: "极简中性" },
    { value: "fidelity", label: "忠实原色" },
    { value: "content", label: "内容沉浸" },
  ]);

const HEX6_RE = /^#[0-9a-fA-F]{6}$/;
const TEXT_DISABLED_ALPHA = 0.38;
const TERTIARY_MIN_CONTRAST = 3.0;
const TERTIARY_SEARCH_ITERATIONS = 24;

export function assertValidSeedHex(hex: string): string {
  const clean = hex.trim();
  if (!HEX6_RE.test(clean)) {
    throw new Error(`Invalid M3 seed hex color: "${hex}" (expected #RRGGBB)`);
  }
  return clean.toUpperCase();
}

export interface GenerateM3Scheme48Params {
  readonly colorMode: ThemeColorMode;
  readonly spec: ThemeSpec;
  readonly variant: M3SchemeVariant;
  readonly seeds: readonly string[];
  readonly contrastLevel: number;
  readonly isDark: boolean;
}

/**
 * 与 Android `CustomThemeScheme.kt` 1:1 数学等价的 48 槽 MCU 色彩生成唯一咽喉：
 * 彻底废除历史手写 `neutralPalette.tone(15)`、`surfaceContainerLowest` 顶替 `surface` 与硬编码 `0xff2e7d5b` 补丁。
 */
export function generateM3ColorScheme48(params: GenerateM3Scheme48Params): ColorScheme48 {
  if (!Array.isArray(params.seeds) || params.seeds.length === 0) {
    throw new Error("generateM3ColorScheme48 requires at least one #RRGGBB seed");
  }
  if (!Number.isFinite(params.contrastLevel) || params.contrastLevel < -1.0 || params.contrastLevel > 1.0) {
    throw new Error(`Invalid contrastLevel: ${String(params.contrastLevel)} (expected [-1.0, 1.0])`);
  }
  const seedArgbs = params.seeds.map((s) => argbFromHex(assertValidSeedHex(s)));
  const scheme = buildCustomDynamicScheme({
    colorMode: params.colorMode,
    spec: params.spec,
    variant: params.variant,
    seedArgbs,
    contrastLevel: params.contrastLevel,
    isDark: params.isDark,
  });
  return dynamicSchemeToColorScheme48(scheme);
}

/** 将标准 48 槽 `ColorScheme48` + 68 槽 `ExtendColors` 无损投影为桌面端既有 20 槽 `MioPalette` 语义视图。 */
export function projectPaletteFromScheme48(
  scheme: ColorScheme48,
  extend: ExtendColors,
  isDark: boolean,
): MioPalette {
  return {
    bg: isDark ? scheme.surfaceContainerLowest : scheme.surface,
    surface: isDark ? scheme.surfaceContainerLow : scheme.surfaceContainerLowest,
    surfaceLow: isDark ? scheme.surface : scheme.surfaceContainerLow,
    surfaceContainer: scheme.surfaceContainer,
    surfaceHigh: scheme.surfaceContainerHigh,
    surfaceHighest: scheme.surfaceContainerHighest,
    text: scheme.onSurface,
    textMuted: scheme.onSurfaceVariant,
    primary: scheme.primary,
    onPrimary: scheme.onPrimary,
    primaryContainer: scheme.primaryContainer,
    onPrimaryContainer: scheme.onPrimaryContainer,
    secondaryContainer: scheme.secondaryContainer,
    onSecondaryContainer: scheme.onSecondaryContainer,
    border: scheme.outlineVariant,
    outline: scheme.outline,
    danger: scheme.error,
    onDanger: scheme.onError,
    dangerContainer: scheme.errorContainer,
    success: extend.green9,
  };
}

/** 兼容入口：经同源 48 槽 MCU 引擎生成并投影为 `MioPalette`（零手写补丁）。 */
export function generateM3Palette(
  seedHex: string,
  isDark: boolean,
  variant: M3SchemeVariant = "tonal_spot",
): MioPalette {
  const scheme = generateM3ColorScheme48({
    colorMode: "one",
    spec: "spec2021",
    variant,
    seeds: [seedHex],
    contrastLevel: 0.0,
    isDark,
  });
  return projectPaletteFromScheme48(scheme, isDark ? darkExtendColors() : lightExtendColors(), isDark);
}

function parseHexToUnitRgb(hex: string): [number, number, number] {
  const clean = assertValidSeedHex(hex).slice(1);
  return [
    Number.parseInt(clean.slice(0, 2), 16) / 255,
    Number.parseInt(clean.slice(2, 4), 16) / 255,
    Number.parseInt(clean.slice(4, 6), 16) / 255,
  ];
}

function unitRgbToHex(r: number, g: number, b: number): string {
  const toByte = (v: number) => Math.max(0, Math.min(255, Math.round(v * 255)));
  const h = (n: number) => n.toString(16).padStart(2, "0");
  return `#${h(toByte(r))}${h(toByte(g))}${h(toByte(b))}`.toUpperCase();
}

function wcagChannel(v: number): number {
  const s = Math.max(0, Math.min(1, v));
  return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
}

function wcagLuminanceRgb(r: number, g: number, b: number): number {
  return 0.2126 * wcagChannel(r) + 0.7152 * wcagChannel(g) + 0.0722 * wcagChannel(b);
}

function wcagContrastRgb(a: [number, number, number], b: [number, number, number]): number {
  const la = wcagLuminanceRgb(a[0], a[1], a[2]);
  const lb = wcagLuminanceRgb(b[0], b[1], b[2]);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

function lerpRgb(
  a: [number, number, number],
  b: [number, number, number],
  t: number,
): [number, number, number] {
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];
}

function deriveTertiaryHex(scheme: ColorScheme48): string {
  const variant = parseHexToUnitRgb(scheme.onSurfaceVariant);
  const surface = parseHexToUnitRgb(scheme.surface);
  if (wcagContrastRgb(variant, surface) >= TERTIARY_MIN_CONTRAST) {
    return scheme.onSurfaceVariant.toUpperCase();
  }
  const onSurface = parseHexToUnitRgb(scheme.onSurface);
  let lo = 0.0;
  let hi = 1.0;
  for (let i = 0; i < TERTIARY_SEARCH_ITERATIONS; i++) {
    const mid = (lo + hi) / 2.0;
    if (wcagContrastRgb(lerpRgb(variant, onSurface, mid), surface) >= TERTIARY_MIN_CONTRAST) {
      hi = mid;
    } else {
      lo = mid;
    }
  }
  let candidate = lerpRgb(variant, onSurface, hi);
  let hex = unitRgbToHex(candidate[0], candidate[1], candidate[2]);
  // 8-bit 量化后若因四舍五入略低于 3.0，向 onSurface 微步收敛以确保严格 >= 3.0
  let guard = 0;
  while (wcagContrastRgb(parseHexToUnitRgb(hex), surface) < TERTIARY_MIN_CONTRAST && hi < 1.0 && guard < 8) {
    hi = Math.min(1.0, hi + 1 / 255);
    candidate = lerpRgb(variant, onSurface, hi);
    hex = unitRgbToHex(candidate[0], candidate[1], candidate[2]);
    guard++;
  }
  return hex;
}

/**
 * 与 Android `TextColors.kt` 1:1 数学等价的 8 槽文字角色派生咽喉：
 * - `tertiary` 对 `surface` 对比度不足 3.0 时向 `onSurface` 执行 24 轮二分收敛；
 * - `disabled` 固定 `onSurface` 38% 透明度。
 */
export function deriveTextColors(scheme: ColorScheme48, extend: ExtendColors): AppTextColors {
  const cleanOnSurface = assertValidSeedHex(scheme.onSurface).slice(1);
  const r = Number.parseInt(cleanOnSurface.slice(0, 2), 16);
  const g = Number.parseInt(cleanOnSurface.slice(2, 4), 16);
  const b = Number.parseInt(cleanOnSurface.slice(4, 6), 16);
  return Object.freeze({
    primary: scheme.onSurface.toUpperCase(),
    secondary: scheme.onSurfaceVariant.toUpperCase(),
    tertiary: deriveTertiaryHex(scheme),
    disabled: `rgba(${r}, ${g}, ${b}, ${TEXT_DISABLED_ALPHA})`,
    link: scheme.primary.toUpperCase(),
    danger: scheme.error.toUpperCase(),
    success: extend.green9.toUpperCase(),
    warning: extend.orange9.toUpperCase(),
  });
}

function harmonizeToneHex(sourceArgb: number, seedArgb: number, targetTone: number): string {
  const blended = Hct.fromInt(Blend.harmonize(sourceArgb, seedArgb));
  blended.tone = targetTone;
  return hexFromArgb(blended.toInt()).toUpperCase();
}

/**
 * 基于 MCU `Blend.harmonize` 与 HCT 对比度阶梯，产出与 Android 15 槽同构的代码语法高亮色板。
 */
export function buildHarmonizedCodeHighlight(
  scheme: ColorScheme48,
  isDark: boolean,
): ResolvedCodeHighlightColors {
  const seedArgb = argbFromHex(assertValidSeedHex(scheme.primary));
  const tone = isDark ? 78 : 40;
  const mutedTone = isDark ? 72 : 44;
  return Object.freeze({
    keyword: harmonizeToneHex(0xff7c3aed, seedArgb, tone),
    string: harmonizeToneHex(0xff15803d, seedArgb, tone),
    number: harmonizeToneHex(0xffb45309, seedArgb, tone),
    comment: scheme.onSurfaceVariant.toUpperCase(),
    function: harmonizeToneHex(0xff1d4ed8, seedArgb, tone),
    operator: harmonizeToneHex(0xff475569, seedArgb, mutedTone),
    punctuation: scheme.onSurfaceVariant.toUpperCase(),
    className: harmonizeToneHex(0xff0f766e, seedArgb, tone),
    property: harmonizeToneHex(0xff4338ca, seedArgb, tone),
    boolean: harmonizeToneHex(0xffc18401, seedArgb, tone),
    variable: harmonizeToneHex(0xffe45649, seedArgb, tone),
    tag: harmonizeToneHex(0xffbe123c, seedArgb, tone),
    attrName: harmonizeToneHex(0xff0369a1, seedArgb, tone),
    attrValue: harmonizeToneHex(0xff15803d, seedArgb, tone),
    fallback: scheme.onSurface.toUpperCase(),
  });
}

export function previewM3Swatches(
  seedHex: string,
  variant: M3SchemeVariant = "tonal_spot",
): [string, string, string, string] {
  const light = generateM3ColorScheme48({
    colorMode: "one",
    spec: "spec2021",
    variant,
    seeds: [seedHex],
    contrastLevel: 0.0,
    isDark: false,
  });
  return [light.primary, light.primaryContainer, light.surface, light.secondaryContainer];
}

export function buildM3ChromaticRamp(
  seedHex: string,
  variant: M3SchemeVariant = "tonal_spot",
): readonly [string, string, string, string, string, string, string] {
  const safeHex = assertValidSeedHex(seedHex);
  const seedArgb = argbFromHex(safeHex);
  const lightScheme = buildCustomDynamicScheme({
    colorMode: "one",
    spec: "spec2021",
    variant,
    seedArgbs: [seedArgb],
    contrastLevel: 0.0,
    isDark: false,
  });
  const light = dynamicSchemeToColorScheme48(lightScheme);
  const dark = generateM3ColorScheme48({
    colorMode: "one",
    spec: "spec2021",
    variant,
    seeds: [safeHex],
    contrastLevel: 0.0,
    isDark: true,
  });
  const midPrimary = hexFromArgb(lightScheme.primaryPalette.tone(60)).toUpperCase();
  return [
    dark.onPrimary,
    dark.primaryContainer,
    light.primary,
    midPrimary,
    dark.primary,
    light.primaryContainer,
    light.surface,
  ];
}
