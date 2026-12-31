import { useEffect, useRef, useState } from "react";
import { NativeButton } from "../../../components/buttonBase";
import type { ChoiceChipProps } from "../../../components/ChoiceChip";
import type {
  CheckboxProps,
  SliderProps,
} from "../../../components/FormControls";
import { NativeInput } from "../../../components/formInputBase";
import type { SegmentedPillProps } from "../../../components/SegmentedPill";
import type { SettingsSubTabsProps } from "../../../components/SettingsSubTabs";
import { Surface } from "../../../components/Surface";
import type { TactileSwitchProps } from "../../../components/TactileSwitch";
import { Z_CLASS } from "../../../core/layers";
import { M3E_ICON_PACK } from "../icons";

const M3eCheckIcon = M3E_ICON_PACK.Copied;

/** M3E 原生宽轨触感开关（开启态 thumb 内置对勾矢量 + outline 粗边框）。 */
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
        checked ? "bg-[var(--mio-accent)]" : "bg-[var(--mio-surface-container)]"
      }`}
    >
      <span
        className={`mio-tactile-switch-thumb inline-flex items-center justify-center rounded-mio-pill transition-transform duration-mio-fast ${
          checked
            ? "bg-[var(--mio-switch-thumb)] text-[var(--mio-accent)]"
            : "bg-[var(--mio-outline)] text-transparent"
        }`}
      >
        {checked && <M3eCheckIcon aria-hidden="true" className="h-mio-icon-xs w-mio-icon-xs" />}
      </span>
    </NativeButton>
  );
}

/** M3E 原生表达性选择芯片（选中切换色调容器与圆角形变，按压过冲至 sm）。 */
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
        <M3eCheckIcon
          aria-hidden="true"
          className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-accent-soft-fg)]"
        />
      )}
      {children}
    </NativeButton>
  );
}

/** M3E 原生相连分段按钮组（首尾外角 lg / 相邻内角 xs / 选中项展开为胶囊并填充 secondaryContainer）。 */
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

/** M3E 原生复选框（直用 `NativeInput`，零裸 `<input>`，使用 M3E 表达性圆角与对勾矢量）。 */
export function M3eCheckbox({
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
        className="mio-checkbox-box rounded-mio-xs transition-[background-color,border-color,transform] duration-mio-fast"
      >
        {checked && <M3eCheckIcon className="mio-checkbox-check" />}
      </span>
    </span>
  );
}

/** M3E 原生滑块（直用 `NativeInput`，全令牌强调轨与弹簧按压反馈）。 */
export function M3eSlider({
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

/** M3E 原生设置二级吸顶分段栏（浮动吨位胶囊轨道 + 表达性高亮选中胶囊 + 横向溢出边缘柔隐）。 */
export function M3eSettingsSubTabs<T extends string>({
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
        slot="controlRaised"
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
              className={`mio-tactile inline-flex h-full shrink-0 cursor-pointer items-center justify-center gap-mio-sm whitespace-nowrap rounded-mio-pill px-mio-base text-mio-sm transition-[border-radius,background-color,color,transform] duration-mio-fast active:rounded-mio-sm ${
                active
                  ? "bg-[var(--mio-accent-soft)] font-semibold text-[var(--mio-accent-soft-fg)]"
                  : "bg-transparent font-medium text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {opt.icon && (
                <span
                  className={`inline-flex shrink-0 items-center ${
                    active ? "text-[var(--mio-accent-soft-fg)]" : "opacity-75"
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
