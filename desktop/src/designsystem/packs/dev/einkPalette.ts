import type {
  AppTextColors,
  BaseFlowColors,
  ColorScheme48,
  ExtendColors,
  ResolvedCodeHighlightColors,
} from "../../core/colorCatalog";

export interface EinkLockedPaletteBundle {
  readonly colorScheme: ColorScheme48;
  readonly textColors: AppTextColors;
  readonly extendColors: ExtendColors;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly flow: BaseFlowColors;
}

/**
 * `dev_eink` 100% 独立锁定纯灰阶 148 槽调色板：
 * 全 148 槽（48 M3 + 8 文字 + 68 扩展 + 15 代码高亮 + 5 流色 + 4 墨水）严格满足 `R === G === B` 纯黑白灰阶，
 * 完全独立于外部种子色与墨水包输入。
 */

function grayHex(v: number): string {
  const c = Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, "0").toUpperCase();
  return `#${c}${c}${c}`;
}

function buildGrayExtendColors(isDark: boolean, boost: boolean): ExtendColors {
  const steps = isDark
    ? boost
      ? [12, 34, 58, 84, 112, 140, 168, 198, 226, 250]
      : [20, 42, 66, 90, 116, 142, 168, 194, 220, 244]
    : boost
      ? [250, 226, 198, 168, 140, 112, 84, 58, 34, 12]
      : [246, 232, 214, 190, 164, 136, 108, 82, 54, 28];
  const g = (idx: number) => grayHex(steps[idx]);
  const mid = g(5);
  const hi = g(7);
  const lo = g(2);
  return Object.freeze({
    red1: g(0), red2: g(1), red3: g(2), red4: g(3), red5: g(4),
    red6: g(5), red7: g(6), red8: g(7), red9: g(8), red10: g(9),
    orange1: g(0), orange2: g(1), orange3: g(2), orange4: g(3), orange5: g(4),
    orange6: g(5), orange7: g(6), orange8: g(7), orange9: g(8), orange10: g(9),
    green1: g(0), green2: g(1), green3: g(2), green4: g(3), green5: g(4),
    green6: g(5), green7: g(6), green8: g(7), green9: g(8), green10: g(9),
    blue1: g(0), blue2: g(1), blue3: g(2), blue4: g(3), blue5: g(4),
    blue6: g(5), blue7: g(6), blue8: g(7), blue9: g(8), blue10: g(9),
    gray1: g(0), gray2: g(1), gray3: g(2), gray4: g(3), gray5: g(4),
    gray6: g(5), gray7: g(6), gray8: g(7), gray9: g(8), gray10: g(9),
    onScrim: "#FFFFFF",
    meshBase: g(0), meshBlob1: lo, meshBlob2: mid, meshBlob3: hi,
    pillGlowBlue: mid, pillGlowRed: hi, pillGlowYellow: lo, pillGlowGreen: mid,
    comfyModel: g(4), comfyClip: g(5), comfyVae: g(6), comfyConditioning: g(7),
    comfyLatent: g(4), comfyImage: g(5), comfyMask: g(6), comfyVideo: g(7), comfyFallback: g(5),
  });
}

