import { useEffect, useRef, useState } from "react";
import { NativeButton } from "../../../components/buttonBase";
import type { ChoiceChipProps } from "../../../components/ChoiceChip";
import type { CheckboxProps, SliderProps } from "../../../components/FormControls";
import { NativeInput } from "../../../components/formInputBase";
import type { SegmentedPillProps } from "../../../components/SegmentedPill";
import type { SettingsSubTabsProps } from "../../../components/SettingsSubTabs";
import { Surface } from "../../../components/Surface";
import type { TactileSwitchProps } from "../../../components/TactileSwitch";
import { Z_CLASS } from "../../../core/layers";
import { LIQUID_GLASS_ICON_PACK } from "../icons";

const LgCheckIcon = LIQUID_GLASS_ICON_PACK.Copied;

const LG_CHIP_SHAPE_CLS: Record<NonNullable<ChoiceChipProps["shape"]>, string> = {
  pill: "mio-choice-chip-pill",
  rounded: "mio-choice-chip-rounded",
  circle: "h-[var(--mio-control-h-xs)] w-[var(--mio-control-h-xs)] justify-center rounded-mio-pill p-0",
};

const LG_CHIP_SIZE_CLS: Record<NonNullable<ChoiceChipProps["size"]>, string> = {
  xs: "px-mio-compact py-mio-2xs text-mio-xs",
  sm: "px-mio-compact py-mio-xs text-mio-sm",
  md: "px-mio-base py-mio-sm text-mio-sm",
};

/** 液态玻璃原生触感开关（44×26 光学导轨 + 高光浮起白珠）。 */
export function LiquidGlassTactileSwitch({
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
          : "inset 0 0.5px 0 var(--mio-lg-glass-rim-bottom), var(--mio-shadow-switch-track)",
      }}
      className={`mio-tactile-switch relative inline-flex shrink-0 cursor-pointer select-none items-center rounded-mio-pill transition-[background-color,box-shadow] duration-mio-fast disabled:cursor-default disabled:opacity-45 ${
        checked ? "bg-[var(--mio-switch-track-checked-bg)]" : "bg-[var(--mio-lg-track)]"
      }`}
    >
      <span
        style={{
          boxShadow: "var(--mio-shadow-switch-thumb)",
          transitionTimingFunction: "var(--mio-ease-out)",
        }}
        className="mio-tactile-switch-thumb block rounded-mio-pill bg-[var(--mio-switch-thumb)] transition-transform duration-mio-fast"
      />
    </NativeButton>
  );
}

/** 液态玻璃原生选择芯片（细描边高对比选中态 + 光学折射胶囊轮廓）。 */
export function LiquidGlassChoiceChip({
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
  const padCls = shape === "circle" ? "" : LG_CHIP_SIZE_CLS[size];

  return (
    <NativeButton
      disabled={disabled}
      title={title}
      style={style}
      aria-pressed={selected}
      data-selected={selected ? "true" : "false"}
      onClick={onClick}
      className={`mio-tactile mio-choice-chip ${LG_CHIP_SHAPE_CLS[shape]} ${padCls} ${
        selected ? "mio-choice-chip-selected" : ""
      } ${className}`.trim()}
    >
      {showCheck && selected && (
        <LgCheckIcon
          aria-hidden="true"
          className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-accent)]"
        />
      )}
      {children}
    </NativeButton>
  );
}

