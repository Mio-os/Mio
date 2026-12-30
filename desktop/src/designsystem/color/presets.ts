import { generateM3Palette, type M3SchemeVariant } from "./m3Generator";

export type ThemePresetId = "claude" | "holst" | "pine_ink" | "inkstone" | "indigo";
export type ColorMode = "system" | "light" | "dark";

export const PRIMARY_PRESET_ID: ThemePresetId = "claude";

export interface MioPalette {
  bg: string;
  surface: string;
  surfaceLow: string;
  surfaceContainer: string;
  surfaceHigh: string;
  surfaceHighest: string;
  text: string;
  textMuted: string;
  primary: string;
  onPrimary: string;
  primaryContainer: string;
  onPrimaryContainer: string;
  secondaryContainer: string;
  onSecondaryContainer: string;
  border: string;
  outline: string;
  danger: string;
  onDanger: string;
  dangerContainer: string;
  success: string;
}

export interface ThemePresetDefinition {
  id: ThemePresetId;
  label: string;
  /** 实体色卡底部英文手写标识（与主题色彩一并构成色板签章） */
  scriptName: string;
  swatches: [string, string, string, string];
  /** 可选声明式 7 层由深到浅色阶数据（缺省时由 `derivePaletteChromaticRamp` 自动按感知明度提取，零 `switch(id)` 硬编码）。 */
  swatchRamp?: readonly [string, string, string, string, string, string, string];
  light: MioPalette;
  dark: MioPalette;
}

/**
 * 桌面端 5 套内置预设主题色槽（纯 L1 色彩原料层，零 `core/` / `packs/` / DOM 反向依赖）：
 * - Claude（暖陶土纸）、Holst（暮紫烟粉，替代旧马卡龙）、松烟绿、墨岩、靛蓝（Indigo 流光）。
 */
