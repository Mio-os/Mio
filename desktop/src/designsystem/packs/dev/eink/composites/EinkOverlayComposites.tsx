import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { ConfirmDialogProps } from "../../../../components/ConfirmDialog";
import { surfaceSlotClass } from "../../../../components/Surface";
import type { ToastHostSlotProps } from "../../../../components/ToastHost";
import { Z_CLASS } from "../../../../core/layers";
import { EinkButton, EinkIconButton } from "../controls/EinkActionControls";
import { EinkModalDialog } from "../controls/EinkContainerControls";
import { EINK_FLAT_SURFACE_STYLE, EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

export { EinkPopover } from "./EinkPopover";

const EinkCheckIcon = EINK_ICON_PACK.Copied;
const EinkCloseIcon = EINK_ICON_PACK.Close;

/** 电子墨水屏原生全局通知宿主：平直 1px 墨线 Snackbar、0 阴影、0ms 直切，保留 `data-mio-toast`。 */
export function EinkToastHost({ items, onDismiss }: ToastHostSlotProps) {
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
            style={EINK_FLAT_SURFACE_STYLE}
            className={`${slotCls} pointer-events-auto flex max-w-[var(--mio-dialog-w-md)] cursor-pointer items-center gap-2 rounded-mio-sm py-2 pl-3 pr-2 text-left text-mio-sm font-medium`}
          >
            {item.tone === "success" && (
              <span
                style={EINK_HAIRLINE_BOX_STYLE}
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-mio-xs bg-[var(--mio-bg)]"
              >
                <EinkCheckIcon className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text)]" />
              </span>
            )}
            {item.tone === "error" && (
              <span
                style={EINK_HAIRLINE_BOX_STYLE}
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-mio-xs bg-[var(--mio-bg)]"
              >
                <EinkCloseIcon className="h-3.5 w-3.5 shrink-0 text-[var(--mio-danger)]" />
              </span>
            )}
            <span className="line-clamp-3 min-w-0 flex-1 break-words">{item.message}</span>
            <EinkIconButton
              label="关闭通知"
              size="sm"
              className="h-6 w-6 text-current"
              onClick={(e) => {
                e.stopPropagation();
                onDismiss(item.id);
              }}
            >
              <EinkCloseIcon className="h-3.5 w-3.5" />
            </EinkIconButton>
          </div>
        );
      })}
    </div>,
    document.body,
  );
}

/** 电子墨水屏原生二次确认弹窗（组合自有 `EinkModalDialog` + `EinkButton` + `EinkIconButton`）。 */
export function EinkConfirmDialog({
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
    <EinkModalDialog
      open={open}
      onClose={handleRequestClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
    >
      <div
        style={{
          borderBottomWidth: "1px",
          borderBottomStyle: "solid",
          borderBottomColor: "var(--mio-pack-eink-border)",
        }}
        className="flex min-h-mio-touch shrink-0 items-center justify-between py-mio-md pl-5 pr-3"
      >
        <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
          {title}
        </span>
        <EinkIconButton
          label="关闭"
          size="sm"
          disabled={effectiveBusy}
          onClick={handleRequestClose}
        >
          <EinkCloseIcon className="h-4 w-4" />
        </EinkIconButton>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-5">
        {description && (
          <div
            style={{
              ...EINK_HAIRLINE_BOX_STYLE,
              backgroundColor: "var(--mio-pack-eink-paper)",
            }}
            className="rounded-mio-xs px-3.5 py-2.5 text-mio-base leading-relaxed text-[var(--mio-text-muted)]"
          >
            {description}
          </div>
        )}
        {errorText && (
          <div
            style={{
              ...EINK_HAIRLINE_BOX_STYLE,
              borderWidth: "2px",
            }}
            className="rounded-mio-xs bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-sm font-medium text-[var(--mio-danger)]"
          >
            {errorText}
          </div>
        )}
        <div className="flex justify-end gap-2">
          <EinkButton variant="secondary" disabled={effectiveBusy} onClick={handleRequestClose}>
            {cancelLabel}
          </EinkButton>
          <EinkButton
            variant={danger ? "danger-solid" : "primary"}
            disabled={effectiveBusy}
            onClick={() => void handleConfirm()}
          >
            {effectiveBusy ? "处理中…" : confirmLabel}
          </EinkButton>
        </div>
      </div>
    </EinkModalDialog>
  );
}
