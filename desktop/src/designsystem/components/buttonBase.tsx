import type { ComponentPropsWithRef, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "xs" | "sm" | "md";
export type ButtonPressFeedback = "tactile" | "pressable" | "none";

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

export function buildButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  pressFeedback: ButtonPressFeedback = "tactile",
): string {
  return [
    PRESS_FEEDBACK_CLS[pressFeedback],
    "mio-btn cursor-pointer",
    VARIANT_CLS[variant],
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
  pressFeedback?: ButtonPressFeedback;
  children: ReactNode;
}

/** `Button` 纯叶子默认实现（零 `stylePackContext` 依赖，供 `Button.tsx` 与各风格包安全单向复用）。 */
export function DefaultButton({
  variant = "secondary",
  size = "md",
  pill = false,
  pressFeedback = "tactile",
  type = "button",
  className = "",
  children,
  ...rest
}: ButtonProps) {
  return (
    <button
      type={type}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      className={buildButtonClass(variant, size, pill, className, pressFeedback)}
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
  children: ReactNode;
}

/**
 * 按钮形态的 `<label>` 派发组件（用于隐藏 `<input type="file" />` 的文件上传按钮，与 `<Button>` 严格同源）。
 */
export function ButtonLabel({
  variant = "secondary",
  size = "md",
  pill = false,
  pressFeedback = "tactile",
  className = "",
  children,
  ...rest
}: ButtonLabelProps) {
  return (
    <label
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      className={buildButtonClass(variant, size, pill, className, pressFeedback)}
      {...rest}
    >
      {children}
    </label>
  );
}
