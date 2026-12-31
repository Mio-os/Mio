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

const LG_VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const LG_SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const LG_PRESS_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

const LG_ICON_SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const LG_ICON_SHAPE_CLS: Record<NonNullable<IconButtonProps["shape"]>, string> = {
  rounded: "mio-icon-btn-rounded",
  circle: "mio-icon-btn-circle",
};

const LG_BADGE_TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-slot-badge mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const LG_BADGE_SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

function buildLiquidGlassButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  pressFeedback: ButtonPressFeedback,
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  return [
    LG_PRESS_CLS[pressFeedback],
    "mio-btn cursor-pointer",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : LG_VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    LG_SIZE_CLS[size],
    pill ? "mio-btn-pill" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

/**
 * 液态玻璃原生按钮（直用 `NativeButton`，遵守 `@layer components` 级联零覆写冲突）：
 * - 默认承接超椭圆光学边框与高光折射胶囊槽位，支持外部工具类无损覆盖圆角、尺寸与间距。
 */
export function LiquidGlassButton({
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
      className={buildLiquidGlassButtonClass(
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

/** 液态玻璃原生标签按钮（用于 `<input type="file" />` 等隐藏文件上传触发器）。 */
export function LiquidGlassButtonLabel({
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
      className={buildLiquidGlassButtonClass(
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

/** 液态玻璃原生图标按钮（光学折射胶囊槽 + 完整保留 `mio-icon-btn-*` 层级覆写契约）。 */
export function LiquidGlassIconButton({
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
        LG_PRESS_CLS[pressFeedback],
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center transition-colors duration-mio-fast",
        LG_ICON_SIZE_CLS[size],
        LG_ICON_SHAPE_CLS[shape],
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

/** 液态玻璃原生语义徽标（零 JSX 维度工具类冲突，完整遵循 `@layer components` 级联）。 */
export function LiquidGlassBadge({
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
        LG_BADGE_TONE_CLS[tone],
        LG_BADGE_SIZE_CLS[size],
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
