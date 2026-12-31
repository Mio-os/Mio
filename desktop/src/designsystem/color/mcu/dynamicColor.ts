import { sanitizeDegreesDouble, type Hct } from "@material/material-color-utilities";
import { coerceIn, McuContrast, type McuTonalPalette } from "./contrast";
import {
  specVersionRank,
  type ColorSpec,
  type ContrastCurve,
  type McuVariant,
  type Platform,
  type SpecVersion,
  type ToneDeltaPair,
} from "./types";

let colorSpecLookup: ((specVersion: SpecVersion) => ColorSpec) | null = null;

export function registerColorSpecLookup(fn: (specVersion: SpecVersion) => ColorSpec): void {
  colorSpecLookup = fn;
}

function resolveColorSpec(specVersion: SpecVersion): ColorSpec {
  if (!colorSpecLookup) {
    throw new Error("MCU ColorSpecs lookup not initialized");
  }
  return colorSpecLookup(specVersion);
}

export interface DynamicColorOptions {
  readonly name: string;
  readonly palette: (scheme: DynamicScheme) => McuTonalPalette;
  readonly isBackground?: boolean;
  readonly chromaMultiplier?: ((scheme: DynamicScheme) => number) | null;
  readonly background?: ((scheme: DynamicScheme) => DynamicColor | null) | null;
  readonly tone?: (scheme: DynamicScheme) => number;
  readonly secondBackground?: ((scheme: DynamicScheme) => DynamicColor | null) | null;
  readonly contrastCurve?: ((scheme: DynamicScheme) => ContrastCurve | null) | null;
  readonly toneDeltaPair?: ((scheme: DynamicScheme) => ToneDeltaPair | null) | null;
  readonly opacity?: ((scheme: DynamicScheme) => number | null) | null;
}

/** 与 Android `DynamicColor.kt` 1:1 等价的动态颜色角色定义。 */
export class DynamicColor {
  readonly name: string;
  readonly palette: (scheme: DynamicScheme) => McuTonalPalette;
  readonly isBackground: boolean;
  readonly chromaMultiplier: ((scheme: DynamicScheme) => number) | null;
  readonly background: ((scheme: DynamicScheme) => DynamicColor | null) | null;
  readonly tone: (scheme: DynamicScheme) => number;
  readonly secondBackground: ((scheme: DynamicScheme) => DynamicColor | null) | null;
  readonly contrastCurve: ((scheme: DynamicScheme) => ContrastCurve | null) | null;
  readonly toneDeltaPair: ((scheme: DynamicScheme) => ToneDeltaPair | null) | null;
  readonly opacity: ((scheme: DynamicScheme) => number | null) | null;

  private readonly hctCache = new Map<DynamicScheme, Hct>();

  constructor(opts: DynamicColorOptions) {
    this.name = opts.name;
    this.palette = opts.palette;
    this.isBackground = opts.isBackground ?? false;
    this.chromaMultiplier = opts.chromaMultiplier ?? null;
    this.background = opts.background ?? null;
    this.tone = opts.tone ?? DynamicColor.getInitialToneFromBackground(this.background);
    this.secondBackground = opts.secondBackground ?? null;
    this.contrastCurve = opts.contrastCurve ?? null;
    this.toneDeltaPair = opts.toneDeltaPair ?? null;
    this.opacity = opts.opacity ?? null;

    if (this.background === null && this.secondBackground !== null) {
      throw new Error(`Color ${this.name} has secondBackground defined, but background is not defined.`);
    }
    if (this.background === null && this.contrastCurve !== null) {
      throw new Error(`Color ${this.name} has contrastCurve defined, but background is not defined.`);
    }
    if (this.background !== null && this.contrastCurve === null) {
      throw new Error(`Color ${this.name} has background defined, but contrastCurve is not defined.`);
    }
  }

  copy(overrides: Partial<DynamicColorOptions>): DynamicColor {
    return new DynamicColor({
      name: overrides.name ?? this.name,
      palette: overrides.palette ?? this.palette,
      isBackground: overrides.isBackground ?? this.isBackground,
      chromaMultiplier:
        overrides.chromaMultiplier !== undefined ? overrides.chromaMultiplier : this.chromaMultiplier,
      background: overrides.background !== undefined ? overrides.background : this.background,
      tone: overrides.tone ?? this.tone,
      secondBackground:
        overrides.secondBackground !== undefined ? overrides.secondBackground : this.secondBackground,
      contrastCurve:
        overrides.contrastCurve !== undefined ? overrides.contrastCurve : this.contrastCurve,
      toneDeltaPair:
        overrides.toneDeltaPair !== undefined ? overrides.toneDeltaPair : this.toneDeltaPair,
      opacity: overrides.opacity !== undefined ? overrides.opacity : this.opacity,
    });
  }

