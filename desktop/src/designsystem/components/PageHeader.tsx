import type { ReactNode } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface PageHeaderProps {
  title: string;
  subtitle?: string;
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
  actions?: ReactNode;
}

/**
 * 非聊天一级页统一顶栏（左侧侧栏切换 + 标题，右侧扩展操作区）。
 */
export function PageHeader({
  title,
  subtitle,
  sidebarOpen,
  onToggleSidebar,
  actions,
}: PageHeaderProps) {
  return (
    <header
      data-tauri-drag-region
      className="flex h-14 shrink-0 select-none items-center justify-between border-b border-[var(--mio-border)]/70 bg-[var(--mio-surface-low)]/60 px-5 backdrop-blur-md"
    >
      <div className="flex min-w-0 items-center gap-2.5">
        <IconButton
          label="切换侧栏 (Ctrl+B)"
          active={sidebarOpen}
          size="sm"
          onClick={onToggleSidebar}
          className="rounded-full"
        >
          <AppIcons.SidebarToggle className="h-4 w-4" />
        </IconButton>
        <div className="flex min-w-0 items-baseline gap-2.5">
          <h1 className="m-0 truncate text-[15px] font-semibold tracking-tight text-[var(--mio-text)]">
            {title}
          </h1>
          {subtitle && (
            <span className="truncate text-[12px] text-[var(--mio-text-muted)]">{subtitle}</span>
          )}
        </div>
      </div>

      {actions && <div className="flex shrink-0 items-center gap-2">{actions}</div>}
    </header>
  );
}
