import { DEFAULT_CUSTOM_SEED_HEX } from "./gradients";
import { INK_PACK_LIST, INK_PACK_MAP, type InkPackId } from "./inkEngine";
import { generateM3Palette, M3_VARIANT_OPTIONS, type M3SchemeVariant } from "./m3Generator";
import { applyMioThemeToDocument, THEME_PRESETS, type ColorMode, type ThemePresetId } from "./presets";
import { DEFAULT_STYLE_KIT_ID, isStyleKitId, resolveStyleKit, type StyleKitId } from "./styleKits";
import {
  buildComposedSlotCssVars,
  buildSurfaceMaterialPack,
  BUILTIN_SURFACE_RECIPES,
  composeSurfacePack,
  normalizeSurfacePackRecipe,
  type SurfacePackRecipe,
} from "./surfaceEngine";
import { buildM3SwatchDeck, buildPresetSwatchDeck, type ThemeSwatchDeck } from "./swatchDeck";

/**
 * 桌面端统一「UI 风格包（UiStylePack）」单轨模型：
 * 将原本分散的 4 项审美维度（形态骨相 × 表面材质配方 × 主题色彩方案 × 文字墨水）收口为单一可一键切换、
 * 亦可子级微调并另存的标准数据包；内置包与用户自建包 100% 同构，底层复用现有四套纯引擎零重复实现。
 */

export type UiStyleColorSpec =
  | { kind: "preset"; presetId: ThemePresetId }
  | { kind: "m3"; seedHex: string; variant: M3SchemeVariant };

export interface UiStylePack {
  id: string;
  /** 卡片底部艺术字与展示名（如 "Claude" / "海盐琉璃"） */
  name: string;
  /** 可选中文说明名（用于无障碍标签与可读展示） */
  label?: string;
  /** 出厂内置包标记（内置包不可删除，可派生新风格） */
  builtIn?: boolean;
  /** 第 1 层：界面形态骨相 */
  styleKitId: StyleKitId;
  /** 第 2 层：表面材质配方（与 `SurfacePackRecipe` 100% 同构） */
  surface: SurfacePackRecipe;
  /** 第 3 层：主题配色（4 套原版预设或 Google M3 HCT 种子色） */
  color: UiStyleColorSpec;
  /** 第 4 层：全局文字墨水（纯色或渐变） */
  inkPackId: InkPackId;
}

const SURFACE_GLASS = BUILTIN_SURFACE_RECIPES[0];
const SURFACE_GRAIN = BUILTIN_SURFACE_RECIPES[1];
const SURFACE_CLEAN = BUILTIN_SURFACE_RECIPES[2];

export const DEFAULT_UI_STYLE_PACK_ID = "claude";

/** 4 套出厂内置整套 UI 风格包（形态 + 材质 + 配色 + 墨水开箱即调校到位）。 */
export const BUILTIN_UI_STYLE_PACKS: readonly UiStylePack[] = [
  {
    id: "claude",
    name: THEME_PRESETS.claude.scriptName,
    label: THEME_PRESETS.claude.label,
    builtIn: true,
    styleKitId: DEFAULT_STYLE_KIT_ID,
    surface: { ...SURFACE_GLASS },
    color: { kind: "preset", presetId: "claude" },
    inkPackId: "standard",
  },
  {
    id: "macaron",
    name: THEME_PRESETS.macaron.scriptName,
    label: THEME_PRESETS.macaron.label,
    builtIn: true,
    styleKitId: DEFAULT_STYLE_KIT_ID,
    surface: {
      id: "macaron-mist",
      name: "轻雾玻璃",
      baseKind: "glass",
      opacity: 0.76,
      blurPx: 24,
      grainOpacity: 0,
      borderOpacity: 0.9,
      builtIn: true,
    },
    color: { kind: "preset", presetId: "macaron" },
    inkPackId: "sunset_silk",
  },
  {
    id: "pine_ink",
    name: THEME_PRESETS.pine_ink.scriptName,
    label: THEME_PRESETS.pine_ink.label,
    builtIn: true,
    styleKitId: DEFAULT_STYLE_KIT_ID,
    surface: { ...SURFACE_GRAIN },
    color: { kind: "preset", presetId: "pine_ink" },
    inkPackId: "jade_ink",
  },
  {
    id: "inkstone",
    name: THEME_PRESETS.inkstone.scriptName,
    label: THEME_PRESETS.inkstone.label,
    builtIn: true,
    styleKitId: DEFAULT_STYLE_KIT_ID,
    surface: { ...SURFACE_CLEAN },
    color: { kind: "preset", presetId: "inkstone" },
    inkPackId: "standard",
  },
];

