import { useEffect, useRef, type ReactNode } from "react";

interface PopoverProps {
  open: boolean;
  onClose: () => void;
  align?: "left" | "right";
  side?: "top" | "bottom";
  widthClass?: string;
  children: ReactNode;
}

/**
 * 统一悬浮毛玻璃浮层（对齐安卓 `AppPopover`，彻底替代原生浏览器 `<select>`）。
 */
export function Popover({
  open,
  onClose,
  align = "right",
  side = "bottom",
  widthClass = "w-[280px]",
  children,
}: PopoverProps) {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    function onPointerDown(e: MouseEvent) {
      if (ref.current && !ref.current.contains(e.target as Node)) {
        onClose();
      }
    }
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === "Escape") onClose();
    }
    window.addEventListener("mousedown", onPointerDown);
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.removeEventListener("mousedown", onPointerDown);
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [open, onClose]);

  if (!open) return null;

  const posSide = side === "top" ? "bottom-full mb-2" : "top-full mt-2";
  const posAlign = align === "left" ? "left-0" : "right-0";

  return (
    <div
      ref={ref}
      className={`mio-glass mio-pop-in absolute z-40 rounded-[var(--mio-radius-md)] p-2 ${posSide} ${posAlign} ${widthClass}`}
    >
      {children}
    </div>
  );
}
