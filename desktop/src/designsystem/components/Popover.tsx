import type { ReactNode, RefObject } from "react";
import { useStylePackComposite } from "../core/stylePackContext";

export interface PopoverProps {
  open: boolean;
  onClose: () => void;
  align?: "left" | "right" | "center";
  side?: "top" | "bottom";
  mobileCentered?: boolean;
  widthClass?: string;
  anchorRef?: RefObject<HTMLElement | null>;
  children: ReactNode;
}

/** 全站唯一流式浮层纯派发门面（直调当前激活 `StylePack.composites.Popover`）。 */
export function Popover(props: PopoverProps) {
  const Impl = useStylePackComposite("Popover");
  return <Impl {...props} />;
}
