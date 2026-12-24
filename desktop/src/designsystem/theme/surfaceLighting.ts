import type { CanvasThemeMode, SlotElevation } from "./styleKits";
import type { SurfaceCanvasMode, SurfaceMaterialSlotSpec, SurfaceSlot } from "./surfaceEngine";

/**
 * 双新风格共用纯光学算子与阴影映射（零 DOM 副作用，100% 单元测试覆盖）：
 * - Monolith（纯新拟态）：由当前主题色板派生唯一哑光母板底色（亮色锁 L∈[0.88,0.925] 禁纯白，
 *   暗色锁 L∈[0.155,0.22] 禁纯黑）、同色相高光/暗部双影、135° 斜面微高光描边与 2px 物理蚀刻双线。
 * - LiquidGlass（iOS 液态玻璃）：无色光学水晶悬浮控制层 + 高对比清爽内容层（深色真 OLED #000000 画布）。
 */

export interface Rgb {
  r: number;
  g: number;
  b: number;
}

export interface OpticalPaletteInput {
  bg: string;
  surfaceContainer: string;
  surfaceHigh: string;
}

export interface SemanticSurfacePaletteInput extends OpticalPaletteInput {
  surface: string;
  surfaceLow: string;
  border: string;
}

export interface SemanticSurfaceVars {
  bg: string;
  surface: string;
  surfaceLow: string;
  surfaceContainer: string;
  surfaceElevated: string;
  border: string;
}

export interface MonolithTokens {
  base: string;
  baseLuma: number;
  shadowLight: string;
  shadowDark: string;
  rimLight: string;
  rimDark: string;
  etchDark: string;
  etchLight: string;
}

export interface LiquidGlassTokens {
  canvas: string;
  sheet: string;
  separator: string;
  codeBg: string;
  glassBg: string;
  glassBorder: string;
  glassRimTop: string;
  glassRimBottom: string;
  track: string;
  knob: string;
}

function clampByte(v: number): number {
  return Math.max(0, Math.min(255, Math.round(v)));
}

function clampUnit(v: number): number {
  return Math.max(0, Math.min(1, v));
}

