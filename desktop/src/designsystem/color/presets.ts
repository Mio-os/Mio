import type {
  ColorMode,
  ColorScheme48,
  M3SchemeVariant,
  MioPalette,
  ThemePresetDefinition,
  ThemePresetId,
} from "./types";
import { darkExtendColors, lightExtendColors } from "./extendColorsBaselines";
import { generateM3ColorScheme48, projectPaletteFromScheme48 } from "./m3Generator";

export type { ColorMode, MioPalette, ThemePresetDefinition, ThemePresetId };

export const PRIMARY_PRESET_ID: ThemePresetId = "claude";

const LIGHT_EXT = lightExtendColors();
const DARK_EXT = darkExtendColors();

function makePreset(
  id: ThemePresetId,
  label: string,
  scriptName: string,
  swatches: [string, string, string, string],
  swatchRamp: readonly [string, string, string, string, string, string, string],
  lightScheme: ColorScheme48,
  darkScheme: ColorScheme48,
): ThemePresetDefinition {
  const frozenLight = Object.freeze(lightScheme);
  const frozenDark = Object.freeze(darkScheme);
  return Object.freeze({
    id,
    label,
    scriptName,
    swatches,
    swatchRamp,
    lightScheme: frozenLight,
    darkScheme: frozenDark,
    light: projectPaletteFromScheme48(frozenLight, LIGHT_EXT, false),
    dark: projectPaletteFromScheme48(frozenDark, DARK_EXT, true),
  });
}

/**
 * 桌面端 5 套内置预设主题（48 槽全量与 Android `android/client/color/.../preset/*Preset.kt` 0-bit 等值）：
 * Claude / Holst / Pine Ink / Inkstone / Indigo（共计 5 × 2 × 48 = 480 个精确对齐色槽）。
 */
