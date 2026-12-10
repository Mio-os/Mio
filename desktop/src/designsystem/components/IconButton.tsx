import type { ButtonHTMLAttributes, ReactNode } from "react";

interface IconButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  label: string;
  active?: boolean;
  danger?: boolean;
  size?: "sm" | "md" | "lg";
  children: ReactNode;
}

export function IconButton({
  label,
  active = false,
  danger = false,
  size = "md",
  className = "",
  children,
  ...rest
}: IconButtonProps) {
  const dim =
    size === "sm"
      ? "h-[30px] w-[30px]"
      : size === "lg"
        ? "h-[38px] w-[38px]"
        : "h-[34px] w-[34px]";
  const color = danger
    ? "text-[var(--mio-text-muted)] hover:bg-[var(--mio-danger-soft)] hover:text-[var(--mio-danger)]"
    : active
      ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
      : "text-[var(--mio-text-muted)] hover:bg-[var(--mio-surface-hover)] hover:text-[var(--mio-text)]";

  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center rounded-[10px] transition-colors disabled:cursor-default disabled:opacity-40 ${dim} ${color} ${className}`}
      {...rest}
    >
      {children}
    </button>
  );
}