export function buildEinkLockedBundle(isDark: boolean, contrastBoost: boolean): EinkLockedPaletteBundle {
  const extendColors = buildGrayExtendColors(isDark, contrastBoost);

  if (isDark) {
    const bg = contrastBoost ? "#000000" : "#0F0F0F";
    const surface = contrastBoost ? "#0A0A0A" : "#181818";
    const surfaceLow = contrastBoost ? "#050505" : "#131313";
    const surfaceContainer = contrastBoost ? "#141414" : "#202020";
    const surfaceElevated = contrastBoost ? "#1E1E1E" : "#292929";
    const border = contrastBoost ? "#FFFFFF" : "#A6A6A6";
    const ink = contrastBoost ? "#FFFFFF" : "#EAEAEA";
    const muted = contrastBoost ? "#CCCCCC" : "#A8A8A8";
    const accent = contrastBoost ? "#FFFFFF" : "#D9D9D9";
    const accentFg = "#000000";
    const accentSoft = contrastBoost ? "#242424" : "#2E2E2E";
    const danger = contrastBoost ? "#F0F0F0" : "#D4D4D4";
    const dangerSoft = contrastBoost ? "#1C1C1C" : "#262626";
    const inkByte = contrastBoost ? 255 : 234;

    const colorScheme: ColorScheme48 = Object.freeze({
      primary: accent, onPrimary: accentFg, primaryContainer: accentSoft, onPrimaryContainer: ink, inversePrimary: "#1A1A1A",
      secondary: muted, onSecondary: accentFg, secondaryContainer: surfaceContainer, onSecondaryContainer: ink,
      tertiary: muted, onTertiary: accentFg, tertiaryContainer: surfaceElevated, onTertiaryContainer: ink,
      background: bg, onBackground: ink, surface, onSurface: ink,
      surfaceVariant: surfaceContainer, onSurfaceVariant: muted, surfaceTint: accent,
      inverseSurface: ink, inverseOnSurface: bg,
      error: danger, onError: accentFg, errorContainer: dangerSoft, onErrorContainer: ink,
      outline: border, outlineVariant: border, scrim: "#000000",
      surfaceBright: surfaceElevated, surfaceDim: bg, surfaceContainer, surfaceContainerHigh: surfaceElevated,
      surfaceContainerHighest: accentSoft, surfaceContainerLow: surfaceLow, surfaceContainerLowest: bg,
      primaryFixed: "#E0E0E0", primaryFixedDim: "#CCCCCC", onPrimaryFixed: "#000000", onPrimaryFixedVariant: "#222222",
      secondaryFixed: "#D8D8D8", secondaryFixedDim: "#C4C4C4", onSecondaryFixed: "#000000", onSecondaryFixedVariant: "#262626",
      tertiaryFixed: "#D0D0D0", tertiaryFixedDim: "#BCBCBC", onTertiaryFixed: "#000000", onTertiaryFixedVariant: "#2A2A2A",
    });

    const textColors: AppTextColors = Object.freeze({
      primary: ink,
      secondary: muted,
      tertiary: muted,
      disabled: `rgba(${inkByte}, ${inkByte}, ${inkByte}, 0.38)`,
      link: accent,
      danger,
      success: contrastBoost ? "#E0E0E0" : "#C4C4C4",
      warning: contrastBoost ? "#E8E8E8" : "#CFCFCF",
    });

    const codeHighlight: ResolvedCodeHighlightColors = Object.freeze({
      keyword: contrastBoost ? "#FFFFFF" : "#F5F5F5",
      string: contrastBoost ? "#E0E0E0" : "#D4D4D4",
      number: contrastBoost ? "#EDEDED" : "#DCDCDC",
      comment: contrastBoost ? "#A8A8A8" : "#8F8F8F",
      function: contrastBoost ? "#F5F5F5" : "#E5E5E5",
      operator: contrastBoost ? "#D0D0D0" : "#BDBDBD",
      punctuation: muted,
      className: contrastBoost ? "#DCDCDC" : "#CCCCCC",
      property: contrastBoost ? "#EAEAEA" : "#D8D8D8",
      boolean: contrastBoost ? "#FFFFFF" : "#F0F0F0",
      variable: ink,
      tag: contrastBoost ? "#FFFFFF" : "#EFEFEF",
      attrName: contrastBoost ? "#E4E4E4" : "#D6D6D6",
      attrValue: contrastBoost ? "#E0E0E0" : "#D4D4D4",
      fallback: ink,
    });

    const flow: BaseFlowColors = Object.freeze({
      active: ink,
      wait: muted,
      thinking: muted,
      subagent: ink,
      pinGlow: ink,
    });

    return { colorScheme, textColors, extendColors, codeHighlight, flow };
  }

  const bg = contrastBoost ? "#FFFFFF" : "#F6F6F6";
  const surface = contrastBoost ? "#FFFFFF" : "#FAFAFA";
  const surfaceLow = contrastBoost ? "#F7F7F7" : "#F0F0F0";
  const surfaceContainer = contrastBoost ? "#EFEFEF" : "#E8E8E8";
  const surfaceElevated = contrastBoost ? "#E4E4E4" : "#DFDFDF";
  const border = contrastBoost ? "#000000" : "#5C5C5C";
  const ink = contrastBoost ? "#000000" : "#1A1A1A";
  const muted = contrastBoost ? "#2E2E2E" : "#555555";
  const accent = contrastBoost ? "#000000" : "#222222";
  const accentFg = "#FFFFFF";
  const accentSoft = contrastBoost ? "#E0E0E0" : "#E6E6E6";
  const danger = contrastBoost ? "#141414" : "#2B2B2B";
  const dangerSoft = contrastBoost ? "#E8E8E8" : "#ECECEC";
  const inkByte = contrastBoost ? 0 : 26;

  const colorScheme: ColorScheme48 = Object.freeze({
    primary: accent, onPrimary: accentFg, primaryContainer: accentSoft, onPrimaryContainer: ink, inversePrimary: "#EAEAEA",
    secondary: muted, onSecondary: accentFg, secondaryContainer: surfaceContainer, onSecondaryContainer: ink,
    tertiary: muted, onTertiary: accentFg, tertiaryContainer: surfaceElevated, onTertiaryContainer: ink,
    background: bg, onBackground: ink, surface, onSurface: ink,
    surfaceVariant: surfaceContainer, onSurfaceVariant: muted, surfaceTint: accent,
    inverseSurface: ink, inverseOnSurface: bg,
    error: danger, onError: accentFg, errorContainer: dangerSoft, onErrorContainer: ink,
    outline: border, outlineVariant: border, scrim: "#000000",
    surfaceBright: "#FFFFFF", surfaceDim: surfaceElevated, surfaceContainer, surfaceContainerHigh: surfaceElevated,
    surfaceContainerHighest: accentSoft, surfaceContainerLow: surfaceLow, surfaceContainerLowest: "#FFFFFF",
    primaryFixed: "#E0E0E0", primaryFixedDim: "#CCCCCC", onPrimaryFixed: "#000000", onPrimaryFixedVariant: "#222222",
    secondaryFixed: "#D8D8D8", secondaryFixedDim: "#C4C4C4", onSecondaryFixed: "#000000", onSecondaryFixedVariant: "#262626",
    tertiaryFixed: "#D0D0D0", tertiaryFixedDim: "#BCBCBC", onTertiaryFixed: "#000000", onTertiaryFixedVariant: "#2A2A2A",
  });

  const textColors: AppTextColors = Object.freeze({
    primary: ink,
    secondary: muted,
    tertiary: muted,
    disabled: `rgba(${inkByte}, ${inkByte}, ${inkByte}, 0.38)`,
    link: accent,
    danger,
    success: contrastBoost ? "#222222" : "#3B3B3B",
    warning: contrastBoost ? "#1A1A1A" : "#333333",
  });

  const codeHighlight: ResolvedCodeHighlightColors = Object.freeze({
    keyword: contrastBoost ? "#000000" : "#111111",
    string: contrastBoost ? "#242424" : "#3A3A3A",
    number: contrastBoost ? "#1A1A1A" : "#2E2E2E",
    comment: contrastBoost ? "#4A4A4A" : "#666666",
    function: contrastBoost ? "#0D0D0D" : "#1F1F1F",
    operator: contrastBoost ? "#333333" : "#4D4D4D",
    punctuation: muted,
    className: contrastBoost ? "#2E2E2E" : "#444444",
    property: contrastBoost ? "#1F1F1F" : "#333333",
    boolean: contrastBoost ? "#000000" : "#141414",
    variable: ink,
    tag: contrastBoost ? "#000000" : "#141414",
    attrName: contrastBoost ? "#1A1A1A" : "#2A2A2A",
    attrValue: contrastBoost ? "#242424" : "#3A3A3A",
    fallback: ink,
  });

  const flow: BaseFlowColors = Object.freeze({
    active: ink,
    wait: muted,
    thinking: muted,
    subagent: ink,
    pinGlow: ink,
  });

  return { colorScheme, textColors, extendColors, codeHighlight, flow };
}
