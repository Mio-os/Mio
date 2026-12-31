import {
  useEffect,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
  type RefObject,
  type WheelEvent as ReactWheelEvent,
} from "react";
import { Z_CLASS } from "../core/layers";
import { Surface } from "./Surface";
import { showToast } from "./ToastHost";

export interface ColumnResizeHandlesProps {
  /** 外层定位舞台容器（需 `relative`） */
  stageRef: RefObject<HTMLDivElement | null>;
  /** 内部实际滚动容器，用于滚轮事件无缝透传 */
  scrollElementRef: RefObject<HTMLDivElement | null>;
  /** 驱动列宽的 CSS 变量名，如 `--mio-chat-column` / `--mio-page-column` */
  cssVar: string;
  minWidth: number;
  maxWidth: number;
  onChangeWidth: (width: number) => void;
  onResetWidth: () => void;
  /** 与滚动区一致的水平内边距类，默认 `px-4 sm:px-6` */
  padClassName?: string;
  /** 计算最大允许宽距时预留的水平边距（px），未传则按断点 32/48 自动计算 */
  horizontalPadPx?: number;
  /** 顶部偏移类，默认对齐顶栏安全区 `top-[var(--mio-top-bar-inset)]` */
  topOffsetClass?: string;
  label?: string;
  resetToast?: string;
}

function defaultHorizontalPad(): number {
  return typeof window !== "undefined" && window.innerWidth < 640 ? 32 : 48;
}

/**
 * 全站统一内容列左右外缘对称拖拽调宽手柄（借鉴 DeepSeek Harness）：
 * - 定位在内容区外侧安全边距内，不遮挡正文选字、输入表单与右侧滚动条；
 * - 拖动左/右任一侧均以中心对称 1:1 跟手缩放，拖拽时浮现实时像素宽度胶囊；
 * - 悬停手柄滚轮时自动透传给内部滚动容器，绝不卡死滚动；
 * - 双击任一侧手柄一键恢复默认自适应宽距。
 */
export function ColumnResizeHandles({
  stageRef,
  scrollElementRef,
  cssVar,
  minWidth,
  maxWidth: maxWidthLimit,
  onChangeWidth,
  onResetWidth,
  padClassName = "px-4 sm:px-6",
  horizontalPadPx,
  topOffsetClass = "top-[var(--mio-top-bar-inset)]",
  label = "拖动调整内容宽距（双击恢复默认）",
  resetToast = "已恢复默认内容宽距",
}: ColumnResizeHandlesProps) {
  const frameRef = useRef<HTMLDivElement>(null);
  const mountedRef = useRef(true);
  const cleanupDragRef = useRef<(() => void) | null>(null);
  const [canResize, setCanResize] = useState(false);
  const [dragging, setDragging] = useState(false);
  const [liveWidth, setLiveWidth] = useState<number | null>(null);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      cleanupDragRef.current?.();
    };
  }, []);

  useEffect(() => {
    if (!canResize) cleanupDragRef.current?.();
  }, [canResize]);

  useEffect(() => {
    const stage = stageRef.current;
    if (!stage) return;
    const check = () => {
      const pad = horizontalPadPx ?? defaultHorizontalPad();
      setCanResize(stage.clientWidth >= minWidth + pad + 16);
    };
    check();
    if (typeof ResizeObserver === "undefined") return;
    let rafId = 0;
    const ro = new ResizeObserver(() => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        check();
      });
    });
    ro.observe(stage);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, [stageRef, minWidth, horizontalPadPx]);

  function handleWheel(e: ReactWheelEvent<HTMLDivElement>) {
    const scroller = scrollElementRef.current;
    if (!scroller) return;
    const scale = e.deltaMode === 1 ? 28 : e.deltaMode === 2 ? scroller.clientHeight : 1;
    scroller.scrollBy({ top: e.deltaY * scale, left: e.deltaX * scale });
  }

  function startDrag(side: "left" | "right", e: ReactPointerEvent<HTMLDivElement>) {
    if (e.pointerType === "touch" || e.button !== 0) return;
    e.preventDefault();
    cleanupDragRef.current?.();
    const frameEl = frameRef.current;
    const stageEl = stageRef.current;
    if (!frameEl || !stageEl) return;

    const target = e.currentTarget;
    target.setPointerCapture(e.pointerId);

    const startX = e.clientX;
    const startWidth = Math.round(frameEl.getBoundingClientRect().width);
    const pad = horizontalPadPx ?? defaultHorizontalPad();
    const maxAllowed = Math.min(
      maxWidthLimit,
      Math.max(minWidth, Math.floor(stageEl.clientWidth - pad)),
    );
    let cleaned = false;

    setDragging(true);
    setLiveWidth(startWidth);
    document.body.style.cursor = "col-resize";
    document.body.style.userSelect = "none";

    const onMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const deltaW = side === "right" ? dx * 2 : -dx * 2;
      const next = Math.max(minWidth, Math.min(maxAllowed, Math.round(startWidth + deltaW)));
      onChangeWidth(next);
      setLiveWidth(next);
    };

    const cleanup = () => {
      if (cleaned) return;
      cleaned = true;
      cleanupDragRef.current = null;
      if (mountedRef.current) {
        setDragging(false);
        setLiveWidth(null);
      }
      document.body.style.cursor = "";
      document.body.style.userSelect = "";
      target.removeEventListener("pointermove", onMove);
      target.removeEventListener("pointerup", cleanup);
      target.removeEventListener("pointercancel", cleanup);
      target.removeEventListener("lostpointercapture", cleanup);
    };

    cleanupDragRef.current = cleanup;
    target.addEventListener("pointermove", onMove);
    target.addEventListener("pointerup", cleanup);
    target.addEventListener("pointercancel", cleanup);
    target.addEventListener("lostpointercapture", cleanup);
  }

  function handleReset() {
    onResetWidth();
    showToast(resetToast, "info");
  }

  if (!canResize) return null;

  return (
    <div
      className={`pointer-events-none absolute inset-x-0 bottom-0 ${topOffsetClass} ${Z_CLASS.content} ${padClassName}`}
    >
      <div
        ref={frameRef}
        style={{ maxWidth: `var(${cssVar})` }}
        className="relative mx-auto h-full w-full"
      >
        <div
          role="separator"
          aria-orientation="vertical"
          aria-label={label}
          title={label}
          data-dragging={dragging ? "true" : undefined}
          onPointerDown={(e) => startDrag("left", e)}
          onDoubleClick={handleReset}
          onWheel={handleWheel}
          className="mio-col-resize-handle pointer-events-auto absolute inset-y-0 -left-mio-base w-mio-base select-none"
        />

        <div
          role="separator"
          aria-orientation="vertical"
          aria-label={label}
          title={label}
          data-dragging={dragging ? "true" : undefined}
          onPointerDown={(e) => startDrag("right", e)}
          onDoubleClick={handleReset}
          onWheel={handleWheel}
          className="mio-col-resize-handle pointer-events-auto absolute inset-y-0 -right-mio-base w-mio-base select-none"
        />

        {dragging && liveWidth != null && (
          <Surface
            slot="pill"
            radius="pill"
            className="absolute left-1/2 top-mio-compact -translate-x-1/2 px-mio-compact py-mio-xs font-mono text-mio-xs text-[var(--mio-text)]"
          >
            {liveWidth} px · 双击复位
          </Surface>
        )}
      </div>
    </div>
  );
}
