/**
 * L2A 色彩契约与配置期只读门面（归属 `designsystem/core/`，零 `color/` / `packs/` 依赖）：
 * - 声明 `BaseColorInput` / `ColorSource` / `ColorCatalogFacade` 纯契约类型；
 * - 未经 `bootstrapStyleSystem` 装配前调用 `getColorCatalogFacade()` / `getColorSource()` 一律 Fail-Fast 抛错。
 */

export type ThemePresetId = "claude" | "holst" | "pine_ink" | "inkstone" | "indigo";
export type ColorMode = "system" | "light" | "dark";
export type M3SchemeVariant = "tonal_spot" | "vibrant" | "expressive" | "fidelity" | "neutral";

export interface SavedCustomTheme {
  id: string;
  name: string;
  seedHex: string;
  variant: M3SchemeVariant;
}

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
  scriptName: string;
  swatches: [string, string, string, string];
  swatchRamp?: readonly [string, string, string, string, string, string, string];
  light: MioPalette;
  dark: MioPalette;
}

export type InkPackId = "standard" | "sunset_silk" | "aurora_mist" | "jade_ink";
export type InkSlot = "heading" | "metric" | "assistant" | "thinking";

export const INK_SLOTS: readonly InkSlot[] = Object.freeze([
  "heading",
  "metric",
  "assistant",
  "thinking",
]);

export type InkPackSlotSpec =
  | { readonly kind: "solid"; readonly tone: "primary" | "muted" }
  | { readonly kind: "gradient"; readonly css: string; readonly tone: "primary" | "muted" };

export type InkFill =
  | { readonly kind: "solid"; readonly color: string }
  | { readonly kind: "gradient"; readonly css: string; readonly fallback: string };

export interface InkPackDefinition {
  readonly id: InkPackId;
  readonly label: string;
  readonly scriptName: string;
  readonly stops: readonly string[];
  readonly previewCss: string;
  readonly textGradientCss: string | null;
  readonly starAccentHex: string | null;
  readonly backdrop: { readonly top: string; readonly mid: string; readonly bottom: string } | null;
  readonly light: Readonly<Record<InkSlot, InkPackSlotSpec>>;
  readonly dark: Readonly<Record<InkSlot, InkPackSlotSpec>>;
}

export interface BaseFlowColors {
  readonly active: string;
  readonly wait: string;
  readonly thinking: string;
  readonly subagent: string;
  readonly pinActiveShadow: string;
}

export interface ResolvedCodeHighlightColors {
  readonly fg: string;
  readonly comment: string;
  readonly keyword: string;
  readonly string: string;
  readonly number: string;
  readonly function: string;
  readonly type: string;
  readonly operator: string;
  readonly punctuation: string;
  readonly property: string;
  readonly tag: string;
  readonly link: string;
}

export const CODE_HIGHLIGHT_KEYS: readonly (keyof ResolvedCodeHighlightColors)[] = Object.freeze([
  "fg",
  "comment",
  "keyword",
  "string",
  "number",
  "function",
  "type",
  "operator",
  "punctuation",
  "property",
  "tag",
  "link",
]);

export interface BaseColorInput {
  readonly palette: MioPalette;
  readonly flow: BaseFlowColors;
  readonly ink: InkPackDefinition;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly isDark: boolean;
}

export interface ThemeSwatchLayer {
  hex: string;
  inkHex: string;
}

export interface ThemeSwatchDeck {
  scriptName: string;
  label: string;
  layers: readonly ThemeSwatchLayer[];
  backdropTop: string;
  backdropMid: string;
  backdropBottom: string;
  idleWordmarkHex: string;
  activeWordmarkHex: string;
}

/** 7 层卡片悬停时沿 Y 轴平滑扇开的纯几何偏移刻度（px，无色彩真值）。 */
export const SWATCH_FAN_OFFSETS_PX: readonly number[] = Object.freeze([
  -7.5, -5, -2.5, 0, 2.5, 5, 7.5,
]);

export interface ColorSource {
  resolveBaseColorInput(
    presetId: ThemePresetId,
    isDark: boolean,
    customSeedHex?: string | null,
    m3Variant?: M3SchemeVariant,
    inkPackId?: InkPackId,
  ): BaseColorInput;
}

export interface ColorCatalogFacade extends ColorSource {
  presets(): readonly ThemePresetDefinition[];
  findPreset(id: string): ThemePresetDefinition | undefined;
  m3VariantOptions(): readonly { readonly value: M3SchemeVariant; readonly label: string }[];
  inkPacks(): readonly InkPackDefinition[];
  findInkPack(id: string): InkPackDefinition | undefined;
  defaultCustomSeedHex(): string;
  buildPresetSwatchDeck(presetId: ThemePresetId): ThemeSwatchDeck;
  buildM3SwatchDeck(
    seedHex: string,
    variant?: M3SchemeVariant,
    displayName?: string,
  ): ThemeSwatchDeck;
}

export class StyleSystemNotInitializedError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "StyleSystemNotInitializedError";
  }
}

let registeredColorSource: ColorSource | null = null;
let registeredColorCatalog: ColorCatalogFacade | null = null;

export function setRegisteredColorSystem(
  colorSource: ColorSource,
  colorCatalog: ColorCatalogFacade,
): void {
  registeredColorSource = colorSource;
  registeredColorCatalog = colorCatalog;
}

export function clearRegisteredColorSystem(): void {
  registeredColorSource = null;
  registeredColorCatalog = null;
}

export function isColorSystemInitialized(): boolean {
  return registeredColorSource !== null && registeredColorCatalog !== null;
}

export function getColorSource(): ColorSource {
  if (!registeredColorSource) {
    throw new StyleSystemNotInitializedError(
      "ColorSource is not initialized. Call bootstrapStyleSystem() before resolving colors.",
    );
  }
  return registeredColorSource;
}

/** 配置期只读色彩目录门面（受门禁白名单约束，仅限外观设置页与 themeStore 使用）。 */
export function getColorCatalogFacade(): ColorCatalogFacade {
  if (!registeredColorCatalog) {
    throw new StyleSystemNotInitializedError(
      "ColorCatalogFacade is not initialized. Call bootstrapStyleSystem() before accessing color catalog.",
    );
  }
  return registeredColorCatalog;
}
