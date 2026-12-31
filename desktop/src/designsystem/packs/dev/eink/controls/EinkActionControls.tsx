import { useState, type CSSProperties } from "react";
import type { BadgeProps, BadgeSize, BadgeTone } from "../../../../components/Badge";
import {
  NativeButton,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
  type ButtonSurfaceSlot,
  type ButtonVariant,
} from "../../../../components/buttonBase";
import type { IconButtonProps } from "../../../../components/IconButton";
import { surfaceSlotClass } from "../../../../components/Surface";
import { EINK_HAIRLINE_BOX_STYLE, EINK_INVERTED_BOX_STYLE } from "../einkStyles";

const EINK_VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const EINK_SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const EINK_ICON_SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const EINK_BADGE_TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-slot-badge mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const EINK_BADGE_SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

function buildEinkButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  return [
    "mio-btn cursor-pointer",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : EINK_VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    EINK_SIZE_CLS[size],
    pill ? "mio-btn-pill" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

/** 电子墨水屏原生按钮：平直 1px 墨线、0 阴影、0ms 瞬时直切、`invert_flash` 反色按压反馈。 */
export function EinkButton({
  variant = "secondary",
  size = "md",
  pill = false,
  iconOnly = false,
  pressFeedback: _pressFeedback = "none" as ButtonPressFeedback,
  surfaceSlot,
  opaque = false,
  type = "button",
  className = "",
  style,
  onPointerDown,
  onPointerUp,
  onPointerLeave,
  onPointerCancel,
  onBlur,
  children,
  ...rest
}: ButtonProps) {
  const [inverted, setInverted] = useState(false);
  const isInverted = inverted && !rest.disabled;
  const mergedStyle: CSSProperties = {
    boxShadow: "none",
    transition: "none",
    ...(isInverted ? EINK_INVERTED_BOX_STYLE : undefined),
    ...style,
  };

  return (
    <NativeButton
      type={type}
      data-icon-only={iconOnly ? "true" : undefined}
      data-press-feedback="none"
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      data-eink-invert={isInverted ? "true" : "false"}
      style={mergedStyle}
      className={buildEinkButtonClass(variant, size, pill, className, surfaceSlot, opaque)}
      onPointerDown={(e) => {
        if (!rest.disabled) setInverted(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setInverted(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setInverted(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setInverted(false);
        onPointerCancel?.(e);
      }}
      onBlur={(e) => {
        setInverted(false);
        onBlur?.(e);
      }}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}

/** 电子墨水屏原生标签按钮（直用 `<label>`，尊重 `@layer components` 级联）。 */
export function EinkButtonLabel({
  variant = "secondary",
  size = "md",
  pill = false,
  pressFeedback: _pressFeedback = "none",
  surfaceSlot,
  opaque = false,
  className = "",
  style,
  onPointerDown,
  onPointerUp,
  onPointerLeave,
  onPointerCancel,
  children,
  ...rest
}: ButtonLabelProps) {
  const [inverted, setInverted] = useState(false);
  const mergedStyle: CSSProperties = {
    boxShadow: "none",
    transition: "none",
    ...(inverted ? EINK_INVERTED_BOX_STYLE : undefined),
    ...style,
  };

  return (
    <label
      data-press-feedback="none"
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      data-eink-invert={inverted ? "true" : "false"}
      style={mergedStyle}
      className={buildEinkButtonClass(variant, size, pill, className, surfaceSlot, opaque)}
      onPointerDown={(e) => {
        setInverted(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setInverted(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setInverted(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setInverted(false);
        onPointerCancel?.(e);
      }}
      {...rest}
    >
      {children}
    </label>
  );
}

/** 电子墨水屏原生图标按钮：1px 墨线扁平框 + 0 阴影 + 反色闪烁按压。 */
export function EinkIconButton({
  label,
  active = false,
  danger = false,
  size = "md",
  shape = "rounded",
  pressFeedback: _pressFeedback = "none",
  surfaceSlot,
  opaque = false,
  type = "button",
  className = "",
  style,
  onPointerDown,
  onPointerUp,
  onPointerLeave,
  onPointerCancel,
  onBlur,
  children,
  ...rest
}: IconButtonProps) {
  const [inverted, setInverted] = useState(false);
  const isInverted = inverted && !rest.disabled;
  const stateCls = danger ? "mio-icon-btn-danger" : active ? "mio-icon-btn-active" : "";
  const slotCls = surfaceSlot ? surfaceSlotClass(surfaceSlot) : "";
  const opaqueCls = surfaceSlot && opaque ? "mio-surface-opaque" : "";
  const shapeCls = shape === "circle" ? "mio-icon-btn-circle" : "mio-icon-btn-rounded";

  return (
    <NativeButton
      type={type}
      title={label}
      aria-label={label}
      data-press-feedback="none"
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      data-eink-invert={isInverted ? "true" : "false"}
      style={{
        boxShadow: "none",
        transition: "none",
        ...(isInverted ? EINK_INVERTED_BOX_STYLE : undefined),
        ...style,
      }}
      className={[
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center",
        EINK_ICON_SIZE_CLS[size],
        shapeCls,
        slotCls,
        opaqueCls,
        stateCls,
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      onPointerDown={(e) => {
        if (!rest.disabled) setInverted(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setInverted(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setInverted(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setInverted(false);
        onPointerCancel?.(e);
      }}
      onBlur={(e) => {
        setInverted(false);
        onBlur?.(e);
      }}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}

/** 电子墨水屏原生徽标：单色 1px 发丝墨线，零阴影，遵守 `@layer components` 级联。 */
export function EinkBadge({
  tone = "neutral",
  size = "xs",
  pill = false,
  mono = false,
  className = "",
  style,
  children,
  ...rest
}: BadgeProps) {
  return (
    <span
      style={{ ...EINK_HAIRLINE_BOX_STYLE, ...style }}
      className={[
        "mio-badge",
        pill ? "mio-badge-pill" : "mio-badge-rect",
        EINK_BADGE_TONE_CLS[tone],
        EINK_BADGE_SIZE_CLS[size],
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
