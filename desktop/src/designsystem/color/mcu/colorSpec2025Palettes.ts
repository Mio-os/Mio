import { Hct } from "@material/material-color-utilities";
import { coerceIn, isBlueHue, isYellowHue, McuContrast, McuTonalPalette } from "./contrast";
import { DynamicColor, DynamicScheme } from "./dynamicColor";
import { ContrastCurve, type McuVariant, type Platform } from "./types";

export function findBestToneForChroma(
  hue: number,
  chroma: number,
  startTone: number,
  byDecreasingTone: boolean,
): number {
  let tone = startTone;
  let answer = tone;
  let bestCandidate = Hct.from(hue, chroma, answer);
  while (bestCandidate.chroma < chroma) {
    if (tone < 0 || tone > 100) break;
    tone += byDecreasingTone ? -1.0 : 1.0;
    const newCandidate = Hct.from(hue, chroma, tone);
    if (bestCandidate.chroma < newCandidate.chroma) {
      bestCandidate = newCandidate;
      answer = tone;
    }
  }
  return answer;
}

export function tMaxC(
  palette: McuTonalPalette,
  lowerBound = 0.0,
  upperBound = 100.0,
  chromaMultiplier = 1.0,
): number {
  const answer = findBestToneForChroma(palette.hue, palette.chroma * chromaMultiplier, 100.0, true);
  return coerceIn(answer, lowerBound, upperBound);
}

export function tMinC(
  palette: McuTonalPalette,
  lowerBound = 0.0,
  upperBound = 100.0,
): number {
  const answer = findBestToneForChroma(palette.hue, palette.chroma, 0.0, false);
  return coerceIn(answer, lowerBound, upperBound);
}

export function getContrastCurve2025(defaultContrast: number): ContrastCurve {
  switch (defaultContrast) {
    case 1.5:
      return new ContrastCurve(1.5, 1.5, 3.0, 5.5);
    case 3.0:
      return new ContrastCurve(3.0, 3.0, 4.5, 7.0);
    case 4.5:
      return new ContrastCurve(4.5, 4.5, 7.0, 11.0);
    case 6.0:
      return new ContrastCurve(6.0, 6.0, 7.0, 11.0);
    case 7.0:
      return new ContrastCurve(7.0, 7.0, 11.0, 21.0);
    case 9.0:
      return new ContrastCurve(9.0, 9.0, 11.0, 21.0);
    case 11.0:
      return new ContrastCurve(11.0, 11.0, 21.0, 21.0);
    case 21.0:
      return new ContrastCurve(21.0, 21.0, 21.0, 21.0);
    default:
      return new ContrastCurve(defaultContrast, defaultContrast, 7.0, 21.0);
  }
}

export function getHct2025(
  scheme: DynamicScheme,
  color: DynamicColor,
  toneResolver: (s: DynamicScheme, c: DynamicColor) => number,
): Hct {
  const palette = color.palette(scheme);
  const tone = toneResolver(scheme, color);
  const chromaMultiplier = color.chromaMultiplier?.(scheme) ?? 1.0;
  if (chromaMultiplier === 1.0) {
    return palette.getHct(tone);
  }
  const chroma = palette.chroma * chromaMultiplier;
  if (tone === 99.0 && isYellowHue(palette.hue)) {
    return McuTonalPalette.fromHueAndChroma(palette.hue, chroma).getHct(tone);
  }
  return Hct.from(palette.hue, chroma, tone);
}

