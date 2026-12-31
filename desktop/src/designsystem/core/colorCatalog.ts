/**
 * L2A 148 槽色彩契约与配置期只读门面（归属 `designsystem/core/`，零 `color/` / `packs/` 依赖）：
 * - 统一双端 148 槽色彩超集契约：48 `ColorScheme48` + 8 `AppTextColors` + 68 `ExtendColors`
 *   + 15 `ResolvedCodeHighlightColors` + 5 纯色 `BaseFlowColors` + 4 `InkPackDefinition`；
 * - 未经 `bootstrapStyleSystem` 装配前调用 `getColorCatalogFacade()` / `getColorSource()` 一律 Fail-Fast 抛错。
 */

export type ThemePresetId = "claude" | "holst" | "pine_ink" | "inkstone" | "indigo";
export type ColorMode = "system" | "light" | "dark";
export type ThemeColorMode = "one" | "two" | "three";
export type ThemeSpec = "spec2021" | "spec2025" | "fusion" | "spec2026";
export type M3SchemeVariant =
  | "tonal_spot"
  | "vibrant"
  | "expressive"
  | "fruit_salad"
  | "rainbow"
  | "monochrome"
  | "neutral"
  | "fidelity"
  | "content";

export const M3_SCHEME_VARIANTS: readonly M3SchemeVariant[] = Object.freeze([
  "tonal_spot",
  "vibrant",
  "expressive",
  "fruit_salad",
  "rainbow",
  "monochrome",
  "neutral",
  "fidelity",
  "content",
]);

/** 48 槽 M3 标准色板键名（顺序与命名 1:1 对齐 Android `ThemeColorSlot` 0..47）。 */
export const COLOR_SCHEME_48_KEYS = Object.freeze([
  "primary",
  "onPrimary",
  "primaryContainer",
  "onPrimaryContainer",
  "inversePrimary",
  "secondary",
  "onSecondary",
  "secondaryContainer",
  "onSecondaryContainer",
  "tertiary",
  "onTertiary",
  "tertiaryContainer",
  "onTertiaryContainer",
  "background",
  "onBackground",
  "surface",
  "onSurface",
  "surfaceVariant",
  "onSurfaceVariant",
  "surfaceTint",
  "inverseSurface",
  "inverseOnSurface",
  "error",
  "onError",
  "errorContainer",
  "onErrorContainer",
  "outline",
  "outlineVariant",
  "scrim",
  "surfaceBright",
  "surfaceDim",
  "surfaceContainer",
  "surfaceContainerHigh",
  "surfaceContainerHighest",
  "surfaceContainerLow",
  "surfaceContainerLowest",
  "primaryFixed",
  "primaryFixedDim",
  "onPrimaryFixed",
  "onPrimaryFixedVariant",
  "secondaryFixed",
  "secondaryFixedDim",
  "onSecondaryFixed",
  "onSecondaryFixedVariant",
  "tertiaryFixed",
  "tertiaryFixedDim",
  "onTertiaryFixed",
  "onTertiaryFixedVariant",
] as const);

export type ColorScheme48Key = (typeof COLOR_SCHEME_48_KEYS)[number];
export type ColorScheme48 = Readonly<Record<ColorScheme48Key, string>>;

/** 8 槽文字语义角色（与 Android `AppTextColors` 1:1 对齐）。 */
export const APP_TEXT_COLOR_KEYS = Object.freeze([
  "primary",
  "secondary",
  "tertiary",
  "disabled",
  "link",
  "danger",
  "success",
  "warning",
] as const);

export type AppTextColorKey = (typeof APP_TEXT_COLOR_KEYS)[number];
export type AppTextColors = Readonly<Record<AppTextColorKey, string>>;

/** 68 槽扩展与领域色板（与 Android `ExtendColors` 1:1 对齐）。 */
export const EXTEND_COLOR_KEYS = Object.freeze([
  "red1", "red2", "red3", "red4", "red5", "red6", "red7", "red8", "red9", "red10",
  "orange1", "orange2", "orange3", "orange4", "orange5", "orange6", "orange7", "orange8", "orange9", "orange10",
  "green1", "green2", "green3", "green4", "green5", "green6", "green7", "green8", "green9", "green10",
  "blue1", "blue2", "blue3", "blue4", "blue5", "blue6", "blue7", "blue8", "blue9", "blue10",
  "gray1", "gray2", "gray3", "gray4", "gray5", "gray6", "gray7", "gray8", "gray9", "gray10",
  "onScrim",
  "meshBase", "meshBlob1", "meshBlob2", "meshBlob3",
  "pillGlowBlue", "pillGlowRed", "pillGlowYellow", "pillGlowGreen",
  "comfyModel", "comfyClip", "comfyVae", "comfyConditioning",
  "comfyLatent", "comfyImage", "comfyMask", "comfyVideo", "comfyFallback",
] as const);

