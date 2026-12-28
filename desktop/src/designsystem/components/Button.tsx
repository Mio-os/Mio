import type { ComponentPropsWithRef, ReactNode } from "react";
import { useStylePackControl } from "../theme/stylePackContext";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "danger-solid";
export type ButtonSize = "xs" | "sm" | "md";

const VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

function buildButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
): string {
  return [
    "mio-tactile mio-btn inline-flex shrink-0 cursor-pointer items-center whitespace-nowrap font-medium disabled:cursor-default disabled:opacity-45",
    VARIANT_CLS[variant],
    SIZE_CLS[size],
    pill ? "rounded-mio-pill" : "",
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

/** `Button` 默认实现（供未覆写 `StylePack.controls.Button` 时及风格包覆写复用）。 */
export function DefaultButton({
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

/**
 * 全站唯一标准按钮派发组件（默认几何归入 `@layer components`，支持 `StylePack.controls.Button` 覆写）。
 */
export function Button(props: ButtonProps) {
  const Override = useStylePackControl("Button");
  if (Override) return <Override {...props} />;
  return <DefaultButton {...props} />;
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
