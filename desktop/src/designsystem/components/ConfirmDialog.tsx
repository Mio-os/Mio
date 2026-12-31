import type { ReactNode } from "react";
import { useStylePackComposite } from "../core/stylePackContext";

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

/** 全站唯一二次确认弹窗纯派发门面（直调当前激活 `StylePack.composites.ConfirmDialog`）。 */
export function ConfirmDialog(props: ConfirmDialogProps) {
  const Impl = useStylePackComposite("ConfirmDialog");
  return <Impl {...props} />;
}
