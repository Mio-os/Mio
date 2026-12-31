import { useEffect, useRef } from "react";
import { NativeButton } from "../../../../components/buttonBase";
import type { ChoiceChipProps } from "../../../../components/ChoiceChip";
import type { CheckboxProps, SliderProps } from "../../../../components/FormControls";
import { NativeInput } from "../../../../components/formInputBase";
import type { SegmentedPillProps } from "../../../../components/SegmentedPill";
import type { SettingsSubTabsProps } from "../../../../components/SettingsSubTabs";
import type { TactileSwitchProps } from "../../../../components/TactileSwitch";
import { Z_CLASS } from "../../../../core/layers";
import { EINK_FLAT_SURFACE_STYLE, EINK_HAIRLINE_BOX_STYLE, EINK_INVERTED_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

const EinkCheckIcon = EINK_ICON_PACK.Copied;

const EINK_CHIP_SHAPE_CLS: Record<NonNullable<ChoiceChipProps["shape"]>, string> = {
  pill: "mio-choice-chip-pill",
  rounded: "mio-choice-chip-rounded",
  circle:
    "h-[var(--mio-control-h-xs)] w-[var(--mio-control-h-xs)] justify-center rounded-mio-pill p-0",
};

const EINK_CHIP_SIZE_CLS: Record<NonNullable<ChoiceChipProps["size"]>, string> = {
  xs: "px-2.5 py-0.5 text-mio-xs",
  sm: "px-2.5 py-1 text-mio-sm",
  md: "px-3 py-1.5 text-mio-sm",
};

/** 电子墨水屏原生扁平墨线开关（0 阴影、0ms 直切）。 */
export function EinkTactileSwitch({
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
        ...EINK_HAIRLINE_BOX_STYLE,
        backgroundColor: checked
          ? "var(--mio-pack-eink-accent)"
          : "var(--mio-pack-eink-paper)",
      }}
      className="mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-mio-pill disabled:cursor-default disabled:opacity-45"
    >
      <span
        style={{
          borderWidth: "1px",
          borderStyle: "solid",
          borderColor: "var(--mio-pack-eink-border)",
          boxShadow: "none",
          transition: "none",
        }}
        className="mio-tactile-switch-thumb block rounded-mio-pill bg-[var(--mio-switch-thumb)]"
      />
    </NativeButton>
  );
}

/** 电子墨水屏原生选择芯片：1px 墨线，选中态反白高对比。 */
export function EinkChoiceChip({
  selected,
  onClick,
  disabled = false,
  shape = "rounded",
  size = "sm",
  showCheck = false,
  title,
  style,
  className = "",
  children,
}: ChoiceChipProps) {
  const padCls = shape === "circle" ? "" : EINK_CHIP_SIZE_CLS[size];

  return (
    <NativeButton
      disabled={disabled}
      title={title}
      style={{
        ...(selected ? EINK_INVERTED_BOX_STYLE : EINK_FLAT_SURFACE_STYLE),
        ...style,
      }}
      aria-pressed={selected}
      data-selected={selected ? "true" : "false"}
      onClick={onClick}
      className={`mio-choice-chip ${EINK_CHIP_SHAPE_CLS[shape]} ${padCls} ${
        selected ? "mio-choice-chip-selected" : ""
      } ${className}`.trim()}
    >
      {showCheck && selected && (
        <EinkCheckIcon aria-hidden="true" className="h-3.5 w-3.5 shrink-0" />
      )}
      {children}
    </NativeButton>
  );
}

/** 电子墨水屏原生分段控制器：1px 墨线框 + 反白选中项 + 0ms 直切。 */
export function EinkSegmentedPill<T extends string>({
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
        ...EINK_HAIRLINE_BOX_STYLE,
        backgroundColor: "var(--mio-pack-eink-paper)",
      }}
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
            style={active ? EINK_INVERTED_BOX_STYLE : { boxShadow: "none", transition: "none" }}
            className={`mio-segmented-tab inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap font-medium ${pad} ${
              fullWidth ? "min-w-0 flex-1" : ""
            } ${active ? "" : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"}`.trim()}
          >
            {opt.icon}
            <span className={fullWidth ? "truncate" : undefined}>{opt.label}</span>
          </NativeButton>
        );
      })}
    </div>
  );
}

/** 电子墨水屏原生复选框：1px 墨线方格 + 细线对勾。 */
export function EinkCheckbox({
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
      <span aria-hidden="true" style={EINK_HAIRLINE_BOX_STYLE} className="mio-checkbox-box">
        {checked && <EinkCheckIcon className="mio-checkbox-check" />}
      </span>
    </span>
  );
}

/** 电子墨水屏原生滑块（单色墨线轨道）。 */
export function EinkSlider({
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
      className={`mio-slider cursor-pointer accent-[var(--mio-accent)] disabled:cursor-default disabled:opacity-45 ${className}`.trim()}
    />
  );
}

/** 电子墨水屏原生设置二级吸顶栏：平直纸面条 + 1px 墨线分隔，0 阴影 0ms 直切。 */
export function EinkSettingsSubTabs<T extends string>({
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
        style={EINK_FLAT_SURFACE_STYLE}
        className="mio-scroll-hidden inline-flex h-mio-touch max-w-full items-center gap-1 overflow-x-auto rounded-mio-sm p-mio-xs"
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
              style={active ? EINK_INVERTED_BOX_STYLE : { boxShadow: "none", transition: "none" }}
              className={`inline-flex h-full shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-mio-xs px-3.5 text-mio-sm font-medium ${
                active ? "" : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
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
