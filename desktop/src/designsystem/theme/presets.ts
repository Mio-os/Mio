import { generateM3Palette, type M3SchemeVariant } from "./m3Generator";
import {
  applyComposedSurfaceToDocument,
  composeSurfacePack,
  resolveSurfaceMaterialPack,
  type SurfacePackId,
  type SurfacePackRecipe,
} from "./surfaceEngine";
import {
  applyStyleKitToDocument,
  DEFAULT_STYLE_KIT_ID,
  resolveStyleKit,
  type StyleKitId,
} from "./styleKits";
import { applyInkPackToDocument, type InkPackId } from "./inkEngine";

export type ThemePresetId = "claude" | "macaron" | "pine_ink" | "inkstone";
export type ColorMode = "system" | "light" | "dark";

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
  light: MioPalette;
  dark: MioPalette;
}

/**
 * 1:1 还原安卓 Mio `client:designsystem/.../theme/preset/` 四套原版预设主题色槽。
 */
export const THEME_PRESETS: Record<ThemePresetId, ThemePresetDefinition> = {
  claude: {
    id: "claude",
    label: "Claude",
    scriptName: "Claude",
    swatches: ["#C96442", "#F7E3D9", "#FAF9F5", "#6F675C"],
    light: {
      bg: "#FAF9F5",
      surface: "#FFFFFF",
      surfaceLow: "#F7F5EF",
      surfaceContainer: "#F2F0E8",
      surfaceHigh: "#EDEAE0",
      surfaceHighest: "#E7E3D8",
      text: "#262624",
      textMuted: "#6F675C",
      primary: "#C96442",
      onPrimary: "#FFFFFF",
      primaryContainer: "#F7E3D9",
      onPrimaryContainer: "#8A3E23",
      secondaryContainer: "#E9E6DC",
      onSecondaryContainer: "#3D3929",
      border: "#E5E1D6",
      outline: "#BDB7A9",
      danger: "#B03D2E",
      onDanger: "#FFFFFF",
      dangerContainer: "#F8E1DC",
      success: "#2E7D5B",
    },
    dark: {
      bg: "#1F1E1D",
      surface: "#262624",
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
      secondaryContainer: "#4A453A",
      onSecondaryContainer: "#EDE7DA",
      border: "#4E4A41",
      outline: "#968F82",
      danger: "#FFB4A6",
      onDanger: "#5D170E",
      dangerContainer: "#82271A",
      success: "#7FD1AE",
    },
  },
  macaron: {
    id: "macaron",
    label: "马卡龙",
    scriptName: "Macaron",
    swatches: ["#BA4577", "#F8C8DC", "#B5EAD7", "#D8B4E2"],
    light: {
      bg: "#FFF9FB",
      surface: "#FFFFFF",
      surfaceLow: "#FCF2F6",
      surfaceContainer: "#F7EAF0",
      surfaceHigh: "#F2E2EA",
      surfaceHighest: "#EBD8E2",
      text: "#2B2126",
      textMuted: "#695860",
      primary: "#BA4577",
      onPrimary: "#FFFFFF",
      primaryContainer: "#F8C8DC",
      onPrimaryContainer: "#5B1937",
      secondaryContainer: "#B5EAD7",
      onSecondaryContainer: "#10382C",
      border: "#E5D3DC",
      outline: "#9C8892",
      danger: "#C23B55",
      onDanger: "#FFFFFF",
      dangerContainer: "#FFD9DF",
      success: "#337864",
    },
    dark: {
      bg: "#191518",
      surface: "#211B1F",
      surfaceLow: "#211B1F",
      surfaceContainer: "#272025",
      surfaceHigh: "#31292E",
      surfaceHighest: "#3D3339",
      text: "#F2E9EE",
      textMuted: "#CBBBC4",
      primary: "#F8B8D3",
      onPrimary: "#4F142F",
      primaryContainer: "#6D2A49",
      onPrimaryContainer: "#FFD9E8",
      secondaryContainer: "#254D40",
      onSecondaryContainer: "#CEF5E7",
      border: "#44373F",
      outline: "#8F7E88",
      danger: "#FFB2BE",
      onDanger: "#630F24",
      dangerContainer: "#8E223B",
      success: "#A8E4CE",
    },
  },
  pine_ink: {
    id: "pine_ink",
    label: "松烟绿",
    scriptName: "Pine Ink",
    swatches: ["#2E6F5E", "#D2ECE3", "#F6F9F7", "#4A6375"],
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
      secondaryContainer: "#DCE8E3",
      onSecondaryContainer: "#1E332C",
      border: "#D2DCD7",
      outline: "#7C8D85",
      danger: "#B33A3A",
      onDanger: "#FFFFFF",
      dangerContainer: "#FADCD9",
      success: "#2E6F5E",
    },
    dark: {
      bg: "#121715",
      surface: "#181E1B",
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
      onDanger: "#611314",
      dangerContainer: "#8E2324",
      success: "#84CEB8",
    },
  },
  inkstone: {
    id: "inkstone",
    label: "墨岩",
    scriptName: "Inkstone",
    swatches: ["#22252A", "#DCE0E7", "#F8F8F9", "#565B64"],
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
      secondaryContainer: "#EBEDF0",
      onSecondaryContainer: "#1F2328",
      border: "#D8DAE0",
      outline: "#8A8E96",
      danger: "#B83232",
      onDanger: "#FFFFFF",
      dangerContainer: "#FCDCD9",
      success: "#2B7A54",
    },
    dark: {
      bg: "#131416",
      surface: "#191B1E",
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
      secondaryContainer: "#2D3037",
      onSecondaryContainer: "#E0E3E8",
      border: "#363940",
      outline: "#787C85",
      danger: "#FFB4AB",
      onDanger: "#690005",
      dangerContainer: "#8E1F1E",
      success: "#7FD1AE",
    },
  },
};

