import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { ConfirmDialogProps } from "../../../components/ConfirmDialog";
import { Surface, surfaceSlotClass } from "../../../components/Surface";
import type { ToastHostSlotProps } from "../../../components/ToastHost";
import { Z_CLASS } from "../../../core/layers";
import { M3eButton, M3eIconButton } from "../controls/M3eActionControls";
import { M3eModalDialog } from "../controls/M3eContainerControls";
import { M3E_ICON_PACK } from "../icons";

export { M3ePopover } from "./M3ePopover";

const M3eCheckIcon = M3E_ICON_PACK.Copied;
const M3eCloseIcon = M3E_ICON_PACK.Close;

/** M3E 原生全局通知宿主（表达性吨位胶囊 Snackbar + 无头队列投影）。 */
export function M3eToastHost({ items, onDismiss }: ToastHostSlotProps) {
  if (items.length === 0 || typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      data-m3e-toast-host="true"
      aria-live="polite"
      className={`pointer-events-none fixed inset-x-0 top-[calc(max(var(--mio-top-bar-inset),calc(var(--mio-safe-top)+var(--mio-control-h-lg)))+var(--mio-space-md))] ${Z_CLASS.toast} flex flex-col items-center gap-mio-md px-[var(--mio-page-side-inset)]`}
    >
      {items.map((item) => {
        const slotCls =
          item.tone === "error"
            ? `${surfaceSlotClass("snackbarError")} text-[var(--mio-danger)]`
            : item.tone === "success"
              ? `${surfaceSlotClass("snackbarSuccess")} text-[var(--mio-text)]`
              : `${surfaceSlotClass("dialogSurface")} text-[var(--mio-text)]`;
        return (
          <div
            key={item.id}
            data-mio-toast={item.tone}
            onClick={() => onDismiss(item.id)}
            className={`${slotCls} mio-pop-in pointer-events-auto flex max-w-[var(--mio-dialog-w-md)] cursor-pointer items-center gap-mio-md rounded-mio-xl py-mio-md pl-mio-base pr-mio-md text-left text-mio-sm font-medium`}
          >
            {item.tone === "success" && (
              <Surface
                as="span"
                slot="dialogInset"
                radius="pill"
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center"
              >
                <M3eCheckIcon className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-accent)]" />
              </Surface>
            )}
            {item.tone === "error" && (
              <Surface
                as="span"
                slot="dialogInset"
                radius="pill"
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center"
              >
                <M3eCloseIcon className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-danger)]" />
              </Surface>
            )}
            <span className="line-clamp-3 min-w-0 flex-1 break-words">{item.message}</span>
            <M3eIconButton
              label="关闭通知"
              size="sm"
              shape="circle"
              className="h-6 w-6 text-current opacity-75 hover:opacity-100"
              onClick={(e) => {
                e.stopPropagation();
                onDismiss(item.id);
              }}
            >
              <M3eCloseIcon className="h-mio-icon-xs w-mio-icon-xs" />
            </M3eIconButton>
          </div>
        );
      })}
    </div>,
    document.body,
  );
}

/** M3E 原生二次确认弹窗（组合自有 `M3eModalDialog` + `M3eButton` + `M3eIconButton`，零派发壳依赖）。 */
export function M3eConfirmDialog({
  open,
  title,
  description,
  confirmLabel = "确认",
  cancelLabel = "取消",
  danger = false,
  busy = false,
  onConfirm,
  onClose,
}: ConfirmDialogProps) {
  const [submitting, setSubmitting] = useState(false);
  const [errorText, setErrorText] = useState<string | null>(null);
  const opSeqRef = useRef(0);

  useEffect(() => {
    if (!open) {
      opSeqRef.current += 1;
      setSubmitting(false);
      setErrorText(null);
    }
    return () => {
      opSeqRef.current += 1;
    };
  }, [open]);

  const effectiveBusy = busy || submitting;
  const handleRequestClose = () => {
    if (!effectiveBusy) onClose();
  };

  async function handleConfirm() {
    if (effectiveBusy) return;
    const seq = ++opSeqRef.current;
    setErrorText(null);
    try {
      const maybePromise = onConfirm();
      if (maybePromise && typeof (maybePromise as Promise<void>).then === "function") {
        setSubmitting(true);
        await maybePromise;
      }
    } catch (err) {
      if (opSeqRef.current === seq) {
        setErrorText(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (opSeqRef.current === seq) {
        setSubmitting(false);
      }
    }
  }

  return (
    <M3eModalDialog
      open={open}
      onClose={handleRequestClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
    >
      <div className="flex min-h-mio-touch shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 py-mio-md pl-mio-xl pr-mio-base">
        <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">{title}</span>
        <M3eIconButton
          label="关闭"
          size="sm"
          shape="circle"
          disabled={effectiveBusy}
          onClick={handleRequestClose}
        >
          <M3eCloseIcon className="h-mio-icon-sm w-mio-icon-sm" />
        </M3eIconButton>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-mio-lg overflow-y-auto p-mio-xl">
        {description && (
          <Surface
            slot="dialogInset"
            radius="lg"
            className="px-mio-base py-mio-compact text-mio-base leading-relaxed text-[var(--mio-text-muted)]"
          >
            {description}
          </Surface>
        )}
        {errorText && (
          <div className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-mio-base py-mio-md text-mio-sm text-[var(--mio-danger)]">
            {errorText}
          </div>
        )}
        <div className="flex justify-end gap-mio-md">
          <M3eButton variant="secondary" disabled={effectiveBusy} onClick={handleRequestClose}>
            {cancelLabel}
          </M3eButton>
          <M3eButton
            variant={danger ? "danger-solid" : "primary"}
            disabled={effectiveBusy}
            onClick={() => void handleConfirm()}
          >
            {effectiveBusy ? "处理中…" : confirmLabel}
          </M3eButton>
        </div>
      </div>
    </M3eModalDialog>
  );
}
