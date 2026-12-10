import type { HTMLAttributes, ReactNode } from "react";

interface EntityCardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode;
  interactive?: boolean;
  active?: boolean;
  padding?: "none" | "sm" | "md";
}

/**
 * 全站唯一标准列表/面板卡片（对齐安卓端 `EntityCard`）。
 */
export function EntityCard({
  children,
  interactive = false,
  active = false,
  padding = "md",
  className = "",
  style,
  ...rest
}: EntityCardProps) {
  const padClass =
    padding === "none" ? "" : padding === "sm" ? "p-3" : "px-4 py-3.5";

  return (
    <div
      style={{
        boxShadow: active
          ? "var(--mio-highlight-top), 0 6px 18px -6px color-mix(in srgb, var(--mio-accent) 26%, transparent)"
          : "var(--mio-highlight-top), var(--mio-shadow-card)",
        ...style,
      }}
      className={`rounded-[16px] border transition-colors ${padClass} ${
        active
          ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/35"
          : "border-[var(--mio-border)]/80 bg-[var(--mio-surface)]/92"
      } ${
        interactive
          ? "mio-tactile cursor-pointer hover:border-[var(--mio-outline)]/65 hover:bg-[var(--mio-surface-hover)]/75"
          : ""
      } ${className}`}
      {...rest}
    >
      {children}
    </div>
  );
}
