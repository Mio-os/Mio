import type { ComponentPropsWithRef, ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";
import type { ButtonPressFeedback, ButtonSurfaceSlot } from "./buttonBase";

export interface IconButtonProps extends ComponentPropsWithRef<"button"> {
  label: string;
  active?: boolean;
  danger?: boolean;
  size?: "sm" | "md" | "lg";
  shape?: "rounded" | "circle";
  pressFeedback?: ButtonPressFeedback;
  surfaceSlot?: ButtonSurfaceSlot;
  opaque?: boolean;
  children: ReactNode;
}

/** 全站唯一图标按钮纯派发门面（直调当前激活 `StylePack.controls.IconButton`）。 */
export function IconButton(props: IconButtonProps) {
  const Impl = useStylePackControl("IconButton");
  return <Impl {...props} />;
}
