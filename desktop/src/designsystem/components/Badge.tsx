import type { HTMLAttributes, ReactNode } from "react";

export type BadgeTone = "neutral" | "accent" | "success" | "danger" | "warning" | "outline";
export type BadgeSize = "xs" | "sm";

const TONE_CLS: Record<BadgeTone, string> = {
  neutral: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]",
  accent: "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]",
  success: "bg-[var(--mio-success)]/15 font-medium text-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger-soft)] font-medium text-[var(--mio-danger)]",
  warning: "bg-[var(--mio-flow-wait)]/15 font-medium text-[var(--mio-flow-wait)]",
  outline: "border border-[var(--mio-hairline)] bg-transparent text-[var(--mio-text-muted)]",
};

const SIZE_CLS: Record<BadgeSize, string> = {
  xs: "px-1.5 py-0.5 text-[length:var(--mio-text-2xs)] leading-tight",
  sm: "px-2.5 py-0.5 text-[length:var(--mio-text-xs)] leading-snug",
};

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  tone?: BadgeTone;
  size?: BadgeSize;
  pill?: boolean;
  mono?: boolean;
  children: ReactNode;
}

/**
 * 全站唯一语义徽标/标签派发组件：
 * 统一接管协议标签、状态胶囊、能力徽标与计数角标，杜绝业务页各自手搓圆角小胶囊。
 */
export function Badge({
  tone = "neutral",
  size = "xs",
  pill = true,
  mono = false,
  className = "",
  children,
  ...rest
}: BadgeProps) {
  return (
    <span
      className={`inline-flex shrink-0 items-center gap-1 whitespace-nowrap ${
        pill ? "rounded-[var(--mio-radius-pill)]" : "rounded-[var(--mio-radius-xs)]"
      } ${TONE_CLS[tone]} ${SIZE_CLS[size]} ${mono ? "font-mono" : ""} ${className}`.trim()}
      {...rest}
    >
      {children}
    </span>
  );
}

export type StatusDotTone = "success" | "danger" | "accent" | "warning" | "muted";

const DOT_TONE_CLS: Record<StatusDotTone, string> = {
  success: "bg-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger)]",
  accent: "bg-[var(--mio-accent)]",
  warning: "bg-[var(--mio-flow-wait)]",
  muted: "bg-[var(--mio-outline)]",
};

export interface StatusDotProps {
  tone?: StatusDotTone;
  size?: "sm" | "md";
  pulse?: boolean;
  label?: string;
  className?: string;
}

/** 全站唯一状态指示圆点（在线 / 运行中 / 告警 / 离线统一口径）。 */
export function StatusDot({
  tone = "muted",
  size = "sm",
  pulse = false,
  label,
  className = "",
}: StatusDotProps) {
  const dim = size === "md" ? "h-2.5 w-2.5" : "h-1.5 w-1.5";
  return (
    <span
      aria-label={label}
      aria-hidden={label ? undefined : true}
      className={`inline-block shrink-0 rounded-full ${dim} ${DOT_TONE_CLS[tone]} ${
        pulse ? "animate-pulse" : ""
      } ${className}`.trim()}
    />
  );
}
