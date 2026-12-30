import type { ComponentPropsWithRef, ReactNode } from "react";
import { surfaceSlotClass } from "./Surface";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "xs" | "sm" | "md";
export type ButtonPressFeedback = "tactile" | "pressable" | "none";
export type ButtonSurfaceSlot = "pill" | "float";

const VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const PRESS_FEEDBACK_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

/** 零上下文底层原生 `<button>` 叶子原语（供同层交互原语 `iconButtonBase` / `InteractiveSurfaceCard` 复用，维持 0 环 DAG）。 */
export function NativeButton({
  type = "button",
  ...rest
}: ComponentPropsWithRef<"button">) {
  return <button type={type} {...rest} />;
}

export function buildButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  pressFeedback: ButtonPressFeedback = "tactile",
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  return [
    PRESS_FEEDBACK_CLS[pressFeedback],
    "mio-btn cursor-pointer",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    SIZE_CLS[size],
    pill ? "rounded-mio-pill" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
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

/** `Button` 纯叶子默认实现（零 `stylePackContext` 依赖，供 `Button.tsx` 与各风格包安全单向复用）。 */
export function DefaultButton({
  variant = "secondary",
  size = "md",
  pill = false,
  iconOnly = false,
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  type = "button",
  className = "",
  children,
  ...rest
}: ButtonProps) {
  return (
    <button
      type={type}
      data-icon-only={iconOnly ? "true" : undefined}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={buildButtonClass(variant, size, pill, className, pressFeedback, surfaceSlot, opaque)}
      {...rest}
    >
      {children}
    </button>
  );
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

/**
 * 按钮形态的 `<label>` 纯叶子默认实现（用于隐藏 `<input type="file" />` 的文件上传按钮，零 `stylePackContext` 依赖）。
 */
export function DefaultButtonLabel({
  variant = "secondary",
  size = "md",
  pill = false,
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  className = "",
  children,
  ...rest
}: ButtonLabelProps) {
  return (
    <label
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={buildButtonClass(variant, size, pill, className, pressFeedback, surfaceSlot, opaque)}
      {...rest}
    >
      {children}
    </label>
  );
}
