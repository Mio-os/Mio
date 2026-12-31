import type {
  AppTextColors,
  BaseFlowColors,
  ColorScheme48,
  ExtendColors,
  ResolvedCodeHighlightColors,
} from "../../core/colorCatalog";

/**
 * `dev_brutalist` 100% 独立锁定 148 槽调色板（零外部 `color/` 依赖，任意输入色相均输出字节恒等）。
 */

export interface LockedPackPaletteBundle {
  readonly colorScheme: ColorScheme48;
  readonly textColors: AppTextColors;
  readonly extendColors: ExtendColors;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly flow: BaseFlowColors;
}

const BRUTALIST_EXTEND_LIGHT: ExtendColors = Object.freeze({
  red1: "#FFECE8", red2: "#FDCDC5", red3: "#FBACA3", red4: "#F98981", red5: "#F76560",
  red6: "#D90429", red7: "#B80021", red8: "#92001A", red9: "#6E0013", red10: "#4A000C",
  orange1: "#FFF7E8", orange2: "#FFE4BA", orange3: "#FFCF8B", orange4: "#FFB65D", orange5: "#FF9A2E",
  orange6: "#FF3B00", orange7: "#CC2F00", orange8: "#992300", orange9: "#661700", orange10: "#400E00",
  green1: "#E8FFEA", green2: "#AFF0B5", green3: "#7BE188", green4: "#4CD263", green5: "#23C343",
  green6: "#008000", green7: "#006600", green8: "#005200", green9: "#004200", green10: "#002B00",
  blue1: "#E8F7FF", blue2: "#C3E7FE", blue3: "#9FD4FD", blue4: "#7BC0FC", blue5: "#57A9FB",
  blue6: "#0035B3", blue7: "#002A8F", blue8: "#001F6B", blue9: "#001547", blue10: "#000C2B",
  gray1: "#FFFDF5", gray2: "#F5F1E3", gray3: "#ECE7D4", gray4: "#C9C4B3", gray5: "#999487",
  gray6: "#666666", gray7: "#4D4D4D", gray8: "#333333", gray9: "#1A1A1A", gray10: "#000000",
  onScrim: "#FFFFFF",
  meshBase: "#FFFDF5", meshBlob1: "#FFE600", meshBlob2: "#FF3B00", meshBlob3: "#0035B3",
  pillGlowBlue: "#0035B3", pillGlowRed: "#D90429", pillGlowYellow: "#FFE600", pillGlowGreen: "#008000",
  comfyModel: "#7E22CE", comfyClip: "#B45309", comfyVae: "#D90429", comfyConditioning: "#FF3B00",
  comfyLatent: "#A21CAF", comfyImage: "#0035B3", comfyMask: "#008000", comfyVideo: "#0F766E",
  comfyFallback: "#333333",
});

const BRUTALIST_EXTEND_DARK: ExtendColors = Object.freeze({
  red1: "#3A1219", red2: "#5C1B26", red3: "#822434", red4: "#B03047", red5: "#E03E5B",
  red6: "#FF4D6D", red7: "#FF758F", red8: "#FF9EB0", red9: "#FFC7D1", red10: "#FFF0F3",
  orange1: "#3B1E00", orange2: "#5E3100", orange3: "#874700", orange4: "#B56100", orange5: "#E37C00",
  orange6: "#FF9F1C", orange7: "#FFB64D", orange8: "#FFCD80", orange9: "#FFE3B3", orange10: "#FFF5E0",
  green1: "#072B14", green2: "#0E4A22", green3: "#166E33", green4: "#219647", green5: "#32C260",
  green6: "#4ADE80", green7: "#73E69C", green8: "#9EEDB9", green9: "#C7F5D6", green10: "#EBFCF0",
  blue1: "#071E33", blue2: "#0F3457", blue3: "#184F82", blue4: "#226EB3", blue5: "#2D94E0",
  blue6: "#38BDF8", blue7: "#66CCFA", blue8: "#99DCFC", blue9: "#CCEBFD", blue10: "#EBF8FF",
  gray1: "#111111", gray2: "#1B1B1B", gray3: "#222222", gray4: "#2B2B2B", gray5: "#4D4D4D",
  gray6: "#737373", gray7: "#9E9E9A", gray8: "#C2C2BC", gray9: "#E0E0DA", gray10: "#F4F4F0",
  onScrim: "#FFFFFF",
  meshBase: "#111111", meshBlob1: "#333000", meshBlob2: "#3A1219", meshBlob3: "#071E33",
  pillGlowBlue: "#38BDF8", pillGlowRed: "#FF4D6D", pillGlowYellow: "#FFE600", pillGlowGreen: "#4ADE80",
  comfyModel: "#A78BFA", comfyClip: "#FFE600", comfyVae: "#FF4D6D", comfyConditioning: "#FF9F1C",
  comfyLatent: "#F472B6", comfyImage: "#38BDF8", comfyMask: "#4ADE80", comfyVideo: "#2DD4BF",
  comfyFallback: "#C2C2BC",
});

