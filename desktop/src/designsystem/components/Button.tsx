import type { ButtonHTMLAttributes, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "sm" | "md";

export const PRIMARY_BTN_CLS =
  "mio-tactile mio-btn-primary inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[9px] px-3.5 text-[12.5px] font-medium disabled:cursor-default disabled:opacity-45";

export const GHOST_BTN_CLS =
  "mio-tactile mio-btn-secondary inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[9px] px-3 text-[12.5px] font-medium disabled:cursor-default disabled:opacity-45";

export const DANGER_BTN_CLS =
  "mio-tactile mio-btn-danger inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[9px] px-3 text-[12.5px] font-medium disabled:cursor-default disabled:opacity-45";

export const DANGER_SOLID_BTN_CLS =
  "mio-tactile mio-btn-danger-solid inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[9px] px-3.5 text-[12.5px] font-medium disabled:cursor-default disabled:opacity-45";

const VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const SIZE_CLS: Record<ButtonSize, string> = {
  sm: "h-7 rounded-[8px] px-2.5 text-[12px]",
  md: "h-8 rounded-[9px] px-3.5 text-[12.5px]",
};

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  children: ReactNode;
}

/**
 * 全站标准按钮组件（统一 9px 干练桌面圆角、5 语义态、真实悬停提亮与 0.97 按压回弹）。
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
      className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap font-medium disabled:cursor-default disabled:opacity-45 ${VARIANT_CLS[variant]} ${SIZE_CLS[size]} ${pill ? "rounded-full" : ""} ${className}`.trim()}
      {...rest}
    >
      {children}
    </button>
  );
}