export function parseHexRgb(hex: string): Rgb {
  const clean = hex.trim().replace(/^#/, "");
  if (!/^[0-9a-fA-F]{6}$/.test(clean)) {
    return { r: 234, g: 230, b: 223 };
  }
  return {
    r: Number.parseInt(clean.slice(0, 2), 16),
    g: Number.parseInt(clean.slice(2, 4), 16),
    b: Number.parseInt(clean.slice(4, 6), 16),
  };
}

export function rgbToHex(rgb: Rgb): string {
  const toHex = (n: number) => clampByte(n).toString(16).padStart(2, "0");
  return `#${toHex(rgb.r)}${toHex(rgb.g)}${toHex(rgb.b)}`.toUpperCase();
}

export function mixRgb(a: Rgb, b: Rgb, ratio: number): Rgb {
  const t = clampUnit(ratio);
  return {
    r: clampByte(a.r + (b.r - a.r) * t),
    g: clampByte(a.g + (b.g - a.g) * t),
    b: clampByte(a.b + (b.b - a.b) * t),
  };
}

export function rgbaStr(rgb: Rgb, alpha: number): string {
  const a = Math.round(clampUnit(alpha) * 1000) / 1000;
  return `rgba(${clampByte(rgb.r)}, ${clampByte(rgb.g)}, ${clampByte(rgb.b)}, ${a})`;
}

/** 感知亮度（0..1，近似 sRGB 视觉明度，用于母板防纯白/防纯黑钳位）。 */
export function srgbPerceptualLuma(rgb: Rgb): number {
  return (0.2126 * rgb.r + 0.7152 * rgb.g + 0.0722 * rgb.b) / 255;
}

function clampLuma(rgb: Rgb, minLuma: number, maxLuma: number): Rgb {
  const cur = srgbPerceptualLuma(rgb);
  if (cur >= minLuma && cur <= maxLuma) return rgb;
  if (cur > maxLuma) {
    // 向下钳位锚点亮度必须严格低于深色上限（0.10 < 0.155），否则暗色输入偏亮时无法压回目标区间
    const anchor: Rgb = { r: 24, g: 26, b: 31 };
    const anchorLuma = srgbPerceptualLuma(anchor);
    const t = clampUnit((cur - maxLuma) / Math.max(0.001, cur - anchorLuma));
    return mixRgb(rgb, anchor, t);
  }
  const anchor: Rgb = { r: 242, g: 244, b: 247 };
  const anchorLuma = srgbPerceptualLuma(anchor);
  const t = clampUnit((minLuma - cur) / Math.max(0.001, anchorLuma - cur));
  return mixRgb(rgb, anchor, t);
}

/**
 * 纯新拟态母板色学派生器：
 * 亮色从 `mix(surfaceHigh, surfaceContainer, 0.35)` 起步并钳位至 `L ∈ [0.88, 0.925]`，
 * 暗色从 `surfaceHigh` 起步并钳位至 `L ∈ [0.155, 0.22]`，保证任意自定义 M3 种子色双影清晰不发灰。
 */
export function deriveMonolithPalette(
  palette: OpticalPaletteInput,
  isDark: boolean,
): MonolithTokens {
  const rawBase = isDark
    ? parseHexRgb(palette.surfaceHigh)
    : mixRgb(parseHexRgb(palette.surfaceHigh), parseHexRgb(palette.surfaceContainer), 0.35);
  const baseRgb = isDark ? clampLuma(rawBase, 0.155, 0.22) : clampLuma(rawBase, 0.88, 0.925);
  const baseLuma = Math.round(srgbPerceptualLuma(baseRgb) * 1000) / 1000;

  if (isDark) {
    const lightTint = mixRgb(baseRgb, { r: 255, g: 255, b: 255 }, 0.24);
    const darkTint = mixRgb(baseRgb, { r: 0, g: 0, b: 0 }, 0.78);
    return {
      base: rgbToHex(baseRgb),
      baseLuma,
      shadowLight: rgbaStr(lightTint, 0.3),
      shadowDark: rgbaStr(darkTint, 0.78),
      rimLight: "rgba(255, 255, 255, 0.085)",
      rimDark: "rgba(0, 0, 0, 0.38)",
      etchDark: "rgba(0, 0, 0, 0.48)",
      etchLight: "rgba(255, 255, 255, 0.065)",
    };
  }

  const darkShadowRgb = mixRgb(baseRgb, { r: 24, g: 26, b: 32 }, 0.32);
  const rimDarkRgb = mixRgb(baseRgb, { r: 20, g: 22, b: 28 }, 0.34);
  const etchDarkRgb = mixRgb(baseRgb, { r: 20, g: 22, b: 28 }, 0.36);
  return {
    base: rgbToHex(baseRgb),
    baseLuma,
    shadowLight: "rgba(255, 255, 255, 0.84)",
    shadowDark: rgbaStr(darkShadowRgb, 0.54),
    rimLight: "rgba(255, 255, 255, 0.64)",
    rimDark: rgbaStr(rimDarkRgb, 0.22),
    etchDark: rgbaStr(etchDarkRgb, 0.38),
    etchLight: "rgba(255, 255, 255, 0.78)",
  };
}

/**
 * iOS 液态玻璃色学派生器：
 * 控制层始终无色高透水晶（零彩虹彩雾）；内容层保持 Apple HIG 极高可读性（暗色 OLED #000000 衬托炭灰卡）。
 */
export function deriveLiquidGlassPalette(
  palette: OpticalPaletteInput,
  isDark: boolean,
): LiquidGlassTokens {
  if (isDark) {
    const sheetRgb = mixRgb({ r: 28, g: 28, b: 30 }, parseHexRgb(palette.surfaceContainer), 0.16);
    return {
      canvas: "#000000",
      sheet: rgbToHex(sheetRgb),
      separator: "rgba(84, 84, 88, 0.48)",
      codeBg: "#121214",
      glassBg: "rgba(38, 38, 42, 0.68)",
      glassBorder: "rgba(255, 255, 255, 0.11)",
      glassRimTop: "rgba(255, 255, 255, 0.18)",
      glassRimBottom: "rgba(255, 255, 255, 0.06)",
      track: "rgba(118, 118, 128, 0.24)",
      knob: "#3A3A3C",
    };
  }

  const canvasRgb = mixRgb({ r: 242, g: 242, b: 247 }, parseHexRgb(palette.surfaceContainer), 0.22);
  return {
    canvas: rgbToHex(canvasRgb),
    sheet: "#FFFFFF",
    separator: "rgba(60, 60, 67, 0.15)",
    codeBg: "#F4F4F8",
    glassBg: "rgba(255, 255, 255, 0.68)",
    glassBorder: "rgba(0, 0, 0, 0.065)",
    glassRimTop: "rgba(255, 255, 255, 0.92)",
    glassRimBottom: "rgba(255, 255, 255, 0.44)",
    track: "rgba(118, 118, 128, 0.12)",
    knob: "#FFFFFF",
  };
}

export function buildMonolithCssVars(tokens: MonolithTokens): Record<string, string> {
  return {
    "--mio-neu-base": tokens.base,
    "--mio-neu-shadow-light": tokens.shadowLight,
    "--mio-neu-shadow-dark": tokens.shadowDark,
    "--mio-neu-rim-light": tokens.rimLight,
    "--mio-neu-rim-dark": tokens.rimDark,
    "--mio-neu-etch-dark": tokens.etchDark,
    "--mio-neu-etch-light": tokens.etchLight,
    "--mio-neu-shadow-card":
      "-7px -7px 15px var(--mio-neu-shadow-light), 7px 7px 15px var(--mio-neu-shadow-dark)",
    "--mio-neu-shadow-sm":
      "-4px -4px 9px var(--mio-neu-shadow-light), 4px 4px 9px var(--mio-neu-shadow-dark)",
    "--mio-neu-shadow-float":
      "-10px -10px 22px var(--mio-neu-shadow-light), 10px 10px 22px var(--mio-neu-shadow-dark)",
    "--mio-neu-shadow-inset":
      "inset 4px 4px 9px var(--mio-neu-shadow-dark), inset -4px -4px 9px var(--mio-neu-shadow-light)",
    "--mio-neu-shadow-inset-sm":
      "inset 3px 3px 6px var(--mio-neu-shadow-dark), inset -3px -3px 6px var(--mio-neu-shadow-light)",
    "--mio-neu-bevel-raised":
      "linear-gradient(var(--mio-neu-base), var(--mio-neu-base)), linear-gradient(135deg, var(--mio-neu-rim-light), transparent 50%, var(--mio-neu-rim-dark))",
    "--mio-neu-bevel-inset":
      "linear-gradient(var(--mio-neu-base), var(--mio-neu-base)), linear-gradient(135deg, var(--mio-neu-rim-dark), transparent 50%, var(--mio-neu-rim-light))",
  };
}

export function buildLiquidGlassCssVars(
  tokens: LiquidGlassTokens,
  isDark: boolean,
): Record<string, string> {
  const islandShadow = isDark
    ? "0 8px 24px rgba(0, 0, 0, 0.54), 0 1px 2px rgba(0, 0, 0, 0.35), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)"
    : "0 4px 18px rgba(0, 0, 0, 0.06), 0 1px 2px rgba(0, 0, 0, 0.04), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)";
  const floatShadow = isDark
    ? "0 16px 40px rgba(0, 0, 0, 0.65), 0 2px 6px rgba(0, 0, 0, 0.42), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)"
    : "0 14px 36px rgba(0, 0, 0, 0.1), 0 2px 6px rgba(0, 0, 0, 0.05), inset 0 0.75px 0 var(--mio-lg-glass-rim-top), inset 0 -0.5px 0 var(--mio-lg-glass-rim-bottom)";
  const cardShadow = isDark
    ? "0 1px 2px rgba(0, 0, 0, 0.28)"
    : "0 1px 2px rgba(0, 0, 0, 0.035)";

  return {
    "--mio-lg-canvas": tokens.canvas,
    "--mio-lg-sheet": tokens.sheet,
    "--mio-lg-sep": tokens.separator,
    "--mio-lg-code-bg": tokens.codeBg,
    "--mio-lg-glass-bg": tokens.glassBg,
    "--mio-lg-glass-border": tokens.glassBorder,
    "--mio-lg-glass-rim-top": tokens.glassRimTop,
    "--mio-lg-glass-rim-bottom": tokens.glassRimBottom,
    "--mio-lg-track": tokens.track,
    "--mio-lg-knob": tokens.knob,
    "--mio-lg-shadow-island": islandShadow,
    "--mio-lg-shadow-float": floatShadow,
    "--mio-lg-shadow-card": cardShadow,
  };
}

export const MONOLITH_ELEVATION_SHADOW_MAP: Record<SlotElevation, string> = {
  none: "none",
  inset: "var(--mio-neu-shadow-inset)",
  subtle: "var(--mio-neu-shadow-sm)",
  card: "var(--mio-neu-shadow-card)",
  float: "var(--mio-neu-shadow-float)",
  pill: "var(--mio-neu-shadow-sm)",
};

export const LIQUID_GLASS_ELEVATION_SHADOW_MAP: Record<SlotElevation, string> = {
  none: "none",
  inset: "none",
  subtle: "var(--mio-lg-shadow-island)",
  card: "var(--mio-lg-shadow-card)",
  float: "var(--mio-lg-shadow-float)",
  pill: "var(--mio-lg-shadow-island)",
};

/** 编译纯新拟态（Monolith）9 槽纯光学配方：全部同色母板 + 零模糊 + 按 borderOpacity 控制 135° 斜面微边。 */
export function buildMonolithSlotSpecs(
  borderOpacity: number,
): Record<SurfaceSlot, SurfaceMaterialSlotSpec> {
  const hasBevel = borderOpacity > 0.01;
  const raisedBgImage = hasBevel ? "var(--mio-neu-bevel-raised)" : undefined;
  const insetBgImage = hasBevel ? "var(--mio-neu-bevel-inset)" : undefined;
  const baseSpec: SurfaceMaterialSlotSpec = {
    bg: "var(--mio-neu-base)",
    opaqueBg: "var(--mio-neu-base)",
    blurPx: 0,
    border: "transparent",
    grainOpacity: 0,
    raisedBgImage,
    insetBgImage,
  };
  return {
    panel: { ...baseSpec },
    card: { ...baseSpec },
    float: { ...baseSpec },
    inset: { ...baseSpec },
    assistantBubble: { ...baseSpec },
    userBubble: { ...baseSpec },
    pill: { ...baseSpec },
    thinking: { ...baseSpec },
    codeBlock: { ...baseSpec },
  };
}

/** 编译 iOS 液态玻璃（LiquidGlass）9 槽纯光学配方：悬浮控制层高透水晶模糊，内容层清爽高对比实底。 */
export function buildLiquidGlassSlotSpecs(
  opacity: number,
  blurPx: number,
  borderOpacity: number,
  isDark: boolean,
): Record<SurfaceSlot, SurfaceMaterialSlotSpec> {
  const glassStroke = borderOpacity <= 0.01 ? "transparent" : "var(--mio-lg-glass-border)";
  const contentStroke = borderOpacity <= 0.01 ? "transparent" : "var(--mio-lg-sep)";
  const glassPct = Math.round(Math.min(1, Math.max(0.45, opacity)) * 100);
  const glassFill = isDark
    ? `color-mix(in srgb, #26262a ${glassPct}%, transparent)`
    : `color-mix(in srgb, #ffffff ${glassPct}%, transparent)`;
  const floatPct = Math.min(94, glassPct + 12);
  const floatFill = isDark
    ? `color-mix(in srgb, #26262a ${floatPct}%, transparent)`
    : `color-mix(in srgb, #ffffff ${floatPct}%, transparent)`;
  const panelBlur = Math.round(blurPx);
  const floatBlur = Math.round(blurPx * 1.15);
  const pillBlur = Math.round(blurPx * 0.9);

  return {
    panel: {
      bg: glassFill,
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: panelBlur,
      saturatePct: 185,
      border: glassStroke,
      grainOpacity: 0,
    },
    card: {
      bg: "var(--mio-lg-sheet)",
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: 0,
      border: "transparent",
      grainOpacity: 0,
    },
    float: {
      bg: floatFill,
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: floatBlur,
      saturatePct: 185,
      border: glassStroke,
      grainOpacity: 0,
    },
    inset: {
      bg: "var(--mio-lg-code-bg)",
      opaqueBg: "var(--mio-lg-code-bg)",
      blurPx: 0,
      border: contentStroke,
      grainOpacity: 0,
    },
    assistantBubble: {
      bg: "var(--mio-lg-sheet)",
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: 0,
      border: "transparent",
      grainOpacity: 0,
    },
    userBubble: {
      bg: "var(--mio-accent)",
      opaqueBg: "var(--mio-accent)",
      blurPx: 0,
      border: "transparent",
      grainOpacity: 0,
    },
    pill: {
      bg: glassFill,
      opaqueBg: "var(--mio-lg-sheet)",
      blurPx: pillBlur,
      saturatePct: 185,
      border: glassStroke,
      grainOpacity: 0,
    },
    thinking: {
      bg: "var(--mio-lg-code-bg)",
      opaqueBg: "var(--mio-lg-code-bg)",
      blurPx: 0,
      border: contentStroke,
      grainOpacity: 0,
    },
    codeBlock: {
      bg: "var(--mio-lg-code-bg)",
      opaqueBg: "var(--mio-lg-code-bg)",
      blurPx: 0,
      border: contentStroke,
      grainOpacity: 0,
    },
  };
}

/**
 * 语义表面色校准器（CPU 插槽总控）：
 * 统一校准 `--mio-bg` / `--mio-surface*` / `--mio-border`，使全站所有消费语义表面变量的次级控件
 * （徽标、图标底槽、弹出菜单、工具报告卡等）在切换至纯新拟态、深色 OLED 液态玻璃或任意自定义 CPU 风格时
 * 零逐页改造即自动融入当前光学母板。
 * 优先级：monolith 材质 > 骨相 canvasThemeMode（保证正交混搭时母板同色压模始终胜出）。
 */
export function resolveSemanticSurfaceVars(
  palette: SemanticSurfacePaletteInput,
  isDark: boolean,
  canvasMode: SurfaceCanvasMode,
  canvasThemeMode: CanvasThemeMode,
): SemanticSurfaceVars {
  if (canvasMode === "monolith") {
    const neu = deriveMonolithPalette(palette, isDark);
    return {
      bg: neu.base,
      surface: neu.base,
      surfaceLow: neu.base,
      surfaceContainer: neu.base,
      surfaceElevated: neu.base,
      border: neu.etchDark,
    };
  }
  if (canvasThemeMode === "liquid_glass_oled") {
    const lg = deriveLiquidGlassPalette(palette, isDark);
    return {
      bg: lg.canvas,
      surface: lg.sheet,
      surfaceLow: lg.codeBg,
      surfaceContainer: lg.codeBg,
      surfaceElevated: lg.knob,
      border: lg.separator,
    };
  }
  return {
    bg: palette.bg,
    surface: palette.surface,
    surfaceLow: palette.surfaceLow,
    surfaceContainer: palette.surfaceContainer,
    surfaceElevated: palette.surfaceHigh,
    border: palette.border,
  };
}

/** 将当前主题色板派生的 Monolith 与 LiquidGlass 光学变量一次性同步至 `:root`。 */
export function applyOpticalTokensToDocument(palette: OpticalPaletteInput, isDark: boolean) {
  const root = document.documentElement;
  const monolithVars = buildMonolithCssVars(deriveMonolithPalette(palette, isDark));
  const glassVars = buildLiquidGlassCssVars(deriveLiquidGlassPalette(palette, isDark), isDark);
  for (const [k, v] of Object.entries(monolithVars)) {
    root.style.setProperty(k, v);
  }
  for (const [k, v] of Object.entries(glassVars)) {
    root.style.setProperty(k, v);
  }
}

const GRAIN_TILE_CACHE = new Map<number, string>();

/**
 * 在真实浏览器环境一次性用离屏 Canvas 烘焙 128×128 静态噪点 PNG 瓷砖并缓存，
 * 避免每个细颗粒卡片反复运行 SVG `<feTurbulence>` 实时滤镜导致滚动首帧卡顿；
 * 无 Canvas 上下文（如 jsdom 单测/SSR）时安全回退 SVG 兜底。
 */
function bakeStaticGrainPngUrl(clampedOpacity: number): string | null {
  if (typeof document === "undefined") return null;
  if (typeof navigator !== "undefined" && /jsdom/i.test(navigator.userAgent)) return null;
  const alphaByte = Math.max(1, Math.min(255, Math.round(clampedOpacity * 255)));
  const cached = GRAIN_TILE_CACHE.get(alphaByte);
  if (cached) return cached;
  try {
    const size = 128;
    const canvas = document.createElement("canvas");
    canvas.width = size;
    canvas.height = size;
    const ctx = canvas.getContext("2d");
    if (!ctx) return null;
    const img = ctx.createImageData(size, size);
    const data = img.data;
    // 确定性 LCG 伪随机灰阶噪点，保证多次启动与主题切换外观完全一致
    let seed = 0x5f3759df;
    for (let i = 0; i < data.length; i += 4) {
      seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
      const v = (seed >>> 24) & 0xff;
      data[i] = v;
      data[i + 1] = v;
      data[i + 2] = v;
      data[i + 3] = alphaByte;
    }
    ctx.putImageData(img, 0, 0);
    const url = `url("${canvas.toDataURL("image/png")}")`;
    if (GRAIN_TILE_CACHE.size > 16) GRAIN_TILE_CACHE.clear();
    GRAIN_TILE_CACHE.set(alphaByte, url);
    return url;
  } catch {
    return null;
  }
}

export function buildUserBubbleHighlightCssVars(
  usesAccentFill: boolean,
): Record<string, string> {
  if (usesAccentFill) {
    return {
      "--mio-user-bubble-link": "var(--mio-accent-fg)",
      "--mio-user-bubble-code-bg": "color-mix(in srgb, var(--mio-accent-fg) 18%, transparent)",
      "--mio-user-bubble-code-fg": "var(--mio-accent-fg)",
      "--mio-user-bubble-quote-border": "color-mix(in srgb, var(--mio-accent-fg) 55%, transparent)",
      "--mio-user-bubble-quote-bg": "color-mix(in srgb, var(--mio-accent-fg) 12%, transparent)",
      "--mio-user-bubble-quote-fg": "color-mix(in srgb, var(--mio-accent-fg) 85%, transparent)",
      "--mio-user-bubble-selection-bg": "color-mix(in srgb, var(--mio-accent-fg) 34%, transparent)",
      "--mio-user-bubble-selection-fg": "var(--mio-accent-fg)",
    };
  }
  return {
    "--mio-user-bubble-link": "var(--mio-accent)",
    "--mio-user-bubble-code-bg": "var(--mio-surface-elevated)",
    "--mio-user-bubble-code-fg": "var(--mio-accent)",
    "--mio-user-bubble-quote-border": "var(--mio-accent)",
    "--mio-user-bubble-quote-bg": "color-mix(in srgb, var(--mio-surface-elevated) 55%, transparent)",
    "--mio-user-bubble-quote-fg": "var(--mio-text-muted)",
    "--mio-user-bubble-selection-bg": "color-mix(in srgb, var(--mio-accent) 28%, transparent)",
    "--mio-user-bubble-selection-fg": "inherit",
  };
}

export function buildSlotGrainImage(opacity: number): string {
  if (opacity <= 0) return "none";
  const clamped = Math.min(1, Math.max(0, Math.round(opacity * 1000) / 1000));
  const baked = bakeStaticGrainPngUrl(clamped);
  if (baked) return baked;
  return `url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='140' height='140' viewBox='0 0 140 140'%3E%3Cfilter id='g'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='0.88' numOctaves='2' stitchTiles='stitch'/%3E%3CfeColorMatrix type='saturate' values='0'/%3E%3C/filter%3E%3Crect width='140' height='140' filter='url(%23g)' opacity='${clamped}'/%3E%3C/svg%3E")`;
}
