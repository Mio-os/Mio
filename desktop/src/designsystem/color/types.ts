import type { InkPackDefinition, InkPackId } from "./inkEngine";

/**
 * L1 色彩引擎自包含类型定义（归属 `designsystem/color/`，零 `core/` / `packs/` 依赖）：
 * 与 L2A `designsystem/core/colorCatalog.ts` 保持 100% 结构等价，经由唯一装配层
 * `bootstrapStyleSystem.ts` 实现零反向依赖的类型桥接。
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

export type ColorScheme48Key =
  | "primary" | "onPrimary" | "primaryContainer" | "onPrimaryContainer" | "inversePrimary"
  | "secondary" | "onSecondary" | "secondaryContainer" | "onSecondaryContainer"
  | "tertiary" | "onTertiary" | "tertiaryContainer" | "onTertiaryContainer"
  | "background" | "onBackground" | "surface" | "onSurface" | "surfaceVariant" | "onSurfaceVariant"
  | "surfaceTint" | "inverseSurface" | "inverseOnSurface"
  | "error" | "onError" | "errorContainer" | "onErrorContainer"
  | "outline" | "outlineVariant" | "scrim"
  | "surfaceBright" | "surfaceDim" | "surfaceContainer" | "surfaceContainerHigh"
  | "surfaceContainerHighest" | "surfaceContainerLow" | "surfaceContainerLowest"
  | "primaryFixed" | "primaryFixedDim" | "onPrimaryFixed" | "onPrimaryFixedVariant"
  | "secondaryFixed" | "secondaryFixedDim" | "onSecondaryFixed" | "onSecondaryFixedVariant"
  | "tertiaryFixed" | "tertiaryFixedDim" | "onTertiaryFixed" | "onTertiaryFixedVariant";

export type ColorScheme48 = Readonly<Record<ColorScheme48Key, string>>;

export type AppTextColorKey =
  | "primary"
  | "secondary"
  | "tertiary"
  | "disabled"
  | "link"
  | "danger"
  | "success"
  | "warning";

export type AppTextColors = Readonly<Record<AppTextColorKey, string>>;

export type ExtendColorKey =
  | "red1" | "red2" | "red3" | "red4" | "red5" | "red6" | "red7" | "red8" | "red9" | "red10"
  | "orange1" | "orange2" | "orange3" | "orange4" | "orange5" | "orange6" | "orange7" | "orange8" | "orange9" | "orange10"
  | "green1" | "green2" | "green3" | "green4" | "green5" | "green6" | "green7" | "green8" | "green9" | "green10"
  | "blue1" | "blue2" | "blue3" | "blue4" | "blue5" | "blue6" | "blue7" | "blue8" | "blue9" | "blue10"
  | "gray1" | "gray2" | "gray3" | "gray4" | "gray5" | "gray6" | "gray7" | "gray8" | "gray9" | "gray10"
  | "onScrim"
  | "meshBase" | "meshBlob1" | "meshBlob2" | "meshBlob3"
  | "pillGlowBlue" | "pillGlowRed" | "pillGlowYellow" | "pillGlowGreen"
  | "comfyModel" | "comfyClip" | "comfyVae" | "comfyConditioning"
  | "comfyLatent" | "comfyImage" | "comfyMask" | "comfyVideo" | "comfyFallback";

export type ExtendColors = Readonly<Record<ExtendColorKey, string>>;

export type CodeHighlightKey =
  | "keyword"
  | "string"
  | "number"
  | "comment"
  | "function"
  | "operator"
  | "punctuation"
  | "className"
  | "property"
  | "boolean"
  | "variable"
  | "tag"
  | "attrName"
  | "attrValue"
  | "fallback";

export type ResolvedCodeHighlightColors = Readonly<Record<CodeHighlightKey, string>>;

export interface BaseFlowColors {
  readonly active: string;
  readonly wait: string;
  readonly thinking: string;
  readonly subagent: string;
  readonly pinGlow: string;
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

export type { InkPackDefinition, InkPackId };
