import {
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
  type RefObject,
} from "react";
import { createPortal } from "react-dom";

interface PopoverProps {
  open: boolean;
  onClose: () => void;
  align?: "left" | "right";
  side?: "top" | "bottom";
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

interface CachedGeometry {
  target: BoxRect;
  originX: number;
  originY: number;
  pullX: number;
  pullY: number;
}

// 临界阻尼弹簧参数（ζ = 1，无超调、亚像素收尾），全程仅驱动纯 GPU 合成属性 transform + opacity
const OPEN_STIFFNESS = 560;
const CLOSE_STIFFNESS = 680;
const SETTLE_EPSILON = 0.002;
const TARGET_CORNER_PX = 20;
const VIEWPORT_MARGIN_PX = 12;
const ANCHOR_GAP_PX = 6;
const START_SCALE = 0.84;

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

/** 临界阻尼谐振子解析步进（ζ = 1，60/120/240Hz 均无条件稳定、零超调）。 */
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

function computeTargetRect(
  anchor: BoxRect,
  contentW: number,
  contentH: number,
  align: "left" | "right",
  side: "top" | "bottom",
): BoxRect {
  const vw = Math.max(window.innerWidth, contentW + VIEWPORT_MARGIN_PX * 2);
  const vh = Math.max(window.innerHeight, contentH + VIEWPORT_MARGIN_PX * 2);

  const rawLeft = align === "left" ? anchor.left : anchor.right - contentW;
  const left = clamp(
    rawLeft,
    VIEWPORT_MARGIN_PX,
    Math.max(VIEWPORT_MARGIN_PX, vw - VIEWPORT_MARGIN_PX - contentW),
  );

  const belowTop = anchor.bottom + ANCHOR_GAP_PX;
  const aboveTop = anchor.top - ANCHOR_GAP_PX - contentH;
  const fitsBelow = belowTop + contentH <= vh - VIEWPORT_MARGIN_PX;
  const fitsAbove = aboveTop >= VIEWPORT_MARGIN_PX;

  let rawTop: number;
  if (side === "top") {
    rawTop = fitsAbove ? aboveTop : fitsBelow ? belowTop : aboveTop;
  } else {
    rawTop = fitsBelow ? belowTop : fitsAbove ? aboveTop : belowTop;
  }
  const top = clamp(
    rawTop,
    VIEWPORT_MARGIN_PX,
    Math.max(VIEWPORT_MARGIN_PX, vh - VIEWPORT_MARGIN_PX - contentH),
  );

  return {
    left,
    top,
    right: left + contentW,
    bottom: top + contentH,
    width: contentW,
    height: contentH,
  };
}

/**
 * 统一 GPU 合成毛玻璃浮层（零逐帧回流、零毛玻璃纹理重建）：
 * - 锚点感知防冲突：自动识别触发图标容器，再次点击同一图标平稳收起；
 * - 仅在打开及尺寸变化时测量 1 次几何，动画帧全程只改 `transform` 与 `opacity`，彻底根除冷启首帧掉帧；
 * - Portal 挂至 `document.body`，不被任何祖先 `overflow` 或 `backdrop-filter` 裁切。
 */
export function Popover({
  open,
  onClose,
  align = "right",
  side = "bottom",
  widthClass = "w-[280px]",
  anchorRef,
  children,
}: PopoverProps) {
  const markerRef = useRef<HTMLSpanElement>(null);
  const shellRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const geoRef = useRef<CachedGeometry | null>(null);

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

  /** 仅在打开瞬间或内容尺寸变化时测量一次，并直接把外壳定到最终尺寸与位置。 */
  function measureAndPlace(): CachedGeometry | null {
    const shell = shellRef.current;
    const content = contentRef.current;
    const anchorEl = resolveAnchorEl();
    if (!shell || !content || !anchorEl) return null;

    const aRect = anchorEl.getBoundingClientRect();
    shell.style.width = "auto";
    shell.style.height = "auto";
    const contentW = Math.max(1, content.offsetWidth);
    const contentH = Math.max(1, content.offsetHeight);
    if (aRect.width <= 0 || aRect.height <= 0) return null;

    const anchor: BoxRect = {
      left: aRect.left,
      top: aRect.top,
      right: aRect.right,
      bottom: aRect.bottom,
      width: aRect.width,
      height: aRect.height,
    };
    const target = computeTargetRect(anchor, contentW, contentH, align, side);
    const ax = anchor.left + anchor.width / 2;
    const ay = anchor.top + anchor.height / 2;
    const originX = clamp(ax - target.left, 0, target.width);
    const originY = clamp(ay - target.top, 0, target.height);
    const pullX = clamp(ax - (target.left + originX), -18, 18);
    const pullY = clamp(ay - (target.top + originY), -18, 18);

    shell.style.left = `${target.left}px`;
    shell.style.top = `${target.top}px`;
    shell.style.width = `${target.width}px`;
    shell.style.height = `${target.height}px`;
    shell.style.transformOrigin = `${originX}px ${originY}px`;

    const geo: CachedGeometry = { target, originX, originY, pullX, pullY };
    geoRef.current = geo;
    return geo;
  }

  /** 纯 GPU 合成帧写入：绝不读任何布局属性、绝不改 width/height/left/top。 */
  function applyGpuFrame(p: number) {
    const shell = shellRef.current;
    const geo = geoRef.current;
    if (!shell || !geo) return;

    const clampedP = clamp(p, 0, 1);
    if (clampedP >= 1) {
      shell.style.transform = "none";
      shell.style.opacity = "1";
      return;
    }
    const scale = lerp(START_SCALE, 1, clampedP);
    const tx = lerp(geo.pullX, 0, clampedP);
    const ty = lerp(geo.pullY, 0, clampedP);
    const alpha = clamp(clampedP / 0.34, 0, 1);

    shell.style.transform = `translate3d(${tx}px, ${ty}px, 0) scale(${scale})`;
    shell.style.opacity = `${alpha}`;
  }

  // 驱动展开（0 -> 1）与收回（1 -> 0）纯 GPU 合成弹簧动画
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
    measureAndPlace();
    applyGpuFrame(progressRef.current);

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

      if (Math.abs(nextPos - target) <= SETTLE_EPSILON && Math.abs(nextVel) <= 0.025) {
        progressRef.current = target;
        velocityRef.current = 0;
        applyGpuFrame(target);
        rafRef.current = null;
        if (openRef.current && shellRef.current) {
          shellRef.current.style.transition =
            "height 170ms cubic-bezier(0.2, 0.8, 0.2, 1), top 170ms cubic-bezier(0.2, 0.8, 0.2, 1)";
        }
        if (!openRef.current) {
          setMounted(false);
        }
        return;
      }

      applyGpuFrame(nextPos);
      rafRef.current = requestAnimationFrame(tick);
    }

