import { useEffect, type ReactNode } from "react";
import { createPortal } from "react-dom";

interface ModalDialogProps {
  open: boolean;
  onClose: () => void;
  maxWidthClass?: string;
  children: ReactNode;
}

/**
 * 全站唯一居中弹窗容器（经 React Portal 挂到 `document.body`）。
 * 杜绝被左侧栏 `backdrop-filter` 或局部 `overflow-hidden` 截断压缩，始终在整窗正中弹出。
 */
export function ModalDialog({
  open,
  onClose,
  maxWidthClass = "max-w-[440px]",
  children,
}: ModalDialogProps) {
  useEffect(() => {
    if (!open) return;
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === "Escape") onClose();
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/32 p-5 backdrop-blur-[3px]"
      onMouseDown={(e) => e.stopPropagation()}
      onClick={onClose}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        style={{
          boxShadow: "var(--mio-highlight-top), var(--mio-shadow-float)",
        }}
        className={`mio-pop-in w-full overflow-hidden rounded-[22px] border border-[var(--mio-border)]/85 bg-[var(--mio-surface)] text-[var(--mio-text)] ${maxWidthClass}`}
      >
        {children}
      </div>
    </div>,
    document.body,
  );
}
