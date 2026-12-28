import type { ComponentPropsWithRef, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "xs" | "sm" | "md";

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

export function buildButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
): string {
  const hasWhitespaceOverride = /\bwhitespace-(?:normal|pre|pre-line|pre-wrap|break-spaces)\b/.test(
    className,
  );
  const hasShrinkOverride = /\bshrink\b/.test(className);
  return [
    "mio-tactile mio-btn cursor-pointer disabled:cursor-default disabled:opacity-45",
    hasShrinkOverride ? "" : "shrink-0",
    hasWhitespaceOverride ? "" : "whitespace-nowrap",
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
  children: ReactNode;
}

/** `Button` 纯叶子默认实现（零 `stylePackContext` 依赖，供 `Button.tsx` 与各风格包安全单向复用）。 */
export function DefaultButton({
  variant = "secondary",
  size = "md",
  pill = false,
  type = "button",
  className = "",
  children,
  ...rest
}: ButtonProps) {
  return (
    <button
      type={type}
      className={buildButtonClass(variant, size, pill, className)}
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
  children: ReactNode;
}

/**
 * 按钮形态的 `<label>` 派发组件（用于隐藏 `<input type="file" />` 的文件上传按钮，与 `<Button>` 严格同源）。
 */
export function ButtonLabel({
  variant = "secondary",
  size = "md",
  pill = false,
  className = "",
  children,
  ...rest
}: ButtonLabelProps) {
  return (
    <label className={buildButtonClass(variant, size, pill, className)} {...rest}>
      {children}
    </label>
  );
}
