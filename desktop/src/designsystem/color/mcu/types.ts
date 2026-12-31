import { lerp, type Hct } from "@material/material-color-utilities";
import type { McuTonalPalette } from "./contrast";
import type { DynamicColor, DynamicScheme } from "./dynamicColor";

export type SpecVersion = "SPEC_2021" | "SPEC_2025" | "SPEC_2026";

export function specVersionRank(v: SpecVersion): number {
  switch (v) {
    case "SPEC_2021":
      return 0;
    case "SPEC_2025":
      return 1;
    case "SPEC_2026":
      return 2;
  }
}

export type McuVariant =
  | "MONOCHROME"
  | "NEUTRAL"
  | "TONAL_SPOT"
  | "VIBRANT"
  | "EXPRESSIVE"
  | "FIDELITY"
  | "CONTENT"
  | "RAINBOW"
  | "FRUIT_SALAD"
  | "CMF";

export type Platform = "PHONE" | "WATCH";

export type DeltaConstraint = "EXACT" | "NEARER" | "FARTHER";

export type TonePolarity = "DARKER" | "LIGHTER" | "RELATIVE_DARKER" | "RELATIVE_LIGHTER";

/** 对比度曲线：4 个档位分别对应 contrastLevel = -1 / 0 / 0.5 / 1，中间线性插值。 */
export class ContrastCurve {
  constructor(
    readonly low: number,
    readonly normal: number,
    readonly medium: number,
    readonly high: number,
  ) {}

  get(contrastLevel: number): number {
    if (contrastLevel <= -1.0) return this.low;
    if (contrastLevel < 0.0) return lerp(this.low, this.normal, contrastLevel + 1.0);
    if (contrastLevel < 0.5) return lerp(this.normal, this.medium, contrastLevel / 0.5);
    if (contrastLevel < 1.0) return lerp(this.medium, this.high, (contrastLevel - 0.5) / 0.5);
    return this.high;
  }
}

export interface ToneDeltaPair {
  readonly roleA: DynamicColor;
  readonly roleB: DynamicColor;
  readonly delta: number;
  readonly polarity: TonePolarity;
  readonly stayTogether: boolean;
  readonly constraint: DeltaConstraint;
}

export function makeToneDeltaPair(
  roleA: DynamicColor,
  roleB: DynamicColor,
  delta: number,
  polarity: TonePolarity,
  stayTogether = true,
  constraint: DeltaConstraint = "EXACT",
): ToneDeltaPair {
  return { roleA, roleB, delta, polarity, stayTogether, constraint };
}

export interface ColorSpec {
  readonly primaryPaletteKeyColor: DynamicColor;
  readonly secondaryPaletteKeyColor: DynamicColor;
  readonly tertiaryPaletteKeyColor: DynamicColor;
  readonly neutralPaletteKeyColor: DynamicColor;
  readonly neutralVariantPaletteKeyColor: DynamicColor;
  readonly errorPaletteKeyColor: DynamicColor;

  readonly background: DynamicColor;
  readonly onBackground: DynamicColor;
  readonly surface: DynamicColor;
  readonly surfaceDim: DynamicColor;
  readonly surfaceBright: DynamicColor;
  readonly surfaceContainerLowest: DynamicColor;
  readonly surfaceContainerLow: DynamicColor;
  readonly surfaceContainer: DynamicColor;
  readonly surfaceContainerHigh: DynamicColor;
  readonly surfaceContainerHighest: DynamicColor;
  readonly onSurface: DynamicColor;
  readonly surfaceVariant: DynamicColor;
  readonly onSurfaceVariant: DynamicColor;
  readonly inverseSurface: DynamicColor;
  readonly inverseOnSurface: DynamicColor;
  readonly outline: DynamicColor;
  readonly outlineVariant: DynamicColor;
  readonly shadow: DynamicColor;
  readonly scrim: DynamicColor;
  readonly surfaceTint: DynamicColor;

  readonly primary: DynamicColor;
  readonly primaryDim: DynamicColor | null;
  readonly onPrimary: DynamicColor;
  readonly primaryContainer: DynamicColor;
  readonly onPrimaryContainer: DynamicColor;
  readonly inversePrimary: DynamicColor;

  readonly secondary: DynamicColor;
  readonly secondaryDim: DynamicColor | null;
  readonly onSecondary: DynamicColor;
  readonly secondaryContainer: DynamicColor;
  readonly onSecondaryContainer: DynamicColor;

  readonly tertiary: DynamicColor;
  readonly tertiaryDim: DynamicColor | null;
  readonly onTertiary: DynamicColor;
  readonly tertiaryContainer: DynamicColor;
  readonly onTertiaryContainer: DynamicColor;

  readonly error: DynamicColor;
  readonly errorDim: DynamicColor | null;
  readonly onError: DynamicColor;
  readonly errorContainer: DynamicColor;
  readonly onErrorContainer: DynamicColor;

  readonly primaryFixed: DynamicColor;
  readonly primaryFixedDim: DynamicColor;
  readonly onPrimaryFixed: DynamicColor;
  readonly onPrimaryFixedVariant: DynamicColor;

  readonly secondaryFixed: DynamicColor;
  readonly secondaryFixedDim: DynamicColor;
  readonly onSecondaryFixed: DynamicColor;
  readonly onSecondaryFixedVariant: DynamicColor;

  readonly tertiaryFixed: DynamicColor;
  readonly tertiaryFixedDim: DynamicColor;
  readonly onTertiaryFixed: DynamicColor;
  readonly onTertiaryFixedVariant: DynamicColor;

  highestSurface(scheme: DynamicScheme): DynamicColor;
  getHct(scheme: DynamicScheme, color: DynamicColor): Hct;
  getTone(scheme: DynamicScheme, color: DynamicColor): number;

  getPrimaryPalette(
    variant: McuVariant,
    sourceColorHct: Hct,
    isDark: boolean,
    platform: Platform,
    contrastLevel: number,
  ): McuTonalPalette;
  getSecondaryPalette(
    variant: McuVariant,
    sourceColorHct: Hct,
    isDark: boolean,
    platform: Platform,
    contrastLevel: number,
  ): McuTonalPalette;
  getTertiaryPalette(
    variant: McuVariant,
    sourceColorHct: Hct,
    isDark: boolean,
    platform: Platform,
    contrastLevel: number,
  ): McuTonalPalette;
  getNeutralPalette(
    variant: McuVariant,
    sourceColorHct: Hct,
    isDark: boolean,
    platform: Platform,
    contrastLevel: number,
  ): McuTonalPalette;
  getNeutralVariantPalette(
    variant: McuVariant,
    sourceColorHct: Hct,
    isDark: boolean,
    platform: Platform,
    contrastLevel: number,
  ): McuTonalPalette;
  getErrorPalette(
    variant: McuVariant,
    sourceColorHct: Hct,
    isDark: boolean,
    platform: Platform,
    contrastLevel: number,
  ): McuTonalPalette;
}
