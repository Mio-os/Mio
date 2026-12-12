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

// 1:1 对齐安卓 `MorphPopupMath.kt` 物理规格（临界阻尼弹簧：无超调、亚像素收尾）
const OPEN_STIFFNESS = 520;
const CLOSE_STIFFNESS = 650;
const SETTLE_EPSILON = 0.0015;
const TARGET_CORNER_PX = 20;
const VIEWPORT_MARGIN_PX = 12;
const ANCHOR_GAP_PX = 6;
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
  const left = clamp(rawLeft, VIEWPORT_MARGIN_PX, Math.max(VIEWPORT_MARGIN_PX, vw - VIEWPORT_MARGIN_PX - contentW));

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
  const top = clamp(rawTop, VIEWPORT_MARGIN_PX, Math.max(VIEWPORT_MARGIN_PX, vh - VIEWPORT_MARGIN_PX - contentH));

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
 * 统一流式变形毛玻璃浮层（1:1 对齐安卓 `MorphPopup.kt` + `MorphPopupMath.kt`）：
 * - 锚点感知防冲突：自动识别触发图标容器，再次点击同一图标平稳收起（彻底根除 mousedown/click 打架）；
 * - 图标 ↔ 菜单卡片双向临界阻尼弹簧变形：点击从圆形图标原地顺滑长成毛玻璃卡片，收起原路缩回图标内；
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
  const scalerRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);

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

  function applyMorphFrame(p: number) {
    const shell = shellRef.current;
    const scaler = scalerRef.current;
    const content = contentRef.current;
    const anchorEl = resolveAnchorEl();
    if (!shell || !scaler || !content || !anchorEl) return;

    const aRect = anchorEl.getBoundingClientRect();
    const contentW = Math.max(1, content.offsetWidth);
    const contentH = Math.max(1, content.offsetHeight);
    if (aRect.width <= 0 || aRect.height <= 0) return;

    const anchor: BoxRect = {
      left: aRect.left,
      top: aRect.top,
      right: aRect.right,
      bottom: aRect.bottom,
      width: aRect.width,
      height: aRect.height,
    };
    const target = computeTargetRect(anchor, contentW, contentH, align, side);
    const clampedP = clamp(p, 0, 1);

    const left = lerp(anchor.left, target.left, clampedP);
    const top = lerp(anchor.top, target.top, clampedP);
    const right = lerp(anchor.right, target.right, clampedP);
    const bottom = lerp(anchor.bottom, target.bottom, clampedP);
    const w = Math.max(1, right - left);
    const h = Math.max(1, bottom - top);

    const anchorCorner = Math.min(anchor.width, anchor.height) / 2;
    const cornerRadius = clamp(lerp(anchorCorner, TARGET_CORNER_PX, clampedP), 0, Math.min(w, h) / 2);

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

    scaler.style.transform = `translate3d(${tx}px, ${ty}px, 0) scale(${scale})`;
    scaler.style.opacity = `${contentAlpha}`;
  }

  // 驱动展开（0 -> 1）与收回（1 -> 0）临界阻尼弹簧动画
  useLayoutEffect(() => {
    if (!mounted) return;
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }

    const target = open ? 1 : 0;
    const stiffness = open ? OPEN_STIFFNESS : CLOSE_STIFFNESS;

    // 变形期关闭 CSS transition，由 rAF 弹簧逐帧驱动，避免与 CSS 过渡叠加抖动
    if (shellRef.current) {
      shellRef.current.style.transition = "none";
    }

    // 首帧立即按当前 progress 定位，消除任何一帧跳闪
    applyMorphFrame(progressRef.current);

    let lastTime = performance.now();
    function tick(now: number) {
      const dt = Math.min(0.05, Math.max(0.001, (now - lastTime) / 1000));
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
          // 展开稳态后开启轻量高度过渡，切换二级菜单时自然伸缩（对齐 animateSizeChanges）
          shellRef.current.style.transition =
            "height 180ms cubic-bezier(0.2, 0.8, 0.2, 1), top 180ms cubic-bezier(0.2, 0.8, 0.2, 1)";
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
  }, [open, mounted, align, side]);

  // 内容区高度动态变化（如配置盒切二级页）与窗口缩放时实时重排
  useEffect(() => {
    if (!mounted) return;
    const content = contentRef.current;
    const update = () => applyMorphFrame(progressRef.current);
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
              width: 0,
              height: 0,
              borderRadius: TARGET_CORNER_PX,
              opacity: 0,
              pointerEvents: open ? "auto" : "none",
              willChange: "left, top, width, height, border-radius, opacity",
            }}
          >
            <div
              ref={scalerRef}
              className="absolute left-0 top-0"
              style={{
                width: "max-content",
                transformOrigin: "top left",
                willChange: "transform, opacity",
              }}
            >
              <div ref={contentRef} className={`p-2 ${widthClass}`}>
                {children}
              </div>
            </div>
          </div>,
          document.body,
        )}
    </>
  );
}
