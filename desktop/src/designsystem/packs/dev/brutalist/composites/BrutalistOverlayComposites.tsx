import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { ConfirmDialogProps } from "../../../../components/ConfirmDialog";
import { surfaceSlotClass } from "../../../../components/Surface";
import type { ToastHostSlotProps } from "../../../../components/ToastHost";
import { Z_CLASS } from "../../../../core/layers";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_BOX_STYLE,
} from "../brutalistStyles";
import { BrutalistButton, BrutalistIconButton } from "../controls/BrutalistActionControls";
import { BrutalistModalDialog } from "../controls/BrutalistContainerControls";
import { BRUTALIST_ICON_PACK } from "../icons";

export { BrutalistPopover } from "./BrutalistPopover";

const BrutalistCheckIcon = BRUTALIST_ICON_PACK.Copied;
const BrutalistCloseIcon = BRUTALIST_ICON_PACK.Close;

/** 粗野主义原生全局通知宿主：0px 硬框 Snackbar 与粗黑硬偏移阴影，保留 `data-mio-toast`。 */
export function BrutalistToastHost({ items, onDismiss }: ToastHostSlotProps) {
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
            style={BRUTALIST_HARD_SHADOW_BOX_STYLE}
            className={`${slotCls} pointer-events-auto flex max-w-[var(--mio-dialog-w-md)] cursor-pointer items-center gap-2 rounded-none py-2 pl-3 pr-2 text-left text-mio-sm font-bold uppercase`}
          >
            {item.tone === "success" && (
              <span
                style={BRUTALIST_HARD_BORDER_STYLE}
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-none bg-[var(--mio-bg)]"
              >
                <BrutalistCheckIcon className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text)]" />
              </span>
            )}
            {item.tone === "error" && (
              <span
                style={BRUTALIST_HARD_BORDER_STYLE}
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-none bg-[var(--mio-bg)]"
              >
                <BrutalistCloseIcon className="h-3.5 w-3.5 shrink-0 text-[var(--mio-danger)]" />
              </span>
            )}
            <span className="line-clamp-3 min-w-0 flex-1 break-words">{item.message}</span>
            <BrutalistIconButton
              label="关闭通知"
              size="sm"
              className="h-6 w-6 text-current"
              onClick={(e) => {
                e.stopPropagation();
                onDismiss(item.id);
              }}
            >
              <BrutalistCloseIcon className="h-3.5 w-3.5" />
            </BrutalistIconButton>
          </div>
        );
      })}
    </div>,
    document.body,
  );
}

/** 粗野主义原生二次确认弹窗（组合自有 `BrutalistModalDialog` + `BrutalistButton` + `BrutalistIconButton`）。 */
export function BrutalistConfirmDialog({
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
    <BrutalistModalDialog
      open={open}
      onClose={handleRequestClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
    >
      <div
        style={{
          borderBottomWidth: "var(--mio-pack-brutalist-border-w)",
          borderBottomStyle: "solid",
          borderBottomColor: "var(--mio-pack-brutalist-ink)",
        }}
        className="flex min-h-mio-touch shrink-0 items-center justify-between py-mio-md pl-5 pr-3"
      >
        <span className="truncate text-mio-md font-extrabold uppercase tracking-wider text-[var(--mio-text)]">
          [{title}]
        </span>
        <BrutalistIconButton
          label="关闭"
          size="sm"
          disabled={effectiveBusy}
          onClick={handleRequestClose}
        >
          <BrutalistCloseIcon className="h-4 w-4" />
        </BrutalistIconButton>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-5">
        {description && (
          <div
            style={{
              ...BRUTALIST_HARD_BORDER_STYLE,
              backgroundColor: "var(--mio-pack-brutalist-paper)",
            }}
            className="rounded-none px-3.5 py-2.5 text-mio-base leading-relaxed text-[var(--mio-text-muted)]"
          >
            {description}
          </div>
        )}
        {errorText && (
          <div
            style={{
              ...BRUTALIST_HARD_BORDER_STYLE,
              borderColor: "var(--mio-danger)",
            }}
            className="rounded-none bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-sm font-bold text-[var(--mio-danger)]"
          >
            {errorText}
          </div>
        )}
        <div className="flex justify-end gap-2">
          <BrutalistButton variant="secondary" disabled={effectiveBusy} onClick={handleRequestClose}>
            {cancelLabel}
          </BrutalistButton>
          <BrutalistButton
            variant={danger ? "danger-solid" : "primary"}
            disabled={effectiveBusy}
            onClick={() => void handleConfirm()}
          >
            {effectiveBusy ? "处理中…" : confirmLabel}
          </BrutalistButton>
        </div>
      </div>
    </BrutalistModalDialog>
  );
}
