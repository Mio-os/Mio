import type {
  BaseColorInput,
  BaseFlowColors,
  ColorScheme48,
  InkPackDefinition,
  InkPackId,
  M3SchemeVariant,
  SavedCustomTheme,
  ThemePresetDefinition,
  ThemePresetId,
} from "./types";
import {
  bakeCustomTheme,
  parseExternalColorPresetJson,
  upgradeLegacySavedCustomTheme,
} from "./colorPresetJsonCodec";
import { darkExtendColors, lightExtendColors } from "./extendColorsBaselines";
import { findInkPack, INK_PACK_LIST } from "./inkEngine";
import {
  buildHarmonizedCodeHighlight,
  deriveTextColors,
  M3_VARIANT_OPTIONS,
  projectPaletteFromScheme48,
} from "./m3Generator";
import {
  findThemePreset,
  PRIMARY_PRESET_ID,
  resolveThemeColorScheme48,
  THEME_PRESET_LIST,
  THEME_PRESETS,
} from "./presets";
import {
  buildCustomThemeSwatchDeck,
  buildM3SwatchDeck,
  buildPresetSwatchDeck,
  type ThemeSwatchDeck,
} from "./swatchDeck";

export type { BaseColorInput, BaseFlowColors };

/**
 * L1 桌面端 148 槽色彩目录与基线流色适配器（归属 `designsystem/color/`，零 `core/` 运行时依赖与零 `packs/` 依赖）：
 * - 向唯一装配层 `bootstrapStyleSystem.ts` 提供 `ColorSource` 与 `ColorCatalogFacade` 实现；
 * - 统一输出 48 槽 M3 + 8 槽文字 + 68 槽扩展 + 15 槽代码高亮 + 5 槽纯色流色 + 4 槽墨水 = 148 槽；
 * - 暴露 L1 外部配色 JSON 唯一解析入口 `importColorPresetJson`。
 */

export const DEFAULT_CUSTOM_SEED_HEX = "#4F6DF5";

const LIGHT_BASE_FLOW_COLORS: BaseFlowColors = Object.freeze({
  active: "#2563EB",
  wait: "#D97706",
  thinking: "#7C5CBF",
  subagent: "#0F766E",
  pinGlow: "#2563EB",
});

const DARK_BASE_FLOW_COLORS: BaseFlowColors = Object.freeze({
  active: "#60A5FA",
  wait: "#FBBF24",
  thinking: "#B794F6",
  subagent: "#2DD4BF",
  pinGlow: "#60A5FA",
});

export function resolveBaseFlowColors(isDark: boolean): BaseFlowColors {
  return isDark ? DARK_BASE_FLOW_COLORS : LIGHT_BASE_FLOW_COLORS;
}

function buildBaseColorInput(
  presetId: ThemePresetId,
  isDark: boolean,
  customSeedHex: string | null = null,
  m3Variant: M3SchemeVariant = "tonal_spot",
  inkPackId: InkPackId = "standard",
  customSchemeOverride: ColorScheme48 | null = null,
): BaseColorInput {
  const safeSeed =
    typeof customSeedHex === "string" && /^#[0-9a-fA-F]{6}$/.test(customSeedHex.trim())
      ? customSeedHex.trim().toUpperCase()
      : null;
  const scheme = resolveThemeColorScheme48(
    presetId,
    isDark,
    safeSeed,
    m3Variant,
    customSchemeOverride,
  );
  const extendColors = isDark ? darkExtendColors() : lightExtendColors();
  const textColors = deriveTextColors(scheme, extendColors);
  const codeHighlight = buildHarmonizedCodeHighlight(scheme, isDark);
  const flow = resolveBaseFlowColors(isDark);
  const ink = findInkPack(inkPackId) ?? INK_PACK_LIST[0];
  const palette = projectPaletteFromScheme48(scheme, extendColors, isDark);
  return {
    scheme,
    textColors,
    extendColors,
    codeHighlight,
    flow,
    ink,
    isDark,
    palette,
  };
}

export function createDesktopColorSource() {
  return Object.freeze({
    resolveBaseColorInput: buildBaseColorInput,
  });
}

export function createDesktopColorCatalogFacade() {
  return Object.freeze({
    presets(): readonly ThemePresetDefinition[] {
      return THEME_PRESET_LIST;
    },
    findPreset(id: string): ThemePresetDefinition | undefined {
      return findThemePreset(id);
    },
    m3VariantOptions(): readonly { readonly value: M3SchemeVariant; readonly label: string }[] {
      return M3_VARIANT_OPTIONS;
    },
    inkPacks(): readonly InkPackDefinition[] {
      return INK_PACK_LIST;
    },
    findInkPack(id: string): InkPackDefinition | undefined {
      return findInkPack(id);
    },
    defaultCustomSeedHex(): string {
      return DEFAULT_CUSTOM_SEED_HEX;
    },
    buildPresetSwatchDeck(presetId: ThemePresetId): ThemeSwatchDeck {
      const preset = findThemePreset(presetId) ?? THEME_PRESETS[PRIMARY_PRESET_ID];
      return buildPresetSwatchDeck(preset);
    },
    buildM3SwatchDeck(
      seedHex: string,
      variant: M3SchemeVariant = "tonal_spot",
      displayName?: string,
    ): ThemeSwatchDeck {
      return buildM3SwatchDeck(seedHex, variant, displayName);
    },
    buildCustomThemeSwatchDeck(theme: SavedCustomTheme): ThemeSwatchDeck {
      return buildCustomThemeSwatchDeck(theme);
    },
    importColorPresetJson: parseExternalColorPresetJson,
    upgradeLegacySavedCustomTheme,
    bakeCustomTheme,
    resolveBaseColorInput: buildBaseColorInput,
  });
}
