import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

export interface SegmentedOption<T extends string> {
  value: T;
  label: string;
  icon?: ReactNode;
}

export interface SegmentedPillProps<T extends string = string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  size?: "sm" | "md";
  fullWidth?: boolean;
  ariaLabelledBy?: string;
  className?: string;
}

/** `SegmentedPill` 默认实现（供未覆写 `StylePack.controls.SegmentedPill` 时及风格包覆写复用）。 */
export function DefaultSegmentedPill<T extends string>({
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
            {opt.icon}
            <span className={fullWidth ? "truncate" : undefined}>{opt.label}</span>
          </button>
        );
      })}
    </div>
  );
}

/**
 * 凹槽分段控制器（暗色/浅色均保持滑块明显抬升于轨道，支持 `StylePack.controls.SegmentedPill` 覆写）。
 */
export function SegmentedPill<T extends string>(props: SegmentedPillProps<T>) {
  const Override = useStylePackControl("SegmentedPill");
  if (Override) return <Override {...props} />;
  return <DefaultSegmentedPill {...props} />;
}