const BUILTIN_PACK_IDS = new Set<string>(BUILTIN_UI_STYLE_PACKS.map((p) => p.id));
const VALID_M3_VARIANTS = new Set<string>(M3_VARIANT_OPTIONS.map((v) => v.value));

export function isBuiltinUiStylePackId(id: string | null | undefined): boolean {
  return typeof id === "string" && BUILTIN_PACK_IDS.has(id);
}

function isThemePresetId(value: unknown): value is ThemePresetId {
  return (
    value === "claude" || value === "macaron" || value === "pine_ink" || value === "inkstone"
  );
}

function isInkPackId(value: unknown): value is InkPackId {
  return typeof value === "string" && INK_PACK_MAP.has(value as InkPackId);
}

function normalizeColorSpec(raw: unknown): UiStyleColorSpec {
  if (raw && typeof raw === "object") {
    const obj = raw as Record<string, unknown>;
    if (obj.kind === "m3") {
      const seedHex =
        typeof obj.seedHex === "string" && /^#[0-9a-fA-F]{6}$/.test(obj.seedHex)
          ? obj.seedHex.toUpperCase()
          : DEFAULT_CUSTOM_SEED_HEX;
      const variant =
        typeof obj.variant === "string" && VALID_M3_VARIANTS.has(obj.variant)
          ? (obj.variant as M3SchemeVariant)
          : "tonal_spot";
      return { kind: "m3", seedHex, variant };
    }
    if (obj.kind === "preset" && isThemePresetId(obj.presetId)) {
      return { kind: "preset", presetId: obj.presetId };
    }
  }
  return { kind: "preset", presetId: "claude" };
}

/** 入口归一化：确保任意持久化的风格包参数合法且光学边界安全。 */
export function normalizeUiStylePack(raw: Partial<UiStylePack>): UiStylePack {
  const id = typeof raw.id === "string" && raw.id.trim() ? raw.id.trim() : `style-${Date.now()}`;
  const name = typeof raw.name === "string" && raw.name.trim() ? raw.name.trim() : "自定义风格";
  const styleKitId = isStyleKitId(raw.styleKitId) ? raw.styleKitId : DEFAULT_STYLE_KIT_ID;
  const surface = normalizeSurfacePackRecipe({
    ...(raw.surface ?? SURFACE_GLASS),
    id: raw.surface?.id?.trim() || `${id}-surface`,
    name: raw.surface?.name?.trim() || name,
    builtIn: Boolean(raw.builtIn),
  });
  const color = normalizeColorSpec(raw.color);
  const inkPackId = isInkPackId(raw.inkPackId) ? raw.inkPackId : "standard";
  return {
    id,
    name,
    ...(raw.label ? { label: raw.label } : {}),
    ...(raw.builtIn ? { builtIn: true } : { builtIn: false }),
    styleKitId,
    surface,
    color,
    inkPackId,
  };
}

/** 按 ID 解析风格包（优先查内置包，再查用户自建包，缺失时回退默认 `claude`）。 */
export function resolveUiStylePack(
  packId: string | null | undefined,
  savedPacks: readonly UiStylePack[] = [],
): UiStylePack {
  if (packId) {
    const builtin = BUILTIN_UI_STYLE_PACKS.find((p) => p.id === packId);
    if (builtin) return builtin;
    const custom = savedPacks.find((p) => p.id === packId);
    if (custom) return custom;
  }
  return BUILTIN_UI_STYLE_PACKS[0];
}

/** 比较两套风格包的生效视觉参数是否一致（用于判定是否存在未保存的子项微调）。 */
export function isUiStylePackEffectivelyEqual(a: UiStylePack, b: UiStylePack): boolean {
  if (a.styleKitId !== b.styleKitId) return false;
  if (a.inkPackId !== b.inkPackId) return false;
  if (a.surface.baseKind !== b.surface.baseKind) return false;
  if (Math.abs(a.surface.opacity - b.surface.opacity) > 0.001) return false;
  if (a.surface.blurPx !== b.surface.blurPx) return false;
  if (Math.abs(a.surface.grainOpacity - b.surface.grainOpacity) > 0.0005) return false;
  if (Math.abs(a.surface.borderOpacity - b.surface.borderOpacity) > 0.001) return false;
  if (a.color.kind !== b.color.kind) return false;
  if (a.color.kind === "preset" && b.color.kind === "preset") {
    return a.color.presetId === b.color.presetId;
  }
  if (a.color.kind === "m3" && b.color.kind === "m3") {
    return (
      a.color.seedHex.toUpperCase() === b.color.seedHex.toUpperCase() &&
      a.color.variant === b.color.variant
    );
  }
  return false;
}

