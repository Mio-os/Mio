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
 * 物理凹槽分段控制器（对齐安卓 Mio 分段胶囊与配置盒切档手感）。
 */
export function SegmentedPill<T extends string>({
  value,
  options,
  onChange,
  size = "sm",
  fullWidth = false,
  className = "",
}: SegmentedPillProps<T>) {
  const pad = size === "sm" ? "px-2.5 py-1 text-[12px]" : "px-3.5 py-1.5 text-[12.5px]";

  return (
    <div
      role="tablist"
      style={{ boxShadow: "var(--mio-shadow-inset)" }}
      className={`inline-flex items-center gap-0.5 rounded-[12px] bg-[var(--mio-surface-container)]/90 p-1 ${
        fullWidth ? "w-full" : ""
      } ${className}`}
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
                    boxShadow: "var(--mio-highlight-top), 0 2px 6px -1px rgba(0,0,0,0.08)",
                  }
                : undefined
            }
            className={`mio-tactile inline-flex cursor-pointer items-center justify-center gap-1.5 rounded-[9px] font-medium transition-colors ${pad} ${
              fullWidth ? "flex-1" : ""
            } ${
              active
                ? "bg-[var(--mio-surface)] text-[var(--mio-text)]"
                : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            }`}
          >
            {opt.icon}
            <span>{opt.label}</span>
          </button>
        );
      })}
    </div>
  );
}
