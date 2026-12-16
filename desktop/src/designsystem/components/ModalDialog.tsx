import { useEffect, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Z_CLASS } from "../theme/layers";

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
      className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal} flex items-center justify-center p-5`}
      onMouseDown={(e) => e.stopPropagation()}
      onClick={onClose}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className={`mio-slot-float mio-modal-surface mio-pop-in flex max-h-[88vh] w-full flex-col overflow-hidden rounded-[var(--mio-radius-xl)] text-[var(--mio-text)] ${maxWidthClass}`}
      >
        {children}
      </div>
    </div>,
    document.body,
  );
}
