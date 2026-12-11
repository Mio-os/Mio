import { useState, type PointerEvent as ReactPointerEvent } from "react";

interface ResizeHandleProps {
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

  function handlePointerDown(e: ReactPointerEvent<HTMLDivElement>) {
    e.preventDefault();
    const target = e.currentTarget;
    target.setPointerCapture(e.pointerId);
    setDragging(true);
    onDraggingChange?.(true);
    let lastX = e.clientX;
    document.body.style.cursor = "col-resize";
    document.body.style.userSelect = "none";

    function onMove(ev: PointerEvent) {
      const dx = ev.clientX - lastX;
      lastX = ev.clientX;
      if (dx !== 0) onResize(dx);
    }

    function onUp() {
      setDragging(false);
      onDraggingChange?.(false);
      document.body.style.cursor = "";
      document.body.style.userSelect = "";
      target.removeEventListener("pointermove", onMove);
      target.removeEventListener("pointerup", onUp);
      target.removeEventListener("pointercancel", onUp);
    }

    target.addEventListener("pointermove", onMove);
    target.addEventListener("pointerup", onUp);
    target.addEventListener("pointercancel", onUp);
  }

  return (
    <div
      role="separator"
      aria-orientation="vertical"
      aria-label={label}
      title={label}
      onPointerDown={handlePointerDown}
      onDoubleClick={onReset}
      className={`group absolute inset-y-0 z-30 w-[7px] cursor-col-resize select-none ${
        side === "right" ? "-right-[3px]" : "-left-[3px]"
      }`}
    >
      <span
        className={`mx-auto block h-full w-[2px] transition-colors duration-150 ${
          dragging
            ? "bg-[var(--mio-accent)]"
            : "bg-transparent"
        }`}
      />
    </div>
  );
}
