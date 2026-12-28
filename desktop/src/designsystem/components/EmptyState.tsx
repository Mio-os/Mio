import type { ReactNode } from "react";
import { AppIcon } from "../icons/AppIcon";
import { type AppIconName } from "../icons/AppIcons";

export interface EmptyStateProps {
  label?: string;
  /** 可选原版 Mio 矢量图标（用于整块画布空态稳住视觉重心） */
  icon?: AppIconName;
  /** `compact` 用于卡片内部小空态；`panel` 用于整页/大容器主空态画布 */
  size?: "compact" | "panel";
  /** 可选克制次级操作或状态胶囊 */
  action?: ReactNode;
  className?: string;
}

/** 统一空态组件（1:1 对齐安卓 `EmptyStateHint`：默认「暂无」，盒内上下左右双轴居中；默认最小高度与字号归入 `@layer components`）。 */
export function EmptyState({
  label = "暂无",
  icon,
  size = "compact",
  action,
  className = "",
}: EmptyStateProps) {
  if (size === "panel") {
    return (
      <div
        className={`flex min-h-[248px] w-full flex-1 select-none flex-col items-center justify-center gap-3 px-6 py-14 text-center ${className}`.trim()}
      >
        {icon && (
          <span className="flex h-12 w-12 items-center justify-center rounded-[var(--mio-radius-md)] border-mio-hairline border-[var(--mio-accent)]/15 bg-[var(--mio-accent-soft)]/30 text-[var(--mio-accent)]/85">
            <AppIcon name={icon} size="xl" />
          </span>
        )}
        <span className="text-mio-base font-medium tracking-[0.01em] text-[var(--mio-text-muted)]">
          {label}
        </span>
        {action && <div className="mt-0.5 flex items-center justify-center">{action}</div>}
      </div>
    );
  }

  if (!icon && !action) {
    return (
      <div
        className={`mio-empty-compact flex w-full flex-1 select-none items-center justify-center text-center text-[var(--mio-text-muted)] ${className}`.trim()}
      >
        {label}
      </div>
    );
  }

  return (
    <div
      className={`mio-empty-compact flex w-full flex-1 select-none flex-col items-center justify-center gap-2 text-center text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon && <AppIcon name={icon} size="sm" className="text-[var(--mio-text-muted)]/75" />}
      <span>{label}</span>
      {action && <div className="mt-0.5 flex items-center justify-center">{action}</div>}
    </div>
  );
}