export const THEME_PRESET_LIST: ThemePresetDefinition[] = [
  THEME_PRESETS.claude,
  THEME_PRESETS.macaron,
  THEME_PRESETS.pine_ink,
  THEME_PRESETS.inkstone,
];

export function applyMioThemeToDocument(
  presetId: ThemePresetId,
  colorMode: ColorMode,
  surfacePackId: SurfacePackId,
  customSeedHex: string | null = null,
  m3Variant: M3SchemeVariant = "tonal_spot",
  inkPackId: InkPackId = "standard",
  styleKitId: StyleKitId = DEFAULT_STYLE_KIT_ID,
  customSurfacePacks: readonly SurfacePackRecipe[] = [],
) {
  const root = document.documentElement;
  const prefersDark = window.matchMedia("(prefers-color-scheme: dark)").matches;
  const isDark = colorMode === "dark" || (colorMode === "system" && prefersDark);
  const preset = THEME_PRESETS[presetId] ?? THEME_PRESETS.claude;
  const p = customSeedHex
    ? generateM3Palette(customSeedHex, isDark, m3Variant)
    : isDark
      ? preset.dark
      : preset.light;
  const styleKit = resolveStyleKit(styleKitId);
  const materialPack = resolveSurfaceMaterialPack(surfacePackId, isDark, customSurfacePacks);

  root.dataset.theme = customSeedHex ? "custom_m3" : presetId;
  root.dataset.mode = isDark ? "dark" : "light";
  root.style.colorScheme = isDark ? "dark" : "light";

  root.style.setProperty("--mio-bg", p.bg);
  root.style.setProperty("--mio-surface", p.surface);
  root.style.setProperty("--mio-surface-low", p.surfaceLow);
  root.style.setProperty("--mio-surface-container", p.surfaceContainer);
  root.style.setProperty("--mio-surface-elevated", p.surfaceHigh);
  root.style.setProperty("--mio-border", p.border);
  root.style.setProperty("--mio-outline", p.outline);
  root.style.setProperty("--mio-text", p.text);
  root.style.setProperty("--mio-text-muted", p.textMuted);
  root.style.setProperty("--mio-accent", p.primary);
  root.style.setProperty("--mio-accent-fg", p.onPrimary);
  root.style.setProperty("--mio-accent-soft", p.primaryContainer);
  root.style.setProperty("--mio-accent-soft-fg", p.onPrimaryContainer);
  root.style.setProperty("--mio-user-bubble", p.primaryContainer);
  root.style.setProperty("--mio-user-bubble-fg", p.onPrimaryContainer);
  root.style.setProperty("--mio-assistant-bubble", isDark ? p.surfaceContainer : p.surface);
  root.style.setProperty("--mio-danger", p.danger);
  root.style.setProperty("--mio-danger-fg", p.onDanger);
  root.style.setProperty("--mio-danger-soft", p.dangerContainer);
  root.style.setProperty("--mio-success", p.success);

  // 三层正交同步派发：骨相刻度 + （面料 × 骨相拓扑）合成材质 + 文字墨水包
  applyStyleKitToDocument(styleKit);
  applyComposedSurfaceToDocument(composeSurfacePack(materialPack, styleKit));
  applyInkPackToDocument(inkPackId, isDark);
}
