import { useEffect, useRef, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Z_CLASS } from "../theme/layers";
import { useStylePackControl } from "../theme/stylePackContext";
import { pushEscapeHandler } from "./escapeStack";

export interface ModalDialogProps {
  open: boolean;
  onClose: () => void;
  maxWidthClass?: string;
  children: ReactNode;
}

/** `ModalDialog` 默认实现。 */
export function DefaultModalDialog({
  open,
  onClose,
  maxWidthClass = "max-w-[var(--mio-dialog-w-md)]",
  children,
}: ModalDialogProps) {
  const backdropPressedRef = useRef<boolean | null>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    backdropPressedRef.current = null;
    if (!open) return;
    return pushEscapeHandler(() => onCloseRef.current());
  }, [open]);

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      data-mio-modal="true"
      role="dialog"
      aria-modal="true"
      style={{
        paddingTop: "var(--mio-safe-top)",
        paddingBottom: "var(--mio-safe-bottom)",
        paddingLeft: "var(--mio-safe-left)",
        paddingRight: "var(--mio-safe-right)",
      }}
      className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal} flex flex-col items-center overflow-y-auto overscroll-contain`}
      onPointerDown={(e) => {
        e.stopPropagation();
        backdropPressedRef.current = e.target === e.currentTarget;
      }}
      onMouseDown={(e) => {
        e.stopPropagation();
        backdropPressedRef.current = e.target === e.currentTarget;
      }}
      onClick={(e) => {
        const startedInside = backdropPressedRef.current === false;
        backdropPressedRef.current = null;
        if (e.target === e.currentTarget && !startedInside) {
          onClose();
        }
      }}
    >
      <div
        onPointerDown={(e) => {
          backdropPressedRef.current = false;
          e.stopPropagation();
        }}
        onMouseDown={(e) => {
          backdropPressedRef.current = false;
          e.stopPropagation();
        }}
        onClick={(e) => {
          backdropPressedRef.current = null;
          e.stopPropagation();
        }}
        className={`mio-slot-float mio-modal-surface mio-pop-in my-auto flex max-h-[var(--mio-dialog-max-h)] w-full shrink-0 flex-col overflow-hidden overscroll-contain rounded-[var(--mio-radius-xl)] text-[var(--mio-text)] ${maxWidthClass}`}
      >
        {children}
      </div>
    </div>,
    document.body,
  );
}

/**
 * 全站唯一居中弹窗容器（经 React Portal 挂到 `document.body`，支持 `StylePack.controls.ModalDialog` 覆写）。
 * 杜绝被左侧栏 `backdrop-filter` 或局部 `overflow-hidden` 截断压缩，始终在整窗正中弹出，
 * 并适配刘海/手势安全区、防止内部划选松手到外部误关闭、阻断滚动穿透。
 */
export function ModalDialog(props: ModalDialogProps) {
  const Override = useStylePackControl("ModalDialog");
  if (Override) return <Override {...props} />;
  return <DefaultModalDialog {...props} />;
}
