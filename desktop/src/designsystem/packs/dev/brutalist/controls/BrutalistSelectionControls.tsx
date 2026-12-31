import { useEffect, useRef } from "react";
import { NativeButton } from "../../../../components/buttonBase";
import type { ChoiceChipProps } from "../../../../components/ChoiceChip";
import type { CheckboxProps, SliderProps } from "../../../../components/FormControls";
import { NativeInput } from "../../../../components/formInputBase";
import type { SegmentedPillProps } from "../../../../components/SegmentedPill";
import type { SettingsSubTabsProps } from "../../../../components/SettingsSubTabs";
import type { TactileSwitchProps } from "../../../../components/TactileSwitch";
import { Z_CLASS } from "../../../../core/layers";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BRUTALIST_ICON_PACK } from "../icons";

const BrutalistCheckIcon = BRUTALIST_ICON_PACK.Copied;

const BRUTALIST_CHIP_SIZE_CLS: Record<NonNullable<ChoiceChipProps["size"]>, string> = {
  xs: "px-2.5 py-0.5 text-mio-xs",
  sm: "px-2.5 py-1 text-mio-sm",
  md: "px-3 py-1.5 text-mio-sm",
};

/** 粗野主义原生工业开关：0px 硬框轨道与方块拨杆。 */
export function BrutalistTactileSwitch({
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
      style={BRUTALIST_HARD_BORDER_STYLE}
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-none disabled:cursor-default disabled:opacity-45 ${
        checked
          ? "bg-[var(--mio-accent)]"
          : "bg-[var(--mio-surface)]"
      }`}
    >
      <span
        style={BRUTALIST_HARD_BORDER_STYLE}
        className="mio-tactile-switch-thumb block rounded-none bg-[var(--mio-switch-thumb)]"
      />
    </NativeButton>
  );
}

/** 粗野主义原生选择芯片：0px 直角硬边框，选中态附带硬偏移阴影。 */
export function BrutalistChoiceChip({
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
  const padCls =
    shape === "circle"
      ? "h-[var(--mio-control-h-xs)] w-[var(--mio-control-h-xs)] justify-center p-0"
      : BRUTALIST_CHIP_SIZE_CLS[size];

  return (
    <NativeButton
      disabled={disabled}
      title={title}
      style={{
        ...(selected ? BRUTALIST_HARD_SHADOW_SM_STYLE : BRUTALIST_HARD_BORDER_STYLE),
        ...style,
      }}
      aria-pressed={selected}
      data-selected={selected ? "true" : "false"}
      onClick={onClick}
      className={`mio-choice-chip rounded-none font-bold uppercase tracking-wide ${padCls} ${
        selected ? "mio-choice-chip-selected bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]" : ""
      } ${className}`.trim()}
    >
      {showCheck && selected && (
        <BrutalistCheckIcon aria-hidden="true" className="h-3.5 w-3.5 shrink-0" />
      )}
      {children}
    </NativeButton>
  );
}

/** 粗野主义原生分段选择器：0px 硬框轨槽 + 高对比反白选中块。 */
export function BrutalistSegmentedPill<T extends string>({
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
      style={{
        ...BRUTALIST_HARD_BORDER_STYLE,
        backgroundColor: "var(--mio-pack-brutalist-paper)",
      }}
      className={`mio-segmented-track mio-scroll-hidden inline-flex max-w-full items-center gap-0.5 overflow-x-auto rounded-none p-0.5 ${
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
            style={active ? BRUTALIST_HARD_SHADOW_SM_STYLE : { borderRadius: "0px" }}
            className={`mio-segmented-tab inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-none font-bold uppercase ${pad} ${
              fullWidth ? "min-w-0 flex-1" : ""
            } ${
              active
                ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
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

/** 粗野主义原生复选框：0px 硬框方格 + 粗线勾选。 */
export function BrutalistCheckbox({
  checked,
  onChange,
  label,
  danger = false,
  disabled = false,
  className = "",
  stopPropagation = false,
}: CheckboxProps) {
  return (
    <span
      onClick={stopPropagation ? (e) => e.stopPropagation() : undefined}
      data-checked={checked ? "true" : "false"}
      data-disabled={disabled ? "true" : "false"}
      data-tone={danger ? "danger" : undefined}
      className={`mio-checkbox ${disabled ? "cursor-default opacity-45" : "cursor-pointer"} ${className}`.trim()}
    >
      <NativeInput
        type="checkbox"
        aria-label={label}
        checked={checked}
        disabled={disabled}
        onChange={(e) => onChange(e.target.checked)}
        className="mio-checkbox-input"
      />
      <span
        aria-hidden="true"
        style={BRUTALIST_HARD_BORDER_STYLE}
        className="mio-checkbox-box rounded-none"
      >
        {checked && <BrutalistCheckIcon className="mio-checkbox-check" />}
      </span>
    </span>
  );
}

/** 粗野主义原生滑块（直用 `NativeInput`）。 */
export function BrutalistSlider({
  value,
  min,
  max,
  step = 1,
  label,
  disabled = false,
  onChange,
  className = "w-52 max-w-full",
}: SliderProps) {
  return (
    <NativeInput
      type="range"
      aria-label={label}
      min={min}
      max={max}
      step={step}
      value={value}
      disabled={disabled}
      onChange={(e) => onChange(Number(e.target.value))}
      className={`mio-slider cursor-pointer rounded-none accent-[var(--mio-accent)] disabled:cursor-default disabled:opacity-45 ${className}`.trim()}
    />
  );
}

/** 粗野主义原生设置二级标签栏：0px 硬框吸顶条。 */
export function BrutalistSettingsSubTabs<T extends string>({
  value,
  options,
  onChange,
  trailing,
  className,
}: SettingsSubTabsProps<T>) {
  const tabRefs = useRef<Record<string, HTMLButtonElement | null>>({});

  useEffect(() => {
    const el = tabRefs.current[value];
    if (el && typeof el.scrollIntoView === "function") {
      el.scrollIntoView({ behavior: "auto", inline: "nearest", block: "nearest" });
    }
  }, [value, options.length]);

  return (
    <div
      className={`sticky top-0 ${Z_CLASS.floating} flex flex-wrap items-center justify-between gap-2.5 pb-1 ${className ?? ""}`.trim()}
    >
      <div
        role="tablist"
        style={{
          ...BRUTALIST_HARD_SHADOW_SM_STYLE,
          backgroundColor: "var(--mio-pack-brutalist-surface)",
        }}
        className="mio-scroll-hidden inline-flex h-mio-touch max-w-full items-center gap-1 overflow-x-auto rounded-none p-mio-xs"
      >
        {options.map((opt) => {
          const active = opt.value === value;
          return (
            <NativeButton
              key={opt.value}
              ref={(el) => {
                if (el) tabRefs.current[opt.value] = el;
                else delete tabRefs.current[opt.value];
              }}
              role="tab"
              aria-selected={active}
              onClick={() => onChange(opt.value)}
              style={active ? BRUTALIST_HARD_SHADOW_SM_STYLE : { borderRadius: "0px" }}
              className={`inline-flex h-full shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-none px-3.5 text-mio-sm font-bold uppercase ${
                active
                  ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                  : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {opt.icon && <span className="inline-flex shrink-0 items-center">{opt.icon}</span>}
              <span>{opt.label}</span>
            </NativeButton>
          );
        })}
      </div>

      {trailing && <div className="flex shrink-0 items-center gap-2">{trailing}</div>}
    </div>
  );
}
