import { ColorSpec2025 } from "./colorSpec2025";
import { getContrastCurve2025, tMaxC, tMinC } from "./colorSpec2025Palettes";
import { coerceIn } from "./contrast";
import { DynamicColor, DynamicScheme } from "./dynamicColor";
import { makeToneDeltaPair } from "./types";

/** 与 Android `ColorSpec2026.kt` 1:1 数学等价的 2026 CMF 规范实现。 */
export class ColorSpec2026 extends ColorSpec2025 {
  override get surface(): DynamicColor {
    return super.surface.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 4.0 : 98.0) : 0.0),
        isBackground: true,
      }),
    );
  }

  override get surfaceDim(): DynamicColor {
    return super.surfaceDim.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_dim",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 4.0 : 87.0) : 0.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? (s.isDark ? 1.0 : 1.7) : 0.0),
      }),
    );
  }

  override get surfaceBright(): DynamicColor {
    return super.surfaceBright.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_bright",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 18.0 : 98.0) : 0.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? (s.isDark ? 1.7 : 1.0) : 0.0),
      }),
    );
  }

  override get surfaceContainerLowest(): DynamicColor {
    return super.surfaceContainerLowest.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_container_lowest",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 0.0 : 100.0) : 0.0),
        isBackground: true,
      }),
    );
  }

  override get surfaceContainerLow(): DynamicColor {
    return super.surfaceContainerLow.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_container_low",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 6.0 : 96.0) : 0.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.25 : 0.0),
      }),
    );
  }

  override get surfaceContainer(): DynamicColor {
    return super.surfaceContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_container",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 9.0 : 94.0) : 0.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.4 : 0.0),
      }),
    );
  }

  override get surfaceContainerHigh(): DynamicColor {
    return super.surfaceContainerHigh.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_container_high",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 12.0 : 92.0) : 0.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.5 : 0.0),
      }),
    );
  }

  override get surfaceContainerHighest(): DynamicColor {
    return super.surfaceContainerHighest.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "surface_container_highest",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.variant === "CMF" ? (s.isDark ? 15.0 : 90.0) : 0.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.7 : 0.0),
      }),
    );
  }

  override get onSurface(): DynamicColor {
    return super.onSurface.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_surface",
        palette: (s) => s.neutralPalette,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.7 : 0.0),
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => getContrastCurve2025(s.isDark ? 11.0 : 9.0),
      }),
    );
  }

  override get onSurfaceVariant(): DynamicColor {
    return super.onSurfaceVariant.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_surface_variant",
        palette: (s) => s.neutralPalette,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.7 : 0.0),
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => getContrastCurve2025(s.isDark ? 6.0 : 4.5),
      }),
    );
  }

  override get outline(): DynamicColor {
    return super.outline.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "outline",
        palette: (s) => s.neutralPalette,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.7 : 0.0),
        background: (s) => this.highestSurface(s),
        contrastCurve: () => getContrastCurve2025(3.0),
      }),
    );
  }

  override get outlineVariant(): DynamicColor {
    return super.outlineVariant.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "outline_variant",
        palette: (s) => s.neutralPalette,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.7 : 0.0),
        background: (s) => this.highestSurface(s),
        contrastCurve: () => getContrastCurve2025(1.5),
      }),
    );
  }

  override get inverseSurface(): DynamicColor {
    return super.inverseSurface.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "inverse_surface",
        palette: (s) => s.neutralPalette,
        tone: (s) => (s.isDark ? 98.0 : 4.0),
        isBackground: true,
        chromaMultiplier: (s) => (s.variant === "CMF" ? 1.7 : 0.0),
      }),
    );
  }

  override get inverseOnSurface(): DynamicColor {
    return super.inverseOnSurface.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "inverse_on_surface",
        palette: (s) => s.neutralPalette,
        background: () => this.inverseSurface,
        contrastCurve: () => getContrastCurve2025(7.0),
      }),
    );
  }

  override get primary(): DynamicColor {
    return super.primary.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "primary",
        palette: (s) => s.primaryPalette,
        tone: (s) =>
          s.sourceColorHct.chroma <= 12 ? (s.isDark ? 80.0 : 40.0) : s.sourceColorHct.tone,
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: () => getContrastCurve2025(4.5),
        toneDeltaPair: (s) =>
          s.platform === "PHONE"
            ? makeToneDeltaPair(this.primaryContainer, this.primary, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
            : null,
      }),
    );
  }

  override get primaryDim(): DynamicColor {
    return super.primaryDim.extendSpecVersion("SPEC_2026", this.primary.copy({ name: "primary_dim" }));
  }

  override get onPrimary(): DynamicColor {
    return super.onPrimary.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_primary",
        palette: (s) => s.primaryPalette,
        background: () => this.primary,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get primaryContainer(): DynamicColor {
    return super.primaryContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "primary_container",
        palette: (s) => s.primaryPalette,
        tone: (s) =>
          !s.isDark && s.sourceColorHct.chroma <= 12
            ? 90.0
            : s.sourceColorHct.tone > 55
              ? coerceIn(s.sourceColorHct.tone, 61.0, 90.0)
              : coerceIn(s.sourceColorHct.tone, 30.0, 49.0),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onPrimaryContainer(): DynamicColor {
    return super.onPrimaryContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_primary_container",
        palette: (s) => s.primaryPalette,
        background: () => this.primaryContainer,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get primaryFixed(): DynamicColor {
    return super.primaryFixed.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "primary_fixed",
        palette: (s) => s.primaryPalette,
        tone: (s) => this.primaryContainer.getTone(DynamicScheme.from(s, false, 0.0)),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get primaryFixedDim(): DynamicColor {
    return super.primaryFixedDim.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "primary_fixed_dim",
        palette: (s) => s.primaryPalette,
        tone: (s) => this.primaryFixed.getTone(s),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        toneDeltaPair: () => makeToneDeltaPair(this.primaryFixedDim, this.primaryFixed, 5.0, "DARKER", true, "EXACT"),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onPrimaryFixed(): DynamicColor {
    return super.onPrimaryFixed.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_primary_fixed",
        palette: (s) => s.primaryPalette,
        background: (s) => (this.primaryFixed.getTone(s) > 57 ? this.primaryFixedDim : this.primaryFixed),
        contrastCurve: () => getContrastCurve2025(7.0),
      }),
    );
  }

  override get onPrimaryFixedVariant(): DynamicColor {
    return super.onPrimaryFixedVariant.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_primary_fixed_variant",
        palette: (s) => s.primaryPalette,
        background: (s) => (this.primaryFixed.getTone(s) > 57 ? this.primaryFixedDim : this.primaryFixed),
        contrastCurve: () => getContrastCurve2025(4.5),
      }),
    );
  }

  override get secondary(): DynamicColor {
    return super.secondary.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "secondary",
        palette: (s) => s.secondaryPalette,
        tone: (s) => (s.isDark ? tMinC(s.secondaryPalette) : tMaxC(s.secondaryPalette)),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: () => getContrastCurve2025(4.5),
        toneDeltaPair: (s) =>
          s.platform === "PHONE"
            ? makeToneDeltaPair(this.secondaryContainer, this.secondary, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
            : null,
      }),
    );
  }

  override get secondaryDim(): DynamicColor {
    return super.secondaryDim.extendSpecVersion("SPEC_2026", this.secondary.copy({ name: "secondary_dim" }));
  }

  override get onSecondary(): DynamicColor {
    return super.onSecondary.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_secondary",
        palette: (s) => s.secondaryPalette,
        background: () => this.secondary,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get secondaryContainer(): DynamicColor {
    return super.secondaryContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "secondary_container",
        palette: (s) => s.secondaryPalette,
        tone: (s) =>
          s.isDark ? tMinC(s.secondaryPalette, 20.0, 49.0) : tMaxC(s.secondaryPalette, 61.0, 90.0),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onSecondaryContainer(): DynamicColor {
    return super.onSecondaryContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_secondary_container",
        palette: (s) => s.secondaryPalette,
        background: () => this.secondaryContainer,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get secondaryFixed(): DynamicColor {
    return super.secondaryFixed.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "secondary_fixed",
        palette: (s) => s.secondaryPalette,
        tone: (s) => this.secondaryContainer.getTone(DynamicScheme.from(s, false, 0.0)),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get secondaryFixedDim(): DynamicColor {
    return super.secondaryFixedDim.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "secondary_fixed_dim",
        palette: (s) => s.secondaryPalette,
        tone: (s) => this.secondaryFixed.getTone(s),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        toneDeltaPair: () =>
          makeToneDeltaPair(this.secondaryFixedDim, this.secondaryFixed, 5.0, "DARKER", true, "EXACT"),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onSecondaryFixed(): DynamicColor {
    return super.onSecondaryFixed.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_secondary_fixed",
        palette: (s) => s.secondaryPalette,
        background: (s) => (this.secondaryFixed.getTone(s) > 57 ? this.secondaryFixedDim : this.secondaryFixed),
        contrastCurve: () => getContrastCurve2025(7.0),
      }),
    );
  }

  override get onSecondaryFixedVariant(): DynamicColor {
    return super.onSecondaryFixedVariant.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_secondary_fixed_variant",
        palette: (s) => s.secondaryPalette,
        background: (s) => (this.secondaryFixed.getTone(s) > 57 ? this.secondaryFixedDim : this.secondaryFixed),
        contrastCurve: () => getContrastCurve2025(4.5),
      }),
    );
  }

  override get tertiary(): DynamicColor {
    return super.tertiary.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "tertiary",
        palette: (s) => s.tertiaryPalette,
        tone: (s) => (s.sourceColorHctList[1] ?? s.sourceColorHct).tone,
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: () => getContrastCurve2025(4.5),
        toneDeltaPair: (s) =>
          s.platform === "PHONE"
            ? makeToneDeltaPair(this.tertiaryContainer, this.tertiary, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
            : null,
      }),
    );
  }

  override get tertiaryDim(): DynamicColor {
    return super.tertiaryDim.extendSpecVersion("SPEC_2026", this.tertiary.copy({ name: "tertiary_dim" }));
  }

  override get onTertiary(): DynamicColor {
    return super.onTertiary.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_tertiary",
        palette: (s) => s.tertiaryPalette,
        background: () => this.tertiary,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get tertiaryContainer(): DynamicColor {
    return super.tertiaryContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "tertiary_container",
        palette: (s) => s.tertiaryPalette,
        tone: (s) => {
          const sec = s.sourceColorHctList[1] ?? s.sourceColorHct;
          return sec.tone > 55 ? coerceIn(sec.tone, 61.0, 90.0) : coerceIn(sec.tone, 20.0, 49.0);
        },
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onTertiaryContainer(): DynamicColor {
    return super.onTertiaryContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_tertiary_container",
        palette: (s) => s.tertiaryPalette,
        background: () => this.tertiaryContainer,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get tertiaryFixed(): DynamicColor {
    return super.tertiaryFixed.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "tertiary_fixed",
        palette: (s) => s.tertiaryPalette,
        tone: (s) => this.tertiaryContainer.getTone(DynamicScheme.from(s, false, 0.0)),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get tertiaryFixedDim(): DynamicColor {
    return super.tertiaryFixedDim.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "tertiary_fixed_dim",
        palette: (s) => s.tertiaryPalette,
        tone: (s) => this.tertiaryFixed.getTone(s),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        toneDeltaPair: () =>
          makeToneDeltaPair(this.tertiaryFixedDim, this.tertiaryFixed, 5.0, "DARKER", true, "EXACT"),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onTertiaryFixed(): DynamicColor {
    return super.onTertiaryFixed.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_tertiary_fixed",
        palette: (s) => s.tertiaryPalette,
        background: (s) => (this.tertiaryFixed.getTone(s) > 57 ? this.tertiaryFixedDim : this.tertiaryFixed),
        contrastCurve: () => getContrastCurve2025(7.0),
      }),
    );
  }

  override get onTertiaryFixedVariant(): DynamicColor {
    return super.onTertiaryFixedVariant.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_tertiary_fixed_variant",
        palette: (s) => s.tertiaryPalette,
        background: (s) => (this.tertiaryFixed.getTone(s) > 57 ? this.tertiaryFixedDim : this.tertiaryFixed),
        contrastCurve: () => getContrastCurve2025(4.5),
      }),
    );
  }

  override get error(): DynamicColor {
    return super.error.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "error",
        palette: (s) => s.errorPalette,
        tone: (s) => tMaxC(s.errorPalette),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: () => getContrastCurve2025(4.5),
        toneDeltaPair: (s) =>
          s.platform === "PHONE"
            ? makeToneDeltaPair(this.errorContainer, this.error, 5.0, "RELATIVE_LIGHTER", true, "FARTHER")
            : null,
      }),
    );
  }

  override get errorDim(): DynamicColor {
    return super.errorDim.extendSpecVersion("SPEC_2026", this.error.copy({ name: "error_dim" }));
  }

  override get onError(): DynamicColor {
    return super.onError.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_error",
        palette: (s) => s.errorPalette,
        background: () => this.error,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }

  override get errorContainer(): DynamicColor {
    return super.errorContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "error_container",
        palette: (s) => s.errorPalette,
        tone: (s) => (s.isDark ? tMinC(s.errorPalette) : tMaxC(s.errorPalette)),
        isBackground: true,
        background: (s) => this.highestSurface(s),
        contrastCurve: (s) => (s.contrastLevel > 0 ? getContrastCurve2025(1.5) : null),
      }),
    );
  }

  override get onErrorContainer(): DynamicColor {
    return super.onErrorContainer.extendSpecVersion(
      "SPEC_2026",
      new DynamicColor({
        name: "on_error_container",
        palette: (s) => s.errorPalette,
        background: () => this.errorContainer,
        contrastCurve: () => getContrastCurve2025(6.0),
      }),
    );
  }
}
