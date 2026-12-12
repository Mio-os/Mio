import type { ReactNode } from "react";
import { AppIcons } from "@/designsystem/icons/AppIcons";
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
  onConfirm: () => void;
  onClose: () => void;
}

/**
 * 全站唯一二次确认弹窗（对齐安卓 `ConfirmDialog` / `ConfirmDeleteDialog`）：
 * 高危删除、重置与卸载操作统一复用此弹窗，杜绝误点直删。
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
  return (
    <ModalDialog open={open} onClose={onClose} maxWidthClass="max-w-[400px]">
      <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">{title}</span>
        <IconButton label="关闭" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-4 w-4" />
        </IconButton>
      </div>
      <div className="flex flex-col gap-4 p-5">
        {description && (
          <div className="text-[13px] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
        <div className="flex justify-end gap-2">
          <Button variant="secondary" disabled={busy} onClick={onClose}>
            {cancelLabel}
          </Button>
          <Button
            variant={danger ? "danger-solid" : "primary"}
            disabled={busy}
            onClick={onConfirm}
          >
            {busy ? "处理中…" : confirmLabel}
          </Button>
        </div>
      </div>
    </ModalDialog>
  );
}
