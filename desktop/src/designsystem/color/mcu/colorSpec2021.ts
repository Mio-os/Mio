import { DislikeAnalyzer, type Hct } from "@material/material-color-utilities";
import type { McuTonalPalette } from "./contrast";
import { DynamicColor, type DynamicScheme } from "./dynamicColor";
import {
  findDesiredChromaByTone2021,
  getErrorPalette2021,
  getNeutralPalette2021,
  getNeutralVariantPalette2021,
  getPrimaryPalette2021,
  getSecondaryPalette2021,
  getTertiaryPalette2021,
  getTone2021,
} from "./colorSpec2021Palettes";
import { ColorSpec2021Surfaces } from "./colorSpec2021Surfaces";
import {
  ContrastCurve,
  makeToneDeltaPair,
  type ColorSpec,
  type McuVariant,
  type Platform,
} from "./types";

function isFidelity(s: DynamicScheme): boolean {
  return s.variant === "FIDELITY" || s.variant === "CONTENT";
}

function isMonochrome(s: DynamicScheme): boolean {
  return s.variant === "MONOCHROME";
}

/** 与 Android `ColorSpec2021.kt` 1:1 数学等价的 2021 规范实现。 */
export class ColorSpec2021 extends ColorSpec2021Surfaces implements ColorSpec {
  get primary(): DynamicColor {
    return new DynamicColor({
      name: "primary",
      palette: (s) => s.primaryPalette,
      tone: (s) => (isMonochrome(s) ? (s.isDark ? 100.0 : 0.0) : s.isDark ? 80.0 : 40.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 7.0),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.primaryContainer, this.primary, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get primaryDim(): DynamicColor | null {
    return null;
  }

  get onPrimary(): DynamicColor {
    return new DynamicColor({
      name: "on_primary",
      palette: (s) => s.primaryPalette,
      tone: (s) => (isMonochrome(s) ? (s.isDark ? 10.0 : 90.0) : s.isDark ? 20.0 : 100.0),
      background: () => this.primary,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get primaryContainer(): DynamicColor {
    return new DynamicColor({
      name: "primary_container",
      palette: (s) => s.primaryPalette,
      tone: (s) =>
        isFidelity(s)
          ? s.sourceColorHct.tone
          : isMonochrome(s)
            ? s.isDark ? 85.0 : 25.0
            : s.isDark ? 30.0 : 90.0,
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.primaryContainer, this.primary, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get onPrimaryContainer(): DynamicColor {
    return new DynamicColor({
      name: "on_primary_container",
      palette: (s) => s.primaryPalette,
      tone: (s) =>
        isFidelity(s)
          ? DynamicColor.foregroundTone(this.primaryContainer.tone(s), 4.5)
          : isMonochrome(s)
            ? s.isDark ? 0.0 : 100.0
            : s.isDark ? 90.0 : 30.0,
      background: () => this.primaryContainer,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get inversePrimary(): DynamicColor {
    return new DynamicColor({
      name: "inverse_primary",
      palette: (s) => s.primaryPalette,
      tone: (s) => (s.isDark ? 40.0 : 80.0),
      background: () => this.inverseSurface,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 7.0),
    });
  }

  get secondary(): DynamicColor {
    return new DynamicColor({
      name: "secondary",
      palette: (s) => s.secondaryPalette,
      tone: (s) => (s.isDark ? 80.0 : 40.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 7.0),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.secondaryContainer, this.secondary, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get secondaryDim(): DynamicColor | null {
    return null;
  }

  get onSecondary(): DynamicColor {
    return new DynamicColor({
      name: "on_secondary",
      palette: (s) => s.secondaryPalette,
      tone: (s) => (isMonochrome(s) ? (s.isDark ? 10.0 : 100.0) : s.isDark ? 20.0 : 100.0),
      background: () => this.secondary,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get secondaryContainer(): DynamicColor {
    return new DynamicColor({
      name: "secondary_container",
      palette: (s) => s.secondaryPalette,
      tone: (s) => {
        const initialTone = s.isDark ? 30.0 : 90.0;
        if (isMonochrome(s)) return s.isDark ? 30.0 : 85.0;
        if (!isFidelity(s)) return initialTone;
        return findDesiredChromaByTone2021(
          s.secondaryPalette.hue,
          s.secondaryPalette.chroma,
          initialTone,
          !s.isDark,
        );
      },
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.secondaryContainer, this.secondary, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get onSecondaryContainer(): DynamicColor {
    return new DynamicColor({
      name: "on_secondary_container",
      palette: (s) => s.secondaryPalette,
      tone: (s) =>
        isMonochrome(s)
          ? s.isDark ? 90.0 : 10.0
          : !isFidelity(s)
            ? s.isDark ? 90.0 : 30.0
            : DynamicColor.foregroundTone(this.secondaryContainer.tone(s), 4.5),
      background: () => this.secondaryContainer,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get tertiary(): DynamicColor {
    return new DynamicColor({
      name: "tertiary",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (isMonochrome(s) ? (s.isDark ? 90.0 : 25.0) : s.isDark ? 80.0 : 40.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 7.0),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.tertiaryContainer, this.tertiary, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get tertiaryDim(): DynamicColor | null {
    return null;
  }

  get onTertiary(): DynamicColor {
    return new DynamicColor({
      name: "on_tertiary",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (isMonochrome(s) ? (s.isDark ? 10.0 : 90.0) : s.isDark ? 20.0 : 100.0),
      background: () => this.tertiary,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get tertiaryContainer(): DynamicColor {
    return new DynamicColor({
      name: "tertiary_container",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => {
        if (isMonochrome(s)) return s.isDark ? 60.0 : 49.0;
        if (!isFidelity(s)) return s.isDark ? 30.0 : 90.0;
        const proposedHct = s.tertiaryPalette.getHct(s.sourceColorHct.tone);
        return DislikeAnalyzer.fixIfDisliked(proposedHct).tone;
      },
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.tertiaryContainer, this.tertiary, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get onTertiaryContainer(): DynamicColor {
    return new DynamicColor({
      name: "on_tertiary_container",
      palette: (s) => s.tertiaryPalette,
      tone: (s) =>
        isMonochrome(s)
          ? s.isDark ? 0.0 : 100.0
          : !isFidelity(s)
            ? s.isDark ? 90.0 : 30.0
            : DynamicColor.foregroundTone(this.tertiaryContainer.tone(s), 4.5),
      background: () => this.tertiaryContainer,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get error(): DynamicColor {
    return new DynamicColor({
      name: "error",
      palette: (s) => s.errorPalette,
      tone: (s) => (s.isDark ? 80.0 : 40.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 7.0),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.errorContainer, this.error, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get errorDim(): DynamicColor | null {
    return null;
  }

  get onError(): DynamicColor {
    return new DynamicColor({
      name: "on_error",
      palette: (s) => s.errorPalette,
      tone: (s) => (s.isDark ? 20.0 : 100.0),
      background: () => this.error,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get errorContainer(): DynamicColor {
    return new DynamicColor({
      name: "error_container",
      palette: (s) => s.errorPalette,
      tone: (s) => (s.isDark ? 30.0 : 90.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () =>
        makeToneDeltaPair(this.errorContainer, this.error, 10.0, "RELATIVE_LIGHTER", false, "NEARER"),
    });
  }

  get onErrorContainer(): DynamicColor {
    return new DynamicColor({
      name: "on_error_container",
      palette: (s) => s.errorPalette,
      tone: (s) => (isMonochrome(s) ? (s.isDark ? 90.0 : 10.0) : s.isDark ? 90.0 : 30.0),
      background: () => this.errorContainer,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get primaryFixed(): DynamicColor {
    return new DynamicColor({
      name: "primary_fixed",
      palette: (s) => s.primaryPalette,
      tone: (s) => (isMonochrome(s) ? 40.0 : 90.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.primaryFixed, this.primaryFixedDim, 10.0, "LIGHTER", true),
    });
  }

  get primaryFixedDim(): DynamicColor {
    return new DynamicColor({
      name: "primary_fixed_dim",
      palette: (s) => s.primaryPalette,
      tone: (s) => (isMonochrome(s) ? 30.0 : 80.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.primaryFixed, this.primaryFixedDim, 10.0, "LIGHTER", true),
    });
  }

  get onPrimaryFixed(): DynamicColor {
    return new DynamicColor({
      name: "on_primary_fixed",
      palette: (s) => s.primaryPalette,
      tone: (s) => (isMonochrome(s) ? 100.0 : 10.0),
      background: () => this.primaryFixedDim,
      secondBackground: () => this.primaryFixed,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get onPrimaryFixedVariant(): DynamicColor {
    return new DynamicColor({
      name: "on_primary_fixed_variant",
      palette: (s) => s.primaryPalette,
      tone: (s) => (isMonochrome(s) ? 90.0 : 30.0),
      background: () => this.primaryFixedDim,
      secondBackground: () => this.primaryFixed,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get secondaryFixed(): DynamicColor {
    return new DynamicColor({
      name: "secondary_fixed",
      palette: (s) => s.secondaryPalette,
      tone: (s) => (isMonochrome(s) ? 80.0 : 90.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.secondaryFixed, this.secondaryFixedDim, 10.0, "LIGHTER", true),
    });
  }

  get secondaryFixedDim(): DynamicColor {
    return new DynamicColor({
      name: "secondary_fixed_dim",
      palette: (s) => s.secondaryPalette,
      tone: (s) => (isMonochrome(s) ? 70.0 : 80.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.secondaryFixed, this.secondaryFixedDim, 10.0, "LIGHTER", true),
    });
  }

  get onSecondaryFixed(): DynamicColor {
    return new DynamicColor({
      name: "on_secondary_fixed",
      palette: (s) => s.secondaryPalette,
      tone: () => 10.0,
      background: () => this.secondaryFixedDim,
      secondBackground: () => this.secondaryFixed,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get onSecondaryFixedVariant(): DynamicColor {
    return new DynamicColor({
      name: "on_secondary_fixed_variant",
      palette: (s) => s.secondaryPalette,
      tone: (s) => (isMonochrome(s) ? 25.0 : 30.0),
      background: () => this.secondaryFixedDim,
      secondBackground: () => this.secondaryFixed,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get tertiaryFixed(): DynamicColor {
    return new DynamicColor({
      name: "tertiary_fixed",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (isMonochrome(s) ? 40.0 : 90.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.tertiaryFixed, this.tertiaryFixedDim, 10.0, "LIGHTER", true),
    });
  }

  get tertiaryFixedDim(): DynamicColor {
    return new DynamicColor({
      name: "tertiary_fixed_dim",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (isMonochrome(s) ? 30.0 : 80.0),
      isBackground: true,
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.tertiaryFixed, this.tertiaryFixedDim, 10.0, "LIGHTER", true),
    });
  }

  get onTertiaryFixed(): DynamicColor {
    return new DynamicColor({
      name: "on_tertiary_fixed",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (isMonochrome(s) ? 100.0 : 10.0),
      background: () => this.tertiaryFixedDim,
      secondBackground: () => this.tertiaryFixed,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get onTertiaryFixedVariant(): DynamicColor {
    return new DynamicColor({
      name: "on_tertiary_fixed_variant",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (isMonochrome(s) ? 90.0 : 30.0),
      background: () => this.tertiaryFixedDim,
      secondBackground: () => this.tertiaryFixed,
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  getHct(scheme: DynamicScheme, color: DynamicColor): Hct {
    const tone = this.getTone(scheme, color);
    return color.palette(scheme).getHct(tone);
  }

  getTone(scheme: DynamicScheme, color: DynamicColor): number {
    return getTone2021(scheme, color);
  }

  getPrimaryPalette(v: McuVariant, hct: Hct, _d: boolean, _p: Platform, _c: number): McuTonalPalette {
    return getPrimaryPalette2021(v, hct);
  }

  getSecondaryPalette(v: McuVariant, hct: Hct, _d: boolean, _p: Platform, _c: number): McuTonalPalette {
    return getSecondaryPalette2021(v, hct);
  }

  getTertiaryPalette(v: McuVariant, hct: Hct, _d: boolean, _p: Platform, _c: number): McuTonalPalette {
    return getTertiaryPalette2021(v, hct);
  }

  getNeutralPalette(v: McuVariant, hct: Hct, _d: boolean, _p: Platform, _c: number): McuTonalPalette {
    return getNeutralPalette2021(v, hct);
  }

  getNeutralVariantPalette(v: McuVariant, hct: Hct, _d: boolean, _p: Platform, _c: number): McuTonalPalette {
    return getNeutralVariantPalette2021(v, hct);
  }

  getErrorPalette(_v: McuVariant, _hct: Hct, _d: boolean, _p: Platform, _c: number): McuTonalPalette {
    return getErrorPalette2021();
  }
}
