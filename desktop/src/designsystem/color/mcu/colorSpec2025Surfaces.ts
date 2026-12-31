import { ColorSpec2021 } from "./colorSpec2021";
import { getContrastCurve2025, tMaxC } from "./colorSpec2025Palettes";
import { isYellowHue } from "./contrast";
import { DynamicColor, type DynamicScheme } from "./dynamicColor";

function phoneNeutralChromaMult(s: DynamicScheme): number {
  if (s.platform !== "PHONE") return 1.0;
  switch (s.variant) {
    case "NEUTRAL":
      return 2.2;
    case "TONAL_SPOT":
      return 1.7;
    case "EXPRESSIVE":
      return isYellowHue(s.neutralPalette.hue) ? (s.isDark ? 3.0 : 2.3) : 1.6;
    default:
      return 1.0;
  }
}

/** 2025 规范表面/中性/轮廓层（基类，供 ColorSpec2025 继承以保持每文件 <= 600 行）。 */
export class ColorSpec2025Surfaces extends ColorSpec2021 {
  protected phoneSurfaceBg(s: DynamicScheme): DynamicColor {
    return s.platform === "PHONE"
      ? s.isDark ? this.surfaceBright : this.surfaceDim
      : this.surfaceContainerHigh;
  }

  override get background(): DynamicColor {
    return super.background.extendSpecVersion("SPEC_2025", this.surface.copy({ name: "background" }));
  }

