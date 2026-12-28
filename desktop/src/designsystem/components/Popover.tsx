import {
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
  type RefObject,
} from "react";
import { createPortal } from "react-dom";
import { ANCHOR_GAP_PX, VIEWPORT_EDGE_GAP_PX, Z_CLASS } from "../theme/layers";
import { useStylePackMotion } from "../theme/stylePackContext";
import { pushEscapeHandler } from "./escapeStack";

interface PopoverProps {
  open: boolean;
  onClose: () => void;
  align?: "left" | "right" | "center";
  side?: "top" | "bottom";
  mobileCentered?: boolean;
  widthClass?: string;
  anchorRef?: RefObject<HTMLElement | null>;
  children: ReactNode;
}

interface BoxRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
  width: number;
  height: number;
}

interface MorphGeometry {
  anchor: BoxRect;
  target: BoxRect;
  contentW: number;
  contentH: number;
  anchorCorner: number;
  targetCorner: number;
}

// 1:1 对齐安卓 `MorphPopupMath.kt` 物理规格（临界阻尼弹簧：无超调、亚像素收尾）
const OPEN_STIFFNESS = 520;
const CLOSE_STIFFNESS = 650;
const SETTLE_EPSILON = 0.0015;
const DEFAULT_TARGET_CORNER_PX = 20;
const MIN_MORPH_SCALE = 0.05;
const SURFACE_REVEAL_END = 0.16;
const CONTENT_REVEAL_START = 0.14;
const CONTENT_REVEAL_SPAN = 0.56;

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

