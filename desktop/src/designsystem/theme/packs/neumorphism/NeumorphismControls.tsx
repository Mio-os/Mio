import { DefaultButton, type ButtonProps } from "../../../components/Button";
import type { SegmentedPillProps } from "../../../components/SegmentedPill";
import type { TactileSwitchProps } from "../../../components/TactileSwitch";
import type { StylePackControls } from "../../stylePack";

/**
 * 纯新拟态（`mio_neumorphism`）专属控件覆盖实现：
 * 承接方案 A 的 5px 实体状态指示灯（主按钮、开关圆珠、激活分段项），
 * 使全局 `controlSockets.css` 彻底摆脱任何新拟态 LED 伪元素耦合。
 */

export function NeumorphismButton({
  variant = "secondary",
  children,
  ...rest
}: ButtonProps) {
  return (
    <DefaultButton variant={variant} {...rest}>
      {variant === "primary" && (
        <span
          aria-hidden="true"
          data-neu-led="button"
          className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
        />
      )}
      {children}
    </DefaultButton>
  );
}

export function NeumorphismTactileSwitch({
  checked,
  onChange,
  label,
  disabled = false,
}: TactileSwitchProps) {
  return (
    <button
      type="button"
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
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-full transition-[background-color,box-shadow] duration-150 disabled:cursor-default disabled:opacity-45 ${
        checked
          ? "bg-[var(--mio-switch-track-checked-bg)]"
          : "bg-[var(--mio-switch-track-bg)]"
      }`}
    >
      <span
        style={{
          boxShadow: "var(--mio-shadow-switch-thumb)",
          transitionTimingFunction: "var(--mio-ease-out)",
        }}
        className="mio-tactile-switch-thumb rounded-full bg-[var(--mio-switch-thumb)] transition-transform duration-150"
      >
        <span
          aria-hidden="true"
          data-neu-led="switch"
          data-neu-led-lit={checked ? "true" : "false"}
          className={`inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill transition-colors duration-150 ${
            checked
              ? "bg-[var(--mio-accent)]"
              : "bg-[color-mix(in_srgb,var(--mio-text-muted)_35%,transparent)]"
          }`}
        />
      </span>
    </button>
  );
}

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
      ? "h-[26px] px-2.5 text-mio-sm"
      : fullWidth
        ? "h-[30px] px-2 sm:px-3.5 text-mio-sm"
        : "h-[30px] px-3 sm:px-3.5 text-mio-sm";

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
          <button
            key={opt.value}
            type="button"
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
          </button>
        );
      })}
    </div>
  );
}

export const NEUMORPHISM_CONTROLS: StylePackControls = Object.freeze({
  Button: NeumorphismButton,
  TactileSwitch: NeumorphismTactileSwitch,
  SegmentedPill: NeumorphismSegmentedPill,
});