export const THEME_PRESETS: Record<ThemePresetId, ThemePresetDefinition> = {
  claude: makePreset(
    "claude",
    "Claude",
    "Claude",
    ["#B85434", "#FADCD0", "#FAF9F5", "#87533E"],
    ["#4A1B0B", "#7A3620", "#B85434", "#E4906E", "#FADCD0", "#F5DDD2", "#FAF9F5"],
    {
      primary: "#B85434", onPrimary: "#FFFFFF", primaryContainer: "#FADCD0", onPrimaryContainer: "#6E2B14", inversePrimary: "#FFB59B",
      secondary: "#87533E", onSecondary: "#FFFFFF", secondaryContainer: "#F5DDD2", onSecondaryContainer: "#4E2617",
      tertiary: "#9A6C3E", onTertiary: "#FFFFFF", tertiaryContainer: "#EBDBBC", onTertiaryContainer: "#5A4526",
      background: "#FAF9F5", onBackground: "#262624", surface: "#FAF9F5", onSurface: "#262624", surfaceVariant: "#EDEAE0", onSurfaceVariant: "#5F584E",
      surfaceTint: "#B85434", inverseSurface: "#33312C", inverseOnSurface: "#F7F5EF",
      error: "#B03D2E", onError: "#FFFFFF", errorContainer: "#F8E1DC", onErrorContainer: "#7E2418",
      outline: "#80796E", outlineVariant: "#E5E1D6", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#E7E3D8", surfaceContainer: "#F2F0E8", surfaceContainerHigh: "#EDEAE0",
      surfaceContainerHighest: "#E7E3D8", surfaceContainerLow: "#F7F5EF", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#FADCD0", primaryFixedDim: "#EDB8A2", onPrimaryFixed: "#380D03", onPrimaryFixedVariant: "#6E2B14",
      secondaryFixed: "#F5DDD2", secondaryFixedDim: "#E3BEAF", onSecondaryFixed: "#331207", onSecondaryFixedVariant: "#633624",
      tertiaryFixed: "#F3DFC1", tertiaryFixedDim: "#DEC39B", onTertiaryFixed: "#2B1B04", onTertiaryFixedVariant: "#563F1F",
    },
    {
      primary: "#E4906E", onPrimary: "#4A1B0B", primaryContainer: "#7A3620", onPrimaryContainer: "#FFDBCE", inversePrimary: "#B85434",
      secondary: "#E5B9A6", onSecondary: "#462214", secondaryContainer: "#5A382A", onSecondaryContainer: "#FFDCCF",
      tertiary: "#E0BE8C", onTertiary: "#422C0C", tertiaryContainer: "#5C4525", onTertiaryContainer: "#FFDDB0",
      background: "#1F1E1D", onBackground: "#EDEAE3", surface: "#1F1E1D", onSurface: "#EDEAE3", surfaceVariant: "#3A372F", onSurfaceVariant: "#CBC5B8",
      surfaceTint: "#E4906E", inverseSurface: "#EDEAE3", inverseOnSurface: "#33312C",
      error: "#FFB4A6", onError: "#5F1508", errorContainer: "#82271A", onErrorContainer: "#FFDAD3",
      outline: "#968F82", outlineVariant: "#4E4A41", scrim: "#000000",
      surfaceBright: "#3E3C37", surfaceDim: "#1F1E1D", surfaceContainer: "#2B2A27", surfaceContainerHigh: "#343230",
      surfaceContainerHighest: "#3E3C37", surfaceContainerLow: "#262624", surfaceContainerLowest: "#171614",
      primaryFixed: "#FADCD0", primaryFixedDim: "#EDB8A2", onPrimaryFixed: "#380D03", onPrimaryFixedVariant: "#6E2B14",
      secondaryFixed: "#F5DDD2", secondaryFixedDim: "#E3BEAF", onSecondaryFixed: "#331207", onSecondaryFixedVariant: "#633624",
      tertiaryFixed: "#F3DFC1", tertiaryFixedDim: "#DEC39B", onTertiaryFixed: "#2B1B04", onTertiaryFixedVariant: "#563F1F",
    },
  ),
  holst: makePreset(
    "holst",
    "暮紫",
    "Holst",
    ["#6D5284", "#E8CED6", "#F1EEF2", "#B39CCB"],
    ["#4A355E", "#6D5284", "#8D73A8", "#B39CCB", "#D1B6C7", "#E8CED6", "#F1EEF2"],
    {
      primary: "#6D5284", onPrimary: "#FFFFFF", primaryContainer: "#E8CED6", onPrimaryContainer: "#4A355E", inversePrimary: "#D1B6C7",
      secondary: "#7A5E8F", onSecondary: "#FFFFFF", secondaryContainer: "#DDD2E6", onSecondaryContainer: "#3C2B4D",
      tertiary: "#8E5F74", onTertiary: "#FFFFFF", tertiaryContainer: "#D1B6C7", onTertiaryContainer: "#3E2434",
      background: "#F9F6FA", onBackground: "#271D31", surface: "#F9F6FA", onSurface: "#271D31", surfaceVariant: "#EDE5F0", onSurfaceVariant: "#655475",
      surfaceTint: "#6D5284", inverseSurface: "#352841", inverseOnSurface: "#F5EFF7",
      error: "#B83B5E", onError: "#FFFFFF", errorContainer: "#FADBE4", onErrorContainer: "#63142C",
      outline: "#847396", outlineVariant: "#DDD3E3", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#DDD2E3", surfaceContainer: "#F1EEF2", surfaceContainerHigh: "#EAE3EC",
      surfaceContainerHighest: "#E2D8E6", surfaceContainerLow: "#F5F1F6", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#E8CED6", primaryFixedDim: "#DFC2CE", onPrimaryFixed: "#4A355E", onPrimaryFixedVariant: "#563B6B",
      secondaryFixed: "#DDD2E6", secondaryFixedDim: "#C8B3DE", onSecondaryFixed: "#3C2B4D", onSecondaryFixedVariant: "#463359",
      tertiaryFixed: "#D1B6C7", tertiaryFixedDim: "#C8AAB9", onTertiaryFixed: "#3E2434", onTertiaryFixedVariant: "#58364A",
    },
    {
      primary: "#D1B6C7", onPrimary: "#332142", primaryContainer: "#4A355E", onPrimaryContainer: "#F1EEF2", inversePrimary: "#6D5284",
      secondary: "#B39CCB", onSecondary: "#2D1D3D", secondaryContainer: "#3D2D4E", onSecondaryContainer: "#E8CED6",
      tertiary: "#E8CED6", onTertiary: "#3E2434", tertiaryContainer: "#593C4F", onTertiaryContainer: "#F7E8EE",
      background: "#18131E", onBackground: "#F1EEF2", surface: "#18131E", onSurface: "#F1EEF2", surfaceVariant: "#473858", onSurfaceVariant: "#C4B6CE",
      surfaceTint: "#D1B6C7", inverseSurface: "#F1EEF2", inverseOnSurface: "#352841",
      error: "#FFB2C4", onError: "#5D1229", errorContainer: "#7F223D", onErrorContainer: "#FADBE4",
      outline: "#8D73A8", outlineVariant: "#473858", scrim: "#000000",
      surfaceBright: "#3C304A", surfaceDim: "#18131E", surfaceContainer: "#271F31", surfaceContainerHigh: "#31273D",
      surfaceContainerHighest: "#3C304A", surfaceContainerLow: "#201928", surfaceContainerLowest: "#120E17",
      primaryFixed: "#E8CED6", primaryFixedDim: "#DFC2CE", onPrimaryFixed: "#4A355E", onPrimaryFixedVariant: "#563B6B",
      secondaryFixed: "#DDD2E6", secondaryFixedDim: "#C8B3DE", onSecondaryFixed: "#3C2B4D", onSecondaryFixedVariant: "#463359",
      tertiaryFixed: "#D1B6C7", tertiaryFixedDim: "#C8AAB9", onTertiaryFixed: "#3E2434", onTertiaryFixedVariant: "#58364A",
    },
  ),
  pine_ink: makePreset(
    "pine_ink",
    "松烟绿",
    "Pine Ink",
    ["#2E6F5E", "#D2ECE3", "#F6F9F7", "#4A6375"],
    ["#0E382C", "#1E4E41", "#2E6F5E", "#4A6375", "#84CEB8", "#D2ECE3", "#F6F9F7"],
    {
      primary: "#2E6F5E", onPrimary: "#FFFFFF", primaryContainer: "#D2ECE3", onPrimaryContainer: "#0E382C", inversePrimary: "#84CEB8",
      secondary: "#4D665D", onSecondary: "#FFFFFF", secondaryContainer: "#CBE3DA", onSecondaryContainer: "#173028",
      tertiary: "#4A6375", onTertiary: "#FFFFFF", tertiaryContainer: "#D6E7F4", onTertiaryContainer: "#163042",
      background: "#F6F9F7", onBackground: "#1B2420", surface: "#F6F9F7", onSurface: "#1B2420", surfaceVariant: "#DFE8E3", onSurfaceVariant: "#4B5B54",
      surfaceTint: "#2E6F5E", inverseSurface: "#2B3430", inverseOnSurface: "#ECF3EF",
      error: "#B33A3A", onError: "#FFFFFF", errorContainer: "#FADCD9", onErrorContainer: "#731818",
      outline: "#6E7F78", outlineVariant: "#D2DCD7", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#D7E1DC", surfaceContainer: "#E8EFEA", surfaceContainerHigh: "#E0E9E4",
      surfaceContainerHighest: "#D8E2DD", surfaceContainerLow: "#EFF4F1", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#D2ECE3", primaryFixedDim: "#9AD4C1", onPrimaryFixed: "#072119", onPrimaryFixedVariant: "#134C3E",
      secondaryFixed: "#CBE3DA", secondaryFixedDim: "#AECBC0", onSecondaryFixed: "#0C211A", onSecondaryFixedVariant: "#2A473D",
      tertiaryFixed: "#D6E7F4", tertiaryFixedDim: "#B2CCE0", onTertiaryFixed: "#0B202E", onTertiaryFixedVariant: "#284457",
    },
    {
      primary: "#84CEB8", onPrimary: "#0A352A", primaryContainer: "#1E4E41", onPrimaryContainer: "#CCF2E5", inversePrimary: "#2E6F5E",
      secondary: "#B2CCC2", onSecondary: "#1F342C", secondaryContainer: "#324840", onSecondaryContainer: "#D6EAE2",
      tertiary: "#AEC8DC", onTertiary: "#1A3345", tertiaryContainer: "#314A5C", onTertiaryContainer: "#D6E7F4",
      background: "#121715", onBackground: "#E3EBE7", surface: "#121715", onSurface: "#E3EBE7", surfaceVariant: "#36413C", onSurfaceVariant: "#B6C4BD",
      surfaceTint: "#84CEB8", inverseSurface: "#E3EBE7", inverseOnSurface: "#2B3430",
      error: "#FFB4AE", onError: "#680E10", errorContainer: "#8E2324", onErrorContainer: "#FFDAD6",
      outline: "#75847C", outlineVariant: "#36413C", scrim: "#000000",
      surfaceBright: "#2E3733", surfaceDim: "#121715", surfaceContainer: "#1E2522", surfaceContainerHigh: "#262E2A",
      surfaceContainerHighest: "#2E3733", surfaceContainerLow: "#181E1B", surfaceContainerLowest: "#0C100E",
      primaryFixed: "#D2ECE3", primaryFixedDim: "#9AD4C1", onPrimaryFixed: "#072119", onPrimaryFixedVariant: "#134C3E",
      secondaryFixed: "#CBE3DA", secondaryFixedDim: "#AECBC0", onSecondaryFixed: "#0C211A", onSecondaryFixedVariant: "#2A473D",
      tertiaryFixed: "#D6E7F4", tertiaryFixedDim: "#B2CCE0", onTertiaryFixed: "#0B202E", onTertiaryFixedVariant: "#284457",
    },
  ),
  inkstone: makePreset(
    "inkstone",
    "墨岩",
    "Inkstone",
    ["#22252A", "#DCE0E7", "#F8F8F9", "#565B64"],
    ["#22252A", "#3B3F47", "#565B64", "#8A8E96", "#B5B8C0", "#DCE0E7", "#F8F8F9"],
    {
      primary: "#22252A", onPrimary: "#FFFFFF", primaryContainer: "#DCE0E7", onPrimaryContainer: "#14171B", inversePrimary: "#E4E6EB",
      secondary: "#565B64", onSecondary: "#FFFFFF", secondaryContainer: "#D5D9E2", onSecondaryContainer: "#1A1E24",
      tertiary: "#5E646E", onTertiary: "#FFFFFF", tertiaryContainer: "#CFD4DC", onTertiaryContainer: "#22262C",
      background: "#F8F8F9", onBackground: "#18191C", surface: "#F8F8F9", onSurface: "#18191C", surfaceVariant: "#E4E6EA", onSurfaceVariant: "#555860",
      surfaceTint: "#22252A", inverseSurface: "#2B2D32", inverseOnSurface: "#F2F3F6",
      error: "#B83232", onError: "#FFFFFF", errorContainer: "#FCDCD9", onErrorContainer: "#7A1212",
      outline: "#737780", outlineVariant: "#D8DAE0", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#DCDDE2", surfaceContainer: "#ECEDEF", surfaceContainerHigh: "#E5E6E9",
      surfaceContainerHighest: "#DEDFE3", surfaceContainerLow: "#F2F3F5", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#E1E4EA", primaryFixedDim: "#C3C8D1", onPrimaryFixed: "#111418", onPrimaryFixedVariant: "#333842",
      secondaryFixed: "#DCE0E8", secondaryFixedDim: "#BFC5D0", onSecondaryFixed: "#15181E", onSecondaryFixedVariant: "#363B45",
      tertiaryFixed: "#D6DCE6", tertiaryFixedDim: "#B8C0CC", onTertiaryFixed: "#161A20", onTertiaryFixedVariant: "#373D47",
    },
    {
      primary: "#E4E6EB", onPrimary: "#16181C", primaryContainer: "#3B3F47", onPrimaryContainer: "#F0F2F6", inversePrimary: "#22252A",
      secondary: "#B8BCC4", onSecondary: "#23262C", secondaryContainer: "#363B45", onSecondaryContainer: "#E5E8EE",
      tertiary: "#A9AEB8", onTertiary: "#21242A", tertiaryContainer: "#4B505A", onTertiaryContainer: "#E8EBF0",
      background: "#131416", onBackground: "#E7E8EC", surface: "#131416", onSurface: "#E7E8EC", surfaceVariant: "#363940", onSurfaceVariant: "#B5B8C0",
      surfaceTint: "#E4E6EB", inverseSurface: "#E7E8EC", inverseOnSurface: "#2B2D32",
      error: "#FFB4AB", onError: "#690005", errorContainer: "#8E1F1E", onErrorContainer: "#FFDAD6",
      outline: "#787C85", outlineVariant: "#363940", scrim: "#000000",
      surfaceBright: "#33363D", surfaceDim: "#131416", surfaceContainer: "#1F2126", surfaceContainerHigh: "#282B31",
      surfaceContainerHighest: "#33363D", surfaceContainerLow: "#191B1E", surfaceContainerLowest: "#0C0D0F",
      primaryFixed: "#E1E4EA", primaryFixedDim: "#C3C8D1", onPrimaryFixed: "#111418", onPrimaryFixedVariant: "#333842",
      secondaryFixed: "#DCE0E8", secondaryFixedDim: "#BFC5D0", onSecondaryFixed: "#15181E", onSecondaryFixedVariant: "#363B45",
      tertiaryFixed: "#D6DCE6", tertiaryFixedDim: "#B8C0CC", onTertiaryFixed: "#161A20", onTertiaryFixedVariant: "#373D47",
    },
  ),
  indigo: makePreset(
    "indigo",
    "靛蓝",
    "Indigo",
    ["#5E6AD2", "#E0E7FF", "#F5F7FF", "#818CF8"],
    ["#1E1B4B", "#3730A3", "#5E6AD2", "#818CF8", "#A5B4FC", "#E0E7FF", "#F5F7FF"],
    {
      primary: "#5E6AD2", onPrimary: "#FFFFFF", primaryContainer: "#E0E7FF", onPrimaryContainer: "#1E1B4B", inversePrimary: "#A5B4FC",
      secondary: "#4B578F", onSecondary: "#FFFFFF", secondaryContainer: "#CBD6FA", onSecondaryContainer: "#1F244A",
      tertiary: "#5D4FA8", onTertiary: "#FFFFFF", tertiaryContainer: "#C7D2FE", onTertiaryContainer: "#221B4D",
      background: "#F5F7FF", onBackground: "#181A2C", surface: "#F5F7FF", onSurface: "#181A2C", surfaceVariant: "#E3E7F7", onSurfaceVariant: "#52587A",
      surfaceTint: "#5E6AD2", inverseSurface: "#252840", inverseOnSurface: "#EEF1FC",
      error: "#C8334A", onError: "#FFFFFF", errorContainer: "#FDE2E6", onErrorContainer: "#630D1E",
      outline: "#747DA6", outlineVariant: "#D4DCF4", scrim: "#000000",
      surfaceBright: "#FFFFFF", surfaceDim: "#CFD7F5", surfaceContainer: "#E8ECFC", surfaceContainerHigh: "#E0E5FA",
      surfaceContainerHighest: "#D6DDF7", surfaceContainerLow: "#EFF2FE", surfaceContainerLowest: "#FFFFFF",
      primaryFixed: "#E0E7FF", primaryFixedDim: "#BFC9FD", onPrimaryFixed: "#1E1B4B", onPrimaryFixedVariant: "#28227A",
      secondaryFixed: "#E5E9F8", secondaryFixedDim: "#B8C2EC", onSecondaryFixed: "#272B52", onSecondaryFixedVariant: "#303A6E",
      tertiaryFixed: "#C7D2FE", tertiaryFixedDim: "#B6C2FC", onTertiaryFixed: "#221B4D", onTertiaryFixedVariant: "#35286E",
    },
    {
      primary: "#A5B4FC", onPrimary: "#1E1B4B", primaryContainer: "#3730A3", onPrimaryContainer: "#EEF2FF", inversePrimary: "#5E6AD2",
      secondary: "#B8C2EC", onSecondary: "#1D2245", secondaryContainer: "#2F3663", onSecondaryContainer: "#E0E6FF",
      tertiary: "#C4B5FD", onTertiary: "#281952", tertiaryContainer: "#3E2F78", onTertiaryContainer: "#EDE9FE",
      background: "#10121F", onBackground: "#ECEFFC", surface: "#10121F", onSurface: "#ECEFFC", surfaceVariant: "#32385E", onSurfaceVariant: "#A9B1D6",
      surfaceTint: "#A5B4FC", inverseSurface: "#ECEFFC", inverseOnSurface: "#252840",
      error: "#FFA8B6", onError: "#5E0F20", errorContainer: "#821D32", onErrorContainer: "#FDE2E6",
      outline: "#6E78AD", outlineVariant: "#32385E", scrim: "#000000",
      surfaceBright: "#2D3354", surfaceDim: "#10121F", surfaceContainer: "#1C2036", surfaceContainerHigh: "#242945",
      surfaceContainerHighest: "#2D3354", surfaceContainerLow: "#16192A", surfaceContainerLowest: "#0B0D17",
      primaryFixed: "#E0E7FF", primaryFixedDim: "#BFC9FD", onPrimaryFixed: "#1E1B4B", onPrimaryFixedVariant: "#28227A",
      secondaryFixed: "#E5E9F8", secondaryFixedDim: "#B8C2EC", onSecondaryFixed: "#272B52", onSecondaryFixedVariant: "#303A6E",
      tertiaryFixed: "#C7D2FE", tertiaryFixedDim: "#B6C2FC", onTertiaryFixed: "#221B4D", onTertiaryFixedVariant: "#35286E",
    },
  ),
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

export function resolveThemeColorScheme48(
  presetId: ThemePresetId,
  isDark: boolean,
  customSeedHex: string | null = null,
  m3Variant: M3SchemeVariant = "tonal_spot",
  customSchemeOverride: ColorScheme48 | null = null,
): ColorScheme48 {
  if (customSchemeOverride) return customSchemeOverride;
  if (customSeedHex) {
    return generateM3ColorScheme48({
      colorMode: "one",
      spec: "spec2021",
      variant: m3Variant,
      seeds: [customSeedHex],
      contrastLevel: 0.0,
      isDark,
    });
  }
  const preset = findThemePreset(presetId) ?? THEME_PRESETS[PRIMARY_PRESET_ID];
  return isDark ? preset.darkScheme : preset.lightScheme;
}

export function resolveThemePalette(
  presetId: ThemePresetId,
  isDark: boolean,
  customSeedHex: string | null = null,
  m3Variant: M3SchemeVariant = "tonal_spot",
): MioPalette {
  const scheme = resolveThemeColorScheme48(presetId, isDark, customSeedHex, m3Variant);
  return projectPaletteFromScheme48(scheme, isDark ? DARK_EXT : LIGHT_EXT, isDark);
}
