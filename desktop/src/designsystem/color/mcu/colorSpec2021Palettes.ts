import {
  DislikeAnalyzer,
  Hct,
  sanitizeDegreesDouble,
  TemperatureCache,
} from "@material/material-color-utilities";
import { coerceIn, McuContrast, McuTonalPalette } from "./contrast";
import { DynamicColor, DynamicScheme } from "./dynamicColor";
import type { McuVariant } from "./types";

export function findDesiredChromaByTone2021(
  hue: number,
  chroma: number,
  tone: number,
  byDecreasingTone: boolean,
): number {
  let answer = tone;
  let closestToChroma = Hct.from(hue, chroma, tone);
  if (closestToChroma.chroma < chroma) {
    let chromaPeak = closestToChroma.chroma;
    while (closestToChroma.chroma < chroma) {
      answer += byDecreasingTone ? -1.0 : 1.0;
      const potentialSolution = Hct.from(hue, chroma, answer);
      if (chromaPeak > potentialSolution.chroma) {
        break;
      }
      if (Math.abs(potentialSolution.chroma - chroma) < 0.4) {
        break;
      }
      const potentialDelta = Math.abs(potentialSolution.chroma - chroma);
      const currentDelta = Math.abs(closestToChroma.chroma - chroma);
      if (potentialDelta < currentDelta) {
        closestToChroma = potentialSolution;
      }
      chromaPeak = Math.max(chromaPeak, potentialSolution.chroma);
    }
  }
  return answer;
}

export function getTone2021(scheme: DynamicScheme, color: DynamicColor): number {
  const decreasingContrast = scheme.contrastLevel < 0;
  const toneDeltaPair = color.toneDeltaPair?.(scheme) ?? null;

  if (toneDeltaPair !== null) {
    const { roleA, roleB, delta, polarity, stayTogether, constraint } = toneDeltaPair;
    const aIsNearer =
      constraint === "NEARER" ||
      (polarity === "LIGHTER" && !scheme.isDark) ||
      (polarity === "DARKER" && !scheme.isDark);
    const nearer = aIsNearer ? roleA : roleB;
    const farther = aIsNearer ? roleB : roleA;
    const amNearer = color.name === nearer.name;
    const expansionDir = scheme.isDark ? 1 : -1;
    let nTone = nearer.tone(scheme);
    let fTone = farther.tone(scheme);

    const background = color.background;
    const nContrastCurve = nearer.contrastCurve?.(scheme) ?? null;
    const fContrastCurve = farther.contrastCurve?.(scheme) ?? null;
    if (
      background !== null &&
      nearer.contrastCurve !== null &&
      farther.contrastCurve !== null &&
      nContrastCurve !== null &&
      fContrastCurve !== null
    ) {
      const bg = background(scheme);
      if (bg !== null) {
        const nContrast = nContrastCurve.get(scheme.contrastLevel);
        const fContrast = fContrastCurve.get(scheme.contrastLevel);
        const bgTone = bg.getTone(scheme);

        if (McuContrast.ratioOfTones(bgTone, nTone) < nContrast) {
          nTone = DynamicColor.foregroundTone(bgTone, nContrast);
        }
        if (McuContrast.ratioOfTones(bgTone, fTone) < fContrast) {
          fTone = DynamicColor.foregroundTone(bgTone, fContrast);
        }
        if (decreasingContrast) {
          nTone = DynamicColor.foregroundTone(bgTone, nContrast);
          fTone = DynamicColor.foregroundTone(bgTone, fContrast);
        }
      }
    }

    if ((fTone - nTone) * expansionDir < delta) {
      fTone = coerceIn(nTone + delta * expansionDir, 0.0, 100.0);
      if ((fTone - nTone) * expansionDir < delta) {
        nTone = coerceIn(fTone - delta * expansionDir, 0.0, 100.0);
      }
    }

    if (50 <= nTone && nTone < 60) {
      if (expansionDir > 0) {
        nTone = 60.0;
        fTone = Math.max(fTone, nTone + delta * expansionDir);
      } else {
        nTone = 49.0;
        fTone = Math.min(fTone, nTone + delta * expansionDir);
      }
    } else if (50 <= fTone && fTone < 60) {
      if (stayTogether) {
        if (expansionDir > 0) {
          nTone = 60.0;
          fTone = Math.max(fTone, nTone + delta * expansionDir);
        } else {
          nTone = 49.0;
          fTone = Math.min(fTone, nTone + delta * expansionDir);
        }
      } else if (expansionDir > 0) {
        fTone = 60.0;
      } else {
        fTone = 49.0;
      }
    }

    return amNearer ? nTone : fTone;
  }

  let answer = color.tone(scheme);
  const background = color.background?.(scheme) ?? null;
  const contrastCurve = color.contrastCurve?.(scheme) ?? null;
  if (background === null || contrastCurve === null) {
    return answer;
  }
  const bgTone = background.getTone(scheme);
  const desiredRatio = contrastCurve.get(scheme.contrastLevel);
  if (McuContrast.ratioOfTones(bgTone, answer) < desiredRatio) {
    answer = DynamicColor.foregroundTone(bgTone, desiredRatio);
  }
  if (decreasingContrast) {
    answer = DynamicColor.foregroundTone(bgTone, desiredRatio);
  }
  if (color.isBackground && 50 <= answer && answer < 60) {
    answer = McuContrast.ratioOfTones(49.0, bgTone) >= desiredRatio ? 49.0 : 60.0;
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

export function getPrimaryPalette2021(variant: McuVariant, sourceColorHct: Hct): McuTonalPalette {
  switch (variant) {
    case "CONTENT":
    case "FIDELITY":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, sourceColorHct.chroma);
    case "FRUIT_SALAD":
      return McuTonalPalette.fromHueAndChroma(sanitizeDegreesDouble(sourceColorHct.hue - 50.0), 48.0);
    case "MONOCHROME":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 0.0);
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 12.0);
    case "RAINBOW":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 48.0);
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 36.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(sanitizeDegreesDouble(sourceColorHct.hue + 240.0), 40.0);
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 200.0);
    default:
      throw new Error(`${variant} variant is not supported in Spec2021.`);
  }
}