/** 为任意风格包生成真实 7 层实体层叠色卡数据（内置包与自建包共用同一张卡面工艺）。 */
export function buildUiStyleSwatchDeck(pack: UiStylePack): ThemeSwatchDeck {
  if (pack.color.kind === "preset") {
    const preset = THEME_PRESETS[pack.color.presetId] ?? THEME_PRESETS.claude;
    const deck = buildPresetSwatchDeck(preset);
    if (pack.builtIn) return deck;
    return {
      ...deck,
      scriptName: pack.name,
      label: pack.label ?? pack.name,
    };
  }
  return buildM3SwatchDeck(pack.color.seedHex, pack.color.variant, pack.name);
}

/** 读取当前风格包的可读配色名称（用于子项微调摘要条）。 */
export function describeUiStyleColor(color: UiStyleColorSpec): string {
  if (color.kind === "preset") {
    return THEME_PRESETS[color.presetId]?.label ?? color.presetId;
  }
  return color.seedHex.toUpperCase();
}

/** 读取当前风格包的可读墨水名称。 */
export function describeUiStyleInk(inkPackId: InkPackId): string {
  return INK_PACK_MAP.get(inkPackId)?.label ?? INK_PACK_LIST[0].label;
}

/** 将整套 `UiStylePack` 与独立明暗模式编译派发到 `:root`（单一总派发入口）。 */
export function applyUiStylePackToDocument(pack: UiStylePack, colorMode: ColorMode) {
  const presetId: ThemePresetId = pack.color.kind === "preset" ? pack.color.presetId : "claude";
  const customSeedHex = pack.color.kind === "m3" ? pack.color.seedHex : null;
  const m3Variant: M3SchemeVariant =
    pack.color.kind === "m3" ? pack.color.variant : "tonal_spot";

  applyMioThemeToDocument(
    presetId,
    colorMode,
    pack.surface.id,
    customSeedHex,
    m3Variant,
    pack.inkPackId,
    pack.styleKitId,
    [pack.surface],
  );
  document.documentElement.dataset.uiStylePack = pack.id;
}

/**
 * 为「风格工坊」实时预览区生成局部隔离 CSS 变量表（同时反映色板 + 材质合成 + 墨水 + 骨相），
 * 拖动任意滑条或改色时实时预览、不污染全局 `:root`。
 */
export function buildUiStylePreviewCssVars(
  pack: UiStylePack,
  isDark: boolean,
): Record<string, string> {
  const palette =
    pack.color.kind === "m3"
      ? generateM3Palette(pack.color.seedHex, isDark, pack.color.variant)
      : isDark
        ? (THEME_PRESETS[pack.color.presetId] ?? THEME_PRESETS.claude).dark
        : (THEME_PRESETS[pack.color.presetId] ?? THEME_PRESETS.claude).light;

  const kit = resolveStyleKit(pack.styleKitId);
  const composed = composeSurfacePack(buildSurfaceMaterialPack(pack.surface, isDark), kit);
  const slotVars = buildComposedSlotCssVars(composed);
  const inkPack = INK_PACK_MAP.get(pack.inkPackId) ?? INK_PACK_LIST[0];
  const inkPalette = isDark ? inkPack.dark : inkPack.light;

  return {
    ...slotVars,
    "--mio-bg": palette.bg,
    "--mio-surface": palette.surface,
    "--mio-surface-low": palette.surfaceLow,
    "--mio-surface-container": palette.surfaceContainer,
    "--mio-surface-elevated": palette.surfaceHigh,
    "--mio-border": palette.border,
    "--mio-outline": palette.outline,
    "--mio-text": palette.text,
    "--mio-text-muted": palette.textMuted,
    "--mio-accent": palette.primary,
    "--mio-accent-fg": palette.onPrimary,
    "--mio-accent-soft": palette.primaryContainer,
    "--mio-accent-soft-fg": palette.onPrimaryContainer,
    "--mio-user-bubble": palette.primaryContainer,
    "--mio-user-bubble-fg": palette.onPrimaryContainer,
    "--mio-assistant-bubble": isDark ? palette.surfaceContainer : palette.surface,
    "--mio-preview-heading-bg":
      inkPalette.heading.kind === "gradient" ? inkPalette.heading.css : "none",
    "--mio-preview-heading-color":
      inkPalette.heading.kind === "gradient" ? inkPalette.heading.fallback : inkPalette.heading.color,
    "--mio-preview-assistant-bg":
      inkPalette.assistant.kind === "gradient" ? inkPalette.assistant.css : "none",
    "--mio-preview-assistant-color":
      inkPalette.assistant.kind === "gradient"
        ? inkPalette.assistant.fallback
        : inkPalette.assistant.color,
  };
}