/** 液态玻璃原生分段控制器（`--mio-lg-track` 半透凹槽轨道 + `--mio-lg-knob` 光学悬浮滑块）。 */
export function LiquidGlassSegmentedPill<T extends string>({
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
      className={`mio-segmented-track mio-scroll-hidden inline-flex max-w-full items-center gap-mio-2xs overflow-x-auto ${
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
            className={`mio-segmented-tab mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center gap-mio-sm whitespace-nowrap ${pad} ${
              fullWidth ? "min-w-0 flex-1" : ""
            } ${
              active
                ? ""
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

/** 液态玻璃原生复选框（直用 `NativeInput` + 1.6px 光学细线对勾）。 */
export function LiquidGlassCheckbox({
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
      <span aria-hidden="true" className="mio-checkbox-box">
        {checked && <LgCheckIcon className="mio-checkbox-check" />}
      </span>
    </span>
  );
}

/** 液态玻璃原生滑块（直用 `NativeInput` + `--mio-lg-track` 轨道与水晶旋钮）。 */
export function LiquidGlassSlider({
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

/** 液态玻璃原生设置二级吸顶分段岛（水晶 `pill` 悬浮轨道 + `--mio-lg-knob` 激活浮标 + 边缘柔隐）。 */
export function LiquidGlassSettingsSubTabs<T extends string>({
  value,
  options,
  onChange,
  trailing,
  className,
}: SettingsSubTabsProps<T>) {
  const tablistRef = useRef<HTMLDivElement>(null);
  const tabRefs = useRef<Record<string, HTMLButtonElement | null>>({});
  const activeValueRef = useRef(value);
  activeValueRef.current = value;
  const [overflowEdge, setOverflowEdge] = useState<{ left: boolean; right: boolean }>({
    left: false,
    right: false,
  });

  useEffect(() => {
    const el = tabRefs.current[value];
    if (el && typeof el.scrollIntoView === "function") {
      el.scrollIntoView({ behavior: "auto", inline: "nearest", block: "nearest" });
    }
  }, [value, options.length]);

  useEffect(() => {
    const container = tablistRef.current;
    if (!container) return;
    const syncEdges = () => {
      const maxScroll = Math.max(0, container.scrollWidth - container.clientWidth);
      const nextLeft = container.scrollLeft > 4;
      const nextRight = maxScroll > 4 && container.scrollLeft < maxScroll - 4;
      setOverflowEdge((prev) =>
        prev.left === nextLeft && prev.right === nextRight
          ? prev
          : { left: nextLeft, right: nextRight },
      );
    };
    syncEdges();
    container.addEventListener("scroll", syncEdges, { passive: true });
    if (typeof ResizeObserver === "undefined") {
      return () => container.removeEventListener("scroll", syncEdges);
    }
    let lastWidth = Math.round(container.clientWidth);
    let rafId = 0;
    const ro = new ResizeObserver((entries) => {
      const entry = entries[entries.length - 1];
      const nextWidth = Math.round(entry?.contentRect?.width ?? container.clientWidth);
      syncEdges();
      if (nextWidth === lastWidth) return;
      lastWidth = nextWidth;
      if (nextWidth <= 0 || rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        const el = tabRefs.current[activeValueRef.current];
        if (el && typeof el.scrollIntoView === "function") {
          el.scrollIntoView({ behavior: "auto", inline: "nearest", block: "nearest" });
        }
        syncEdges();
      });
    });
    ro.observe(container);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
      container.removeEventListener("scroll", syncEdges);
    };
  }, [options.length]);

  const edgeMask =
    overflowEdge.left && overflowEdge.right
      ? "linear-gradient(to right, transparent 0%, black 18px, black calc(100% - 18px), transparent 100%)"
      : overflowEdge.left
        ? "linear-gradient(to right, transparent 0%, black 18px, black 100%)"
        : overflowEdge.right
          ? "linear-gradient(to right, black 0%, black calc(100% - 18px), transparent 100%)"
          : undefined;

  return (
    <div
      className={`sticky top-0 ${Z_CLASS.floating} flex flex-wrap items-center justify-between gap-mio-compact pb-mio-xs ${className ?? ""}`.trim()}
    >
      <Surface
        ref={tablistRef}
        slot="pill"
        radius="pill"
        role="tablist"
        style={edgeMask ? { WebkitMaskImage: edgeMask, maskImage: edgeMask } : undefined}
        className="mio-scroll-hidden inline-flex h-mio-touch max-w-full items-center gap-mio-xs overflow-x-auto p-mio-xs"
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
              style={
                active
                  ? {
                      boxShadow:
                        "inset 0 0.5px 0 var(--mio-lg-glass-rim-top), var(--mio-shadow-nav-child)",
                    }
                  : undefined
              }
              className={`inline-flex h-full shrink-0 cursor-pointer items-center justify-center gap-mio-sm whitespace-nowrap rounded-mio-pill border-mio-hairline px-mio-base text-mio-sm transition-colors duration-mio-fast ${
                active
                  ? "mio-tactile border-[var(--mio-nav-active-border)] bg-[var(--mio-lg-knob)] font-semibold text-[var(--mio-text)]"
                  : "mio-pressable border-transparent text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {opt.icon && (
                <span
                  className={`inline-flex shrink-0 items-center ${
                    active ? "text-[var(--mio-accent)]" : "opacity-75"
                  }`}
                >
                  {opt.icon}
                </span>
              )}
              <span>{opt.label}</span>
            </NativeButton>
          );
        })}
      </Surface>

      {trailing && <div className="flex shrink-0 items-center gap-mio-md">{trailing}</div>}
    </div>
  );
}
