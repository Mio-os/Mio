import type { ComponentPropsWithRef, ReactNode } from "react";
import { useStylePackControl } from "../theme/stylePackContext";
import type { ButtonPressFeedback } from "./buttonBase";

export interface IconButtonProps extends ComponentPropsWithRef<"button"> {
  label: string;
  active?: boolean;
  danger?: boolean;
  size?: "sm" | "md" | "lg";
  shape?: "rounded" | "circle";
  pressFeedback?: ButtonPressFeedback;
  children: ReactNode;
}

const SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const SHAPE_CLS: Record<NonNullable<IconButtonProps["shape"]>, string> = {
  rounded: "mio-icon-btn-rounded",
  circle: "mio-icon-btn-circle",
};

const PRESS_FEEDBACK_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

/** `IconButton` 默认实现（默认宽高/圆角/配色/禁用态归入 `@layer components`，外部工具类零正则直接覆写）。 */
export function DefaultIconButton({
  label,
  active = false,
  danger = false,
  size = "md",
  shape = "rounded",
  pressFeedback = "tactile",
  type = "button",
  className = "",
  children,
  ...rest
}: IconButtonProps) {
  const stateCls = danger ? "mio-icon-btn-danger" : active ? "mio-icon-btn-active" : "";

  return (
    <button
      type={type}
      title={label}
      aria-label={label}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      className={[
        PRESS_FEEDBACK_CLS[pressFeedback],
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center",
        SIZE_CLS[size],
        SHAPE_CLS[shape],
        stateCls,
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    >
      {children}
    </button>
  );
}

export function IconButton(props: IconButtonProps) {
  const Override = useStylePackControl("IconButton");
  if (Override) return <Override {...props} />;
  return <DefaultIconButton {...props} />;
}
