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
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";

const BRUTALIST_VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const BRUTALIST_SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const BRUTALIST_PRESS_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

const BRUTALIST_ICON_SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const BRUTALIST_BADGE_TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-slot-badge mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const BRUTALIST_BADGE_SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

function buildBrutalistButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  className: string,
  pressFeedback: ButtonPressFeedback,
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  const effectivePress = variant === "ghost" ? pressFeedback : "none";
  return [
    BRUTALIST_PRESS_CLS[effectivePress],
    "mio-btn cursor-pointer rounded-none font-bold uppercase tracking-wider",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : BRUTALIST_VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    BRUTALIST_SIZE_CLS[size],
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

/** 粗野主义原生按钮：0px 硬框、按压硬阴影塌陷位移（`data-brutalist-pressed`）、非 ghost 零 `mio-tactile`。 */
export function BrutalistButton({
  variant = "secondary",
  size = "md",
  pill: _pill,
  iconOnly = false,
  pressFeedback = "none",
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
  const [pressed, setPressed] = useState(false);
  const isGhost = variant === "ghost";
  const isPressed = pressed && !rest.disabled;
  const mergedStyle: CSSProperties = isGhost
    ? { borderRadius: "0px", ...style }
    : {
        ...BRUTALIST_HARD_SHADOW_SM_STYLE,
        transform: isPressed
          ? "translate(var(--mio-pack-brutalist-press-offset), var(--mio-pack-brutalist-press-offset))"
          : "none",
        boxShadow: isPressed
          ? "none"
          : variant === "primary"
            ? "var(--mio-pack-brutalist-shadow)"
            : "var(--mio-pack-brutalist-shadow-sm)",
        ...style,
      };

  return (
    <NativeButton
      type={type}
      data-icon-only={iconOnly ? "true" : undefined}
      data-press-feedback={!isGhost || pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      data-brutalist-control="Button"
      data-brutalist-pressed={isPressed ? "true" : "false"}
      style={mergedStyle}
      className={buildBrutalistButtonClass(
        variant,
        size,
        className,
        pressFeedback,
        surfaceSlot,
        opaque,
      )}
      onPointerDown={(e) => {
        if (!rest.disabled) setPressed(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setPressed(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setPressed(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setPressed(false);
        onPointerCancel?.(e);
      }}
      onBlur={(e) => {
        setPressed(false);
        onBlur?.(e);
      }}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}

/** 粗野主义原生标签按钮（直用 `<label>`，供隐藏文件上传触发器复用，完整保留 `data-brutalist-control="ButtonLabel"`）。 */
export function BrutalistButtonLabel({
  variant = "secondary",
  size = "md",
  pill: _pill,
  pressFeedback = "none",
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
  const [pressed, setPressed] = useState(false);
  const isGhost = variant === "ghost";
  const mergedStyle: CSSProperties = isGhost
    ? { borderRadius: "0px", ...style }
    : {
        ...BRUTALIST_HARD_SHADOW_SM_STYLE,
        transform: pressed
          ? "translate(var(--mio-pack-brutalist-press-offset), var(--mio-pack-brutalist-press-offset))"
          : "none",
        boxShadow: pressed
          ? "none"
          : variant === "primary"
            ? "var(--mio-pack-brutalist-shadow)"
            : "var(--mio-pack-brutalist-shadow-sm)",
        ...style,
      };

  return (
    <label
      data-press-feedback={!isGhost || pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      data-brutalist-control="ButtonLabel"
      data-brutalist-pressed={pressed ? "true" : "false"}
      style={mergedStyle}
      className={buildBrutalistButtonClass(
        variant,
        size,
        className,
        pressFeedback,
        surfaceSlot,
        opaque,
      )}
      onPointerDown={(e) => {
        setPressed(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setPressed(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setPressed(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setPressed(false);
        onPointerCancel?.(e);
      }}
      {...rest}
    >
      {children}
    </label>
  );
}

/** 粗野主义原生图标按钮：0px 硬框方块 + 按压位移塌陷。 */
export function BrutalistIconButton({
  label,
  active = false,
  danger = false,
  size = "md",
  shape: _shape,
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
  const [pressed, setPressed] = useState(false);
  const isPressed = pressed && !rest.disabled;
  const stateCls = danger ? "mio-icon-btn-danger" : active ? "mio-icon-btn-active" : "";
  const slotCls = surfaceSlot ? surfaceSlotClass(surfaceSlot) : "";
  const opaqueCls = surfaceSlot && opaque ? "mio-surface-opaque" : "";

  return (
    <NativeButton
      type={type}
      title={label}
      aria-label={label}
      data-press-feedback="none"
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      data-brutalist-control="IconButton"
      data-brutalist-pressed={isPressed ? "true" : "false"}
      style={{
        ...BRUTALIST_HARD_BORDER_STYLE,
        boxShadow: isPressed ? "none" : "var(--mio-pack-brutalist-shadow-sm)",
        transform: isPressed
          ? "translate(var(--mio-pack-brutalist-press-offset), var(--mio-pack-brutalist-press-offset))"
          : "none",
        ...style,
      }}
      className={[
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center rounded-none",
        BRUTALIST_ICON_SIZE_CLS[size],
        slotCls,
        opaqueCls,
        stateCls,
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      onPointerDown={(e) => {
        if (!rest.disabled) setPressed(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setPressed(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setPressed(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setPressed(false);
        onPointerCancel?.(e);
      }}
      onBlur={(e) => {
        setPressed(false);
        onBlur?.(e);
      }}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}

/** 粗野主义原生徽标：0px 直角硬框，保留 `font-mono` 与 `mio-badge-tone-outline`，零 `mono`/`pill` DOM 泄漏。 */
export function BrutalistBadge({
  tone = "neutral",
  size = "xs",
  pill: _pill,
  mono = false,
  className = "",
  style,
  children,
  ...rest
}: BadgeProps) {
  return (
    <span
      data-brutalist-control="Badge"
      style={{ ...BRUTALIST_HARD_BORDER_STYLE, ...style }}
      className={[
        "mio-badge rounded-none font-bold uppercase tracking-wide",
        BRUTALIST_BADGE_SIZE_CLS[size],
        BRUTALIST_BADGE_TONE_CLS[tone],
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
