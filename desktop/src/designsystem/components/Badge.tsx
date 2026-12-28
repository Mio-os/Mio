import type { HTMLAttributes, ReactNode } from "react";
import { useStylePackControl } from "../theme/stylePackContext";

export type BadgeTone = "neutral" | "accent" | "success" | "danger" | "warning" | "outline";
export type BadgeSize = "xs" | "sm";

const TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-badge-neutral mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  tone?: BadgeTone;
  size?: BadgeSize;
  pill?: boolean;
  mono?: boolean;
  children: ReactNode;
}

/** `Badge` 默认实现（默认字号/内边距/圆角/语义色归入 `@layer components`，外部 Tailwind 类直接覆写）。 */
export function DefaultBadge({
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
      className={[
        "mio-badge",
        pill ? "mio-badge-pill" : "mio-badge-rect",
        TONE_CLS[tone],
        SIZE_CLS[size],
        mono ? "font-mono" : "",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    >
      {children}
    </span>
  );
}

/**
 * 全站唯一语义徽标/标签派发组件：
 * 统一接管协议标签、状态胶囊、能力徽标与计数角标，支持 `StylePack.controls.Badge` 覆写。
 */
export function Badge(props: BadgeProps) {
  const Override = useStylePackControl("Badge");
  if (Override) return <Override {...props} />;
  return <DefaultBadge {...props} />;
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
      className={`inline-block shrink-0 rounded-mio-pill ${dim} ${DOT_TONE_CLS[tone]} ${
        pulse ? "animate-pulse" : ""
      } ${className}`.trim()}
    />
  );
}
