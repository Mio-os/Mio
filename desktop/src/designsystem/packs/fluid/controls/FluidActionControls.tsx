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

const FLUID_VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const FLUID_SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const FLUID_PRESS_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

const FLUID_ICON_SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const FLUID_ICON_SHAPE_CLS: Record<NonNullable<IconButtonProps["shape"]>, string> = {
  rounded: "mio-icon-btn-rounded",
  circle: "mio-icon-btn-circle",
};

const FLUID_BADGE_TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-slot-badge mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const FLUID_BADGE_SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

function buildFluidButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  pressFeedback: ButtonPressFeedback,
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  return [
    FLUID_PRESS_CLS[pressFeedback],
    "mio-btn cursor-pointer",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : FLUID_VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    FLUID_SIZE_CLS[size],
    pill ? "mio-btn-pill" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

/**
 * Mio 流体画框（`mio_fluid`）原生按钮（直用 `NativeButton`，完整保持 `@layer components` 级联契约）：
 * 默认圆角矩形，传入 `pill` 切换流体胶囊形态；透光表面通过 `surfaceSlot` 绑定 21 槽毛玻璃配方。
 */
export function FluidButton({
  variant = "secondary",
  size = "md",
  pill = false,
  iconOnly = false,
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  type = "button",
  className = "",
  children,
  ...rest
}: ButtonProps) {
  return (
    <NativeButton
      type={type}
      data-icon-only={iconOnly ? "true" : undefined}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={buildFluidButtonClass(
        variant,
        size,
        pill,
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

/** Mio 流体画框原生标签按钮（用于 `<input type="file" />` 隐藏文件上传触发器）。 */
export function FluidButtonLabel({
  variant = "secondary",
  size = "md",
  pill = false,
  pressFeedback = "tactile",
  surfaceSlot,
  opaque = false,
  className = "",
  children,
  ...rest
}: ButtonLabelProps) {
  return (
    <label
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      data-surface-opaque={surfaceSlot && opaque ? "true" : undefined}
      className={buildFluidButtonClass(
        variant,
        size,
        pill,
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

/** Mio 流体画框原生图标按钮（完整保留 `.mio-icon-btn` 与 `@layer components` 外部尺寸/圆角覆写契约）。 */
export function FluidIconButton({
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
        FLUID_PRESS_CLS[pressFeedback],
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center",
        FLUID_ICON_SIZE_CLS[size],
        FLUID_ICON_SHAPE_CLS[shape],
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

/** Mio 流体画框原生语义徽标（中性态认领 `.mio-slot-badge`，完整遵守 `@layer components` 覆写契约）。 */
export function FluidBadge({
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
        FLUID_BADGE_TONE_CLS[tone],
        FLUID_BADGE_SIZE_CLS[size],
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