export function getTone2025(scheme: DynamicScheme, color: DynamicColor): number {
  const toneDeltaPair = color.toneDeltaPair?.(scheme) ?? null;

  if (toneDeltaPair !== null) {
    const { roleA, roleB, polarity, constraint } = toneDeltaPair;
    const absoluteDelta =
      polarity === "DARKER" ||
      (polarity === "RELATIVE_LIGHTER" && scheme.isDark) ||
      (polarity === "RELATIVE_DARKER" && !scheme.isDark)
        ? -toneDeltaPair.delta
        : toneDeltaPair.delta;
    const amRoleA = color.name === roleA.name;
    const selfRole = amRoleA ? roleA : roleB;
    const referenceRole = amRoleA ? roleB : roleA;
    let selfTone = selfRole.tone(scheme);
    const referenceTone = referenceRole.getTone(scheme);
    const relativeDelta = absoluteDelta * (amRoleA ? 1 : -1);

    if (constraint === "EXACT") {
      selfTone = coerceIn(referenceTone + relativeDelta, 0.0, 100.0);
    } else if (constraint === "NEARER") {
      selfTone =
        relativeDelta > 0
          ? coerceIn(coerceIn(selfTone, referenceTone, referenceTone + relativeDelta), 0.0, 100.0)
          : coerceIn(coerceIn(selfTone, referenceTone + relativeDelta, referenceTone), 0.0, 100.0);
    } else {
      selfTone =
        relativeDelta > 0
          ? coerceIn(selfTone, referenceTone + relativeDelta, 100.0)
          : coerceIn(selfTone, 0.0, referenceTone + relativeDelta);
    }

    const background = color.background?.(scheme) ?? null;
    const contrastCurve = color.contrastCurve?.(scheme) ?? null;
    if (background !== null && contrastCurve !== null) {
      const bgTone = background.getTone(scheme);
      const selfContrast = contrastCurve.get(scheme.contrastLevel);
      selfTone =
        McuContrast.ratioOfTones(bgTone, selfTone) >= selfContrast && scheme.contrastLevel >= 0
          ? selfTone
          : DynamicColor.foregroundTone(bgTone, selfContrast);
    }

    if (color.isBackground && !color.name.endsWith("_fixed_dim")) {
      selfTone = selfTone >= 57 ? coerceIn(selfTone, 65.0, 100.0) : coerceIn(selfTone, 0.0, 49.0);
    }
    return selfTone;
  }

  let answer = color.tone(scheme);
  const background = color.background?.(scheme) ?? null;
  const contrastCurve = color.contrastCurve?.(scheme) ?? null;
  if (background === null || contrastCurve === null) {
    return answer;
  }
  const bgTone = background.getTone(scheme);
  const desiredRatio = contrastCurve.get(scheme.contrastLevel);
  answer =
    McuContrast.ratioOfTones(bgTone, answer) >= desiredRatio && scheme.contrastLevel >= 0
      ? answer
      : DynamicColor.foregroundTone(bgTone, desiredRatio);

  if (color.isBackground && !color.name.endsWith("_fixed_dim")) {
    answer = answer >= 57 ? coerceIn(answer, 65.0, 100.0) : coerceIn(answer, 0.0, 49.0);
  }
  const secondBackground = color.secondBackground?.(scheme) ?? null;
  if (secondBackground === null) {
    return answer;
  }

  const bgTone1 = background.getTone(scheme);
  const bgTone2 = secondBackground.getTone(scheme);
  const upper = Math.max(bgTone1, bgTone2);
  const lower = Math.min(bgTone1, bgTone2);
  if (
    McuContrast.ratioOfTones(upper, answer) >= desiredRatio &&
    McuContrast.ratioOfTones(lower, answer) >= desiredRatio
  ) {
    return answer;
  }

  const lightOption = McuContrast.lighter(upper, desiredRatio);
  const darkOption = McuContrast.darker(lower, desiredRatio);
  const availables: number[] = [];
  if (lightOption !== null) availables.push(lightOption);
  if (darkOption !== null) availables.push(darkOption);

  const prefersLight =
    DynamicColor.tonePrefersLightForeground(bgTone1) ||
    DynamicColor.tonePrefersLightForeground(bgTone2);
  if (prefersLight) {
    return lightOption ?? 100.0;
  }
  if (availables.length === 1) return availables[0];
  return darkOption === null ? 0.0 : darkOption;
}

function getExpressiveNeutralHue(sourceColorHct: Hct): number {
  return DynamicScheme.getRotatedHue(
    sourceColorHct,
    [0.0, 71.0, 124.0, 253.0, 278.0, 300.0, 360.0],
    [10.0, 0.0, 10.0, 0.0, 10.0, 0.0],
  );
}

function getExpressiveNeutralChroma(
  sourceColorHct: Hct,
  isDark: boolean,
  platform: Platform,
): number {
  const neutralHue = getExpressiveNeutralHue(sourceColorHct);
  if (platform === "PHONE") {
    return isDark ? (isYellowHue(neutralHue) ? 6.0 : 14.0) : 18.0;
  }
  return 12.0;
}

function getVibrantNeutralHue(sourceColorHct: Hct): number {
  return DynamicScheme.getRotatedHue(
    sourceColorHct,
    [0.0, 38.0, 105.0, 140.0, 333.0, 360.0],
    [-14.0, 10.0, -14.0, 10.0, -14.0],
  );
}

function getVibrantNeutralChroma(sourceColorHct: Hct, platform: Platform): number {
  const neutralHue = getVibrantNeutralHue(sourceColorHct);
  return platform === "PHONE" ? 28.0 : isBlueHue(neutralHue) ? 28.0 : 20.0;
}

export function getPrimaryPalette2025(
  variant: McuVariant,
  sourceColorHct: Hct,
  isDark: boolean,
  platform: Platform,
): McuTonalPalette | null {
  switch (variant) {
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        platform === "PHONE"
          ? isBlueHue(sourceColorHct.hue) ? 12.0 : 8.0
          : isBlueHue(sourceColorHct.hue) ? 16.0 : 12.0,
      );
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        platform === "PHONE" && isDark ? 26.0 : 32.0,
      );
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        platform === "PHONE" ? (isDark ? 36.0 : 48.0) : 40.0,
      );
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, platform === "PHONE" ? 74.0 : 56.0);
    default:
      return null;
  }
}