/** 临界阻尼谐振子解析步进（ζ = 1，任意刷新率 60/120/240Hz 均无条件稳定、零超调）。 */
function stepCriticalSpring(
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

function readVisualViewportBounds(): { left: number; top: number; width: number; height: number } {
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

function computeTargetRect(
  anchor: BoxRect,
  contentW: number,
  contentH: number,
  align: "left" | "right" | "center",
  side: "top" | "bottom",
): BoxRect {
  const vp = readVisualViewportBounds();
  const minLeft = vp.left + VIEWPORT_EDGE_GAP_PX;
  const maxRight = vp.left + vp.width - VIEWPORT_EDGE_GAP_PX;
  const minTop = vp.top + VIEWPORT_EDGE_GAP_PX;
  const maxBottom = vp.top + vp.height - VIEWPORT_EDGE_GAP_PX;

  const effW = Math.min(contentW, Math.max(120, maxRight - minLeft));
  const effH = Math.min(contentH, Math.max(120, maxBottom - minTop));

  const rawLeft =
    align === "center"
      ? vp.left + (vp.width - effW) / 2
      : align === "left"
        ? anchor.left
        : anchor.right - effW;
  const left = clamp(rawLeft, minLeft, Math.max(minLeft, maxRight - effW));

  const belowTop = anchor.bottom + ANCHOR_GAP_PX;
  const aboveTop = anchor.top - ANCHOR_GAP_PX - effH;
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

/**
 * 统一流式变形毛玻璃浮层（1:1 对齐安卓 `MorphPopup.kt` + `MorphPopupMath.kt`）：
 * - 图标 ↔ 菜单卡片双向临界阻尼弹簧变形：从圆形图标原地顺滑长成毛玻璃卡片，收起原路缩回图标内；
 * - 零逐帧布局回流：仅在打开瞬间和内容尺寸变化时测量 1 次并缓存几何，rAF 帧循环内只写不读；
 * - 锚点感知防冲突 + Portal 挂至 `document.body`，不被任何祖先 `overflow` 或 `backdrop-filter` 裁切。
 */
export function Popover({
  open,
  onClose,
  align = "right",
  side = "bottom",
  mobileCentered = false,
  widthClass = "w-[var(--mio-popover-w-md)]",
  anchorRef,
  children,
}: PopoverProps) {
  const markerRef = useRef<HTMLSpanElement>(null);
  const shellRef = useRef<HTMLDivElement>(null);
  const scalerRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const geoRef = useRef<MorphGeometry | null>(null);

  const motion = useStylePackMotion();
  const isInstantMotion =
    motion.paradigm === "instant" ||
    motion.popoverTransition === "instant" ||
    (typeof document !== "undefined" &&
      document.documentElement.dataset.motionMode === "instant");

  const [mounted, setMounted] = useState(open);
  const progressRef = useRef(open ? 1 : 0);
  const velocityRef = useRef(0);
  const rafRef = useRef<number | null>(null);
  const openRef = useRef(open);
  openRef.current = open;

  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  if (open && !mounted) {
    setMounted(true);
  }

  function resolveAnchorEl(): HTMLElement | null {
    return anchorRef?.current ?? markerRef.current?.parentElement ?? null;
  }

  /** 仅在打开瞬间、内容高度变化或窗口缩放时测量一次并缓存，杜绝动画帧内同步回流。 */
  function measureGeometry(): MorphGeometry | null {
    const content = contentRef.current;
    const anchorEl = resolveAnchorEl();
    if (!content || !anchorEl) return null;

    const aRect = anchorEl.getBoundingClientRect();
    const vp = readVisualViewportBounds();
    const isMobileCentered = mobileCentered && vp.width < 768;
    const rawMaxW = Math.max(120, Math.floor(vp.width - VIEWPORT_EDGE_GAP_PX * 2));
    const maxW = isMobileCentered ? Math.min(320, rawMaxW) : rawMaxW;
    const maxH = Math.max(120, Math.floor(vp.height - VIEWPORT_EDGE_GAP_PX * 2));
    content.style.width = isMobileCentered ? `${maxW}px` : "";
    content.style.maxWidth = `${maxW}px`;
    content.style.maxHeight = `${maxH}px`;
    const contentW = isMobileCentered
      ? Math.max(1, maxW)
      : Math.max(1, Math.min(content.offsetWidth, maxW));
    const contentH = Math.max(1, Math.min(content.offsetHeight, maxH));
    if (aRect.width <= 0 || aRect.height <= 0) return null;

    const anchor: BoxRect = {
      left: aRect.left,
      top: aRect.top,
      right: aRect.right,
      bottom: aRect.bottom,
      width: aRect.width,
      height: aRect.height,
    };
    const effectiveAlign = isMobileCentered ? "center" : align;
    const target = computeTargetRect(anchor, contentW, contentH, effectiveAlign, side);
    const rawRadius =
      typeof document !== "undefined"
        ? parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--mio-radius-xl"))
        : NaN;
    const targetCorner = Number.isFinite(rawRadius) && rawRadius >= 0 ? rawRadius : DEFAULT_TARGET_CORNER_PX;
    const geo: MorphGeometry = {
      anchor,
      target,
      contentW,
      contentH,
      anchorCorner: Math.min(anchor.width, anchor.height) / 2,
      targetCorner,
    };
    geoRef.current = geo;
    return geo;
  }

  /** 纯写入帧更新（零 DOM 几何读取）：按缓存几何插值四边、圆角与内容缩放。 */
  function applyMorphFrame(p: number) {
    const shell = shellRef.current;
    const scaler = scalerRef.current;
    const geo = geoRef.current;
    if (!shell || !scaler || !geo) return;

    const { anchor, target, contentW, contentH, anchorCorner, targetCorner } = geo;
    const clampedP = clamp(p, 0, 1);

    const left = lerp(anchor.left, target.left, clampedP);
    const top = lerp(anchor.top, target.top, clampedP);
    const right = lerp(anchor.right, target.right, clampedP);
    const bottom = lerp(anchor.bottom, target.bottom, clampedP);
    const w = Math.max(1, right - left);
    const h = Math.max(1, bottom - top);

    const cornerRadius = clamp(lerp(anchorCorner, targetCorner, clampedP), 0, Math.min(w, h) / 2);

    const scale = clamp(Math.min(w / contentW, h / contentH), MIN_MORPH_SCALE, 1);
    const tx = (w - contentW * scale) / 2;
    const ty = (h - contentH * scale) / 2;

    const surfaceAlpha = clamp(clampedP / SURFACE_REVEAL_END, 0, 1);
    const contentAlpha = clamp((clampedP - CONTENT_REVEAL_START) / CONTENT_REVEAL_SPAN, 0, 1);

    shell.style.left = `${left}px`;
    shell.style.top = `${top}px`;
    shell.style.width = `${w}px`;
    shell.style.height = `${h}px`;
    shell.style.borderRadius = `${cornerRadius}px`;
    shell.style.opacity = `${surfaceAlpha}`;
    shell.style.clipPath = "none";

    scaler.style.transform = `translate3d(${tx}px, ${ty}px, 0) scale(${scale})`;
    scaler.style.opacity = `${contentAlpha}`;
  }

  // 驱动展开（0 -> 1）与收回（1 -> 0）临界阻尼弹簧变形动画；instant 动效范式与减弱动态模式下零延迟直达终态
  useLayoutEffect(() => {
    if (!mounted) return;
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }

    const target = open ? 1 : 0;
    const stiffness = open ? OPEN_STIFFNESS : CLOSE_STIFFNESS;

    if (shellRef.current) {
      shellRef.current.style.transition = "none";
    }

    measureGeometry();
    const prefersReducedMotion =
      typeof window !== "undefined" &&
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    const instantDomMode =
      typeof document !== "undefined" &&
      document.documentElement.dataset.motionMode === "instant";
    if (prefersReducedMotion || isInstantMotion || instantDomMode) {
      progressRef.current = target;
      velocityRef.current = 0;
      applyMorphFrame(target);
      if (!openRef.current) {
        setMounted(false);
      }
      return;
    }
    applyMorphFrame(progressRef.current);

    let lastTime: number | null = null;
    function tick(now: number) {
      const dt =
        lastTime === null ? 1 / 60 : Math.min(0.032, Math.max(0.001, (now - lastTime) / 1000));
      lastTime = now;

      const [nextPos, nextVel] = stepCriticalSpring(
        progressRef.current,
        velocityRef.current,
        target,
        stiffness,
        dt,
      );
      progressRef.current = nextPos;
      velocityRef.current = nextVel;

      if (Math.abs(nextPos - target) <= SETTLE_EPSILON && Math.abs(nextVel) <= 0.02) {
        progressRef.current = target;
        velocityRef.current = 0;
        applyMorphFrame(target);
        rafRef.current = null;
        if (openRef.current && shellRef.current) {
          shellRef.current.style.transition =
            "height var(--mio-motion-normal) var(--mio-ease-out), top var(--mio-motion-normal) var(--mio-ease-out)";
        }
        if (!openRef.current) {
          setMounted(false);
        }
        return;
      }

      applyMorphFrame(nextPos);
      rafRef.current = requestAnimationFrame(tick);
    }

    rafRef.current = requestAnimationFrame(tick);

    return () => {
      if (rafRef.current !== null) {
        cancelAnimationFrame(rafRef.current);
        rafRef.current = null;
      }
    };
  }, [open, mounted, align, side, mobileCentered, isInstantMotion]);

  // 内容区高度动态变化（如配置盒切二级页）与窗口缩放时重测一次并更新定位
  useEffect(() => {
    if (!mounted) return;
    const content = contentRef.current;
    let rafId = 0;
    const update = () => {
      measureGeometry();
      applyMorphFrame(progressRef.current);
    };
    const scheduleUpdate = () => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        update();
      });
    };
    const onScroll = (e: Event) => {
      if (shellRef.current?.contains(e.target as Node | null)) return;
      scheduleUpdate();
    };
    const ro = content ? new ResizeObserver(scheduleUpdate) : null;
    if (content && ro) ro.observe(content);
    window.addEventListener("resize", scheduleUpdate);
    window.addEventListener("scroll", onScroll, true);
    const vv = window.visualViewport;
    vv?.addEventListener("resize", scheduleUpdate);
    vv?.addEventListener("scroll", scheduleUpdate);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro?.disconnect();
      window.removeEventListener("resize", scheduleUpdate);
      window.removeEventListener("scroll", onScroll, true);
      vv?.removeEventListener("resize", scheduleUpdate);
      vv?.removeEventListener("scroll", scheduleUpdate);
    };
  }, [mounted, align, side, mobileCentered]);

  // 点外部自动收起：同时监听 pointerdown（触屏/iOS Safari 必触发）与 mousedown（兼容桌面与测试），单次按压去重防双触
  useEffect(() => {
    if (!open) return;
    let closedInCycle = false;
    function onOutsidePress(e: Event) {
      if (closedInCycle) return;
      const target = e.target as Node | null;
      if (!target) return;
      if (shellRef.current?.contains(target)) return;
      if (resolveAnchorEl()?.contains(target)) return;
      closedInCycle = true;
      onCloseRef.current();
    }
    const popEscape = pushEscapeHandler(() => {
      if (closedInCycle) return;
      closedInCycle = true;
      onCloseRef.current();
    });
    window.addEventListener("pointerdown", onOutsidePress, true);
    window.addEventListener("mousedown", onOutsidePress, true);
    return () => {
      window.removeEventListener("pointerdown", onOutsidePress, true);
      window.removeEventListener("mousedown", onOutsidePress, true);
      popEscape();
    };
  }, [open]);

  return (
    <>
      <span ref={markerRef} className="hidden" aria-hidden="true" />
      {mounted &&
        createPortal(
          <div
            ref={shellRef}
            data-no-drag
            data-motion-mode={isInstantMotion ? "instant" : motion.paradigm}
            onPointerDown={(e) => e.stopPropagation()}
            onMouseDown={(e) => e.stopPropagation()}
            className={`mio-slot-float fixed ${Z_CLASS.popover} overflow-hidden`}
            style={{
              left: 0,
              top: 0,
              width: 0,
              height: 0,
              borderRadius: DEFAULT_TARGET_CORNER_PX,
              opacity: 0,
              pointerEvents: open ? "auto" : "none",
            }}
          >
            <div
              ref={scalerRef}
              className="absolute left-0 top-0"
              style={{
                width: "max-content",
                transformOrigin: "top left",
                willChange: isInstantMotion ? "auto" : "transform, opacity",
              }}
            >
              <div
                ref={contentRef}
                className={`mio-scroll-hidden overscroll-contain overflow-y-auto p-2 ${widthClass}`}
              >
                {children}
              </div>
            </div>
          </div>,
          document.body,
        )}
    </>
  );
}
