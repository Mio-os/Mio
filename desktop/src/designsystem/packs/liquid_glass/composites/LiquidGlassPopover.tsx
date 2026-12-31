import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { pushEscapeHandler } from "../../../components/escapeStack";
import type { PopoverProps } from "../../../components/Popover";
import {
  clamp,
  CLOSE_STIFFNESS,
  computeTargetRect,
  CONTENT_REVEAL_SPAN,
  CONTENT_REVEAL_START,
  DEFAULT_FADE_DURATION_MS,
  DEFAULT_TARGET_CORNER_PX,
  FADE_OFFSET_Y_PX,
  FADE_TRANSITION_CSS,
  lerp,
  MIN_MORPH_SCALE,
  OPEN_STIFFNESS,
  parseCssDurationMs,
  readVisualViewportBounds,
  SETTLE_EPSILON,
  stepCriticalSpring,
  SURFACE_REVEAL_END,
  type BoxRect,
  type MorphGeometry,
} from "../../../components/popoverMath";
import { surfaceSlotClass } from "../../../components/Surface";
import { Z_CLASS } from "../../../core/layers";
import type { PopoverTransitionMode } from "../../../core/stylePack";
import { getActiveAppliedStylePack } from "../../../core/stylePackApplier";
import { useStylePackMotion } from "../../../core/stylePackContext";

/**
 * 液态玻璃原生光学浮层容器（`morph_spring` 临界阻尼弹簧形变 + `fade` / `instant` 全协议兼容）：
 * - 从锚点胶囊原地平滑折射展开至超椭圆光学水晶面板，收起沿弹簧原路回缩；
 * - 严格尊重 `data-motion-mode="instant"` 与 `prefers-reduced-motion: reduce`，挂于 `document.body` Portal + LIFO Escape 栈。
 */
