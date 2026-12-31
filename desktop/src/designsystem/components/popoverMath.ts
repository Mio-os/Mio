import { getActiveAppliedStylePack } from "../core/stylePackApplier";

export interface BoxRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
  width: number;
  height: number;
}

export interface MorphGeometry {
  anchor: BoxRect;
  target: BoxRect;
  contentW: number;
  contentH: number;
  anchorCorner: number;
  targetCorner: number;
}

// 1:1 对齐安卓 `MorphPopupMath.kt` 物理规格（临界阻尼弹簧：无超调、亚像素收尾）
export const OPEN_STIFFNESS = 520;
export const CLOSE_STIFFNESS = 650;
export const SETTLE_EPSILON = 0.0015;
export const DEFAULT_TARGET_CORNER_PX = 20;
export const MIN_MORPH_SCALE = 0.05;
export const SURFACE_REVEAL_END = 0.16;
export const CONTENT_REVEAL_START = 0.14;
export const CONTENT_REVEAL_SPAN = 0.56;
export const FADE_OFFSET_Y_PX = 4;
export const DEFAULT_FADE_DURATION_MS = 140;
export const FADE_TRANSITION_CSS =
  "opacity var(--mio-motion-fast) var(--mio-ease-out), transform var(--mio-motion-fast) var(--mio-ease-out)";

export function parseCssDurationMs(raw: string): number | null {
  const trimmed = raw.trim().toLowerCase();
  if (!trimmed) return null;
  if (trimmed.endsWith("ms")) {
    const n = Number.parseFloat(trimmed.slice(0, -2));
    return Number.isFinite(n) && n >= 0 ? n : null;
  }
  if (trimmed.endsWith("s")) {
    const n = Number.parseFloat(trimmed.slice(0, -1));
    return Number.isFinite(n) && n >= 0 ? n * 1000 : null;
  }
  return null;
}

export function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

export function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

/** 临界阻尼谐振子解析步进（ζ = 1，任意刷新率 60/120/240Hz 均无条件稳定、零超调）。 */
export function stepCriticalSpring(
  pos: number,
  vel: number,
  target: number,
  stiffness: number,
  dt: number,
): [number, number] {
  const omega = Math.sqrt(stiffness);
  const x0 = pos - target;
  const exp = Math.exp(-omega * dt);
  const c2 = vel + omega * x0;
  return [target + (x0 + c2 * dt) * exp, (vel - omega * c2 * dt) * exp];
}

export function readVisualViewportBounds(): {
  left: number;
  top: number;
  width: number;
  height: number;
} {
  const vv = typeof window !== "undefined" ? window.visualViewport : null;
  if (vv && vv.width > 0 && vv.height > 0) {
    return { left: vv.offsetLeft, top: vv.offsetTop, width: vv.width, height: vv.height };
  }
  return {
    left: 0,
    top: 0,
    width: typeof window !== "undefined" ? window.innerWidth || 1024 : 1024,
    height: typeof window !== "undefined" ? window.innerHeight || 768 : 768,
  };
}

export function computeTargetRect(
  anchor: BoxRect,
  contentW: number,
  contentH: number,
  align: "left" | "right" | "center",
  side: "top" | "bottom",
): BoxRect {
  const vp = readVisualViewportBounds();
  const { anchorGapPx, viewportEdgeGapPx } = getActiveAppliedStylePack().tokens.baselines;
  const minLeft = vp.left + viewportEdgeGapPx;
  const maxRight = vp.left + vp.width - viewportEdgeGapPx;
  const minTop = vp.top + viewportEdgeGapPx;
  const maxBottom = vp.top + vp.height - viewportEdgeGapPx;

  const effW = Math.min(contentW, Math.max(120, maxRight - minLeft));
  const effH = Math.min(contentH, Math.max(120, maxBottom - minTop));

  const rawLeft =
    align === "center"
      ? vp.left + (vp.width - effW) / 2
      : align === "left"
        ? anchor.left
        : anchor.right - effW;
  const left = clamp(rawLeft, minLeft, Math.max(minLeft, maxRight - effW));

  const belowTop = anchor.bottom + anchorGapPx;
  const aboveTop = anchor.top - anchorGapPx - effH;
  const fitsBelow = belowTop + effH <= maxBottom;
  const fitsAbove = aboveTop >= minTop;

  let rawTop: number;
  if (side === "top") {
    rawTop = fitsAbove ? aboveTop : fitsBelow ? belowTop : aboveTop;
  } else {
    rawTop = fitsBelow ? belowTop : fitsAbove ? aboveTop : belowTop;
  }
  const top = clamp(rawTop, minTop, Math.max(minTop, maxBottom - effH));

  return {
    left,
    top,
    right: left + effW,
    bottom: top + effH,
    width: effW,
    height: effH,
  };
}
