import type { ComponentPropsWithRef, ReactNode } from "react";
import type { SurfaceSlot } from "../theme/surfaceEngine";
import { NativeButton, type ButtonPressFeedback } from "./buttonBase";
import { surfaceSlotClass, type SurfaceRadius } from "./Surface";

const CARD_RADIUS_CLASS_MAP: Record<SurfaceRadius, string> = {
  none: "",
  xs: "rounded-mio-xs",
  sm: "rounded-mio-sm",
  md: "rounded-mio-md",
  lg: "rounded-mio-lg",
  xl: "rounded-mio-xl",
  pill: "rounded-mio-pill",
};

const PRESS_FEEDBACK_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

export interface InteractiveSurfaceCardProps
  extends Omit<ComponentPropsWithRef<"button">, "slot"> {
  slot?: SurfaceSlot;
  radius?: SurfaceRadius;
  opaque?: boolean;
  noBackdrop?: boolean;
  pressFeedback?: ButtonPressFeedback;
  children?: ReactNode;
}

/**
 * 块级富媒体/多行可点击卡片原语：
 * 以原生 `<button type="button">` 承载材质槽（`.mio-slot-*`）、语义圆角（`rounded-mio-*`）与按压反馈，
 * 统一替代非合规的 Surface 按钮逃生口。
 */
export function InteractiveSurfaceCard({
  slot = "card",
  radius = "md",
  opaque = false,
  noBackdrop = false,
  pressFeedback = "pressable",
  type = "button",
  className = "",
  children,
  ...rest
}: InteractiveSurfaceCardProps) {
  return (
    <NativeButton
      type={type}
      data-surface-opaque={opaque ? "true" : undefined}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      className={[
        surfaceSlotClass(slot),
        opaque ? "mio-surface-opaque" : "",
        noBackdrop ? "mio-no-backdrop" : "",
        CARD_RADIUS_CLASS_MAP[radius],
        PRESS_FEEDBACK_CLS[pressFeedback],
        "cursor-pointer",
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
