import type { ComponentPropsWithRef, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "xs" | "sm" | "md";
export type ButtonPressFeedback = "tactile" | "pressable" | "none";
export type ButtonSurfaceSlot = "pill" | "dialogSurface";

/** 零上下文底层原生 `<button>` 叶子原语（供风格包控件/复合件与底层交互原语复用，维持 0 环 DAG）。 */
export function NativeButton({
  type = "button",
  ...rest
}: ComponentPropsWithRef<"button">) {
  return <button type={type} {...rest} />;
}

export interface ButtonProps extends ComponentPropsWithRef<"button"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  iconOnly?: boolean;
  pressFeedback?: ButtonPressFeedback;
  surfaceSlot?: ButtonSurfaceSlot;
  opaque?: boolean;
  children: ReactNode;
}

export interface ButtonLabelProps extends ComponentPropsWithRef<"label"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  pressFeedback?: ButtonPressFeedback;
  surfaceSlot?: ButtonSurfaceSlot;
  opaque?: boolean;
  children: ReactNode;
}