export function getSecondaryPalette2021(variant: McuVariant, sourceColorHct: Hct): McuTonalPalette {
  switch (variant) {
    case "CONTENT":
    case "FIDELITY":
      return McuTonalPalette.fromHueAndChroma(
        sourceColorHct.hue,
        Math.max(sourceColorHct.chroma - 32.0, sourceColorHct.chroma * 0.5),
      );
    case "FRUIT_SALAD":
      return McuTonalPalette.fromHueAndChroma(sanitizeDegreesDouble(sourceColorHct.hue - 50.0), 36.0);
    case "MONOCHROME":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 0.0);
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 8.0);
    case "RAINBOW":
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 16.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 21.0, 51.0, 121.0, 151.0, 191.0, 271.0, 321.0, 360.0],
          [45.0, 95.0, 45.0, 20.0, 45.0, 90.0, 45.0, 45.0, 45.0],
        ),
        24.0,
      );
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 41.0, 61.0, 101.0, 131.0, 181.0, 251.0, 301.0, 360.0],
          [18.0, 15.0, 10.0, 12.0, 15.0, 18.0, 15.0, 12.0, 12.0],
        ),
        24.0,
      );
    default:
      throw new Error(`${variant} variant is not supported in Spec2021.`);
  }
}

export function getTertiaryPalette2021(variant: McuVariant, sourceColorHct: Hct): McuTonalPalette {
  switch (variant) {
    case "CONTENT":
      return McuTonalPalette.fromHct(
        DislikeAnalyzer.fixIfDisliked(new TemperatureCache(sourceColorHct).analogous(3, 6)[2]),
      );
    case "FIDELITY":
      return McuTonalPalette.fromHct(
        DislikeAnalyzer.fixIfDisliked(new TemperatureCache(sourceColorHct).complement),
      );
    case "FRUIT_SALAD":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 36.0);
    case "MONOCHROME":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 0.0);
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 16.0);
    case "RAINBOW":
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sanitizeDegreesDouble(sourceColorHct.hue + 60.0), 24.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 21.0, 51.0, 121.0, 151.0, 191.0, 271.0, 321.0, 360.0],
          [120.0, 120.0, 20.0, 45.0, 20.0, 15.0, 20.0, 120.0, 120.0],
        ),
        32.0,
      );
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(
        DynamicScheme.getRotatedHue(
          sourceColorHct,
          [0.0, 41.0, 61.0, 101.0, 131.0, 181.0, 251.0, 301.0, 360.0],
          [35.0, 30.0, 20.0, 25.0, 30.0, 35.0, 30.0, 25.0, 25.0],
        ),
        32.0,
      );
    default:
      throw new Error(`${variant} variant is not supported in Spec2021.`);
  }
}

export function getNeutralPalette2021(variant: McuVariant, sourceColorHct: Hct): McuTonalPalette {
  switch (variant) {
    case "CONTENT":
    case "FIDELITY":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, sourceColorHct.chroma / 8.0);
    case "FRUIT_SALAD":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 10.0);
    case "MONOCHROME":
    case "RAINBOW":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 0.0);
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 2.0);
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 6.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(sanitizeDegreesDouble(sourceColorHct.hue + 15.0), 8.0);
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 10.0);
    default:
      throw new Error(`${variant} variant is not supported in Spec2021.`);
  }
}

export function getNeutralVariantPalette2021(variant: McuVariant, sourceColorHct: Hct): McuTonalPalette {
  switch (variant) {
    case "CONTENT":
    case "FIDELITY":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, sourceColorHct.chroma / 8.0 + 4.0);
    case "FRUIT_SALAD":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 16.0);
    case "MONOCHROME":
    case "RAINBOW":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 0.0);
    case "NEUTRAL":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 2.0);
    case "TONAL_SPOT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 8.0);
    case "EXPRESSIVE":
      return McuTonalPalette.fromHueAndChroma(sanitizeDegreesDouble(sourceColorHct.hue + 15.0), 12.0);
    case "VIBRANT":
      return McuTonalPalette.fromHueAndChroma(sourceColorHct.hue, 12.0);
    default:
      throw new Error(`${variant} variant is not supported in Spec2021.`);
  }
}

export function getErrorPalette2021(): McuTonalPalette {
  return McuTonalPalette.fromHueAndChroma(25.0, 84.0);
}
