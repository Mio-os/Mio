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
      className={`mio-segmented-track mio-scroll-hidden inline-flex max-w-full items-center gap-0.5 overflow-x-auto rounded-[var(--mio-radius-sm)] border border-[var(--mio-hairline)] bg-[var(--mio-segment-track)] p-mio-2xs ${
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
            style={
              active
                ? {
                    boxShadow: "var(--mio-shadow-control)",
                  }
                : undefined
            }
            className={`mio-segmented-tab mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center gap-1.5 whitespace-nowrap rounded-[var(--mio-radius-xs)] font-medium ${pad} ${
              fullWidth ? "min-w-0 flex-1" : ""
            } ${
              active
                ? "bg-[var(--mio-segment-active)] text-[var(--mio-text)]"
                : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            }`}
          >
            {opt.icon}
            <span className={fullWidth ? "truncate" : undefined}>{opt.label}</span>
          </button>
        );
      })}
    </div>
  );
}
