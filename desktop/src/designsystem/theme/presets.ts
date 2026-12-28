import { applyInkPackToDocument, type InkPackId } from "./inkEngine";
import { generateM3Palette, type M3SchemeVariant } from "./m3Generator";
import {
  applyStyleKitToDocument,
  DEFAULT_STYLE_KIT_ID,
  defaultSurfaceRecipeForStyleKit,
  resolveStyleKit,
  type StyleKitId,
} from "./styleKits";
import type {
  CompiledPackSurface,
  ResolvedPackPalette,
  StylePack,
} from "./stylePack";
import {
  isBuiltinStylePackId,
  resolveStylePack,
  syncDynamicStylePackSheet,
} from "./stylePackRegistry";
import { sanitizeTuningValues, type StyleTuningValue } from "./styleTuning";
import { resolveSemanticSurfaceVars } from "./surfaceBaseProfiles";
import {
  applyComposedSurfaceToDocument,
  buildCompiledPackSlotCssVars,
  composeSurfacePack,
  resolveSurfaceMaterialPack,
  resolveSurfacePackRecipe,
  type SurfacePackId,
  type SurfacePackRecipe,
} from "./surfaceEngine";

export type ThemePresetId = "claude" | "holst" | "pine_ink" | "inkstone" | "indigo";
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
  /** 可选声明式 7 层由深到浅色阶数据（缺省时由 `derivePaletteChromaticRamp` 自动按感知明度提取，零 `switch(id)` 硬编码）。 */
  swatchRamp?: readonly [string, string, string, string, string, string, string];
  light: MioPalette;
  dark: MioPalette;
}

/**
 * 桌面端 5 套内置预设主题色槽：
 * - Claude（暖陶土纸）、Holst（暮紫烟粉，替代旧马卡龙）、松烟绿、墨岩、靛蓝（Indigo 流光）。
 */
export const THEME_PRESETS: Record<ThemePresetId, ThemePresetDefinition> = {
  claude: {
    id: "claude",
    label: "Claude",
    scriptName: "Claude",
    swatches: ["#C96442", "#F7E3D9", "#FAF9F5", "#6F675C"],
    swatchRamp: ["#4A1B0B", "#7A3620", "#C96442", "#E4906E", "#FFDBCE", "#E9E6DC", "#FAF9F5"],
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
      outline: "#9F8EB0",
      danger: "#B83B5E",
      onDanger: "#FFFFFF",
      dangerContainer: "#FADBE4",
      success: "#2F7A62",
    },
    dark: {
      bg: "#18131E",
      surface: "#201928",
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
      secondaryContainer: "#E5E9F8",
      onSecondaryContainer: "#272B52",
      border: "#D4DCF4",
      outline: "#8A93BD",
      danger: "#C8334A",
      onDanger: "#FFFFFF",
      dangerContainer: "#FDE2E6",
      success: "#1F7A5E",
    },
    dark: {
      bg: "#10121F",
      surface: "#16192A",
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
      secondaryContainer: "#262B4D",
      onSecondaryContainer: "#DCE2FC",
      border: "#32385E",
      outline: "#6E78AD",
      danger: "#FFA8B6",
      onDanger: "#5E0F20",
      dangerContainer: "#821D32",
      success: "#6EE7B7",
    },
  },
};

export const THEME_PRESET_LIST: ThemePresetDefinition[] = [
  THEME_PRESETS.claude,
  THEME_PRESETS.holst,
  THEME_PRESETS.pine_ink,
  THEME_PRESETS.inkstone,
  THEME_PRESETS.indigo,
];

/** 追踪上一次写入 `documentElement.style` 的包专属 CSS 变量集合，切包时差量彻底清除。 */
let appliedPackVarKeys = new Set<string>();
const PACK_RESIDUE_PROP_RE = /^--mio-(?:neu|lg|pack)-/;

function syncAppliedPackVars(
  root: HTMLElement,
  nextPackVars: Readonly<Record<string, string>>,
): void {
  const nextKeys = new Set<string>();
  for (const key of Object.keys(nextPackVars)) {
    if (key.startsWith("--mio-")) {
      nextKeys.add(key);
    }
  }
  for (const prevKey of appliedPackVarKeys) {
    if (!nextKeys.has(prevKey)) {
      root.style.removeProperty(prevKey);
    }
  }
  for (let i = root.style.length - 1; i >= 0; i--) {
    const prop = root.style.item(i);
    if (PACK_RESIDUE_PROP_RE.test(prop) && !nextKeys.has(prop)) {
      root.style.removeProperty(prop);
    }
  }
  for (const key of nextKeys) {
    root.style.setProperty(key, nextPackVars[key]);
  }
  appliedPackVarKeys = nextKeys;
}

