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
  xs: "h-6 rounded-[var(--mio-radius-xs)] px-2 text-[length:var(--mio-text-xs)]",
  sm: "h-7 rounded-[var(--mio-radius-sm)] px-2.5 text-[12px]",
  md: "h-8 rounded-[var(--mio-radius-sm)] px-3.5 text-[length:var(--mio-text-sm)]",
};

function buildButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
): string {
  return `mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap font-medium disabled:cursor-default disabled:opacity-45 ${VARIANT_CLS[variant]} ${SIZE_CLS[size]} ${pill ? "rounded-[var(--mio-radius-pill)]" : ""} ${className}`.trim();
}

export interface ButtonProps extends ComponentPropsWithRef<"button"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  children: ReactNode;
}

/**
 * 全站唯一标准按钮派发组件（统一圆角刻度、5 语义态、真实悬停提亮与 0.97 按压回弹）。
 */
export function Button({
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
