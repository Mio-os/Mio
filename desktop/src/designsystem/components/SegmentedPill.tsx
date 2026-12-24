import type { ReactNode } from "react";

export interface SegmentedOption<T extends string> {
  value: T;
  label: string;
  icon?: ReactNode;
}

interface SegmentedPillProps<T extends string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  size?: "sm" | "md";
  fullWidth?: boolean;
  ariaLabelledBy?: string;
  className?: string;
}

/**
 * 凹槽分段控制器（暗色/浅色均保持滑块明显抬升于轨道，杜绝暗色下滑块反陷发灰）。
 */
export function SegmentedPill<T extends string>({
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
      ? "h-[calc(var(--mio-control-h-sm)-var(--mio-seg-track-pad)*2)] px-mio-compact text-mio-sm"
      : fullWidth
        ? "h-[calc(var(--mio-control-h-md)-var(--mio-seg-track-pad)*2)] px-mio-md sm:px-mio-base text-mio-sm"
        : "h-[calc(var(--mio-control-h-md)-var(--mio-seg-track-pad)*2)] px-mio-base text-mio-sm";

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
