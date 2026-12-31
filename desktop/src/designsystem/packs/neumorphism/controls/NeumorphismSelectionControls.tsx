import { useEffect, useRef, useState } from "react";
import { NativeButton } from "../../../components/buttonBase";
import type { ChoiceChipProps } from "../../../components/ChoiceChip";
import type { CheckboxProps, SliderProps } from "../../../components/FormControls";
import { NativeInput } from "../../../components/formInputBase";
import type { SettingsSubTabsProps } from "../../../components/SettingsSubTabs";
import { Surface } from "../../../components/Surface";
import { Z_CLASS } from "../../../core/layers";
import { NEUMORPHISM_ICON_PACK } from "../icons";
import { NeumorphismSegmentedPill, NeumorphismTactileSwitch } from "../NeumorphismControls";

export { NeumorphismSegmentedPill, NeumorphismTactileSwitch };

const NeuCheckIcon = NEUMORPHISM_ICON_PACK.Copied;

/**
 * 纯新拟态原生选择芯片：
 * - 未选外凸（`--mio-neu-shadow-sm`），选中压入凹槽（`--mio-neu-shadow-inset-sm`）并高亮文字；
 * - 严格遵守 `flip_inset` 物理按压语言，无弹性圆角跳变。
 */
export function NeumorphismChoiceChip({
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
      className={`mio-tactile mio-choice-chip ${sizeCls} ${shapeCls} ${
        selected ? "mio-choice-chip-selected" : ""
      } ${className}`.trim()}
    >
      {showCheck && selected && (
        <NeuCheckIcon
          aria-hidden="true"
          className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-accent)]"
        />
      )}
      {children}
    </NativeButton>
  );
}

/** 纯新拟态原生复选框（直用 `NativeInput`，凹槽压模方格 + 浮雕对勾矢量）。 */
export function NeumorphismCheckbox({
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
        style={
          checked
            ? undefined
            : { boxShadow: "var(--mio-neu-shadow-inset-sm)" }
        }
        className="mio-checkbox-box rounded-mio-xs"
      >
        {checked && <NeuCheckIcon className="mio-checkbox-check" />}
      </span>
    </span>
  );
}

/** 纯新拟态原生滑块（凹槽导轨 `--mio-slider-track-shadow` + 凸起圆钮 `--mio-slider-thumb-shadow`）。 */
export function NeumorphismSlider({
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

/** 纯新拟态原生设置二级吸顶分段栏（凹槽母板轨 `controlInset` + 外凸选中浮标与 5px LED）。 */
export function NeumorphismSettingsSubTabs<T extends string>({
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
        slot="controlInset"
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
              className={`mio-tactile inline-flex h-full shrink-0 cursor-pointer items-center justify-center gap-mio-sm whitespace-nowrap rounded-mio-pill px-mio-base text-mio-sm transition-[color,box-shadow] duration-mio-fast ${
                active
                  ? "mio-btn-secondary font-semibold text-[var(--mio-accent)]"
                  : "border-mio-hairline border-transparent bg-transparent font-medium text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {active && (
                <span
                  aria-hidden="true"
                  className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
                />
              )}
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
