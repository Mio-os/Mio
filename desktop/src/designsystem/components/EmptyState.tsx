import type { ReactNode } from "react";
import { AppIcon } from "../icons/AppIcon";
import { type AppIconName } from "../icons/AppIcons";
import { Surface } from "./Surface";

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
        className={`flex min-h-[calc(var(--mio-touch-min)*6)] w-full flex-1 select-none flex-col items-center justify-center gap-mio-compact px-mio-xl py-mio-2xl text-center ${className}`.trim()}
      >
        {icon && (
          <Surface
            as="span"
            slot="badge"
            radius="md"
            className="inline-flex h-mio-control-lg w-mio-control-lg items-center justify-center text-[var(--mio-accent)]"
          >
            <AppIcon name={icon} size="xl" />
          </Surface>
        )}
        <span className="text-mio-base font-medium tracking-[0.01em] text-[var(--mio-text-muted)]">
          {label}
        </span>
        {action && <div className="mt-mio-2xs flex items-center justify-center">{action}</div>}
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
      className={`mio-empty-compact flex w-full flex-1 select-none flex-col items-center justify-center gap-mio-md text-center text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon && <AppIcon name={icon} size="sm" className="text-[var(--mio-text-muted)]/75" />}
      <span>{label}</span>
      {action && <div className="mt-mio-2xs flex items-center justify-center">{action}</div>}
    </div>
  );
}
