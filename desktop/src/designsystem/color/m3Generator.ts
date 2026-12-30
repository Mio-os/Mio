import {
  argbFromHex,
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
    success: isDark ? "#7FD1AE" : "#2E7D5B",
  };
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
