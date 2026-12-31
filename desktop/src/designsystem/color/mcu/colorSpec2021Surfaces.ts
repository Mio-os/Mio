import { DynamicColor, type DynamicScheme } from "./dynamicColor";
import { ContrastCurve } from "./types";

/** 2021 规范表面/中性/轮廓与调色板关键色层（基类，供 ColorSpec2021 继承以保持单文件 <= 600 行）。 */
export class ColorSpec2021Surfaces {
  get primaryPaletteKeyColor(): DynamicColor {
    return new DynamicColor({
      name: "primary_palette_key_color",
      palette: (s) => s.primaryPalette,
      tone: (s) => s.primaryPalette.keyColor.tone,
    });
  }

  get secondaryPaletteKeyColor(): DynamicColor {
    return new DynamicColor({
      name: "secondary_palette_key_color",
      palette: (s) => s.secondaryPalette,
      tone: (s) => s.secondaryPalette.keyColor.tone,
    });
  }

  get tertiaryPaletteKeyColor(): DynamicColor {
    return new DynamicColor({
      name: "tertiary_palette_key_color",
      palette: (s) => s.tertiaryPalette,
      tone: (s) => s.tertiaryPalette.keyColor.tone,
    });
  }

  get neutralPaletteKeyColor(): DynamicColor {
    return new DynamicColor({
      name: "neutral_palette_key_color",
      palette: (s) => s.neutralPalette,
      tone: (s) => s.neutralPalette.keyColor.tone,
    });
  }

  get neutralVariantPaletteKeyColor(): DynamicColor {
    return new DynamicColor({
      name: "neutral_variant_palette_key_color",
      palette: (s) => s.neutralVariantPalette,
      tone: (s) => s.neutralVariantPalette.keyColor.tone,
    });
  }

  get errorPaletteKeyColor(): DynamicColor {
    return new DynamicColor({
      name: "error_palette_key_color",
      palette: (s) => s.errorPalette,
      tone: (s) => s.errorPalette.keyColor.tone,
    });
  }

  get background(): DynamicColor {
    return new DynamicColor({
      name: "background",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 6.0 : 98.0),
      isBackground: true,
    });
  }

  get onBackground(): DynamicColor {
    return new DynamicColor({
      name: "on_background",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 90.0 : 10.0),
      background: () => this.background,
      contrastCurve: () => new ContrastCurve(3.0, 3.0, 4.5, 7.0),
    });
  }

  get surface(): DynamicColor {
    return new DynamicColor({
      name: "surface",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 6.0 : 98.0),
      isBackground: true,
    });
  }

  get surfaceDim(): DynamicColor {
    return new DynamicColor({
      name: "surface_dim",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 6.0 : new ContrastCurve(87.0, 87.0, 80.0, 75.0).get(s.contrastLevel)),
      isBackground: true,
    });
  }

  get surfaceBright(): DynamicColor {
    return new DynamicColor({
      name: "surface_bright",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? new ContrastCurve(24.0, 24.0, 29.0, 34.0).get(s.contrastLevel) : 98.0),
      isBackground: true,
    });
  }

  get surfaceContainerLowest(): DynamicColor {
    return new DynamicColor({
      name: "surface_container_lowest",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? new ContrastCurve(4.0, 4.0, 2.0, 0.0).get(s.contrastLevel) : 100.0),
      isBackground: true,
    });
  }

  get surfaceContainerLow(): DynamicColor {
    return new DynamicColor({
      name: "surface_container_low",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? new ContrastCurve(10.0, 10.0, 11.0, 12.0).get(s.contrastLevel)
          : new ContrastCurve(96.0, 96.0, 96.0, 95.0).get(s.contrastLevel),
      isBackground: true,
    });
  }

  get surfaceContainer(): DynamicColor {
    return new DynamicColor({
      name: "surface_container",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? new ContrastCurve(12.0, 12.0, 16.0, 20.0).get(s.contrastLevel)
          : new ContrastCurve(94.0, 94.0, 92.0, 90.0).get(s.contrastLevel),
      isBackground: true,
    });
  }

  get surfaceContainerHigh(): DynamicColor {
    return new DynamicColor({
      name: "surface_container_high",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? new ContrastCurve(17.0, 17.0, 21.0, 25.0).get(s.contrastLevel)
          : new ContrastCurve(92.0, 92.0, 88.0, 85.0).get(s.contrastLevel),
      isBackground: true,
    });
  }

  get surfaceContainerHighest(): DynamicColor {
    return new DynamicColor({
      name: "surface_container_highest",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? new ContrastCurve(22.0, 22.0, 26.0, 30.0).get(s.contrastLevel)
          : new ContrastCurve(90.0, 90.0, 84.0, 80.0).get(s.contrastLevel),
      isBackground: true,
    });
  }

  get onSurface(): DynamicColor {
    return new DynamicColor({
      name: "on_surface",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 90.0 : 10.0),
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get surfaceVariant(): DynamicColor {
    return new DynamicColor({
      name: "surface_variant",
      palette: (s) => s.neutralVariantPalette,
      tone: (s) => (s.isDark ? 30.0 : 90.0),
      isBackground: true,
    });
  }

  get onSurfaceVariant(): DynamicColor {
    return new DynamicColor({
      name: "on_surface_variant",
      palette: (s) => s.neutralVariantPalette,
      tone: (s) => (s.isDark ? 80.0 : 30.0),
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(3.0, 4.5, 7.0, 11.0),
    });
  }

  get inverseSurface(): DynamicColor {
    return new DynamicColor({
      name: "inverse_surface",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 90.0 : 20.0),
      isBackground: true,
    });
  }

  get inverseOnSurface(): DynamicColor {
    return new DynamicColor({
      name: "inverse_on_surface",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 20.0 : 95.0),
      background: () => this.inverseSurface,
      contrastCurve: () => new ContrastCurve(4.5, 7.0, 11.0, 21.0),
    });
  }

  get outline(): DynamicColor {
    return new DynamicColor({
      name: "outline",
      palette: (s) => s.neutralVariantPalette,
      tone: (s) => (s.isDark ? 60.0 : 50.0),
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.5, 3.0, 4.5, 7.0),
    });
  }

  get outlineVariant(): DynamicColor {
    return new DynamicColor({
      name: "outline_variant",
      palette: (s) => s.neutralVariantPalette,
      tone: (s) => (s.isDark ? 30.0 : 80.0),
      background: (s) => this.highestSurface(s),
      contrastCurve: () => new ContrastCurve(1.0, 1.0, 3.0, 4.5),
    });
  }

  get shadow(): DynamicColor {
    return new DynamicColor({ name: "shadow_role", palette: (s) => s.neutralPalette, tone: () => 0.0 });
  }

  get scrim(): DynamicColor {
    return new DynamicColor({ name: "scrim", palette: (s) => s.neutralPalette, tone: () => 0.0 });
  }

  get surfaceTint(): DynamicColor {
    return new DynamicColor({
      name: "surface_tint",
      palette: (s) => s.primaryPalette,
      tone: (s) => (s.isDark ? 80.0 : 40.0),
      isBackground: true,
    });
  }

  highestSurface(scheme: DynamicScheme): DynamicColor {
    return scheme.isDark ? this.surfaceBright : this.surfaceDim;
  }
}