  getArgb(scheme: DynamicScheme): number {
    const argb = this.getHct(scheme).toInt() >>> 0;
    const opacityPercentage = this.opacity?.(scheme) ?? null;
    if (opacityPercentage === null) return argb;
    const alpha = Math.round(coerceIn(opacityPercentage * 255, 0, 255));
    return ((argb & 0x00ffffff) | (alpha << 24)) >>> 0;
  }

  getHct(scheme: DynamicScheme): Hct {
    const cached = this.hctCache.get(scheme);
    if (cached) return cached;
    const answer = resolveColorSpec(scheme.specVersion).getHct(scheme, this);
    if (this.hctCache.size > 4) {
      this.hctCache.clear();
    }
    this.hctCache.set(scheme, answer);
    return answer;
  }

  getTone(scheme: DynamicScheme): number {
    return resolveColorSpec(scheme.specVersion).getTone(scheme, this);
  }

  extendSpecVersion(specVersion: SpecVersion, extendedColor: DynamicColor): DynamicColor {
    if (this.name !== extendedColor.name) {
      throw new Error(
        `Attempting to extend color ${this.name} with color ${extendedColor.name} for ${specVersion}.`,
      );
    }
    if (this.isBackground !== extendedColor.isBackground) {
      throw new Error(
        `Attempting to extend color ${this.name} with mismatched isBackground for ${specVersion}.`,
      );
    }
    const targetRank = specVersionRank(specVersion);
    return this.copy({
      palette: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.palette
          : this.palette)(scheme),
      tone: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank ? extendedColor.tone : this.tone)(scheme),
      chromaMultiplier: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.chromaMultiplier
          : this.chromaMultiplier)?.(scheme) ?? 1.0,
      background: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.background
          : this.background)?.(scheme) ?? null,
      secondBackground: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.secondBackground
          : this.secondBackground)?.(scheme) ?? null,
      contrastCurve: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.contrastCurve
          : this.contrastCurve)?.(scheme) ?? null,
      toneDeltaPair: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.toneDeltaPair
          : this.toneDeltaPair)?.(scheme) ?? null,
      opacity: (scheme) =>
        (specVersionRank(scheme.specVersion) >= targetRank
          ? extendedColor.opacity
          : this.opacity)?.(scheme) ?? null,
    });
  }

  static foregroundTone(bgTone: number, ratio: number): number {
    const lighterTone = McuContrast.lighterUnsafe(bgTone, ratio);
    const darkerTone = McuContrast.darkerUnsafe(bgTone, ratio);
    const lighterRatio = McuContrast.ratioOfTones(lighterTone, bgTone);
    const darkerRatio = McuContrast.ratioOfTones(darkerTone, bgTone);
    const preferLighter = DynamicColor.tonePrefersLightForeground(bgTone);
    if (preferLighter) {
      const negligibleDifference =
        Math.abs(lighterRatio - darkerRatio) < 0.1 && lighterRatio < ratio && darkerRatio < ratio;
      return lighterRatio >= ratio || lighterRatio >= darkerRatio || negligibleDifference
        ? lighterTone
        : darkerTone;
    }
    return darkerRatio >= ratio || darkerRatio >= lighterRatio ? darkerTone : lighterTone;
  }

  static enableLightForeground(tone: number): number {
    return DynamicColor.tonePrefersLightForeground(tone) && !DynamicColor.toneAllowsLightForeground(tone)
      ? 49.0
      : tone;
  }

  static tonePrefersLightForeground(tone: number): boolean {
    return Math.round(tone) < 60;
  }

  static toneAllowsLightForeground(tone: number): boolean {
    return Math.round(tone) <= 49;
  }

  static getInitialToneFromBackground(
    background: ((scheme: DynamicScheme) => DynamicColor | null) | null,
  ): (scheme: DynamicScheme) => number {
    if (!background) return () => 50.0;
    return (scheme) => background(scheme)?.getTone(scheme) ?? 50.0;
  }
}

export interface DynamicSchemeParams {
  readonly sourceColorHctList: readonly Hct[];
  readonly variant: McuVariant;
  readonly isDark: boolean;
  readonly contrastLevel: number;
  readonly platform?: Platform;
  readonly specVersion?: SpecVersion;
  readonly primaryPalette: McuTonalPalette;
  readonly secondaryPalette: McuTonalPalette;
  readonly tertiaryPalette: McuTonalPalette;
  readonly neutralPalette: McuTonalPalette;
  readonly neutralVariantPalette: McuTonalPalette;
  readonly errorPalette: McuTonalPalette;
}

