import { useEffect, useRef, useState, type PointerEvent as ReactPointerEvent } from "react";
import { Z_CLASS } from "../core/layers";

export interface ResizeHandleProps {
  side: "left" | "right";
  onResize: (deltaX: number) => void;
  onReset?: () => void;
  onDraggingChange?: (dragging: boolean) => void;
  label?: string;
}

/**
 * Linear / Cursor 风格边缘拖拽调宽手柄：
 * 默认隐形（6px 热区），悬停或拖拽时亮出极细主题色指示线，双击复位默认宽度。
 */
export function ResizeHandle({
  side,
  onResize,
  onReset,
  onDraggingChange,
  label = "拖拽调整宽度（双击复位）",
}: ResizeHandleProps) {
  const [dragging, setDragging] = useState(false);
  const mountedRef = useRef(true);
  const cleanupDragRef = useRef<(() => void) | null>(null);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      cleanupDragRef.current?.();
    };
  }, []);

  function handlePointerDown(e: ReactPointerEvent<HTMLDivElement>) {
    if (e.pointerType === "touch") return;
    e.preventDefault();
    cleanupDragRef.current?.();
    const target = e.currentTarget;
    target.setPointerCapture(e.pointerId);
    setDragging(true);
    onDraggingChange?.(true);
    let lastX = e.clientX;
    let cleaned = false;
    document.body.style.cursor = "col-resize";
    document.body.style.userSelect = "none";

    function onMove(ev: PointerEvent) {
      const dx = ev.clientX - lastX;
      lastX = ev.clientX;
      if (dx !== 0) onResize(dx);
    }

    function cleanup() {
      if (cleaned) return;
      cleaned = true;
      cleanupDragRef.current = null;
      if (mountedRef.current) setDragging(false);
      onDraggingChange?.(false);
      document.body.style.cursor = "";
      document.body.style.userSelect = "";
      target.removeEventListener("pointermove", onMove);
      target.removeEventListener("pointerup", cleanup);
      target.removeEventListener("pointercancel", cleanup);
      target.removeEventListener("lostpointercapture", cleanup);
    }

    cleanupDragRef.current = cleanup;
    target.addEventListener("pointermove", onMove);
    target.addEventListener("pointerup", cleanup);
    target.addEventListener("pointercancel", cleanup);
    target.addEventListener("lostpointercapture", cleanup);
  }

  return (
    <div
      role="separator"
      aria-orientation="vertical"
      aria-label={label}
      title={label}
      data-dragging={dragging ? "true" : undefined}
      onPointerDown={handlePointerDown}
      onDoubleClick={onReset}
      className={`mio-edge-resize-handle absolute inset-y-0 ${Z_CLASS.frame} w-mio-md select-none ${
        side === "right" ? "-right-mio-xs" : "-left-mio-xs"
      }`}
    />
  );
}
