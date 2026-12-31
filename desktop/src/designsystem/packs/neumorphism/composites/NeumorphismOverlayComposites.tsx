import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { ConfirmDialogProps } from "../../../components/ConfirmDialog";
import { Surface, surfaceSlotClass } from "../../../components/Surface";
import type { ToastHostSlotProps } from "../../../components/ToastHost";
import { Z_CLASS } from "../../../core/layers";
import { NeumorphismButton, NeumorphismIconButton } from "../controls/NeumorphismActionControls";
import { NeumorphismModalDialog } from "../controls/NeumorphismContainerControls";
import { NEUMORPHISM_ICON_PACK } from "../icons";

export { NeumorphismPopover } from "./NeumorphismPopover";

const NeuCheckIcon = NEUMORPHISM_ICON_PACK.Copied;
const NeuCloseIcon = NEUMORPHISM_ICON_PACK.Close;

/** 纯新拟态原生全局通知宿主（哑光母板外凸浮条 + 凹槽状态指示图标 + 零毛玻璃）。 */
export function NeumorphismToastHost({ items, onDismiss }: ToastHostSlotProps) {
  if (items.length === 0 || typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      data-neu-toast-host="true"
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
            className={`${slotCls} mio-pop-in pointer-events-auto flex max-w-[var(--mio-dialog-w-md)] cursor-pointer items-center gap-mio-md rounded-mio-lg py-mio-md pl-mio-base pr-mio-md text-left text-mio-sm font-medium`}
          >
            {item.tone === "success" && (
              <Surface
                as="span"
                slot="dialogInset"
                radius="pill"
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center"
              >
                <NeuCheckIcon className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-success)]" />
              </Surface>
            )}
            {item.tone === "error" && (
              <Surface
                as="span"
                slot="dialogInset"
                radius="pill"
                className="inline-flex h-5 w-5 shrink-0 items-center justify-center"
              >
                <NeuCloseIcon className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-danger)]" />
              </Surface>
            )}
            {item.tone === "info" && (
              <span
                aria-hidden="true"
                className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
              />
            )}
            <span className="line-clamp-3 min-w-0 flex-1 break-words">{item.message}</span>
            <NeumorphismIconButton
              label="关闭通知"
              size="sm"
              shape="circle"
              className="h-6 w-6 text-current opacity-75 hover:opacity-100"
              onClick={(e) => {
                e.stopPropagation();
                onDismiss(item.id);
              }}
            >
              <NeuCloseIcon className="h-mio-icon-xs w-mio-icon-xs" />
            </NeumorphismIconButton>
          </div>
        );
      })}
    </div>,
    document.body,
  );
}

/** 纯新拟态原生二次确认弹窗（组合自有 `NeumorphismModalDialog` + 蚀刻缝顶栏 + 凹槽说明区 + LED 主按钮）。 */
export function NeumorphismConfirmDialog({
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
    <NeumorphismModalDialog
      open={open}
      onClose={handleRequestClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
    >
      <div
        style={{
          borderBottom: "var(--mio-shell-header-border)",
          borderImage: "var(--mio-shell-header-border-image)",
        }}
        className="flex min-h-mio-touch shrink-0 items-center justify-between py-mio-md pl-mio-xl pr-mio-base"
      >
        <span className="flex min-w-0 items-center gap-mio-sm">
          <span
            aria-hidden="true"
            className={`inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill ${
              danger ? "bg-[var(--mio-danger)]" : "bg-[var(--mio-accent)]"
            }`}
          />
          <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">{title}</span>
        </span>
        <NeumorphismIconButton
          label="关闭"
          size="sm"
          shape="circle"
          surfaceSlot="pill"
          disabled={effectiveBusy}
          onClick={handleRequestClose}
        >
          <NeuCloseIcon className="h-mio-icon-sm w-mio-icon-sm" />
        </NeumorphismIconButton>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-mio-lg overflow-y-auto p-mio-xl">
        {description && (
          <Surface
            slot="dialogInset"
            radius="md"
            className="px-mio-base py-mio-compact text-mio-base leading-relaxed text-[var(--mio-text-muted)]"
          >
            {description}
          </Surface>
        )}
        {errorText && (
          <div
            style={{ boxShadow: "var(--mio-neu-shadow-inset-sm)" }}
            className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/40 bg-[var(--mio-neu-base)] px-mio-base py-mio-md text-mio-sm text-[var(--mio-danger)]"
          >
            {errorText}
          </div>
        )}
        <div className="flex justify-end gap-mio-md">
          <NeumorphismButton variant="secondary" disabled={effectiveBusy} onClick={handleRequestClose}>
            {cancelLabel}
          </NeumorphismButton>
          <NeumorphismButton
            variant={danger ? "danger-solid" : "primary"}
            disabled={effectiveBusy}
            onClick={() => void handleConfirm()}
          >
            {effectiveBusy ? "处理中…" : confirmLabel}
          </NeumorphismButton>
        </div>
      </div>
    </NeumorphismModalDialog>
  );
}
