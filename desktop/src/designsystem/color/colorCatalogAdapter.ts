import { findInkPack, INK_PACK_LIST, type InkPackDefinition, type InkPackId } from "./inkEngine";
import {
  buildHarmonizedCodeHighlight,
  M3_VARIANT_OPTIONS,
  type M3SchemeVariant,
  type ResolvedCodeHighlightColors,
} from "./m3Generator";
import {
  findThemePreset,
  PRIMARY_PRESET_ID,
  resolveThemePalette,
  THEME_PRESET_LIST,
  THEME_PRESETS,
  type MioPalette,
  type ThemePresetDefinition,
  type ThemePresetId,
} from "./presets";
import { buildM3SwatchDeck, buildPresetSwatchDeck, type ThemeSwatchDeck } from "./swatchDeck";

/**
 * L1 桌面端色彩目录与基线流色适配器（归属 `designsystem/color/`，零 `core/` / `packs/` 依赖）：
 * - 向唯一装配层 `bootstrapStyleSystem.ts` 提供 `ColorSource` 与 `ColorCatalogFacade` 结构兼容实现；
 * - 集中承载自定义 M3 默认种子色与可观测性拓扑流色基线。
 */

export const DEFAULT_CUSTOM_SEED_HEX = "#4F6DF5";

export interface BaseFlowColors {
  readonly active: string;
  readonly wait: string;
  readonly thinking: string;
  readonly subagent: string;
  readonly pinActiveShadow: string;
}

export interface BaseColorInput {
  readonly palette: MioPalette;
  readonly flow: BaseFlowColors;
  readonly ink: InkPackDefinition;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly isDark: boolean;
}

const LIGHT_BASE_FLOW_COLORS: BaseFlowColors = Object.freeze({
  active: "#2563EB",
  wait: "#D97706",
  thinking: "#7C5CBF",
  subagent: "#0F766E",
  pinActiveShadow: "0 0 8px currentColor",
});

const DARK_BASE_FLOW_COLORS: BaseFlowColors = Object.freeze({
  active: "#60A5FA",
  wait: "#FBBF24",
  thinking: "#B794F6",
  subagent: "#2DD4BF",
  pinActiveShadow: "0 0 8px currentColor",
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
): BaseColorInput {
  const safeSeed =
    typeof customSeedHex === "string" && /^#[0-9a-fA-F]{6}$/.test(customSeedHex.trim())
      ? customSeedHex.trim().toUpperCase()
      : null;
  const palette = resolveThemePalette(presetId, isDark, safeSeed, m3Variant);
  const ink = findInkPack(inkPackId) ?? INK_PACK_LIST[0];
  return {
    palette,
    flow: resolveBaseFlowColors(isDark),
    ink,
    codeHighlight: buildHarmonizedCodeHighlight(palette, isDark),
    isDark,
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
    resolveBaseColorInput: buildBaseColorInput,
  });
}
