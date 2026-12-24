import type { HTMLAttributes, ReactNode } from "react";

export type BadgeTone = "neutral" | "accent" | "success" | "danger" | "warning" | "outline";
export type BadgeSize = "xs" | "sm";

const TONE_SURFACE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-badge-neutral",
  accent: "bg-[var(--mio-accent-soft)]/70",
  success: "bg-[var(--mio-success)]/15",
  danger: "bg-[var(--mio-danger-soft)]",
  warning: "bg-[var(--mio-flow-wait)]/15",
  outline: "border border-[var(--mio-hairline)] bg-transparent",
};

const TONE_TEXT_CLS: Record<BadgeTone, string> = {
  neutral: "text-[var(--mio-text-muted)]",
  accent: "text-[var(--mio-accent-soft-fg)]",
  success: "text-[var(--mio-success)]",
  danger: "text-[var(--mio-danger)]",
  warning: "text-[var(--mio-flow-wait)]",
  outline: "text-[var(--mio-text-muted)]",
};

const TONE_WEIGHT_CLS: Record<BadgeTone, string> = {
  neutral: "",
  accent: "font-medium",
  success: "font-medium",
  danger: "font-medium",
  warning: "font-medium",
  outline: "",
};

const SIZE_LEADING_CLS: Record<BadgeSize, string> = {
  xs: "leading-tight",
  sm: "leading-snug",
};
const SIZE_TEXT_CLS: Record<BadgeSize, string> = {
  xs: "text-mio-2xs",
  sm: "text-mio-xs",
};
const SIZE_PAD_X_CLS: Record<BadgeSize, string> = {
  xs: "px-1.5",
  sm: "px-2.5",
};

const HAS_TEXT_SIZE_CLS_RE = /\btext-(?:mio-(?:2xs|xs|sm|base|md|lg|xl|2xl)|\[length:)/;
const HAS_TEXT_COLOR_CLS_RE =
  /(?:^|\s)text-(?:\[(?!length:)[^\]]+\]|current|inherit|transparent)(?:\/[^\s]+)?(?:\s|$)/;
const HAS_FONT_WEIGHT_CLS_RE =
  /(?:^|\s)font-(?:thin|extralight|light|normal|medium|semibold|bold|extrabold|black)(?:\s|$)/;
const HAS_PAD_X_CLS_RE = /\b(?:p|px|pl|pr|ps|pe)-(?:mio-|\d|\[)/;
const HAS_PAD_Y_CLS_RE = /\b(?:p|py|pt|pb)-(?:mio-|\d|\[)/;
const HAS_TRUNCATE_CLS_RE = /\btruncate\b/;
const HAS_SHRINK_CLS_RE = /\bshrink(?:-\d+)?\b/;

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
  const isTruncatable = HAS_TRUNCATE_CLS_RE.test(className);
  const cleanedClassName = isTruncatable
    ? className.replace(/\btruncate\b/g, "").replace(/\s+/g, " ").trim()
    : className;
  const shrinkCls = HAS_SHRINK_CLS_RE.test(cleanedClassName)
    ? ""
    : isTruncatable
      ? "min-w-0 shrink overflow-hidden"
      : "shrink-0 whitespace-nowrap";
  const textCls = HAS_TEXT_SIZE_CLS_RE.test(cleanedClassName) ? "" : SIZE_TEXT_CLS[size];
  const colorCls = HAS_TEXT_COLOR_CLS_RE.test(cleanedClassName) ? "" : TONE_TEXT_CLS[tone];
  const weightCls = HAS_FONT_WEIGHT_CLS_RE.test(cleanedClassName) ? "" : TONE_WEIGHT_CLS[tone];
  const padXCls = HAS_PAD_X_CLS_RE.test(cleanedClassName) ? "" : SIZE_PAD_X_CLS[size];
  const padYCls = HAS_PAD_Y_CLS_RE.test(cleanedClassName) ? "" : "py-0.5";
  return (
    <span
      className={`inline-flex items-center gap-1 ${shrinkCls} ${
        pill ? "rounded-[var(--mio-radius-pill)]" : "rounded-[var(--mio-radius-xs)]"
      } ${TONE_SURFACE_CLS[tone]} ${colorCls} ${weightCls} ${SIZE_LEADING_CLS[size]} ${padXCls} ${padYCls} ${textCls} ${mono ? "font-mono" : ""} ${cleanedClassName}`
        .replace(/\s+/g, " ")
        .trim()}
      {...rest}
    >
      {isTruncatable ? <span className="min-w-0 truncate">{children}</span> : children}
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