export function getSecondaryPalette2025(
  variant: McuVariant,
  sourceColorHct: Hct,
  isDark: boolean,
  platform: Platform,
): McuTonalPalette | null {
  switch (variant) {
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        platform === "PHONE"
          ? isBlueHue(sourceColorHct.hue) ? 6.0 : 4.0
          : isBlueHue(sourceColorHct.hue) ? 10.0 : 6.0,
      );
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 16.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 105.0, 140.0, 204.0, 253.0, 278.0, 300.0, 333.0, 360.0],
          [-160.0, 155.0, -100.0, 96.0, -96.0, -156.0, -165.0, -160.0],
        ),
        platform === "PHONE" ? (isDark ? 16.0 : 24.0) : 24.0,
      );
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 38.0, 105.0, 140.0, 333.0, 360.0],
          [-14.0, 10.0, -14.0, 10.0, -14.0],
        ),
        platform === "PHONE" ? 56.0 : 36.0,
      );
    default:
      return null;
  }
}

export function getTertiaryPalette2025(
  variant: McuVariant,
  sourceColorHct: Hct,
  platform: Platform,
): McuTonalPalette | null {
  switch (variant) {
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 38.0, 105.0, 161.0, 204.0, 278.0, 333.0, 360.0],
          [-32.0, 26.0, 10.0, -39.0, 24.0, -15.0, -32.0],
        ),
        platform === "PHONE" ? 20.0 : 36.0,
      );
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 20.0, 71.0, 161.0, 333.0, 360.0],
          [-40.0, 48.0, -32.0, 40.0, -32.0],
        ),
        platform === "PHONE" ? 28.0 : 32.0,
      );
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 105.0, 140.0, 204.0, 253.0, 278.0, 300.0, 333.0, 360.0],
          [-165.0, 160.0, -105.0, 101.0, -101.0, -160.0, -170.0, -165.0],
        ),
        48.0,
      );
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 38.0, 71.0, 105.0, 140.0, 161.0, 253.0, 333.0, 360.0],
          [-72.0, 35.0, 24.0, -24.0, 62.0, 50.0, 62.0, -72.0],
        ),
        56.0,
      );
    default:
      return null;
  }
}

export function getNeutralPalette2025(
  variant: McuVariant,
  sourceColorHct: Hct,
  isDark: boolean,
  platform: Platform,
): McuTonalPalette | null {
  switch (variant) {
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, platform === "PHONE" ? 1.4 : 6.0);
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, platform === "PHONE" ? 5.0 : 10.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(
        getExpressiveNeutralHue(sourceColorHct),
        getExpressiveNeutralChroma(sourceColorHct, isDark, platform),
      );
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(
        getVibrantNeutralHue(sourceColorHct),
        getVibrantNeutralChroma(sourceColorHct, platform),
      );
    default:
      return null;
  }
}

export function getNeutralVariantPalette2025(
  variant: McuVariant,
  sourceColorHct: Hct,
  isDark: boolean,
  platform: Platform,
): McuTonalPalette | null {
  switch (variant) {
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        (platform === "PHONE" ? 1.4 : 6.0) * 2.2,
      );
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        (platform === "PHONE" ? 5.0 : 10.0) * 1.7,
      );
    case "EXPRESSIVE": {
      const h = getExpressiveNeutralHue(sourceColorHct);
      const c = getExpressiveNeutralChroma(sourceColorHct, isDark, platform);
      return McuTonalPalette.fromHueAndChroma(h, c * (h >= 105 && h < 125 ? 1.6 : 2.3));
    }
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(
        getVibrantNeutralHue(sourceColorHct),
        getVibrantNeutralChroma(sourceColorHct, platform) * 1.29,
      );
    default:
      return null;
  }
}

export function getErrorPalette2025(
  variant: McuVariant,
  sourceColorHct: Hct,
  platform: Platform,
): McuTonalPalette | null {
  const errorHue = DynamicScheme.getPiecewiseValue(
    sourceColorHct,
    [0.0, 3.0, 13.0, 23.0, 33.0, 43.0, 153.0, 273.0, 360.0],
    [12.0, 22.0, 32.0, 12.0, 22.0, 32.0, 22.0, 12.0],
  );
  switch (variant) {
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(errorHue, platform === "PHONE" ? 50.0 : 40.0);
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(errorHue, platform === "PHONE" ? 60.0 : 48.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(errorHue, platform === "PHONE" ? 64.0 : 48.0);
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(errorHue, platform === "PHONE" ? 80.0 : 60.0);
    default:
      return null;
  }
}