  override get onBackground(): DynamicColor {
    const color2025 = this.onSurface.copy({
      name: "on_background",
      tone: (s) => (s.platform === "WATCH" ? 100.0 : this.onSurface.getTone(s)),
    });
    return super.onBackground.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surface(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.platform === "PHONE"
          ? s.isDark
            ? 4.0
            : isYellowHue(s.neutralPalette.hue)
              ? 99.0
              : s.variant === "VIBRANT" ? 97.0 : 98.0
          : 0.0,
      isBackground: true,
    });
    return super.surface.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceDim(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_dim",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? 4.0
          : isYellowHue(s.neutralPalette.hue)
            ? 90.0
            : s.variant === "VIBRANT" ? 85.0 : 87.0,
      isBackground: true,
      chromaMultiplier: (s) => {
        if (s.isDark) return 1.0;
        switch (s.variant) {
          case "NEUTRAL": return 2.5;
          case "TONAL_SPOT": return 1.7;
          case "EXPRESSIVE": return isYellowHue(s.neutralPalette.hue) ? 2.7 : 1.75;
          case "VIBRANT": return 1.36;
          default: return 1.0;
        }
      },
    });
    return super.surfaceDim.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceBright(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_bright",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? 18.0
          : isYellowHue(s.neutralPalette.hue)
            ? 99.0
            : s.variant === "VIBRANT" ? 97.0 : 98.0,
      isBackground: true,
      chromaMultiplier: (s) => {
        if (!s.isDark) return 1.0;
        switch (s.variant) {
          case "NEUTRAL": return 2.5;
          case "TONAL_SPOT": return 1.7;
          case "EXPRESSIVE": return isYellowHue(s.neutralPalette.hue) ? 2.7 : 1.75;
          case "VIBRANT": return 1.36;
          default: return 1.0;
        }
      },
    });
    return super.surfaceBright.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceContainerLowest(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_container_lowest",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 0.0 : 100.0),
      isBackground: true,
    });
    return super.surfaceContainerLowest.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceContainerLow(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_container_low",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.platform === "PHONE"
          ? s.isDark
            ? 6.0
            : isYellowHue(s.neutralPalette.hue)
              ? 98.0
              : s.variant === "VIBRANT" ? 95.0 : 96.0
          : 15.0,
      isBackground: true,
      chromaMultiplier: (s) => {
        if (s.platform !== "PHONE") return 1.0;
        switch (s.variant) {
          case "NEUTRAL": return 1.3;
          case "TONAL_SPOT": return 1.25;
          case "EXPRESSIVE": return isYellowHue(s.neutralPalette.hue) ? 1.3 : 1.15;
          case "VIBRANT": return 1.08;
          default: return 1.0;
        }
      },
    });
    return super.surfaceContainerLow.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceContainer(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_container",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.platform === "PHONE"
          ? s.isDark
            ? 9.0
            : isYellowHue(s.neutralPalette.hue)
              ? 96.0
              : s.variant === "VIBRANT" ? 92.0 : 94.0
          : 20.0,
      isBackground: true,
      chromaMultiplier: (s) => {
        if (s.platform !== "PHONE") return 1.0;
        switch (s.variant) {
          case "NEUTRAL": return 1.6;
          case "TONAL_SPOT": return 1.4;
          case "EXPRESSIVE": return isYellowHue(s.neutralPalette.hue) ? 1.6 : 1.3;
          case "VIBRANT": return 1.15;
          default: return 1.0;
        }
      },
    });
    return super.surfaceContainer.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceContainerHigh(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_container_high",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.platform === "PHONE"
          ? s.isDark
            ? 12.0
            : isYellowHue(s.neutralPalette.hue)
              ? 94.0
              : s.variant === "VIBRANT" ? 90.0 : 92.0
          : 25.0,
      isBackground: true,
      chromaMultiplier: (s) => {
        if (s.platform !== "PHONE") return 1.0;
        switch (s.variant) {
          case "NEUTRAL": return 1.9;
          case "TONAL_SPOT": return 1.5;
          case "EXPRESSIVE": return isYellowHue(s.neutralPalette.hue) ? 1.95 : 1.45;
          case "VIBRANT": return 1.22;
          default: return 1.0;
        }
      },
    });
    return super.surfaceContainerHigh.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceContainerHighest(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "surface_container_highest",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.isDark
          ? 15.0
          : isYellowHue(s.neutralPalette.hue)
            ? 92.0
            : s.variant === "VIBRANT" ? 88.0 : 90.0,
      isBackground: true,
      chromaMultiplier: (s) => {
        switch (s.variant) {
          case "NEUTRAL": return 2.2;
          case "TONAL_SPOT": return 1.7;
          case "EXPRESSIVE": return isYellowHue(s.neutralPalette.hue) ? 2.3 : 1.6;
          case "VIBRANT": return 1.29;
          default: return 1.0;
        }
      },
    });
    return super.surfaceContainerHighest.extendSpecVersion("SPEC_2025", color2025);
  }

  override get onSurface(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_surface",
      palette: (s) => s.neutralPalette,
      tone: (s) =>
        s.variant === "VIBRANT"
          ? tMaxC(s.neutralPalette, 0.0, 100.0, 1.1)
          : DynamicColor.getInitialToneFromBackground((sc) => this.phoneSurfaceBg(sc))(s),
      chromaMultiplier: phoneNeutralChromaMult,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) =>
        s.isDark && s.platform === "PHONE" ? getContrastCurve2025(11.0) : getContrastCurve2025(9.0),
    });
    return super.onSurface.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceVariant(): DynamicColor {
    return super.surfaceVariant.extendSpecVersion(
      "SPEC_2025",
      this.surfaceContainerHighest.copy({ name: "surface_variant" }),
    );
  }

  override get onSurfaceVariant(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "on_surface_variant",
      palette: (s) => s.neutralPalette,
      chromaMultiplier: phoneNeutralChromaMult,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) =>
        s.platform === "PHONE"
          ? s.isDark ? getContrastCurve2025(6.0) : getContrastCurve2025(4.5)
          : getContrastCurve2025(7.0),
    });
    return super.onSurfaceVariant.extendSpecVersion("SPEC_2025", color2025);
  }

  override get inverseSurface(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "inverse_surface",
      palette: (s) => s.neutralPalette,
      tone: (s) => (s.isDark ? 98.0 : 4.0),
      isBackground: true,
    });
    return super.inverseSurface.extendSpecVersion("SPEC_2025", color2025);
  }

  override get inverseOnSurface(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "inverse_on_surface",
      palette: (s) => s.neutralPalette,
      background: () => this.inverseSurface,
      contrastCurve: () => getContrastCurve2025(7.0),
    });
    return super.inverseOnSurface.extendSpecVersion("SPEC_2025", color2025);
  }

  override get outline(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "outline",
      palette: (s) => s.neutralPalette,
      chromaMultiplier: phoneNeutralChromaMult,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(3.0) : getContrastCurve2025(4.5)),
    });
    return super.outline.extendSpecVersion("SPEC_2025", color2025);
  }

  override get outlineVariant(): DynamicColor {
    const color2025 = new DynamicColor({
      name: "outline_variant",
      palette: (s) => s.neutralPalette,
      chromaMultiplier: phoneNeutralChromaMult,
      background: (s) => this.phoneSurfaceBg(s),
      contrastCurve: (s) => (s.platform === "PHONE" ? getContrastCurve2025(1.5) : getContrastCurve2025(3.0)),
    });
    return super.outlineVariant.extendSpecVersion("SPEC_2025", color2025);
  }

  override get surfaceTint(): DynamicColor {
    return super.surfaceTint.extendSpecVersion("SPEC_2025", this.primary.copy({ name: "surface_tint" }));
  }
}
