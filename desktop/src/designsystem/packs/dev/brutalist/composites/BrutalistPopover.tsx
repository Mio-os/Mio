import { useEffect, useLayoutEffect, useRef } from "react";
import { createPortal } from "react-dom";
import { pushEscapeHandler } from "../../../../components/escapeStack";
import type { PopoverProps } from "../../../../components/Popover";
import {
  computeTargetRect,
  readVisualViewportBounds,
  type BoxRect,
} from "../../../../components/popoverMath";
import { Z_CLASS } from "../../../../core/layers";
import { getActiveAppliedStylePack } from "../../../../core/stylePackApplier";
import { surfaceSlotClass } from "../../../../components/Surface";
import { BRUTALIST_HARD_SHADOW_BOX_STYLE } from "../brutalistStyles";

/**
 * 粗野主义（`dev_brutalist`）原生浮层容器：
 * - `instant` 0ms 直切显隐（零缓动、关闭同步卸载）；
 * - 0px 直角粗黑硬框与 0 模糊硬偏移阴影，保留 `.mio-slot-dialog-surface`、rAF 节流重排、
 *   无约束 `max-content` 内测容器、视口钳位、LIFO Escape 栈与外部点击关闭。
 */
export function BrutalistPopover({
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
  const contentRef = useRef<HTMLDivElement>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  function resolveAnchorEl(): HTMLElement | null {
    return anchorRef?.current ?? markerRef.current?.parentElement ?? null;
  }

  function syncLayout() {
    const shell = shellRef.current;
    const content = contentRef.current;
    const anchorEl = resolveAnchorEl();
    if (!shell || !content || !anchorEl) return;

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
    if (aRect.width <= 0 || aRect.height <= 0) return;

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

    shell.style.left = `${target.left}px`;
    shell.style.top = `${target.top}px`;
    shell.style.width = `${target.width}px`;
    shell.style.height = `${target.height}px`;
    shell.style.opacity = "1";
  }

  useLayoutEffect(() => {
    if (!open) return;
    syncLayout();
  }, [open, align, side, mobileCentered]);

  useEffect(() => {
    if (!open) return;
    const content = contentRef.current;
    let rafId = 0;
    const scheduleLayout = () => {
      if (rafId) return;
      rafId = requestAnimationFrame(() => {
        rafId = 0;
        syncLayout();
      });
    };
    const onScroll = (e: Event) => {
      if (shellRef.current?.contains(e.target as Node | null)) return;
      scheduleLayout();
    };
    const ro =
      content && typeof ResizeObserver !== "undefined"
        ? new ResizeObserver(scheduleLayout)
        : null;
    if (content && ro) ro.observe(content);
    window.addEventListener("resize", scheduleLayout);
    window.addEventListener("scroll", onScroll, true);
    const vv = window.visualViewport;
    vv?.addEventListener("resize", scheduleLayout);
    vv?.addEventListener("scroll", scheduleLayout);
    return () => {
      if (rafId) cancelAnimationFrame(rafId);
      ro?.disconnect();
      window.removeEventListener("resize", scheduleLayout);
      window.removeEventListener("scroll", onScroll, true);
      vv?.removeEventListener("resize", scheduleLayout);
      vv?.removeEventListener("scroll", scheduleLayout);
    };
  }, [open, align, side, mobileCentered]);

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
      {open &&
        typeof document !== "undefined" &&
        createPortal(
          <div
            ref={shellRef}
            data-no-drag
            data-motion-mode="instant"
            data-popover-transition="instant"
            onPointerDown={(e) => e.stopPropagation()}
            onMouseDown={(e) => e.stopPropagation()}
            className={`${surfaceSlotClass("dialogSurface")} fixed ${Z_CLASS.popover} overflow-hidden rounded-none`}
            style={{
              ...BRUTALIST_HARD_SHADOW_BOX_STYLE,
              backgroundColor: "var(--mio-pack-brutalist-surface)",
              left: 0,
              top: 0,
              opacity: 1,
              transition: "none",
            }}
          >
            <div className="absolute left-0 top-0" style={{ width: "max-content" }}>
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
