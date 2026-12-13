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
  /** 右侧操作区（如 `SegmentedPill`、排序、删除/测试按钮） */
  actions?: ReactNode;
  className?: string;
}

/**
 * 右主区统一顶条：用于主从双栏详情卡片与原位子视图（模型编辑、主题创建等），保证全站标题区高度与分隔线一致。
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
      className={`flex flex-wrap items-center justify-between gap-3 border-b border-[var(--mio-border)]/65 pb-3 ${className ?? ""}`}
    >
      <div className="flex min-w-0 items-center gap-2.5">
        {onBack && (
          <IconButton label={backLabel} size="sm" onClick={onBack}>
            <AppIcons.Back className="h-4 w-4" />
          </IconButton>
        )}
        {leading && <div className="shrink-0">{leading}</div>}
        <div className="min-w-0">
          <div className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">{title}</div>
          {subtitle && (
            <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">{subtitle}</div>
          )}
        </div>
      </div>
      {actions && <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}
