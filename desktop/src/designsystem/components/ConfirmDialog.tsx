import { useEffect, useState, type ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { Button } from "./Button";
import { IconButton } from "./IconButton";
import { ModalDialog } from "./ModalDialog";

export interface ConfirmDialogProps {
  open: boolean;
  title: string;
  description?: ReactNode;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void | Promise<void>;
  onClose: () => void;
}

/**
 * 全站唯一二次确认弹窗（对齐安卓 `ConfirmDialog` / `ConfirmDeleteDialog`）：
 * 高危删除、重置与卸载操作统一复用此弹窗，杜绝误点直删与未捕获异步异常。
 */
export function ConfirmDialog({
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

  useEffect(() => {
    if (!open) {
      setSubmitting(false);
      setErrorText(null);
    }
  }, [open]);

  const effectiveBusy = busy || submitting;

  async function handleConfirm() {
    if (effectiveBusy) return;
    setErrorText(null);
    try {
      const maybePromise = onConfirm();
      if (maybePromise && typeof (maybePromise as Promise<void>).then === "function") {
        setSubmitting(true);
        await maybePromise;
      }
    } catch (err) {
      setErrorText(err instanceof Error ? err.message : String(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <ModalDialog open={open} onClose={onClose} maxWidthClass="max-w-[var(--mio-dialog-w-sm)]">
      <div className="flex h-[52px] shrink-0 items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">{title}</span>
        <IconButton label="关闭" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-4 w-4" />
        </IconButton>
      </div>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-5">
        {description && (
          <div className="text-mio-base leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
        {errorText && (
          <div className="rounded-lg border border-[var(--mio-danger)]/35 bg-[var(--mio-danger)]/10 px-3 py-2 text-mio-sm text-[var(--mio-danger)]">
            {errorText}
          </div>
        )}
        <div className="flex justify-end gap-2">
          <Button variant="secondary" disabled={effectiveBusy} onClick={onClose}>
            {cancelLabel}
          </Button>
          <Button
            variant={danger ? "danger-solid" : "primary"}
            disabled={effectiveBusy}
            onClick={() => void handleConfirm()}
          >
            {effectiveBusy ? "处理中…" : confirmLabel}
          </Button>
        </div>
      </div>
    </ModalDialog>
  );
}