function maybeFallbackSpecVersion(specVersion: SpecVersion, variant: McuVariant): SpecVersion {
  if (variant === "CMF") return specVersion;
  if (
    variant === "EXPRESSIVE" ||
    variant === "VIBRANT" ||
    variant === "TONAL_SPOT" ||
    variant === "NEUTRAL"
  ) {
    return specVersion === "SPEC_2026" ? "SPEC_2025" : specVersion;
  }
  return "SPEC_2021";
}

/** 与 Android `DynamicScheme.kt` 1:1 等价的动态方案容器。 */
export class DynamicScheme {
  static readonly DEFAULT_SPEC_VERSION: SpecVersion = "SPEC_2021";
  static readonly DEFAULT_PLATFORM: Platform = "PHONE";

  readonly sourceColorHctList: readonly Hct[];
  readonly sourceColorHct: Hct;
  readonly sourceColorArgb: number;
  readonly variant: McuVariant;
  readonly isDark: boolean;
  readonly contrastLevel: number;
  readonly platform: Platform;
  readonly specVersion: SpecVersion;
  readonly primaryPalette: McuTonalPalette;
  readonly secondaryPalette: McuTonalPalette;
  readonly tertiaryPalette: McuTonalPalette;
  readonly neutralPalette: McuTonalPalette;
  readonly neutralVariantPalette: McuTonalPalette;
  readonly errorPalette: McuTonalPalette;

  constructor(params: DynamicSchemeParams) {
    if (params.sourceColorHctList.length === 0) {
      throw new Error("sourceColorHctList cannot be empty");
    }
    this.sourceColorHctList = params.sourceColorHctList;
    this.sourceColorHct = params.sourceColorHctList[0];
    this.sourceColorArgb = this.sourceColorHct.toInt() >>> 0;
    this.variant = params.variant;
    this.isDark = params.isDark;
    this.contrastLevel = params.contrastLevel;
    this.platform = params.platform ?? DynamicScheme.DEFAULT_PLATFORM;
    this.specVersion = maybeFallbackSpecVersion(
      params.specVersion ?? DynamicScheme.DEFAULT_SPEC_VERSION,
      params.variant,
    );
    this.primaryPalette = params.primaryPalette;
    this.secondaryPalette = params.secondaryPalette;
    this.tertiaryPalette = params.tertiaryPalette;
    this.neutralPalette = params.neutralPalette;
    this.neutralVariantPalette = params.neutralVariantPalette;
    this.errorPalette = params.errorPalette;
  }

  static from(other: DynamicScheme, isDark: boolean, contrastLevel = other.contrastLevel): DynamicScheme {
    return new DynamicScheme({
      sourceColorHctList: other.sourceColorHctList,
      variant: other.variant,
      isDark,
      contrastLevel,
      platform: other.platform,
      specVersion: other.specVersion,
      primaryPalette: other.primaryPalette,
      secondaryPalette: other.secondaryPalette,
      tertiaryPalette: other.tertiaryPalette,
      neutralPalette: other.neutralPalette,
      neutralVariantPalette: other.neutralVariantPalette,
      errorPalette: other.errorPalette,
    });
  }

  static getPiecewiseValue(
    sourceColorHct: Hct,
    hueBreakpoints: readonly number[],
    hues: readonly number[],
  ): number {
    const size = Math.min(hueBreakpoints.length - 1, hues.length);
    const sourceHue = sourceColorHct.hue;
    for (let i = 0; i < size; i++) {
      if (sourceHue >= hueBreakpoints[i] && sourceHue < hueBreakpoints[i + 1]) {
        return sanitizeDegreesDouble(hues[i]);
      }
    }
    return sourceHue;
  }

  static getRotatedHue(
    sourceColorHct: Hct,
    hueBreakpoints: readonly number[],
    rotations: readonly number[],
  ): number {
    let rotation = DynamicScheme.getPiecewiseValue(sourceColorHct, hueBreakpoints, rotations);
    if (Math.min(hueBreakpoints.length - 1, rotations.length) <= 0) {
      rotation = 0.0;
    }
    return sanitizeDegreesDouble(sourceColorHct.hue + rotation);
  }

  getHct(dynamicColor: DynamicColor): Hct {
    return dynamicColor.getHct(this);
  }

  getArgb(dynamicColor: DynamicColor): number {
    return dynamicColor.getArgb(this);
  }
}
