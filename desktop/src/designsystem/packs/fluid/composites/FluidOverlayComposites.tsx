import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { ConfirmDialogProps } from "../../../components/ConfirmDialog";
import { Surface, surfaceSlotClass } from "../../../components/Surface";
import type { ToastHostSlotProps } from "../../../components/ToastHost";
import { Z_CLASS } from "../../../core/layers";
import { FluidButton, FluidIconButton } from "../controls/FluidActionControls";
import { FluidModalDialog } from "../controls/FluidContainerControls";
import { FLUID_ICON_PACK } from "../icons";

export { FluidPopover } from "./FluidPopover";

const FluidCheckIcon = FLUID_ICON_PACK.Copied;
const FluidCloseIcon = FLUID_ICON_PACK.Close;

/** Mio 流体画框原生全局通知宿主（悬浮毛玻璃 Snackbar，保留 `data-mio-toast` 与语义槽类名）。 */
export function FluidToastHost({ items, onDismiss }: ToastHostSlotProps) {
  if (items.length === 0 || typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      aria-live="polite"
      className={`pointer-events-none fixed inset-x-0 top-[calc(max(var(--mio-top-bar-inset),calc(var(--mio-safe-top)+var(--mio-control-h-lg)))+var(--mio-space-md))] ${Z_CLASS.toast} flex flex-col items-center gap-2 px-[var(--mio-page-side-inset)]`}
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
            className={`${slotCls} mio-pop-in pointer-events-auto flex max-w-[var(--mio-dialog-w-md)] cursor-pointer items-center gap-2 rounded-[var(--mio-radius-xl)] py-2 pl-3 pr-2 text-left text-mio-sm font-medium`}
          >
            {item.tone === "success" && (
              <Surface
                as="span"
                slot="dialogInset"
                radius="pill"
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center"
              >
                <FluidCheckIcon className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
              </Surface>
            )}
            {item.tone === "error" && (
              <Surface
                as="span"
                slot="dialogInset"
                radius="pill"
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center"
              >
                <FluidCloseIcon className="h-3.5 w-3.5 shrink-0 text-[var(--mio-danger)]" />
              </Surface>
            )}
            <span className="line-clamp-3 min-w-0 flex-1 break-words">{item.message}</span>
            <FluidIconButton
              label="关闭通知"
              size="sm"
              shape="circle"
              className="h-6 w-6 text-current opacity-70 hover:opacity-100"
              onClick={(e) => {
                e.stopPropagation();
                onDismiss(item.id);
              }}
            >
              <FluidCloseIcon className="h-3.5 w-3.5" />
            </FluidIconButton>
          </div>
        );
      })}
    </div>,
    document.body,
  );
}

/** Mio 流体画框原生二次确认弹窗（组合自有 `FluidModalDialog` + `FluidButton` + `FluidIconButton`，零派发壳依赖）。 */
export function FluidConfirmDialog({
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
    <FluidModalDialog
      open={open}
      onClose={handleRequestClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
    >
      <div className="flex min-h-mio-touch shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 py-mio-md pl-5 pr-3">
        <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">{title}</span>
        <FluidIconButton
          label="关闭"
          size="sm"
          disabled={effectiveBusy}
          onClick={handleRequestClose}
        >
          <FluidCloseIcon className="h-4 w-4" />
        </FluidIconButton>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-5">
        {description && (
          <Surface
            slot="dialogInset"
            radius="md"
            className="px-3.5 py-2.5 text-mio-base leading-relaxed text-[var(--mio-text-muted)]"
          >
            {description}
          </Surface>
        )}
        {errorText && (
          <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger)]/10 px-3 py-2 text-mio-sm text-[var(--mio-danger)]">
            {errorText}
          </div>
        )}
        <div className="flex justify-end gap-2">
          <FluidButton variant="secondary" disabled={effectiveBusy} onClick={handleRequestClose}>
            {cancelLabel}
          </FluidButton>
          <FluidButton
            variant={danger ? "danger-solid" : "primary"}
            disabled={effectiveBusy}
            onClick={() => void handleConfirm()}
          >
            {effectiveBusy ? "处理中…" : confirmLabel}
          </FluidButton>
        </div>
      </div>
    </FluidModalDialog>
  );
}
