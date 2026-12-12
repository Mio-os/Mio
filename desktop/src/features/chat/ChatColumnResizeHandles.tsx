import {
  useEffect,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
  type RefObject,
  type WheelEvent as ReactWheelEvent,
} from "react";
import { showToast } from "@/designsystem";
import { CHAT_COLUMN_MAX_W, CHAT_COLUMN_MIN_W, useLayoutStore } from "@/store/layoutStore";

interface ChatColumnResizeHandlesProps {
  stageRef: RefObject<HTMLDivElement | null>;
  scrollElementRef: RefObject<HTMLDivElement | null>;
}

function getHorizontalPad(): number {
  return typeof window !== "undefined" && window.innerWidth < 640 ? 32 : 48;
}

/**
 * 聊天正文列左右外缘对称拖拽调宽手柄（借鉴 DeepSeek Harness）：
 * - 定位在内容区外侧安全边距内，不遮挡气泡选字与输入框交互；
 * - 左/右任一侧拖拽均以中心对称 1:1 跟手缩放，同步驱动气泡时间线与悬浮输入舱；
 * - 悬停手柄滚轮时自动透传给聊天时间线，绝不卡死滚动；
 * - 双击任一侧手柄即可一键恢复默认自适应宽距。
 */
export function ChatColumnResizeHandles({
  stageRef,
  scrollElementRef,
}: ChatColumnResizeHandlesProps) {
  const frameRef = useRef<HTMLDivElement>(null);
  const [canResize, setCanResize] = useState(false);
  const [dragging, setDragging] = useState(false);
  const [liveWidth, setLiveWidth] = useState<number | null>(null);

  useEffect(() => {
    const stage = stageRef.current;
    if (!stage) return;
    const check = () => {
      setCanResize(stage.clientWidth >= CHAT_COLUMN_MIN_W + getHorizontalPad() + 16);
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
  }, [stageRef]);

  function handleWheel(e: ReactWheelEvent<HTMLDivElement>) {
    const scroller = scrollElementRef.current;
    if (!scroller) return;
    const scale = e.deltaMode === 1 ? 28 : e.deltaMode === 2 ? scroller.clientHeight : 1;
    scroller.scrollBy({ top: e.deltaY * scale, left: e.deltaX * scale });
  }

  function startDrag(side: "left" | "right", e: ReactPointerEvent<HTMLDivElement>) {
    if (e.button !== 0) return;
    e.preventDefault();
    const frameEl = frameRef.current;
    const stageEl = stageRef.current;
    if (!frameEl || !stageEl) return;

    const target = e.currentTarget;
    target.setPointerCapture(e.pointerId);

    const startX = e.clientX;
    const startWidth = Math.round(frameEl.getBoundingClientRect().width);
    const maxWidth = Math.min(
      CHAT_COLUMN_MAX_W,
      Math.max(CHAT_COLUMN_MIN_W, Math.floor(stageEl.clientWidth - getHorizontalPad())),
    );

    setDragging(true);
    setLiveWidth(startWidth);
    document.body.style.cursor = "col-resize";
    document.body.style.userSelect = "none";

    const onMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const deltaW = side === "right" ? dx * 2 : -dx * 2;
      const next = Math.max(
        CHAT_COLUMN_MIN_W,
        Math.min(maxWidth, Math.round(startWidth + deltaW)),
      );
      useLayoutStore.getState().setChatColumnWidth(next);
      setLiveWidth(next);
    };

    const onUp = () => {
      setDragging(false);
      setLiveWidth(null);
      document.body.style.cursor = "";
      document.body.style.userSelect = "";
      target.removeEventListener("pointermove", onMove);
      target.removeEventListener("pointerup", onUp);
      target.removeEventListener("pointercancel", onUp);
    };

    target.addEventListener("pointermove", onMove);
    target.addEventListener("pointerup", onUp);
    target.addEventListener("pointercancel", onUp);
  }

  function handleReset() {
    useLayoutStore.getState().resetChatColumnWidth();
    showToast("已恢复默认内容宽距", "info");
  }

  if (!canResize) return null;

  return (
    <div className="pointer-events-none absolute inset-x-0 bottom-0 top-[var(--mio-top-bar-inset,54px)] z-10 px-4 sm:px-6">
      <div
        ref={frameRef}
        className="relative mx-auto h-full w-full max-w-[var(--mio-chat-column)]"
      >
        {/* 左侧边缘调宽热区 */}
        <div
          role="separator"
          aria-orientation="vertical"
          aria-label="拖动调整聊天内容区宽度（双击恢复默认）"
          title="拖动调整内容宽距（双击恢复默认）"
          data-dragging={dragging ? "true" : undefined}
          onPointerDown={(e) => startDrag("left", e)}
          onDoubleClick={handleReset}
          onWheel={handleWheel}
          className="mio-col-resize-handle pointer-events-auto absolute inset-y-0 -left-[16px] w-[16px] select-none"
        />

        {/* 右侧边缘调宽热区 */}
        <div
          role="separator"
          aria-orientation="vertical"
          aria-label="拖动调整聊天内容区宽度（双击恢复默认）"
          title="拖动调整内容宽距（双击恢复默认）"
          data-dragging={dragging ? "true" : undefined}
          onPointerDown={(e) => startDrag("right", e)}
          onDoubleClick={handleReset}
          onWheel={handleWheel}
          className="mio-col-resize-handle pointer-events-auto absolute inset-y-0 -right-[16px] w-[16px] select-none"
        />

        {/* 仅拖拽时浮现的实时像素宽度提示胶囊 */}
        {dragging && liveWidth != null && (
          <div className="mio-slot-pill absolute left-1/2 top-3 -translate-x-1/2 rounded-full px-3 py-1 font-mono text-[11.5px] text-[var(--mio-text)]">
            {liveWidth} px · 双击复位
          </div>
        )}
      </div>
    </div>
  );
}
