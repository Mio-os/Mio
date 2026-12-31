import type { BadgeProps, BadgeSize, BadgeTone } from "../../../components/Badge";
import {
  NativeButton,
  type ButtonLabelProps,
  type ButtonPressFeedback,
} from "../../../components/buttonBase";
import type { IconButtonProps } from "../../../components/IconButton";
import { surfaceSlotClass } from "../../../components/Surface";
import { buildNeumorphismButtonClass, NeumorphismButton } from "../NeumorphismControls";

export { NeumorphismButton };

const NEU_PRESS_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

const NEU_ICON_SIZE_CLS: Record<NonNullable<IconButtonProps["size"]>, string> = {
  sm: "mio-icon-btn-sm",
  md: "mio-icon-btn-md",
  lg: "mio-icon-btn-lg",
};

const NEU_ICON_SHAPE_CLS: Record<NonNullable<IconButtonProps["shape"]>, string> = {
  rounded: "mio-icon-btn-rounded",
  circle: "mio-icon-btn-circle",
};

const NEU_BADGE_TONE_CLS: Record<BadgeTone, string> = {
  neutral: "mio-slot-badge mio-badge-tone-neutral",
  accent: "mio-badge-tone-accent",
  success: "mio-badge-tone-success",
  danger: "mio-badge-tone-danger",
  warning: "mio-badge-tone-warning",
  outline: "mio-badge-tone-outline",
};

const NEU_BADGE_SIZE_CLS: Record<BadgeSize, string> = {
  xs: "mio-badge-xs",
  sm: "mio-badge-sm",
};

/** 纯新拟态原生标签按钮（用于 `<input type="file" />` 等隐藏输入触发器，与 `NeumorphismButton` 同源压模）。 */
export function NeumorphismButtonLabel({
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
      className={buildNeumorphismButtonClass(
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
      {variant === "primary" && (
        <span
          aria-hidden="true"
          data-neu-led="button"
          className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
        />
      )}
      {children}
    </label>
  );
}

/** 纯新拟态原生图标按钮（双影外凸压模 + 按压 `flip_inset` 反转，严格保留 `@layer components` 级联）。 */
export function NeumorphismIconButton({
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
        NEU_PRESS_CLS[pressFeedback],
        "mio-icon-btn inline-flex shrink-0 cursor-pointer items-center justify-center",
        NEU_ICON_SIZE_CLS[size],
        NEU_ICON_SHAPE_CLS[shape],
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

/** 纯新拟态原生语义徽标（中性态呈母板凹刻铭牌 `mio-slot-badge`，语义态保高对比辨识度）。 */
export function NeumorphismBadge({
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
        NEU_BADGE_TONE_CLS[tone],
        NEU_BADGE_SIZE_CLS[size],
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
