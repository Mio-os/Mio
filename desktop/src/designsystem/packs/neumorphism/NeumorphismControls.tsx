import {
  NativeButton,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
  type ButtonSurfaceSlot,
  type ButtonVariant,
} from "../../components/buttonBase";
import type { SegmentedPillProps } from "../../components/SegmentedPill";
import { surfaceSlotClass } from "../../components/Surface";
import type { TactileSwitchProps } from "../../components/TactileSwitch";

const NEU_VARIANT_CLS: Record<ButtonVariant, string> = {
  primary: "mio-btn-primary",
  secondary: "mio-btn-secondary",
  ghost: "mio-btn-ghost",
  danger: "mio-btn-danger",
  "danger-solid": "mio-btn-danger-solid",
};

const NEU_SIZE_CLS: Record<ButtonSize, string> = {
  xs: "mio-btn-xs",
  sm: "mio-btn-sm",
  md: "mio-btn-md",
};

const NEU_PRESS_CLS: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

/** 构造纯新拟态按钮类名（默认几何全部下沉至 `@layer components`，外部工具类可零冲突覆写）。 */
export function buildNeumorphismButtonClass(
  variant: ButtonVariant,
  size: ButtonSize,
  pill: boolean,
  className: string,
  pressFeedback: ButtonPressFeedback = "tactile",
  surfaceSlot?: ButtonSurfaceSlot,
  opaque = false,
): string {
  return [
    NEU_PRESS_CLS[pressFeedback],
    "mio-btn cursor-pointer",
    surfaceSlot ? surfaceSlotClass(surfaceSlot) : NEU_VARIANT_CLS[variant],
    surfaceSlot && opaque ? "mio-surface-opaque" : "",
    NEU_SIZE_CLS[size],
    pill ? "mio-btn-pill" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
}

/**
 * 纯新拟态（`mio_neumorphism`）专属实体指示灯按钮：
 * - 直用零上下文叶子 `NativeButton`，零默认回落；
 * - 主操作按钮（`variant === "primary" && !iconOnly`）内嵌 5px 物理 LED 指示灯 `[data-neu-led="button"]`；
 * - 按压触发 `flip_inset` 双影外凸翻内凹触感。
 */
export function NeumorphismButton({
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
      {variant === "primary" && !iconOnly && (
        <span
          aria-hidden="true"
          data-neu-led="button"
          className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
        />
      )}
      {children}
    </NativeButton>
  );
}

/**
 * 纯新拟态（`mio_neumorphism`）专属物理指示灯开关：
 * - 内凹母板导轨 + 外凸压模圆珠 + 中心 5px LED 指示灯（`data-neu-led="switch"` / `data-neu-led-lit`）。
 */
export function NeumorphismTactileSwitch({
  checked,
  onChange,
  label,
  disabled = false,
}: TactileSwitchProps) {
  return (
    <NativeButton
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      style={{
        boxShadow: checked
          ? "var(--mio-shadow-switch-track-checked)"
          : "var(--mio-shadow-switch-track)",
      }}
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-mio-pill disabled:cursor-default disabled:opacity-45 ${
        checked
          ? "bg-[var(--mio-switch-track-checked-bg)]"
          : "bg-[var(--mio-switch-track-bg)]"
      }`}
    >
      <span
        style={{ boxShadow: "var(--mio-shadow-switch-thumb)" }}
        className="mio-tactile-switch-thumb rounded-mio-pill bg-[var(--mio-switch-thumb)]"
      >
        <span
          aria-hidden="true"
          data-neu-led="switch"
          data-neu-led-lit={checked ? "true" : "false"}
          className={`inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill transition-colors [transition-duration:var(--mio-press-duration)] ${
            checked
              ? "bg-[var(--mio-accent)]"
              : "bg-[color-mix(in_srgb,var(--mio-text-muted)_35%,transparent)]"
          }`}
        />
      </span>
    </NativeButton>
  );
}

/**
 * 纯新拟态（`mio_neumorphism`）专属凹槽分段控制器：
 * - 整体凹陷母板轨道（`mio-segmented-track`）+ 激活项浮雕凸起与 5px 实体指示灯 `[data-neu-led="segmented"]`。
 */
export function NeumorphismSegmentedPill<T extends string>({
  value,
  options,
  onChange,
  size = "sm",
  fullWidth = false,
  ariaLabelledBy,
  className = "",
}: SegmentedPillProps<T>) {
  const pad =
    size === "sm"
      ? "h-[var(--mio-control-h-xs)] px-mio-compact text-mio-sm"
      : fullWidth
        ? "h-[var(--mio-control-h-sm)] px-mio-md sm:px-mio-base text-mio-sm"
        : "h-[var(--mio-control-h-sm)] px-mio-base text-mio-sm";

  return (
    <div
      role="tablist"
      aria-labelledby={ariaLabelledBy}
      className={`mio-segmented-track mio-scroll-hidden inline-flex max-w-full items-center gap-0.5 overflow-x-auto ${
        fullWidth ? "w-full" : ""
      } ${className}`.trim()}
    >
      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <NativeButton
            key={opt.value}
            role="tab"
            aria-selected={active}
            onClick={() => onChange(opt.value)}
            className={`mio-segmented-tab mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap font-medium ${pad} ${
              fullWidth ? "min-w-0 flex-1" : ""
            } ${
              active
                ? ""
                : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            }`.trim()}
          >
            {active && (
              <span
                aria-hidden="true"
                data-neu-led="segmented"
                className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
              />
            )}
            {opt.icon}
            <span className={fullWidth ? "truncate" : undefined}>{opt.label}</span>
          </NativeButton>
        );
      })}
    </div>
  );
}