    rafRef.current = requestAnimationFrame(tick);

    return () => {
      if (rafRef.current !== null) {
        cancelAnimationFrame(rafRef.current);
        rafRef.current = null;
      }
    };
  }, [open, mounted, align, side]);

  // 内容区高度动态变化（如配置盒切二级页）与窗口缩放时重测一次位置与尺寸
  useEffect(() => {
    if (!mounted) return;
    const content = contentRef.current;
    const update = () => {
      measureAndPlace();
      if (rafRef.current === null) {
        applyGpuFrame(progressRef.current);
      }
    };
    const ro = content ? new ResizeObserver(update) : null;
    if (content && ro) ro.observe(content);
    window.addEventListener("resize", update);
    return () => {
      ro?.disconnect();
      window.removeEventListener("resize", update);
    };
  }, [mounted, align, side]);

  // 点外部自动收起：自动排除触发按钮容器自身，避免按下关闭 + 松开重开打架
  useEffect(() => {
    if (!open) return;
    function onPointerDown(e: MouseEvent) {
      const target = e.target as Node | null;
      if (!target) return;
      if (shellRef.current?.contains(target)) return;
      if (resolveAnchorEl()?.contains(target)) return;
      onCloseRef.current();
    }
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === "Escape") onCloseRef.current();
    }
    window.addEventListener("mousedown", onPointerDown, true);
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.removeEventListener("mousedown", onPointerDown, true);
      window.removeEventListener("keydown", onKeyDown);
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
            onMouseDown={(e) => e.stopPropagation()}
            className="mio-slot-float fixed z-40 overflow-hidden"
            style={{
              left: 0,
              top: 0,
              borderRadius: TARGET_CORNER_PX,
              opacity: 0,
              pointerEvents: open ? "auto" : "none",
              willChange: "transform, opacity",
            }}
          >
            <div ref={contentRef} className={`p-2 ${widthClass}`}>
              {children}
            </div>
          </div>,
          document.body,
        )}
    </>
  );
}