export function buildBrutalistLockedBundle(isDark: boolean): LockedPackPaletteBundle {
  if (isDark) {
    const colorScheme: ColorScheme48 = Object.freeze({
      primary: "#FFE600", onPrimary: "#000000", primaryContainer: "#333000", onPrimaryContainer: "#FFE600", inversePrimary: "#FF3B00",
      secondary: "#38BDF8", onSecondary: "#000000", secondaryContainer: "#071E33", onSecondaryContainer: "#CCEBFD",
      tertiary: "#F472B6", onTertiary: "#000000", tertiaryContainer: "#3B1127", onTertiaryContainer: "#FCE7F3",
      background: "#111111", onBackground: "#F4F4F0", surface: "#111111", onSurface: "#F4F4F0",
      surfaceVariant: "#222222", onSurfaceVariant: "#C2C2BC", surfaceTint: "#FFE600",
      inverseSurface: "#F4F4F0", inverseOnSurface: "#111111",
      error: "#FF4D6D", onError: "#000000", errorContainer: "#3A1219", onErrorContainer: "#FFC7D1",
      outline: "#F4F4F0", outlineVariant: "#F4F4F0", scrim: "#000000",
      surfaceBright: "#2B2B2B", surfaceDim: "#111111", surfaceContainer: "#222222", surfaceContainerHigh: "#2B2B2B",
      surfaceContainerHighest: "#333333", surfaceContainerLow: "#151515", surfaceContainerLowest: "#0A0A0A",
      primaryFixed: "#FFE600", primaryFixedDim: "#E6CF00", onPrimaryFixed: "#000000", onPrimaryFixedVariant: "#1A1A00",
      secondaryFixed: "#CCEBFD", secondaryFixedDim: "#99DCFC", onSecondaryFixed: "#000000", onSecondaryFixedVariant: "#071E33",
      tertiaryFixed: "#FCE7F3", tertiaryFixedDim: "#F9A8D4", onTertiaryFixed: "#000000", onTertiaryFixedVariant: "#3B1127",
    });
    return {
      colorScheme,
      textColors: Object.freeze({
        primary: "#F4F4F0",
        secondary: "#C2C2BC",
        tertiary: "#C2C2BC",
        disabled: "rgba(244, 244, 240, 0.38)",
        link: "#FFE600",
        danger: "#FF4D6D",
        success: "#4ADE80",
        warning: "#FF9F1C",
      }),
      extendColors: BRUTALIST_EXTEND_DARK,
      codeHighlight: Object.freeze({
        keyword: "#FFE600",
        string: "#4ADE80",
        number: "#FF9F1C",
        comment: "#A8A8A0",
        function: "#38BDF8",
        operator: "#F4F4F0",
        punctuation: "#C2C2BC",
        className: "#F472B6",
        property: "#A78BFA",
        boolean: "#FFE600",
        variable: "#F4F4F0",
        tag: "#FF4D6D",
        attrName: "#38BDF8",
        attrValue: "#4ADE80",
        fallback: "#F4F4F0",
      }),
      flow: Object.freeze({
        active: "#F4F4F0",
        wait: "#FFE600",
        thinking: "#A78BFA",
        subagent: "#4ADE80",
        pinGlow: "#FFE600",
      }),
    };
  }

  const colorScheme: ColorScheme48 = Object.freeze({
    primary: "#FF3B00", onPrimary: "#FFFFFF", primaryContainer: "#FFE600", onPrimaryContainer: "#000000", inversePrimary: "#FFE600",
    secondary: "#0035B3", onSecondary: "#FFFFFF", secondaryContainer: "#E8F7FF", onSecondaryContainer: "#000C2B",
    tertiary: "#7E22CE", onTertiary: "#FFFFFF", tertiaryContainer: "#F3E8FF", onTertiaryContainer: "#2E1065",
    background: "#FFFDF5", onBackground: "#000000", surface: "#FFFDF5", onSurface: "#000000",
    surfaceVariant: "#ECE7D4", onSurfaceVariant: "#333333", surfaceTint: "#FF3B00",
    inverseSurface: "#000000", inverseOnSurface: "#FFFDF5",
    error: "#D90429", onError: "#FFFFFF", errorContainer: "#FFD6DC", onErrorContainer: "#4A000C",
    outline: "#000000", outlineVariant: "#000000", scrim: "#000000",
    surfaceBright: "#FFFFFF", surfaceDim: "#ECE7D4", surfaceContainer: "#ECE7D4", surfaceContainerHigh: "#FFF59D",
    surfaceContainerHighest: "#FFE600", surfaceContainerLow: "#F5F1E3", surfaceContainerLowest: "#FFFFFF",
    primaryFixed: "#FFE600", primaryFixedDim: "#E6CF00", onPrimaryFixed: "#000000", onPrimaryFixedVariant: "#1A1A00",
    secondaryFixed: "#E8F7FF", secondaryFixedDim: "#C3E7FE", onSecondaryFixed: "#000000", onSecondaryFixedVariant: "#001F6B",
    tertiaryFixed: "#F3E8FF", tertiaryFixedDim: "#E9D5FF", onTertiaryFixed: "#000000", onTertiaryFixedVariant: "#2E1065",
  });
  return {
    colorScheme,
    textColors: Object.freeze({
      primary: "#000000",
      secondary: "#333333",
      tertiary: "#333333",
      disabled: "rgba(0, 0, 0, 0.38)",
      link: "#0035B3",
      danger: "#D90429",
      success: "#008000",
      warning: "#B45309",
    }),
    extendColors: BRUTALIST_EXTEND_LIGHT,
    codeHighlight: Object.freeze({
      keyword: "#D90429",
      string: "#006400",
      number: "#B45309",
      comment: "#4D4D4D",
      function: "#0035B3",
      operator: "#000000",
      punctuation: "#333333",
      className: "#7E22CE",
      property: "#0F766E",
      boolean: "#D90429",
      variable: "#000000",
      tag: "#FF3B00",
      attrName: "#0035B3",
      attrValue: "#006400",
      fallback: "#000000",
    }),
    flow: Object.freeze({
      active: "#000000",
      wait: "#B45309",
      thinking: "#4338CA",
      subagent: "#047857",
      pinGlow: "#FF3B00",
    }),
  };
}
