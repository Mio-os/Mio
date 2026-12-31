import { buildM3ChromaticRamp, generateM3Palette, type M3SchemeVariant } from "./m3Generator";
import type { ThemePresetDefinition } from "./presets";
import type { SavedCustomTheme } from "./types";

export interface ThemeSwatchLayer {
  /** 真实大写十六进制色值（#RRGGBB） */
  hex: string;
  /** 该层左上角色号文字的自动高对比墨色 */
  inkHex: string;
}

export interface ThemeSwatchDeck {
  /** 卡片底部展示的艺术字名称（内置主题用英文签章名，自定义主题用用户命名） */
  scriptName: string;
  /** 无障碍可读中文/展示名称 */
  label: string;
  /** 7 层由深到浅的真实彩色阶（剥离发黑中性底） */
  layers: readonly ThemeSwatchLayer[];
  /** 反向渐变底板（上浅雾亮 → 中过渡 → 下深沉有色相） */
  backdropTop: string;
  backdropMid: string;
  backdropBottom: string;
  /** 未选中时底部艺术字的柔和雾色 */
  idleWordmarkHex: string;
  /** 选中时底部艺术字与星芒细线的主题主色高亮 */
  activeWordmarkHex: string;
}

const HEX6_NO_HASH_RE = /^[0-9a-fA-F]{6}$/;