export type ExtendColorKey = (typeof EXTEND_COLOR_KEYS)[number];
export type ExtendColors = Readonly<Record<ExtendColorKey, string>>;

/** 15 槽代码语法高亮色板（与 Android `CodeHighlightColors` 1:1 对齐）。 */
export const CODE_HIGHLIGHT_KEYS = Object.freeze([
  "keyword",
  "string",
  "number",
  "comment",
  "function",
  "operator",
  "punctuation",
  "className",
  "property",
  "boolean",
  "variable",
  "tag",
  "attrName",
  "attrValue",
  "fallback",
] as const);

export type CodeHighlightKey = (typeof CODE_HIGHLIGHT_KEYS)[number];
export type ResolvedCodeHighlightColors = Readonly<Record<CodeHighlightKey, string>>;

/** 5 槽实况拓扑流纯色（全部为纯色 Hex，由消费端与 `0 0 8px` 组合渲染光晕）。 */
export interface BaseFlowColors {
  readonly active: string;
  readonly wait: string;
  readonly thinking: string;
  readonly subagent: string;
  readonly pinGlow: string;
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

export interface SavedCustomTheme {
  readonly id: string;
  readonly name: string;
  readonly seedHex: string;
  readonly colorMode: ThemeColorMode;
  readonly spec: ThemeSpec;
  readonly variant: M3SchemeVariant;
  readonly seeds: readonly string[];
  readonly contrastLevel: number;
  readonly lightScheme: ColorScheme48;
  readonly darkScheme: ColorScheme48;
}

export type ColorPresetImportErrorCode =
  | "PAYLOAD_TOO_LARGE"
  | "INVALID_JSON"
  | "FORBIDDEN_KEY"
  | "UNSUPPORTED_SCHEMA"
  | "INVALID_ID"
  | "INVALID_NAME"
  | "INVALID_MODE"
  | "INVALID_COLOR"
  | "MISSING_SLOT"
  | "UNKNOWN_KEY"
  | "OUT_OF_RANGE"
  | "CSS_INJECTION";

export interface ColorPresetImportError {
  readonly path: string;
  readonly code: ColorPresetImportErrorCode;
  readonly message: string;
}

export type ColorPresetImportResult =
  | { readonly ok: true; readonly theme: SavedCustomTheme }
  | { readonly ok: false; readonly errors: readonly ColorPresetImportError[] };

/** 桌面端语义投影色板（由 48 槽 `ColorScheme48` + `ExtendColors` 单源投影，非独立色源）。 */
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
  lightScheme: ColorScheme48;
  darkScheme: ColorScheme48;
  light: MioPalette;
  dark: MioPalette;
}

/** 148 槽统一色彩原料输入（48 + 8 + 68 + 15 + 5 + 4 = 148 槽 + 桌面语义投影 `palette`）。 */
export interface BaseColorInput {
  readonly scheme: ColorScheme48;
  readonly textColors: AppTextColors;
  readonly extendColors: ExtendColors;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly flow: BaseFlowColors;
  readonly ink: InkPackDefinition;
  readonly isDark: boolean;
  readonly palette: MioPalette;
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

export function camelToKebab(key: string): string {
  return key.replace(/([a-z0-9])([A-Z])/g, "$1-$2").replace(/([a-zA-Z])([0-9]+)/g, "$1-$2").toLowerCase();
}

export function scheme48CssVarName(key: ColorScheme48Key): `--mio-m3-${string}` {
  return `--mio-m3-${camelToKebab(key)}`;
}

export function textColorCssVarName(key: AppTextColorKey): `--mio-text-role-${string}` {
  return `--mio-text-role-${camelToKebab(key)}`;
}

export function extendColorCssVarName(key: ExtendColorKey): `--mio-ext-${string}` {
  return `--mio-ext-${camelToKebab(key)}`;
}

export function codeHighlightCssVarName(key: CodeHighlightKey): `--mio-code-${string}` {
  return `--mio-code-${camelToKebab(key)}`;
}

export interface ColorSource {
  resolveBaseColorInput(
    presetId: ThemePresetId,
    isDark: boolean,
    customSeedHex?: string | null,
    m3Variant?: M3SchemeVariant,
    inkPackId?: InkPackId,
    customSchemeOverride?: ColorScheme48 | null,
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
  buildCustomThemeSwatchDeck(theme: SavedCustomTheme): ThemeSwatchDeck;
  importColorPresetJson(rawJson: string): ColorPresetImportResult;
  upgradeLegacySavedCustomTheme(raw: unknown): SavedCustomTheme | null;
  bakeCustomTheme(params: {
    readonly id: string;
    readonly name: string;
    readonly seedHex: string;
    readonly variant: M3SchemeVariant;
    readonly colorMode?: ThemeColorMode;
    readonly spec?: ThemeSpec;
    readonly seeds?: readonly string[];
    readonly contrastLevel?: number;
  }): SavedCustomTheme;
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
