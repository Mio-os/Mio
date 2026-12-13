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
      ? "h-[28px] w-[28px] rounded-[var(--mio-radius-sm)]"
      : size === "lg"
        ? "h-[36px] w-[36px] rounded-[var(--mio-radius-sm)]"
        : "h-[32px] w-[32px] rounded-[var(--mio-radius-sm)]";
  const color = danger
    ? "text-[var(--mio-text-muted)] hover:text-[var(--mio-danger)]"
    : active
      ? "bg-[var(--mio-accent-soft)]/80 text-[var(--mio-accent-soft-fg)]"
      : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]";

  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      className={`mio-tactile mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center disabled:cursor-default disabled:opacity-40 ${dim} ${color} ${className}`}
      {...rest}
    >
      {children}
    </button>
  );
}
