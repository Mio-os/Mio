import { Hct, lstarFromY, yFromLstar } from "@material/material-color-utilities";

export function coerceIn(value: number, min: number, max: number): number {
  if (value < min) return min;
  if (value > max) return max;
  return value;
}

export function isBlueHue(hue: number): boolean {
  return hue >= 250 && hue < 270;
}

export function isYellowHue(hue: number): boolean {
  return hue >= 105 && hue < 125;
}

export function isCyanHue(hue: number): boolean {
  return hue >= 170 && hue < 207;
}

const CONTRAST_RATIO_EPSILON = 0.04;
const LUMINANCE_GAMUT_MAP_TOLERANCE = 0.4;

/** 与 Android `Contrast.kt` 1:1 逐行等价的 WCAG 对比度与反求明度实现。 */
export const McuContrast = {
  ratioOfYs(y1: number, y2: number): number {
    const lighter = Math.max(y1, y2);
    const darker = lighter === y2 ? y1 : y2;
    return (lighter + 5.0) / (darker + 5.0);
  },

  ratioOfTones(t1: number, t2: number): number {
    return McuContrast.ratioOfYs(yFromLstar(t1), yFromLstar(t2));
  },

  lighter(tone: number, ratio: number): number | null {
    if (tone < 0.0 || tone > 100.0) return null;
    const darkY = yFromLstar(tone);
    const lightY = ratio * (darkY + 5.0) - 5.0;
    if (lightY < 0.0 || lightY > 100.0) return null;
    const realContrast = McuContrast.ratioOfYs(lightY, darkY);
    const delta = Math.abs(realContrast - ratio);
    if (realContrast < ratio && delta > CONTRAST_RATIO_EPSILON) {
      return null;
    }
    const returnValue = lstarFromY(lightY) + LUMINANCE_GAMUT_MAP_TOLERANCE;
    return returnValue < 0.0 || returnValue > 100.0 ? null : returnValue;
  },

  lighterUnsafe(tone: number, ratio: number): number {
    return McuContrast.lighter(tone, ratio) ?? 100.0;
  },

  darker(tone: number, ratio: number): number | null {
    if (tone < 0.0 || tone > 100.0) return null;
    const lightY = yFromLstar(tone);
    const darkY = (lightY + 5.0) / ratio - 5.0;
    if (darkY < 0.0 || darkY > 100.0) return null;
    const realContrast = McuContrast.ratioOfYs(lightY, darkY);
    const delta = Math.abs(realContrast - ratio);
    if (realContrast < ratio && delta > CONTRAST_RATIO_EPSILON) {
      return null;
    }
    const returnValue = lstarFromY(darkY) - LUMINANCE_GAMUT_MAP_TOLERANCE;
    return returnValue < 0.0 || returnValue > 100.0 ? null : returnValue;
  },

  darkerUnsafe(tone: number, ratio: number): number {
    return McuContrast.darker(tone, ratio) ?? 0.0;
  },
};

function averageArgb(argb1: number, argb2: number): number {
  const red1 = (argb1 >>> 16) & 0xff;
  const green1 = (argb1 >>> 8) & 0xff;
  const blue1 = argb1 & 0xff;
  const red2 = (argb2 >>> 16) & 0xff;
  const green2 = (argb2 >>> 8) & 0xff;
  const blue2 = argb2 & 0xff;
  const red = Math.round((red1 + red2) / 2);
  const green = Math.round((green1 + green2) / 2);
  const blue = Math.round((blue1 + blue2) / 2);
  return ((255 << 24) | ((red & 255) << 16) | ((green & 255) << 8) | (blue & 255)) >>> 0;
}

class KeyColor {
  private readonly chromaCache = new Map<number, number>();
  private static readonly MAX_CHROMA_VALUE = 200.0;

  constructor(
    private readonly hue: number,
    private readonly requestedChroma: number,
  ) {}

  create(): Hct {
    const pivotTone = 50;
    const toneStepSize = 1;
    const epsilon = 0.01;
    let lowerTone = 0;
    let upperTone = 100;
    while (lowerTone < upperTone) {
      const midTone = Math.floor((lowerTone + upperTone) / 2);
      const isAscending = this.maxChroma(midTone) < this.maxChroma(midTone + toneStepSize);
      const sufficientChroma = this.maxChroma(midTone) >= this.requestedChroma - epsilon;
      if (sufficientChroma) {
        if (Math.abs(lowerTone - pivotTone) < Math.abs(upperTone - pivotTone)) {
          upperTone = midTone;
        } else {
          if (lowerTone === midTone) {
            return Hct.from(this.hue, this.requestedChroma, lowerTone);
          }
          lowerTone = midTone;
        }
      } else if (isAscending) {
        lowerTone = midTone + toneStepSize;
      } else {
        upperTone = midTone;
      }
    }
    return Hct.from(this.hue, this.requestedChroma, lowerTone);
  }

  private maxChroma(tone: number): number {
    const cached = this.chromaCache.get(tone);
    if (cached !== undefined) return cached;
    const chroma = Hct.from(this.hue, KeyColor.MAX_CHROMA_VALUE, tone).chroma;
    this.chromaCache.set(tone, chroma);
    return chroma;
  }
}

/** 与 Android `TonalPalette.kt` 1:1 等价的色调调色板（精确保留浮点 tone 与 T99 黄色插值行为）。 */
export class McuTonalPalette {
  private readonly cache = new Map<number, number>();

  private constructor(
    readonly hue: number,
    readonly chroma: number,
    readonly keyColor: Hct,
  ) {}

  static fromInt(argb: number): McuTonalPalette {
    return McuTonalPalette.fromHct(Hct.fromInt(argb));
  }

  static fromHct(hct: Hct): McuTonalPalette {
    return new McuTonalPalette(hct.hue, hct.chroma, hct);
  }

  static fromHueAndChroma(hue: number, chroma: number): McuTonalPalette {
    const keyColor = new KeyColor(hue, chroma).create();
    return new McuTonalPalette(hue, chroma, keyColor);
  }

  tone(tone: number): number {
    const intTone = Math.trunc(tone);
    let color = this.cache.get(intTone);
    if (color === undefined) {
      color =
        intTone === 99 && isYellowHue(this.hue)
          ? averageArgb(this.tone(98), this.tone(100))
          : Hct.from(this.hue, this.chroma, intTone).toInt();
      this.cache.set(intTone, color);
    }
    return color;
  }

  getHct(tone: number): Hct {
    if (tone === 99.0 && isYellowHue(this.hue)) {
      return Hct.fromInt(this.tone(99));
    }
    return Hct.from(this.hue, this.chroma, tone);
  }
}
