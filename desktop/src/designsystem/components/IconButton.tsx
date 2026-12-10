import type { ButtonHTMLAttributes, ReactNode } from "react";

interface IconButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  label: string;
  active?: boolean;
  danger?: boolean;
  size?: "sm" | "md";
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
  const dim = size === "sm" ? "h-7 w-7" : "h-8 w-8";
  const color = danger
    ? "text-[var(--mio-text-muted)] hover:bg-[var(--mio-danger-soft)] hover:text-[var(--mio-danger)]"
    : active
      ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent)]"
      : "text-[var(--mio-text-muted)] hover:bg-[var(--mio-surface-hover)] hover:text-[var(--mio-text)]";

  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      className={`inline-flex shrink-0 cursor-pointer select-none items-center justify-center rounded-[var(--mio-radius-sm)] transition-colors disabled:cursor-default disabled:opacity-45 ${dim} ${color} ${className}`.trim()}
      {...rest}
    >
      {children}
    </button>
  );
}