/** 计算 #RRGGBB 感知亮度（0..1），用于自动翻转每片色卡左上角色号墨色（严格校验非法 hex）。 */
export function getHexLuminance(hex: string): number {
  const clean = hex.trim().replace(/^#/, "");
  if (!HEX6_NO_HASH_RE.test(clean)) {
    throw new Error(`Invalid #RRGGBB hex color for luminance: "${hex}"`);
  }
  const r = parseInt(clean.slice(0, 2), 16) / 255;
  const g = parseInt(clean.slice(2, 4), 16) / 255;
  const b = parseInt(clean.slice(4, 6), 16) / 255;
  return 0.299 * r + 0.587 * g + 0.114 * b;
}

function clampByte(n: number): number {
  return Math.max(0, Math.min(255, Math.round(n)));
}

function mixHex(stops: readonly { hex: string; weight: number }[]): string {
  let r = 0;
  let g = 0;
  let b = 0;
  let total = 0;
  for (const s of stops) {
    const clean = s.hex.trim().replace(/^#/, "");
    if (!HEX6_NO_HASH_RE.test(clean) || !Number.isFinite(s.weight) || s.weight <= 0) {
      throw new Error(`Invalid swatch color stop: hex="${s.hex}", weight=${String(s.weight)}`);
    }
    r += parseInt(clean.slice(0, 2), 16) * s.weight;
    g += parseInt(clean.slice(2, 4), 16) * s.weight;
    b += parseInt(clean.slice(4, 6), 16) * s.weight;
    total += s.weight;
  }
  if (total <= 0) {
    throw new Error("mixHex requires at least one valid color stop with positive weight");
  }
  const hr = clampByte(r / total).toString(16).padStart(2, "0");
  const hg = clampByte(g / total).toString(16).padStart(2, "0");
  const hb = clampByte(b / total).toString(16).padStart(2, "0");
  return `#${hr}${hg}${hb}`.toUpperCase();
}

function buildDeckFromRamp(
  scriptName: string,
  label: string,
  ramp: readonly [string, string, string, string, string, string, string],
  activeWordmarkHex: string,
): ThemeSwatchDeck {
  const upperRamp = ramp.map((h) => h.toUpperCase()) as [
    string,
    string,
    string,
    string,
    string,
    string,
    string,
  ];
  const [l0, l1, l2, , l4, l5, l6] = upperRamp;
  const darkInkHex = l1;
  const lightInkHex = l6;

  const layers: ThemeSwatchLayer[] = upperRamp.map((hex) => ({
    hex,
    inkHex: getHexLuminance(hex) >= 0.54 ? darkInkHex : lightInkHex,
  }));

  const backdropTop = mixHex([
    { hex: l4, weight: 0.45 },
    { hex: l5, weight: 0.35 },
    { hex: l2, weight: 0.2 },
  ]);
  const backdropMid = mixHex([
    { hex: l1, weight: 0.5 },
    { hex: l2, weight: 0.5 },
  ]);
  const backdropBottom = mixHex([
    { hex: l0, weight: 0.72 },
    { hex: l1, weight: 0.28 },
  ]);

  return {
    scriptName,
    label,
    layers,
    backdropTop,
    backdropMid,
    backdropBottom,
    idleWordmarkHex: l6,
    activeWordmarkHex: activeWordmarkHex.toUpperCase(),
  };
}

/**
 * 声明式调色板 7 层色阶自动提取器（供未显式指定 `swatchRamp` 的新增/自定义预设主题使用，零 `switch (preset.id)` 硬编码）：
 * 从深/浅色板语义槽收集色相样本，按感知明度由深到浅排序并等步长重采样为 7 层色阶。
 */
export function derivePaletteChromaticRamp(
  preset: Pick<ThemePresetDefinition, "light" | "dark" | "swatches">,
): readonly [string, string, string, string, string, string, string] {
  const { light, dark, swatches } = preset;
  const candidates = [
    light.onPrimaryContainer,
    dark.primaryContainer,
    light.primary,
    ...swatches,
    dark.primary,
    dark.onPrimaryContainer,
    light.primaryContainer,
    light.secondaryContainer,
    light.bg,
  ];
  const unique = Array.from(new Set(candidates.map((h) => h.toUpperCase())))
    .filter((h) => /^#[0-9A-F]{6}$/.test(h))
    .sort((a, b) => getHexLuminance(a) - getHexLuminance(b));
  if (unique.length >= 7) {
    const last = unique.length - 1;
    return [
      unique[0],
      unique[Math.round(last * (1 / 6))],
      unique[Math.round(last * (2 / 6))],
      unique[Math.round(last * (3 / 6))],
      unique[Math.round(last * (4 / 6))],
      unique[Math.round(last * (5 / 6))],
      unique[last],
    ];
  }
  const padded = [...unique];
  while (padded.length < 7) {
    padded.push(light.bg.toUpperCase());
  }
  return padded.slice(0, 7) as unknown as [string, string, string, string, string, string, string];
}

/** 为预设主题构建 7 层真实彩色阶与反向渐变实体色卡模型（优先消费声明式 `swatchRamp`，缺省走感知明度自动提取）。 */
export function buildPresetSwatchDeck(preset: ThemePresetDefinition): ThemeSwatchDeck {
  return buildDeckFromRamp(
    preset.scriptName,
    preset.label,
    preset.swatchRamp ?? derivePaletteChromaticRamp(preset),
    preset.dark.primary,
  );
}

/** 为自定义 Google M3 主题构建同款 7 层真实彩色阶实体色卡模型。 */
export function buildM3SwatchDeck(
  seedHex: string,
  variant: M3SchemeVariant = "tonal_spot",
  displayName?: string,
): ThemeSwatchDeck {
  const ramp = buildM3ChromaticRamp(seedHex, variant);
  const dark = generateM3Palette(seedHex, true, variant);
  const trimmed = displayName?.trim() ?? "";
  const fallback = seedHex.trim().toUpperCase() || "Custom";
  return buildDeckFromRamp(trimmed || "Custom", trimmed || fallback, ramp, dark.primary);
}

/**
 * 基于已冻结的 `SavedCustomTheme.lightScheme` / `darkScheme` 直接构建 7 层实体色卡：
 * 100% 忠实反映 `frozen` / `spec2025` / `spec2026` / `fusion` / 非零 `contrastLevel` 配色，
 * 严禁重新用单种子 `spec2021` 反算覆盖真实冻结色板。
 */
export function buildCustomThemeSwatchDeck(theme: SavedCustomTheme): ThemeSwatchDeck {
  const light = theme.lightScheme;
  const dark = theme.darkScheme;
  const midPrimary = mixHex([
    { hex: light.primary, weight: 0.5 },
    { hex: dark.primary, weight: 0.5 },
  ]);
  const ramp: readonly [string, string, string, string, string, string, string] = [
    dark.onPrimary,
    dark.primaryContainer,
    light.primary,
    midPrimary,
    dark.primary,
    light.primaryContainer,
    light.surface,
  ];
  const trimmed = theme.name.trim();
  const fallback = theme.seedHex.trim().toUpperCase() || "Custom";
  return buildDeckFromRamp(trimmed || "Custom", trimmed || fallback, ramp, dark.primary);
}