export function LiquidGlassPopover({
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
  const instantDomMode =
    typeof document !== "undefined" && document.documentElement.dataset.motionMode === "instant";
  const popoverTransition: PopoverTransitionMode =
    motion.paradigm === "instant" || motion.popoverTransition === "instant" || instantDomMode
      ? "instant"
      : motion.popoverTransition === "morph_spring"
        ? "morph_spring"
        : "fade";
  const isInstantMotion = popoverTransition === "instant";

  const [mounted, setMounted] = useState(open);
  const progressRef = useRef(open ? 1 : 0);
  const velocityRef = useRef(0);
  const rafRef = useRef<number | null>(null);
  const fadeTimerRef = useRef<number | null>(null);
  const openRef = useRef(open);
  openRef.current = open;
  const transitionRef = useRef<PopoverTransitionMode>(popoverTransition);
  transitionRef.current = popoverTransition;
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  if (open && !mounted) setMounted(true);

  function resolveAnchorEl(): HTMLElement | null {
    return anchorRef?.current ?? markerRef.current?.parentElement ?? null;
  }

  function measureGeometry(): MorphGeometry | null {
    const content = contentRef.current;
    const anchorEl = resolveAnchorEl();
    if (!content || !anchorEl) return null;
    const aRect = anchorEl.getBoundingClientRect();
    const vp = readVisualViewportBounds();
    const { viewportEdgeGapPx } = getActiveAppliedStylePack().tokens.baselines;
    const isMobileCentered = mobileCentered && vp.width < 768;
    const rawMaxW = Math.max(120, Math.floor(vp.width - viewportEdgeGapPx * 2));
    const maxW = isMobileCentered ? Math.min(320, rawMaxW) : rawMaxW;
    const maxH = Math.max(120, Math.floor(vp.height - viewportEdgeGapPx * 2));
    content.style.width = isMobileCentered ? `${maxW}px` : "";
    content.style.maxWidth = `${maxW}px`;
    content.style.maxHeight = `min(var(--mio-popover-max-h), ${maxH}px)`;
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
    const target = computeTargetRect(
      anchor,
      contentW,
      contentH,
      isMobileCentered ? "center" : align,
      side,
    );
    const rawRadius =
      typeof document !== "undefined"
        ? parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--mio-radius-xl"))
        : NaN;
    const targetCorner =
      Number.isFinite(rawRadius) && rawRadius >= 0 ? rawRadius : DEFAULT_TARGET_CORNER_PX;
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

    shell.style.left = `${left}px`;
    shell.style.top = `${top}px`;
    shell.style.width = `${w}px`;
    shell.style.height = `${h}px`;
    shell.style.borderRadius = `${cornerRadius}px`;
    shell.style.opacity = `${clamp(clampedP / SURFACE_REVEAL_END, 0, 1)}`;
    shell.style.transform = "none";
    scaler.style.transform = `translate3d(${tx}px, ${ty}px, 0) scale(${scale})`;
    scaler.style.opacity = `${clamp((clampedP - CONTENT_REVEAL_START) / CONTENT_REVEAL_SPAN, 0, 1)}`;
  }

  function applyFadeFrame(visible: boolean) {
    const shell = shellRef.current;
    const scaler = scalerRef.current;
    const geo = geoRef.current;
    if (!shell || !scaler || !geo) return;
    const { anchor, target, targetCorner } = geo;
    const offsetY = target.top < anchor.top ? FADE_OFFSET_Y_PX : -FADE_OFFSET_Y_PX;
    shell.style.left = `${target.left}px`;
    shell.style.top = `${target.top}px`;
    shell.style.width = `${target.width}px`;
    shell.style.height = `${target.height}px`;
    shell.style.borderRadius = `${targetCorner}px`;
    shell.style.opacity = visible ? "1" : "0";
    shell.style.transform = visible ? "translate3d(0, 0, 0)" : `translate3d(0, ${offsetY}px, 0)`;
    scaler.style.transform = "translate3d(0px, 0px, 0) scale(1)";
    scaler.style.opacity = "1";
  }

  useLayoutEffect(() => {
    if (!mounted) return;
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
    if (fadeTimerRef.current !== null) {
      window.clearTimeout(fadeTimerRef.current);
      fadeTimerRef.current = null;
    }
    const target = open ? 1 : 0;
    const stiffness = open ? OPEN_STIFFNESS : CLOSE_STIFFNESS;
    if (shellRef.current) shellRef.current.style.transition = "none";

    measureGeometry();
    const prefersReducedMotion =
      typeof window !== "undefined" &&
      typeof window.matchMedia === "function" &&
      window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    const domInstant =
      typeof document !== "undefined" && document.documentElement.dataset.motionMode === "instant";
    const activeTransition: PopoverTransitionMode =
      prefersReducedMotion || domInstant || popoverTransition === "instant"
        ? "instant"
        : popoverTransition;

    if (activeTransition === "instant") {
      progressRef.current = target;
      velocityRef.current = 0;
      applyMorphFrame(target);
      if (!openRef.current) setMounted(false);
      return;
    }

    if (activeTransition === "fade") {
      const shell = shellRef.current;
      progressRef.current = target;
      velocityRef.current = 0;
      if (open) {
        if (shell) {
          shell.style.transition = "none";
          applyFadeFrame(false);
          void shell.offsetHeight;
          shell.style.transition = FADE_TRANSITION_CSS;
          applyFadeFrame(true);
        }
        return;
      }
      if (!shell) {
        setMounted(false);
        return;
      }
      shell.style.transition = FADE_TRANSITION_CSS;
      applyFadeFrame(false);

      let finished = false;
      const finishClose = () => {
        if (finished) return;
        finished = true;
        shell.removeEventListener("transitionend", onTransitionEnd);
        if (fadeTimerRef.current !== null) {
          window.clearTimeout(fadeTimerRef.current);
          fadeTimerRef.current = null;
        }
        if (!openRef.current) setMounted(false);
      };
      const onTransitionEnd = (e: TransitionEvent) => {
        if (e.target !== shell) return;
        if (e.propertyName === "opacity" || e.propertyName === "transform") {
          finishClose();
        }
      };
      shell.addEventListener("transitionend", onTransitionEnd);
      const rawFast =
        typeof document !== "undefined"
          ? getComputedStyle(document.documentElement).getPropertyValue("--mio-motion-fast")
          : "";
      const closeDelayMs = Math.max(0, parseCssDurationMs(rawFast) ?? DEFAULT_FADE_DURATION_MS) + 24;
      fadeTimerRef.current = window.setTimeout(finishClose, closeDelayMs);

      return () => {
        shell.removeEventListener("transitionend", onTransitionEnd);
        if (fadeTimerRef.current !== null) {
          window.clearTimeout(fadeTimerRef.current);
          fadeTimerRef.current = null;
        }
      };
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
        if (!openRef.current) setMounted(false);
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
  }, [open, mounted, align, side, mobileCentered, popoverTransition]);

  useEffect(() => {
    if (!mounted) return;
    const content = contentRef.current;
    let rafId = 0;
    const scheduleUpdate = () => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        measureGeometry();
        if (transitionRef.current === "fade") applyFadeFrame(openRef.current);
        else applyMorphFrame(progressRef.current);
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

  useEffect(() => {
    if (!open) return;
    let closedInCycle = false;
    function onOutsidePress(e: Event) {
      if (closedInCycle) return;
      const target = e.target as Node | null;
      if (!target) return;
      if (shellRef.current?.contains(target) || resolveAnchorEl()?.contains(target)) return;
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
        typeof document !== "undefined" &&
        createPortal(
          <div
            ref={shellRef}
            data-no-drag
            data-liquid-glass-popover="true"
            data-motion-mode={isInstantMotion ? "instant" : motion.paradigm}
            data-popover-transition={popoverTransition}
            onPointerDown={(e) => e.stopPropagation()}
            onMouseDown={(e) => e.stopPropagation()}
            className={`${surfaceSlotClass("dialogSurface")} fixed ${Z_CLASS.popover} overflow-hidden`}
            style={{
              left: 0,
              top: 0,
              width: 0,
              height: 0,
              borderRadius: DEFAULT_TARGET_CORNER_PX,
              opacity: 0,
              pointerEvents: open ? "auto" : "none",
              willChange: popoverTransition === "fade" ? "opacity, transform" : "auto",
            }}
          >
            <div
              ref={scalerRef}
              className="absolute left-0 top-0"
              style={{
                width: "max-content",
                transformOrigin: "top left",
                willChange: popoverTransition === "morph_spring" ? "transform, opacity" : "auto",
              }}
            >
              <div
                ref={contentRef}
                className={`mio-scroll-hidden overscroll-contain overflow-y-auto p-mio-md ${widthClass}`}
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