function writeCommonPaletteAndTypography(
  root: HTMLElement,
  pack: StylePack,
  basePalette: MioPalette,
  sem: {
    bg: string;
    surface: string;
    surfaceLow: string;
    surfaceContainer: string;
    surfaceElevated: string;
    border: string;
  },
  userBubbleFg: string | undefined,
  isDark: boolean,
): void {
  root.dataset.mode = isDark ? "dark" : "light";
  root.style.colorScheme = isDark ? "dark" : "light";

  root.style.setProperty("--mio-bg", sem.bg);
  root.style.setProperty("--mio-surface", sem.surface);
  root.style.setProperty("--mio-surface-low", sem.surfaceLow);
  root.style.setProperty("--mio-surface-container", sem.surfaceContainer);
  root.style.setProperty("--mio-surface-elevated", sem.surfaceElevated);
  root.style.setProperty("--mio-border", sem.border);
  root.style.setProperty("--mio-outline", basePalette.outline);
  root.style.setProperty("--mio-text", basePalette.text);
  root.style.setProperty("--mio-text-muted", basePalette.textMuted);
  root.style.setProperty("--mio-accent", basePalette.primary);
  root.style.setProperty("--mio-accent-fg", basePalette.onPrimary);
  root.style.setProperty("--mio-accent-soft", basePalette.primaryContainer);
  root.style.setProperty("--mio-accent-soft-fg", basePalette.onPrimaryContainer);

  root.style.setProperty("--mio-user-bubble", basePalette.primaryContainer);
  root.style.setProperty("--mio-user-bubble-fg", userBubbleFg ?? basePalette.onPrimaryContainer);
  root.style.setProperty(
    "--mio-assistant-bubble",
    isDark ? sem.surfaceContainer : sem.surface,
  );
  root.style.setProperty("--mio-danger", basePalette.danger);
  root.style.setProperty("--mio-danger-fg", basePalette.onDanger);
  root.style.setProperty("--mio-danger-soft", basePalette.dangerContainer);
  root.style.setProperty("--mio-success", basePalette.success);

  root.style.setProperty("--mio-font-ui", pack.tokens.typography.fontFamily);
  root.style.setProperty("--mio-font-mono", pack.tokens.typography.monoFontFamily);
  const colorTransitionMs = pack.suspensions.suspendColorTransition
    ? 0
    : Math.max(0, Math.round(pack.tokens.motion.colorTransitionMs));
  root.style.setProperty("--mio-color-transition-duration", `${colorTransitionMs}ms`);

  root.dataset.motionMode = pack.tokens.motion.paradigm;
  root.dataset.pressFeedback = pack.tokens.motion.pressFeedback;
  root.dataset.suspendsWallpaper = pack.suspensions.suspendWallpaper ? "true" : "false";
  root.dataset.suspendsInkPack = pack.suspensions.suspendInkPack ? "true" : "false";
  root.dataset.suspendsAvatarSurge = pack.suspensions.suspendAvatarSurge ? "true" : "false";
  root.dataset.suspendsMessageBubble = pack.suspensions.suspendMessageBubble ? "true" : "false";
  root.dataset.bleedsLiveContent = pack.chromeMeta.bleedsLiveContent ? "true" : "false";
}

/**
 * 开放式 StylePack 唯一 DOM 派发管线（内核零具体风格硬编码，切包零残留）：
 * 1. 通过 `sanitizeTuningValues` 白名单清洗当前包微调参数；
 * 2. 运行 `pack.paletteTransform` 与 `pack.compileSurfaces`；
 * 3. 对 `appliedPackVarKeys` 差集执行 `root.style.removeProperty`，确保切回原风后 0 个旧包专属变量残留；
 * 4. 派发 `--mio-font-ui`、`--mio-font-mono`、`--mio-color-transition-duration`、`data-motion-mode`、`data-suspends-*` 与 9 槽表面变量。
 */
