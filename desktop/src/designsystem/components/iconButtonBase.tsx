import type { ComponentPropsWithRef, ReactNode } from "react";
import {
  NativeButton,
  type ButtonPressFeedback,
  type ButtonSurfaceSlot,
} from "./buttonBase";
import { surfaceSlotClass } from "./Surface";

export interface IconButtonProps extends ComponentPropsWithRef<"button"> {
  label: string;
  active?: boolean;
  danger?: boolean;
  size?: "sm" | "md" | "lg";
  shape?: "rounded" | "circle";
  pressFeedback?: ButtonPressFeedback;
  surfaceSlot?: ButtonSurfaceSlot;
  opaque?: boolean;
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

/** `IconButton` 零上下文纯叶子默认实现（供 `IconButton.tsx` 与各风格包安全单向复用，保持 0 环 DAG）。 */
export function DefaultIconButton({
  label,
  active = false,
  danger = false,
  size = "md",
  shape = "rounded",
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  type = "button",
  className = "",
  children,
  ...rest
}: IconButtonProps) {
  const stateCls = danger ? "mio-icon-btn-danger" : active ? "mio-icon-btn-active" : "";
  const slotCls = surfaceSlot ? surfaceSlotClass(surfaceSlot) : "";
  const opaqueCls = surfaceSlot && opaque ? "mio-surface-opaque" : "";

  return (
    <NativeButton
      type={type}
      title={label}
      aria-label={label}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={[
        PRESS_FEEDBACK_CLS[pressFeedback],
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center",
        SIZE_CLS[size],
        SHAPE_CLS[shape],
        slotCls,
        opaqueCls,
        stateCls,
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}
