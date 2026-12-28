import { useEffect, useRef, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Z_CLASS } from "../theme/layers";
import { useStylePackControl } from "../theme/stylePackContext";
import { pushEscapeHandler } from "./escapeStack";

export interface ModalDialogProps {
  open: boolean;
  onClose: () => void;
  maxWidthClass?: string;
  /** 默认 false；true 时不经 Portal、无全屏遮罩，面板直挂 `relative ${Z_CLASS.content}` 居中渲染 */
  inline?: boolean;
  /** 默认 true；false 时禁用遮罩点击与 Escape 栈关闭 */
  dismissible?: boolean;
  /** 附加于实际对话面板层的类名（如 `mio-lock-shake`） */
  panelClassName?: string;
  /** 挂于实际 `role="dialog"` 面板节点的 `data-testid` */
  dialogTestId?: string;
  /** 挂于实际 `role="dialog"` 面板节点的 `aria-labelledby` */
  ariaLabelledBy?: string;
  children: ReactNode;
}

/** `ModalDialog` 默认实现。 */
export function DefaultModalDialog({
  open,
  onClose,
  maxWidthClass = "max-w-[var(--mio-dialog-w-md)]",
  inline = false,
  dismissible = true,
  panelClassName = "",
  dialogTestId,
  ariaLabelledBy,
  children,
}: ModalDialogProps) {
  const backdropPressedRef = useRef<boolean | null>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    backdropPressedRef.current = null;
    if (!open || !dismissible) return;
    return pushEscapeHandler(() => onCloseRef.current());
  }, [open, dismissible]);

  if (!open) return null;

  const panel = (
    <div
      data-no-drag={inline ? "" : undefined}
      data-mio-modal={inline ? "true" : undefined}
      data-mio-modal-inline={inline ? "true" : undefined}
      role="dialog"
      aria-modal="true"
      aria-labelledby={ariaLabelledBy}
      data-testid={dialogTestId}
      onPointerDown={
        inline
          ? undefined
          : (e) => {
              backdropPressedRef.current = false;
              e.stopPropagation();
            }
      }
      onMouseDown={
        inline
          ? undefined
          : (e) => {
              backdropPressedRef.current = false;
              e.stopPropagation();
            }
      }
      onClick={
        inline
          ? undefined
          : (e) => {
              backdropPressedRef.current = null;
              e.stopPropagation();
            }
      }
      className={[
        "mio-slot-float mio-modal-surface mio-pop-in",
        inline ? `relative ${Z_CLASS.content}` : "",
        "my-auto flex max-h-[var(--mio-dialog-max-h)] w-full shrink-0 flex-col overflow-hidden overscroll-contain rounded-[var(--mio-radius-xl)] text-[var(--mio-text)]",
        maxWidthClass,
        panelClassName,
      ]
        .filter(Boolean)
        .join(" ")}
    >
      {children}
    </div>
  );

  if (inline) return panel;
  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      data-mio-modal="true"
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
        if (dismissible && e.target === e.currentTarget && !startedInside) {
          onClose();
        }
      }}
    >
      {panel}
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
