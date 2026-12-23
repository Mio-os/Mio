import type { ButtonHTMLAttributes, ReactNode } from "react";

interface IconButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  label: string;
  active?: boolean;
  danger?: boolean;
  size?: "sm" | "md" | "lg";
  shape?: "rounded" | "circle";
  children: ReactNode;
}

const HAS_RADIUS_CLS_RE =
  /(?:^|\s)rounded(?:\s|$|-(?!(?:t|r|b|l|s|e|tl|tr|bl|br|ss|se|es|ee)-)[^\s]+)/;
const HAS_HEIGHT_CLS_RE = /(?:^|\s)(?:h|size)-[^\s]+/;
const HAS_WIDTH_CLS_RE = /(?:^|\s)(?:w|size)-[^\s]+/;

export function IconButton({
  label,
  active = false,
  danger = false,
  size = "md",
  shape = "rounded",
  className = "",
  children,
  ...rest
}: IconButtonProps) {
  // Tailwind v4 中 @theme 自定义语义类（如 rounded-mio-sm / h-mio-control-*）生成顺序晚于内置工具类，
  // 必须在默认槽位与调用方覆写（如 rounded-full / h-8 w-8）之间严格互斥，避免级联反压。
  const defaultH =
    size === "sm" ? "h-mio-control-xs" : size === "lg" ? "h-mio-control-md" : "h-mio-control-sm";
  const defaultW =
    size === "sm" ? "w-mio-control-xs" : size === "lg" ? "w-mio-control-md" : "w-mio-control-sm";
  const radiusCls =
    shape === "circle"
      ? "rounded-full"
      : HAS_RADIUS_CLS_RE.test(className)
        ? ""
        : "rounded-mio-sm";
  const dim = [
    HAS_HEIGHT_CLS_RE.test(className) ? "" : defaultH,
    HAS_WIDTH_CLS_RE.test(className) ? "" : defaultW,
    radiusCls,
  ]
    .filter(Boolean)
    .join(" ");
  const color = danger
    ? "text-[var(--mio-text-muted)] hover:text-[var(--mio-danger)]"
    : active
      ? "text-[var(--mio-accent)]"
      : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]";

  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      className={`mio-tactile mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center disabled:cursor-default disabled:opacity-40 ${dim} ${color} ${className}`.trim()}
      {...rest}
    >
      {children}
    </button>
  );
}
