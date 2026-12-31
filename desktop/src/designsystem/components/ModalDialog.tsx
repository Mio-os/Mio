import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

export interface ModalDialogProps {
  open: boolean;
  onClose: () => void;
  maxWidthClass?: string;
  /** 默认 false；true 时不经 Portal、无全屏遮罩，面板直挂 `relative` 内容层居中渲染 */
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

/** 全站唯一居中弹窗容器纯派发门面（直调当前激活 `StylePack.controls.ModalDialog`）。 */
export function ModalDialog(props: ModalDialogProps) {
  const Impl = useStylePackControl("ModalDialog");
  return <Impl {...props} />;
}
