import type { Hct } from "@material/material-color-utilities";
import {
  getContrastCurve2025,
  getErrorPalette2025,
  getHct2025,
  getNeutralPalette2025,
  getNeutralVariantPalette2025,
  getPrimaryPalette2025,
  getSecondaryPalette2025,
  getTertiaryPalette2025,
  getTone2025,
  tMaxC,
  tMinC,
} from "./colorSpec2025Palettes";
import { ColorSpec2025Surfaces } from "./colorSpec2025Surfaces";
import { isCyanHue, isYellowHue, type McuTonalPalette } from "./contrast";
import { DynamicColor, DynamicScheme } from "./dynamicColor";
import { makeToneDeltaPair, type McuVariant, type Platform } from "./types";

/** 与 Android `ColorSpec2025.kt` 1:1 数学等价的 2025 规范实现。 */
export class ColorSpec2025 extends ColorSpec2025Surfaces {
  override get primary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "primary",
      palette: (s) => s.primaryPalette,
      tone: (s) => {
        if (s.variant === "NEUTRAL") {
          return s.platform === "PHONE" ? (s.isDark ? 80.0 : 40.0) : 90.0;
        }
        if (s.variant === "TONAL_SPOT") {
          return s.platform === "PHONE"
            ? s.isDark ? 80.0 : tMaxC(s.primaryPalette)
            : tMaxC(s.primaryPalette, 0.0, 90.0);
        }
        if (s.variant === "EXPRESSIVE") {
          return s.platform === "PHONE"
            ? tMaxC(
                s.primaryPalette,
                0.0,
                s.isDark
                  ? isCyanHue(s.primaryPalette.hue) ? 88.0 : 98.0
                  : isYellowHue(s.primaryPalette.hue) ? 25.0 : 98.0,
              )
            : tMaxC(s.primaryPalette);
        }
        return s.platform === "PHONE"
          ? tMaxC(s.primaryPalette, 0.0, isCyanHue(s.primaryPalette.hue) ? 88.0 : 98.0)
          : tMaxC(s.primaryPalette);
      },
      isBackground: true,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(4.5) : getContrastCurve2025(7.0)),
      toneDeltaPair: (s) =>
        s.platform === "PHONE"
          ? makeToneDeltaPair(this.primaryContainer, this.primary, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
          : null,
    });
    return super.primary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get primaryDim(): DynamicColor {
    return new DynamicColor({
      name: "primary_dim",
      palette: (s) => s.primaryPalette,
      tone: (s) => {
        if (s.variant === "NEUTRAL") return 85.0;
        if (s.variant === "TONAL_SPOT") return tMaxC(s.primaryPalette, 0.0, 90.0);
        return tMaxC(s.primaryPalette);
      },
      isBackground: true,
      background: () => this.surfaceContainerHigh,
      contrastCurve: () => getContrastCurve2025(4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.primaryDim, this.primary, 5.0, "DARKER", true, "FARTHER"),
    });
  }

  override get onPrimary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_primary",
      palette: (s) => s.primaryPalette,
      background: (s) => (s.platform === "PHONE" ? this.primary : this.primaryDim),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onPrimary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get primaryContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "primary_container",
      palette: (s) => s.primaryPalette,
      tone: (s) => {
        if (s.platform === "WATCH") return 30.0;
        if (s.variant === "NEUTRAL") return s.isDark ? 30.0 : 90.0;
        if (s.variant === "TONAL_SPOT") {
          return s.isDark ? tMinC(s.primaryPalette, 35.0, 93.0) : tMaxC(s.primaryPalette, 0.0, 90.0);
        }
        if (s.variant === "EXPRESSIVE") {
          return s.isDark
            ? tMinC(s.primaryPalette, 30.0, 93.0)
            : tMaxC(s.primaryPalette, 78.0, isCyanHue(s.primaryPalette.hue) ? 88.0 : 90.0);
        }
        return s.isDark
          ? tMinC(s.primaryPalette, 66.0, 93.0)
          : tMaxC(s.primaryPalette, 66.0, isCyanHue(s.primaryPalette.hue) ? 88.0 : 93.0);
      },
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      toneDeltaPair: (s) =>
        s.platform === "WATCH"
          ? makeToneDeltaPair(this.primaryContainer, this.primaryDim, 10.0, "DARKER", true, "FARTHER")
          : null,
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.primaryContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onPrimaryContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_primary_container",
      palette: (s) => s.primaryPalette,
      background: () => this.primaryContainer,
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onPrimaryContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get inversePrimary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "inverse_primary",
      palette: (s) => s.primaryPalette,
      tone: (s) => tMaxC(s.primaryPalette),
      background: () => this.inverseSurface,
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.inversePrimary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get secondary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "secondary",
      palette: (s) => s.secondaryPalette,
      tone: (s) => {
        if (s.platform === "WATCH") {
          return s.variant === "NEUTRAL" ? 90.0 : tMaxC(s.secondaryPalette, 0.0, 90.0);
        }
        if (s.variant === "NEUTRAL") {
          return s.isDark ? tMinC(s.secondaryPalette, 0.0, 98.0) : tMaxC(s.secondaryPalette);
        }
        if (s.variant === "VIBRANT") {
          return tMaxC(s.secondaryPalette, 0.0, s.isDark ? 90.0 : 98.0);
        }
        return s.isDark ? 80.0 : tMaxC(s.secondaryPalette);
      },
      isBackground: true,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(4.5) : getContrastCurve2025(7.0)),
      toneDeltaPair: (s) =>
        s.platform === "PHONE"
          ? makeToneDeltaPair(this.secondaryContainer, this.secondary, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
          : null,
    });
    return super.secondary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get secondaryDim(): DynamicColor {
    return new DynamicColor({
      name: "secondary_dim",
      palette: (s) => s.secondaryPalette,
      tone: (s) => (s.variant === "NEUTRAL" ? 85.0 : tMaxC(s.secondaryPalette, 0.0, 90.0)),
      isBackground: true,
      background: () => this.surfaceContainerHigh,
      contrastCurve: () => getContrastCurve2025(4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.secondaryDim, this.secondary, 5.0, "DARKER", true, "FARTHER"),
    });
  }

  override get onSecondary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_secondary",
      palette: (s) => s.secondaryPalette,
      background: (s) => (s.platform === "PHONE" ? this.secondary : this.secondaryDim),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onSecondary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get secondaryContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "secondary_container",
      palette: (s) => s.secondaryPalette,
      tone: (s) => {
        if (s.platform === "WATCH") return 30.0;
        if (s.variant === "VIBRANT") {
          return s.isDark ? tMinC(s.secondaryPalette, 30.0, 40.0) : tMaxC(s.secondaryPalette, 84.0, 90.0);
        }
        if (s.variant === "EXPRESSIVE") {
          return s.isDark ? 15.0 : tMaxC(s.secondaryPalette, 90.0, 95.0);
        }
        return s.isDark ? 25.0 : 90.0;
      },
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      toneDeltaPair: (s) =>
        s.platform === "WATCH"
          ? makeToneDeltaPair(this.secondaryContainer, this.secondaryDim, 10.0, "DARKER", true, "FARTHER")
          : null,
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.secondaryContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onSecondaryContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_secondary_container",
      palette: (s) => s.secondaryPalette,
      background: () => this.secondaryContainer,
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onSecondaryContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get tertiary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "tertiary",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => {
        if (s.platform === "WATCH") {
          return s.variant === "TONAL_SPOT" ? tMaxC(s.tertiaryPalette, 0.0, 90.0) : tMaxC(s.tertiaryPalette);
        }
        if (s.variant === "EXPRESSIVE" || s.variant === "VIBRANT") {
          return tMaxC(
            s.tertiaryPalette,
            0.0,
            isCyanHue(s.tertiaryPalette.hue) ? 88.0 : s.isDark ? 98.0 : 100.0,
          );
        }
        return s.isDark ? tMaxC(s.tertiaryPalette, 0.0, 98.0) : tMaxC(s.tertiaryPalette);
      },
      isBackground: true,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(4.5) : getContrastCurve2025(7.0)),
      toneDeltaPair: (s) =>
        s.platform === "PHONE"
          ? makeToneDeltaPair(this.tertiaryContainer, this.tertiary, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
          : null,
    });
    return super.tertiary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get tertiaryDim(): DynamicColor {
    return new DynamicColor({
      name: "tertiary_dim",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => (s.variant === "TONAL_SPOT" ? tMaxC(s.tertiaryPalette, 0.0, 90.0) : tMaxC(s.tertiaryPalette)),
      isBackground: true,
      background: () => this.surfaceContainerHigh,
      contrastCurve: () => getContrastCurve2025(4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.tertiaryDim, this.tertiary, 5.0, "DARKER", true, "FARTHER"),
    });
  }

  override get onTertiary(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_tertiary",
      palette: (s) => s.tertiaryPalette,
      background: (s) => (s.platform === "PHONE" ? this.tertiary : this.tertiaryDim),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onTertiary.extendSpecVersion("SPEC_2025", color2025);
  }

  override get tertiaryContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "tertiary_container",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => {
        if (s.platform === "WATCH") {
          return s.variant === "TONAL_SPOT" ? tMaxC(s.tertiaryPalette, 0.0, 90.0) : tMaxC(s.tertiaryPalette);
        }
        if (s.variant === "NEUTRAL") {
          return s.isDark ? tMaxC(s.tertiaryPalette, 0.0, 93.0) : tMaxC(s.tertiaryPalette, 0.0, 96.0);
        }
        if (s.variant === "TONAL_SPOT") {
          return tMaxC(s.tertiaryPalette, 0.0, s.isDark ? 93.0 : 100.0);
        }
        if (s.variant === "EXPRESSIVE") {
          return tMaxC(
            s.tertiaryPalette,
            75.0,
            isCyanHue(s.tertiaryPalette.hue) ? 88.0 : s.isDark ? 93.0 : 100.0,
          );
        }
        return s.isDark ? tMaxC(s.tertiaryPalette, 0.0, 93.0) : tMaxC(s.tertiaryPalette, 72.0, 100.0);
      },
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      toneDeltaPair: (s) =>
        s.platform === "WATCH"
          ? makeToneDeltaPair(this.tertiaryContainer, this.tertiaryDim, 10.0, "DARKER", true, "FARTHER")
          : null,
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.tertiaryContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onTertiaryContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_tertiary_container",
      palette: (s) => s.tertiaryPalette,
      background: () => this.tertiaryContainer,
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onTertiaryContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get error(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "error",
      palette: (s) => s.errorPalette,
      tone: (s) =>
        s.platform === "PHONE"
          ? s.isDark ? tMinC(s.errorPalette, 0.0, 98.0) : tMaxC(s.errorPalette)
          : tMinC(s.errorPalette),
      isBackground: true,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(4.5) : getContrastCurve2025(7.0)),
      toneDeltaPair: (s) =>
        s.platform === "PHONE"
          ? makeToneDeltaPair(this.errorContainer, this.error, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
          : null,
    });
    return super.error.extendSpecVersion("SPEC_2025", color2025);
  }

  override get errorDim(): DynamicColor {
    return new DynamicColor({
      name: "error_dim",
      palette: (s) => s.errorPalette,
      tone: (s) => tMinC(s.errorPalette),
      isBackground: true,
      background: () => this.surfaceContainerHigh,
      contrastCurve: () => getContrastCurve2025(4.5),
      toneDeltaPair: () => makeToneDeltaPair(this.errorDim, this.error, 5.0, "DARKER", true, "FARTHER"),
    });
  }

  override get onError(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_error",
      palette: (s) => s.errorPalette,
      background: (s) => (s.platform === "PHONE" ? this.error : this.errorDim),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(6.0) : getContrastCurve2025(7.0)),
    });
    return super.onError.extendSpecVersion("SPEC_2025", color2025);
  }

  override get errorContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "error_container",
      palette: (s) => s.errorPalette,
      tone: (s) =>
        s.platform === "WATCH"
          ? 30.0
          : s.isDark ? tMinC(s.errorPalette, 30.0, 93.0) : tMaxC(s.errorPalette, 0.0, 90.0),
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      toneDeltaPair: (s) =>
        s.platform === "WATCH"
          ? makeToneDeltaPair(this.errorContainer, this.errorDim, 10.0, "DARKER", true, "FARTHER")
          : null,
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.errorContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onErrorContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_error_container",
      palette: (s) => s.errorPalette,
      background: () => this.errorContainer,
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(4.5) : getContrastCurve2025(7.0)),
    });
    return super.onErrorContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get primaryFixed(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "primary_fixed",
      palette: (s) => s.primaryPalette,
      tone: (s) => this.primaryContainer.getTone(DynamicScheme.from(s, false, 0.0)),
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.primaryFixed.extendSpecVersion("SPEC_2025", color2025);
  }

  override get primaryFixedDim(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "primary_fixed_dim",
      palette: (s) => s.primaryPalette,
      tone: (s) => this.primaryFixed.getTone(s),
      isBackground: true,
      toneDeltaPair: () => makeToneDeltaPair(this.primaryFixedDim, this.primaryFixed, 5.0, "DARKER", true, "EXACT"),
    });
    return super.primaryFixedDim.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onPrimaryFixed(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_primary_fixed",
      palette: (s) => s.primaryPalette,
      background: () => this.primaryFixedDim,
      contrastCurve: () => getContrastCurve2025(7.0),
    });
    return super.onPrimaryFixed.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onPrimaryFixedVariant(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_primary_fixed_variant",
      palette: (s) => s.primaryPalette,
      background: () => this.primaryFixedDim,
      contrastCurve: () => getContrastCurve2025(4.5),
    });
    return super.onPrimaryFixedVariant.extendSpecVersion("SPEC_2025", color2025);
  }

  override get secondaryFixed(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "secondary_fixed",
      palette: (s) => s.secondaryPalette,
      tone: (s) => this.secondaryContainer.getTone(DynamicScheme.from(s, false, 0.0)),
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.secondaryFixed.extendSpecVersion("SPEC_2025", color2025);
  }

  override get secondaryFixedDim(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "secondary_fixed_dim",
      palette: (s) => s.secondaryPalette,
      tone: (s) => this.secondaryFixed.getTone(s),
      isBackground: true,
      toneDeltaPair: () =>
        makeToneDeltaPair(this.secondaryFixedDim, this.secondaryFixed, 5.0, "DARKER", true, "EXACT"),
    });
    return super.secondaryFixedDim.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onSecondaryFixed(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_secondary_fixed",
      palette: (s) => s.secondaryPalette,
      background: () => this.secondaryFixedDim,
      contrastCurve: () => getContrastCurve2025(7.0),
    });
    return super.onSecondaryFixed.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onSecondaryFixedVariant(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_secondary_fixed_variant",
      palette: (s) => s.secondaryPalette,
      background: () => this.secondaryFixedDim,
      contrastCurve: () => getContrastCurve2025(4.5),
    });
    return super.onSecondaryFixedVariant.extendSpecVersion("SPEC_2025", color2025);
  }

  override get tertiaryFixed(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "tertiary_fixed",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => this.tertiaryContainer.getTone(DynamicScheme.from(s, false, 0.0)),
      isBackground: true,
      background: (s) => (s.platform === "PHONE" ? (s.isDark ? this.surfaceBright : this.surfaceDim) : null),
      contrastCurve: (s) => (s.platform === "PHONE" && s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
    });
    return super.tertiaryFixed.extendSpecVersion("SPEC_2025", color2025);
  }

  override get tertiaryFixedDim(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "tertiary_fixed_dim",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => this.tertiaryFixed.getTone(s),
      isBackground: true,
      toneDeltaPair: () =>
        makeToneDeltaPair(this.tertiaryFixedDim, this.tertiaryFixed, 5.0, "DARKER", true, "EXACT"),
    });
    return super.tertiaryFixedDim.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onTertiaryFixed(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_tertiary_fixed",
      palette: (s) => s.tertiaryPalette,
      background: () => this.tertiaryFixedDim,
      contrastCurve: () => getContrastCurve2025(7.0),
    });
    return super.onTertiaryFixed.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onTertiaryFixedVariant(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_tertiary_fixed_variant",
      palette: (s) => s.tertiaryPalette,
      background: () => this.tertiaryFixedDim,
      contrastCurve: () => getContrastCurve2025(4.5),
    });
    return super.onTertiaryFixedVariant.extendSpecVersion("SPEC_2025", color2025);
  }

  override getHct(scheme: DynamicScheme, color: DynamicColor): Hct {
    return getHct2025(scheme, color, (s, c) => this.getTone(s, c));
  }

  override getTone(scheme: DynamicScheme, color: DynamicColor): number {
    return getTone2025(scheme, color);
  }

  override getPrimaryPalette(v: McuVariant, hct: Hct, isDark: boolean, p: Platform, c: number): McuTonalPalette {
    return getPrimaryPalette2025(v, hct, isDark, p) ?? super.getPrimaryPalette(v, hct, isDark, p, c);
  }

  override getSecondaryPalette(v: McuVariant, hct: Hct, isDark: boolean, p: Platform, c: number): McuTonalPalette {
    return getSecondaryPalette2025(v, hct, isDark, p) ?? super.getSecondaryPalette(v, hct, isDark, p, c);
  }

  override getTertiaryPalette(v: McuVariant, hct: Hct, isDark: boolean, p: Platform, c: number): McuTonalPalette {
    return getTertiaryPalette2025(v, hct, p) ?? super.getTertiaryPalette(v, hct, isDark, p, c);
  }

  override getNeutralPalette(v: McuVariant, hct: Hct, isDark: boolean, p: Platform, c: number): McuTonalPalette {
    return getNeutralPalette2025(v, hct, isDark, p) ?? super.getNeutralPalette(v, hct, isDark, p, c);
  }

  override getNeutralVariantPalette(v: McuVariant, hct: Hct, isDark: boolean, p: Platform, c: number): McuTonalPalette {
    return getNeutralVariantPalette2025(v, hct, isDark, p) ?? super.getNeutralVariantPalette(v, hct, isDark, p, c);
  }

  override getErrorPalette(v: McuVariant, hct: Hct, isDark: boolean, p: Platform, c: number): McuTonalPalette {
    return getErrorPalette2025(v, hct, p) ?? super.getErrorPalette(v, hct, isDark, p, c);
  }
}
