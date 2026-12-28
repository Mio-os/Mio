/**
 * 桌面端通用光学色彩数学原语、静态噪点贴图烘焙与用户气泡对比度高亮变量（零具体风格硬编码）：
 * - 具体风格的色学派生（Monolith 母板钳位、LiquidGlass OLED 派生）已完全迁入各自 `packs/*` 目录自持；
 * - 本模块仅提供跨包复用的纯函数色彩算子与用户气泡对比度算子，无 DOM 全局污染副作用。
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

/** 将任意 RGB 色彩平滑钳位至指定感知亮度区间 `[minLuma, maxLuma]`。 */
export function clampLuma(rgb: Rgb, minLuma: number, maxLuma: number): Rgb {
  const cur = srgbPerceptualLuma(rgb);
  if (cur >= minLuma && cur <= maxLuma) return rgb;
  if (cur > maxLuma) {
    // 向下钳位锚点亮度严格低于深色上限（0.10 < 0.155），确保暗色高亮输入可稳妥压回目标区间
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
