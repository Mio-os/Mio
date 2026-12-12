import type { ButtonHTMLAttributes, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "sm" | "md";

export const PRIMARY_BTN_CLS =
  "mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[10px] bg-[var(--mio-accent)] px-3.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)] disabled:cursor-default disabled:opacity-45";

export const GHOST_BTN_CLS =
  "mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-3 text-[12.5px] font-medium text-[var(--mio-text)] disabled:cursor-default disabled:opacity-45";

export const DANGER_BTN_CLS =
  "mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 text-[12.5px] font-medium text-[var(--mio-danger)] disabled:cursor-default disabled:opacity-45";

export const DANGER_SOLID_BTN_CLS =
  "mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[10px] bg-[var(--mio-danger)] px-3.5 text-[12.5px] font-medium text-[var(--mio-danger-fg)] disabled:cursor-default disabled:opacity-45";

const VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]",
  secondary: "border border-[var(--mio-border)] bg-[var(--mio-surface)] text-[var(--mio-text)]",
  ghost: "border border-transparent bg-transparent text-[var(--mio-text-muted)]",
  danger:
    "border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]",
  "danger-solid": "bg-[var(--mio-danger)] text-[var(--mio-danger-fg)]",
};

const SIZE_CLS: Record<ButtonSize, string> = {
  sm: "h-7 rounded-[9px] px-2.5 text-[12px]",
  md: "h-8 rounded-[10px] px-3.5 text-[12.5px]",
};

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  children: ReactNode;
}

/**
 * 全站标准按钮组件（统一主/次/幽灵/危险弱/危险实心 5 语义态与暗色高对比前景色）。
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
