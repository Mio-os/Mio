import { DefaultButton, NativeButton, type ButtonProps } from "../../components/buttonBase";
import type { ChoiceChipProps } from "../../components/ChoiceChip";
import type { SegmentedPillProps } from "../../components/SegmentedPill";
import type { TactileSwitchProps } from "../../components/TactileSwitch";
import type { StylePackControls } from "../../core/stylePack";
import { AppIcons } from "../../icons/AppIcons";

/**
 * Material 3 Expressive（`mio_m3e`）专属控件覆写：
 * - `Button`：默认大胶囊圆角，按压时以弹簧过冲曲线动态形变为紧凑圆角；
 * - `TactileSwitch`：宽轨 M3E 开关，开启态 thumb 内置对勾图标；
 * - `SegmentedPill`：M3E Connected Button Group（首尾外角 lg / 相邻内角 xs / 2px 间距 / 选中项展开为胶囊并填充 secondaryContainer）；
 * - `ChoiceChip`：M3E ToggleButton 形态，选中态切换色调填充与形态圆角。
 */

export function M3eButton({
  pill,
  variant = "secondary",
  className = "",
  ...rest
}: ButtonProps) {
  const effectivePill = pill ?? (variant !== "ghost");
  return (
    <DefaultButton
      variant={variant}
      pill={effectivePill}
      className={`transition-[border-radius,transform,background-color,box-shadow] duration-mio-fast ${className}`.trim()}
      {...rest}
    />
  );
}

export function M3eTactileSwitch({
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
          ? "inset 0 0 0 var(--mio-border-strong) var(--mio-accent)"
          : "inset 0 0 0 var(--mio-border-strong) var(--mio-outline)",
      }}
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-mio-pill transition-colors duration-mio-fast disabled:cursor-default disabled:opacity-45 ${
        checked
          ? "bg-[var(--mio-accent)]"
          : "bg-[var(--mio-surface-container)]"
      }`}
    >
      <span
        className={`mio-tactile-switch-thumb inline-flex items-center justify-center rounded-mio-pill transition-transform duration-mio-fast ${
          checked
            ? "bg-[var(--mio-switch-thumb)] text-[var(--mio-accent)]"
            : "bg-[var(--mio-outline)] text-transparent"
        }`}
      >
        {checked && <AppIcons.Copied aria-hidden="true" className="h-mio-icon-xs w-mio-icon-xs" />}
      </span>
    </NativeButton>
  );
}

export function M3eSegmentedPill<T extends string>({
  value,
  options,
  onChange,
  size = "sm",
  fullWidth = false,
  ariaLabelledBy,
  className = "",
}: SegmentedPillProps<T>) {
  const heightCls =
    size === "sm"
      ? "h-[var(--mio-control-h-xs)] px-mio-compact"
      : "h-[var(--mio-control-h-sm)] px-mio-base";

  return (
    <div
      role="tablist"
      aria-labelledby={ariaLabelledBy}
      className={`mio-scroll-hidden inline-flex max-w-full items-center gap-mio-2xs overflow-x-auto ${
        fullWidth ? "w-full" : ""
      } ${className}`.trim()}
    >
      {options.map((opt, idx) => {
        const active = opt.value === value;
        const isFirst = idx === 0;
        const isLast = idx === options.length - 1;
        const shapeCls = active
          ? "rounded-mio-pill"
          : isFirst && isLast
            ? "rounded-mio-lg"
            : isFirst
              ? "rounded-l-mio-lg rounded-r-mio-xs"
              : isLast
                ? "rounded-l-mio-xs rounded-r-mio-lg"
                : "rounded-mio-xs";

        return (
          <NativeButton
            key={opt.value}
            role="tab"
            aria-selected={active}
            onClick={() => onChange(opt.value)}
            className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center gap-mio-sm whitespace-nowrap text-mio-sm transition-[border-radius,background-color,color,transform] duration-mio-fast ${heightCls} ${shapeCls} ${
              fullWidth ? "min-w-0 flex-1" : ""
            } ${
              active
                ? "bg-[var(--mio-accent-soft)] font-semibold text-[var(--mio-accent-soft-fg)]"
                : "bg-[var(--mio-surface-container)] font-medium text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            }`.trim()}
          >
            {opt.icon}
            <span className={fullWidth ? "truncate" : undefined}>{opt.label}</span>
          </NativeButton>
        );
      })}
    </div>
  );
}

export function M3eChoiceChip({
  selected,
  onClick,
  disabled = false,
  shape = "pill",
  size = "sm",
  showCheck = false,
  title,
  style,
  className = "",
  children,
}: ChoiceChipProps) {
  const sizeCls =
    shape === "circle"
      ? "h-[var(--mio-control-h-xs)] w-[var(--mio-control-h-xs)] justify-center p-0"
      : size === "xs"
        ? "px-mio-compact py-mio-2xs text-mio-xs"
        : size === "md"
          ? "px-mio-base py-mio-sm text-mio-sm"
          : "px-mio-compact py-mio-xs text-mio-sm";

  const shapeCls =
    shape === "circle"
      ? "rounded-mio-pill"
      : selected
        ? "rounded-mio-md"
        : shape === "rounded"
          ? "mio-choice-chip-rounded"
          : "mio-choice-chip-pill";

  return (
    <NativeButton
      disabled={disabled}
      title={title}
      style={style}
      aria-pressed={selected}
      data-selected={selected ? "true" : "false"}
      onClick={onClick}
      className={`mio-tactile mio-choice-chip inline-flex cursor-pointer items-center gap-mio-sm border-mio-hairline transition-[border-radius,background-color,color,border-color,transform] duration-mio-fast active:rounded-mio-sm disabled:cursor-default disabled:opacity-45 ${sizeCls} ${shapeCls} ${
        selected
          ? "border-transparent bg-[var(--mio-accent-soft)] font-semibold text-[var(--mio-accent-soft-fg)]"
          : "border-[var(--mio-hairline)] bg-[var(--mio-surface)] font-medium text-[var(--mio-text-muted)]"
      } ${className}`.trim()}
    >
      {showCheck && selected && (
        <AppIcons.Copied
          aria-hidden="true"
          className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-accent-soft-fg)]"
        />
      )}
      {children}
    </NativeButton>
  );
}

export const M3E_CONTROLS: StylePackControls = Object.freeze({
  Button: M3eButton,
  TactileSwitch: M3eTactileSwitch,
  SegmentedPill: M3eSegmentedPill,
  ChoiceChip: M3eChoiceChip,
});