export function applyResolvedStylePackToDocument(
  pack: StylePack,
  basePalette: MioPalette,
  isDark: boolean,
  rawTuning?: Record<string, unknown> | null,
  inkPackId: InkPackId = "standard",
): {
  tuning: Record<string, StyleTuningValue>;
  resolvedPalette: ResolvedPackPalette;
  compiledSurface: CompiledPackSurface;
} {
  const root = document.documentElement;
  const tuning = sanitizeTuningValues(pack.tuningSchema, rawTuning);
  const resolvedPalette = pack.paletteTransform(basePalette, isDark, tuning);
  const compiledSurface = pack.compileSurfaces(resolvedPalette, isDark, tuning);

  if (!isBuiltinStylePackId(pack.id)) {
    syncDynamicStylePackSheet(pack);
  }

  root.dataset.styleKit = pack.id;
  root.dataset.shellVariant = pack.chromeMeta.shellVariant ?? "folder_frame";
  root.dataset.groupCard = pack.tokens.groupCardVariant;
  root.dataset.cornerCurve = pack.tokens.cornerCurve;
  root.dataset.chromeBlur = pack.chromeMeta.bleedsLiveContent
    ? "live_content"
    : pack.suspensions.suspendWallpaper
      ? "none"
      : "background_only";
  root.dataset.canvasTheme =
    compiledSurface.canvasMode === "monolith"
      ? "monolith_base"
      : pack.chromeMeta.bleedsLiveContent
        ? "liquid_glass_oled"
        : "standard";
  root.dataset.surfacePack = pack.id;
  root.dataset.surfaceCanvas = compiledSurface.canvasMode;

  writeCommonPaletteAndTypography(
    root,
    pack,
    basePalette,
    resolvedPalette,
    compiledSurface.userBubbleFg,
    isDark,
  );

  syncAppliedPackVars(root, resolvedPalette.packVars);

  const slotVars = buildCompiledPackSlotCssVars(compiledSurface);
  for (const [k, v] of Object.entries(slotVars)) {
    root.style.setProperty(k, v);
  }

  const effectiveInkPackId: InkPackId = pack.suspensions.suspendInkPack ? "standard" : inkPackId;
  applyInkPackToDocument(effectiveInkPackId, isDark);

  return { tuning, resolvedPalette, compiledSurface };
}

/** 过渡兼容总入口：默认全走 `applyResolvedStylePackToDocument` 新管线，并兼容尚在 D2 迁出前的旧跨基底调用。 */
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
  const prefersDark =
    typeof window !== "undefined" && typeof window.matchMedia === "function"
      ? window.matchMedia("(prefers-color-scheme: dark)").matches
      : false;
  const isDark = colorMode === "dark" || (colorMode === "system" && prefersDark);
  const preset = THEME_PRESETS[presetId] ?? THEME_PRESETS.claude;
  const p = customSeedHex
    ? generateM3Palette(customSeedHex, isDark, m3Variant)
    : isDark
      ? preset.dark
      : preset.light;
  const styleKit = resolveStyleKit(styleKitId);
  const pack = resolveStylePack(styleKitId);
  const defaultRecipe = defaultSurfaceRecipeForStyleKit(styleKit);
  const recipe = resolveSurfacePackRecipe(surfacePackId, customSurfacePacks);

  root.dataset.theme = customSeedHex ? "custom_m3" : presetId;

  if (recipe.baseKind === defaultRecipe.baseKind) {
    const mappedTuning: Record<string, unknown> = {
      surface_opacity: recipe.opacity,
      surface_blur: recipe.blurPx,
      border_strength: recipe.borderOpacity,
      glass_opacity: recipe.opacity,
      glass_blur: recipe.blurPx,
      rim_strength: recipe.borderOpacity,
      bevel_strength: recipe.borderOpacity,
    };
    applyResolvedStylePackToDocument(pack, p, isDark, mappedTuning, inkPackId);
    return;
  }

  // 过渡兼容分支（供 Task D2 前 `grain`/`clean` 等旧跨基底用例），同样执行零残留清理
  const materialPack = resolveSurfaceMaterialPack(surfacePackId, isDark, customSurfacePacks);
  const composed = composeSurfacePack(materialPack, styleKit);
  const sem = resolveSemanticSurfaceVars(p, isDark, composed.canvasMode, styleKit.canvasThemeMode);

  writeCommonPaletteAndTypography(root, pack, p, sem, composed.userBubbleFg, isDark);
  syncAppliedPackVars(root, pack.paletteTransform(p, isDark, {}).packVars);
  applyStyleKitToDocument(styleKit);
  applyComposedSurfaceToDocument(composed);
  applyInkPackToDocument(pack.suspensions.suspendInkPack ? "standard" : inkPackId, isDark);
}
