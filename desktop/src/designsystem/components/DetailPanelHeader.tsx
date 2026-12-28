import type { ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { IconButton } from "./IconButton";

export interface DetailPanelHeaderProps {
  /** 左侧图标或头像（推荐走 `EntityIcon`） */
  leading?: ReactNode;
  /** 主标题 */
  title: ReactNode;
  /** 副标题（如地址、模型 ID 或状态摘要） */
  subtitle?: ReactNode;
  /** 二级子视图返回按钮回调（提供时自动在左侧渲染统一返回按钮） */
  onBack?: () => void;
  backLabel?: string;
  /** 右侧操作区（如 `SegmentedPill`、测试/删除按钮） */
  actions?: ReactNode;
  className?: string;
}

/**
 * 右主区统一顶条：柔和发丝分隔线 + 清晰字重对比，与 `MasterDetailLayout` 左栏顶条形成统一视觉基线。
 */
export function DetailPanelHeader({
  leading,
  title,
  subtitle,
  onBack,
  backLabel = "返回",
  actions,
  className,
}: DetailPanelHeaderProps) {
  return (
    <div
      className={`flex flex-wrap items-center justify-between gap-3 border-b-mio-hairline border-[var(--mio-hairline)] pb-3.5 ${className ?? ""}`}
    >
      <div className="flex min-w-0 items-center gap-2.5">
        {onBack && (
          <IconButton label={backLabel} size="sm" onClick={onBack}>
            <AppIcons.Back className="h-4 w-4" />
          </IconButton>
        )}
        {leading && <div className="shrink-0">{leading}</div>}
        <div className="min-w-0">
          <div className="truncate text-mio-md font-semibold tracking-[-0.015em] text-[var(--mio-text)]">
            {title}
          </div>
          {subtitle && (
            <div className="mt-0.5 truncate text-mio-xs text-[var(--mio-text-muted)]">
              {subtitle}
            </div>
          )}
        </div>
      </div>
      {actions && (
        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2">{actions}</div>
      )}
    </div>
  );
}
