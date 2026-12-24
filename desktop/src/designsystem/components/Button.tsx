import type { ComponentPropsWithRef, ReactNode } from "react";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "xs" | "sm" | "md";

const VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const SIZE_HEIGHT_CLS: Record<ButtonSize, string> = {
  xs: "h-mio-control-xs",
  sm: "h-mio-control-sm",
  md: "h-mio-control-md",
};

const SIZE_PAD_CLS: Record<ButtonSize, string> = {
  xs: "px-mio-md",
  sm: "px-mio-compact",
  md: "px-mio-base",
};

const SIZE_TEXT_CLS: Record<ButtonSize, string> = {
  xs: "text-mio-xs",
  sm: "text-mio-sm",
  md: "text-mio-sm",
};

const SIZE_RADIUS_CLS: Record<ButtonSize, string> = {
  xs: "rounded-mio-xs",
  sm: "rounded-mio-sm",
  md: "rounded-mio-sm",
};

const HAS_RADIUS_CLS_RE =
  /(?:^|\s)rounded(?:\s|$|-(?!(?:t|r|b|l|s|e|tl|tr|bl|br|ss|se|es|ee)-)[^\s]+)/;
const HAS_HEIGHT_CLS_RE = /(?:^|\s)(?:h|size)-[^\s]+/;
const HAS_PAD_X_CLS_RE = /(?:^|\s)(?:p|px)-[^\s]+/;
const HAS_TEXT_SIZE_CLS_RE =
  /(?:^|\s)text-(?:mio-(?:2xs|xs|sm|base|md|lg|xl|2xl)|xs|sm|base|lg|xl|2xl|\[length:)/;
const HAS_JUSTIFY_CLS_RE =
  /(?:^|\s)justify-(?:start|end|center|between|around|evenly|stretch|normal)(?:\s|$)/;
const HAS_GAP_CLS_RE = /(?:^|\s)gap(?:-[xy])?-[^\s]+/;

function buildButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
): string {
  // Tailwind v4 下默认尺寸/圆角与 pill / 调用方 className 严格互斥，避免级联顺序反压
  const radiusCls = pill
    ? "rounded-mio-pill"
    : HAS_RADIUS_CLS_RE.test(className)
      ? ""
      : SIZE_RADIUS_CLS[size];
  const heightCls = HAS_HEIGHT_CLS_RE.test(className) ? "" : SIZE_HEIGHT_CLS[size];
  const padCls = HAS_PAD_X_CLS_RE.test(className) ? "" : SIZE_PAD_CLS[size];
  const textCls = HAS_TEXT_SIZE_CLS_RE.test(className) ? "" : SIZE_TEXT_CLS[size];
  const justifyCls = HAS_JUSTIFY_CLS_RE.test(className) ? "" : "justify-center";
  const gapCls = HAS_GAP_CLS_RE.test(className) ? "" : "gap-1.5";
  return [
    "mio-tactile inline-flex shrink-0 cursor-pointer items-center whitespace-nowrap font-medium disabled:cursor-default disabled:opacity-45",
    justifyCls,
    gapCls,
    VARIANT_CLS[variant],
    heightCls,
    padCls,
    textCls,
    radiusCls,
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

export interface ButtonProps extends ComponentPropsWithRef<"button"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  children: ReactNode;
}

/**
 * 全站唯一标准按钮派发组件（统一圆角刻度、5 语义态、真实悬停提亮与 0.97 按压回弹）。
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
      className={buildButtonClass(variant, size, pill, className)}
      {...rest}
    >
      {children}
    </button>
  );
}

export interface ButtonLabelProps extends ComponentPropsWithRef<"label"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  pill?: boolean;
  children: ReactNode;
}

/**
 * 按钮形态的 `<label>` 派发组件（用于隐藏 `<input type="file" />` 的文件上传按钮，与 `<Button>` 严格同源）。
 */
export function ButtonLabel({
  variant = "secondary",
  size = "md",
  pill = false,
  className = "",
  children,
  ...rest
}: ButtonLabelProps) {
  return (
    <label className={buildButtonClass(variant, size, pill, className)} {...rest}>
      {children}
    </label>
  );
}
