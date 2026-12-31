import type { BadgeProps, BadgeSize, BadgeTone } from "../../../components/Badge";
import {
  NativeButton,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
  type ButtonSurfaceSlot,
  type ButtonVariant,
} from "../../../components/buttonBase";
import type { IconButtonProps } from "../../../components/IconButton";
import { surfaceSlotClass } from "../../../components/Surface";

const M3E_VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const M3E_SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const M3E_PRESS_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

const M3E_ICON_SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const M3E_ICON_SHAPE_CLS: Record<NonNullable<IconButtonProps["shape"]>, string> = {
  rounded: "mio-icon-btn-rounded",
  circle: "mio-icon-btn-circle",
};

const M3E_BADGE_TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-slot-badge mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const M3E_BADGE_SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

function buildM3eButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  pressFeedback: ButtonPressFeedback,
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  return [
    M3E_PRESS_CLS[pressFeedback],
    "mio-btn cursor-pointer transition-[border-radius,transform,background-color,box-shadow] duration-mio-fast",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : M3E_VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    M3E_SIZE_CLS[size],
    pill ? "mio-btn-pill" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

/**
 * M3E 原生按钮（直用 `NativeButton`，100% 独立原生实现）：
 * - 非 ghost 变体默认启用 `@layer components` 的 `mio-btn-pill` 胶囊级联（按压弹簧形变至 sm），外部圆角工具类可无损覆写。
 */
export function M3eButton({
  variant = "secondary",
  size = "md",
  pill,
  iconOnly = false,
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  type = "button",
  className = "",
  children,
  ...rest
}: ButtonProps) {
  const effectivePill = pill ?? variant !== "ghost";
  return (
    <NativeButton
      type={type}
      data-icon-only={iconOnly ? "true" : undefined}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={buildM3eButtonClass(
        variant,
        size,
        effectivePill,
        className,
        pressFeedback,
        surfaceSlot,
        opaque,
      )}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}

/** M3E 原生标签按钮（用于 `<input type="file" />` 等隐藏控件触发器）。 */
export function M3eButtonLabel({
  variant = "secondary",
  size = "md",
  pill,
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  className = "",
  children,
  ...rest
}: ButtonLabelProps) {
  const effectivePill = pill ?? variant !== "ghost";
  return (
    <label
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={buildM3eButtonClass(
        variant,
        size,
        effectivePill,
        className,
        pressFeedback,
        surfaceSlot,
        opaque,
      )}
      {...rest}
    >
      {children}
    </label>
  );
}

/** M3E 原生图标按钮（按压形变 + 完整保留 `mio-icon-btn-*` 层级覆写契约）。 */
export function M3eIconButton({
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
        M3E_PRESS_CLS[pressFeedback],
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center transition-[border-radius,background-color,color,transform] duration-mio-fast",
        M3E_ICON_SIZE_CLS[size],
        M3E_ICON_SHAPE_CLS[shape],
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

/** M3E 原生语义徽标（纯色调容器填充 + 表达性胶囊圆角）。 */
export function M3eBadge({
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
        M3E_BADGE_TONE_CLS[tone],
        M3E_BADGE_SIZE_CLS[size],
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
