import type { AppTextColors, ColorScheme48, ExtendColors } from "./colorCatalog";
import { parseHexRgb, rgbaStr, rgbToHex } from "./surfaceLighting";

/**
 * L2A 纯数学 8 槽文字语义角色派生函数（归属 `designsystem/core/`，零 `color/` / `packs/` 依赖）：
 * - 与 L1 `m3Generator.ts` 及 Android `TextColors.kt` 保持 1:1 数学等价；
 * - 供 `Neumorphism` / `LiquidGlass` 等覆写表面明度的风格包在重塑 `surface` 后重新执行
 *   `tertiary` WCAG ≥ 3.0 的 24 轮二分收敛，杜绝低对比度辅助文字穿透。
 */

const TEXT_DISABLED_ALPHA = 0.38;
const TERTIARY_MIN_CONTRAST = 3.0;
const TERTIARY_SEARCH_ITERATIONS = 24;

function normalizeHex6(hex: string): string {
  return rgbToHex(parseHexRgb(hex));
}

function parseHexToUnitRgb(hex: string): [number, number, number] {
  const { r, g, b } = parseHexRgb(hex);
  return [r / 255, g / 255, b / 255];
}

function unitRgbToHex(r: number, g: number, b: number): string {
  return rgbToHex({ r: r * 255, g: g * 255, b: b * 255 });
}

function wcagChannel(c: number): number {
  const s = Math.max(0, Math.min(1, c));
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
    return normalizeHex6(scheme.onSurfaceVariant);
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
  let guard = 0;
  while (wcagContrastRgb(parseHexToUnitRgb(hex), surface) < TERTIARY_MIN_CONTRAST && hi < 1.0 && guard < 8) {
    hi = Math.min(1.0, hi + 1 / 255);
    candidate = lerpRgb(variant, onSurface, hi);
    hex = unitRgbToHex(candidate[0], candidate[1], candidate[2]);
    guard++;
  }
  return hex;
}

export function deriveTextColors(scheme: ColorScheme48, extend: ExtendColors): AppTextColors {
  const onSurfaceRgb = parseHexRgb(scheme.onSurface);
  return Object.freeze({
    primary: rgbToHex(onSurfaceRgb),
    secondary: normalizeHex6(scheme.onSurfaceVariant),
    tertiary: deriveTertiaryHex(scheme),
    disabled: rgbaStr(onSurfaceRgb, TEXT_DISABLED_ALPHA),
    link: normalizeHex6(scheme.primary),
    danger: normalizeHex6(scheme.error),
    success: normalizeHex6(extend.green9),
    warning: normalizeHex6(extend.orange9),
  });
}
