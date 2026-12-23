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
  maxWidthClass = "max-w-[var(--mio-dialog-w-md)]",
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
      className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal} flex flex-col items-center overflow-y-auto p-5`}
      onMouseDown={(e) => e.stopPropagation()}
      onClick={onClose}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className={`mio-slot-float mio-modal-surface mio-pop-in my-auto flex max-h-[var(--mio-dialog-max-h)] w-full shrink-0 flex-col overflow-hidden rounded-[var(--mio-radius-xl)] text-[var(--mio-text)] ${maxWidthClass}`}
      >
        {children}
      </div>
    </div>,
    document.body,
  );
}