export const THEME_PRESETS: Record<ThemePresetId, ThemePresetDefinition> = {
  claude: {
    id: "claude",
    label: "Claude",
    scriptName: "Claude",
    swatches: ["#B85434", "#FADCD0", "#FAF9F5", "#87533E"],
    swatchRamp: ["#4A1B0B", "#7A3620", "#B85434", "#E4906E", "#FADCD0", "#F5DDD2", "#FAF9F5"],
    light: {
      bg: "#FAF9F5",
      surface: "#FFFFFF",
      surfaceLow: "#F7F5EF",
      surfaceContainer: "#F2F0E8",
      surfaceHigh: "#EDEAE0",
      surfaceHighest: "#E7E3D8",
      text: "#262624",
      textMuted: "#5F584E",
      primary: "#B85434",
      onPrimary: "#FFFFFF",
      primaryContainer: "#FADCD0",
      onPrimaryContainer: "#6E2B14",
      secondaryContainer: "#F5DDD2",
      onSecondaryContainer: "#4E2617",
      border: "#E5E1D6",
      outline: "#80796E",
      danger: "#B03D2E",
      onDanger: "#FFFFFF",
      dangerContainer: "#F8E1DC",
      success: "#2E7D5B",
    },
    dark: {
      bg: "#1F1E1D",
      surface: "#2B2A27",
      surfaceLow: "#262624",
      surfaceContainer: "#2B2A27",
      surfaceHigh: "#343230",
      surfaceHighest: "#3E3C37",
      text: "#EDEAE3",
      textMuted: "#CBC5B8",
      primary: "#E4906E",
      onPrimary: "#4A1B0B",
      primaryContainer: "#7A3620",
      onPrimaryContainer: "#FFDBCE",
      secondaryContainer: "#5A382A",
      onSecondaryContainer: "#FFDCCF",
      border: "#4E4A41",
      outline: "#968F82",
      danger: "#FFB4A6",
      onDanger: "#5F1508",
      dangerContainer: "#82271A",
      success: "#7FD1AE",
    },
  },
  holst: {
    id: "holst",
    label: "暮紫",
    scriptName: "Holst",
    swatches: ["#6D5284", "#E8CED6", "#F1EEF2", "#B39CCB"],
    swatchRamp: ["#4A355E", "#6D5284", "#8D73A8", "#B39CCB", "#D1B6C7", "#E8CED6", "#F1EEF2"],
    light: {
      bg: "#F9F6FA",
      surface: "#FFFFFF",
      surfaceLow: "#F5F1F6",
      surfaceContainer: "#F1EEF2",
      surfaceHigh: "#EAE3EC",
      surfaceHighest: "#E2D8E6",
      text: "#271D31",
      textMuted: "#655475",
      primary: "#6D5284",
      onPrimary: "#FFFFFF",
      primaryContainer: "#E8CED6",
      onPrimaryContainer: "#4A355E",
      secondaryContainer: "#DDD2E6",
      onSecondaryContainer: "#3C2B4D",
      border: "#DDD3E3",
      outline: "#847396",
      danger: "#B83B5E",
      onDanger: "#FFFFFF",
      dangerContainer: "#FADBE4",
      success: "#2F7A62",
    },
    dark: {
      bg: "#18131E",
      surface: "#271F31",
      surfaceLow: "#201928",
      surfaceContainer: "#271F31",
      surfaceHigh: "#31273D",
      surfaceHighest: "#3C304A",
      text: "#F1EEF2",
      textMuted: "#C4B6CE",
      primary: "#D1B6C7",
      onPrimary: "#332142",
      primaryContainer: "#4A355E",
      onPrimaryContainer: "#F1EEF2",
      secondaryContainer: "#3D2D4E",
      onSecondaryContainer: "#E8CED6",
      border: "#473858",
      outline: "#8D73A8",
      danger: "#FFB2C4",
      onDanger: "#5D1229",
      dangerContainer: "#7F223D",
      success: "#86D4B8",
    },
  },
  pine_ink: {
    id: "pine_ink",
    label: "松烟绿",
    scriptName: "Pine Ink",
    swatches: ["#2E6F5E", "#D2ECE3", "#F6F9F7", "#4A6375"],
    swatchRamp: ["#0E382C", "#1E4E41", "#2E6F5E", "#4A6375", "#84CEB8", "#D2ECE3", "#F6F9F7"],
    light: {
      bg: "#F6F9F7",
      surface: "#FFFFFF",
      surfaceLow: "#EFF4F1",
      surfaceContainer: "#E8EFEA",
      surfaceHigh: "#E0E9E4",
      surfaceHighest: "#D8E2DD",
      text: "#1B2420",
      textMuted: "#4B5B54",
      primary: "#2E6F5E",
      onPrimary: "#FFFFFF",
      primaryContainer: "#D2ECE3",
      onPrimaryContainer: "#0E382C",
      secondaryContainer: "#CBE3DA",
      onSecondaryContainer: "#173028",
      border: "#D2DCD7",
      outline: "#6E7F78",
      danger: "#B33A3A",
      onDanger: "#FFFFFF",
      dangerContainer: "#FADCD9",
      success: "#2E6F5E",
    },
    dark: {
      bg: "#121715",
      surface: "#1E2522",
      surfaceLow: "#181E1B",
      surfaceContainer: "#1E2522",
      surfaceHigh: "#262E2A",
      surfaceHighest: "#2E3733",
      text: "#E3EBE7",
      textMuted: "#B6C4BD",
      primary: "#84CEB8",
      onPrimary: "#0A352A",
      primaryContainer: "#1E4E41",
      onPrimaryContainer: "#CCF2E5",
      secondaryContainer: "#324840",
      onSecondaryContainer: "#D6EAE2",
      border: "#36413C",
      outline: "#75847C",
      danger: "#FFB4AE",
      onDanger: "#680E10",
      dangerContainer: "#8E2324",
      success: "#84CEB8",
    },
  },
  inkstone: {
    id: "inkstone",
    label: "墨岩",
    scriptName: "Inkstone",
    swatches: ["#22252A", "#DCE0E7", "#F8F8F9", "#565B64"],
    swatchRamp: ["#22252A", "#3B3F47", "#565B64", "#8A8E96", "#B5B8C0", "#DCE0E7", "#F8F8F9"],
    light: {
      bg: "#F8F8F9",
      surface: "#FFFFFF",
      surfaceLow: "#F2F3F5",
      surfaceContainer: "#ECEDEF",
      surfaceHigh: "#E5E6E9",
      surfaceHighest: "#DEDFE3",
      text: "#18191C",
      textMuted: "#555860",
      primary: "#22252A",
      onPrimary: "#FFFFFF",
      primaryContainer: "#DCE0E7",
      onPrimaryContainer: "#14171B",
      secondaryContainer: "#D5D9E2",
      onSecondaryContainer: "#1A1E24",
      border: "#D8DAE0",
      outline: "#737780",
      danger: "#B83232",
      onDanger: "#FFFFFF",
      dangerContainer: "#FCDCD9",
      success: "#2B7A54",
    },
    dark: {
      bg: "#131416",
      surface: "#1F2126",
      surfaceLow: "#191B1E",
      surfaceContainer: "#1F2126",
      surfaceHigh: "#282B31",
      surfaceHighest: "#33363D",
      text: "#E7E8EC",
      textMuted: "#B5B8C0",
      primary: "#E4E6EB",
      onPrimary: "#16181C",
      primaryContainer: "#3B3F47",
      onPrimaryContainer: "#F0F2F6",
      secondaryContainer: "#363B45",
      onSecondaryContainer: "#E5E8EE",
      border: "#363940",
      outline: "#787C85",
      danger: "#FFB4AB",
      onDanger: "#690005",
      dangerContainer: "#8E1F1E",
      success: "#7FD1AE",
    },
  },
  indigo: {
    id: "indigo",
    label: "靛蓝",
    scriptName: "Indigo",
    swatches: ["#5E6AD2", "#E0E7FF", "#F5F7FF", "#818CF8"],
    swatchRamp: ["#1E1B4B", "#3730A3", "#5E6AD2", "#818CF8", "#A5B4FC", "#E0E7FF", "#F5F7FF"],
    light: {
      bg: "#F5F7FF",
      surface: "#FFFFFF",
      surfaceLow: "#EFF2FE",
      surfaceContainer: "#E8ECFC",
      surfaceHigh: "#E0E5FA",
      surfaceHighest: "#D6DDF7",
      text: "#181A2C",
      textMuted: "#52587A",
      primary: "#5E6AD2",
      onPrimary: "#FFFFFF",
      primaryContainer: "#E0E7FF",
      onPrimaryContainer: "#1E1B4B",
      secondaryContainer: "#CBD6FA",
      onSecondaryContainer: "#1F244A",
      border: "#D4DCF4",
      outline: "#747DA6",
      danger: "#C8334A",
      onDanger: "#FFFFFF",
      dangerContainer: "#FDE2E6",
      success: "#1F7A5E",
    },
    dark: {
      bg: "#10121F",
      surface: "#1C2036",
      surfaceLow: "#16192A",
      surfaceContainer: "#1C2036",
      surfaceHigh: "#242945",
      surfaceHighest: "#2D3354",
      text: "#ECEFFC",
      textMuted: "#A9B1D6",
      primary: "#A5B4FC",
      onPrimary: "#1E1B4B",
      primaryContainer: "#3730A3",
      onPrimaryContainer: "#EEF2FF",
      secondaryContainer: "#2F3663",
      onSecondaryContainer: "#E0E6FF",
      border: "#32385E",
      outline: "#6E78AD",
      danger: "#FFA8B6",
      onDanger: "#5E0F20",
      dangerContainer: "#821D32",
      success: "#6EE7B7",
    },
  },
};

export const THEME_PRESET_LIST: readonly ThemePresetDefinition[] = Object.freeze([
  THEME_PRESETS.claude,
  THEME_PRESETS.holst,
  THEME_PRESETS.pine_ink,
  THEME_PRESETS.inkstone,
  THEME_PRESETS.indigo,
]);

export function findThemePreset(id: string): ThemePresetDefinition | undefined {
  if (!Object.prototype.hasOwnProperty.call(THEME_PRESETS, id)) return undefined;
  return THEME_PRESETS[id as ThemePresetId];
}

/** 解析当前明暗与预设/自定义 M3 种子色对应的基础语义色板（仅 L1 输入解码层容忍存档失效预设 ID）。 */
export function resolveThemePalette(
  presetId: ThemePresetId,
  isDark: boolean,
  customSeedHex: string | null = null,
  m3Variant: M3SchemeVariant = "tonal_spot",
): MioPalette {
  const preset = findThemePreset(presetId) ?? THEME_PRESETS[PRIMARY_PRESET_ID];
  return customSeedHex
    ? generateM3Palette(customSeedHex, isDark, m3Variant)
    : isDark
      ? preset.dark
      : preset.light;
}
