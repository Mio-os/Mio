import type { ReactNode } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface PageHeaderProps {
  title: string;
  subtitle?: string;
  onBack: () => void;
  actions?: ReactNode;
}

/**
 * 全屏覆盖二级页统一顶栏：左上角返回聊天按钮（原版 `Ic_Back`）+ 标题，右侧留给页面自有扩展操作。
 */
export function PageHeader({ title, subtitle, onBack, actions }: PageHeaderProps) {
  return (
    <header
      data-tauri-drag-region
      className="flex h-14 shrink-0 select-none items-center justify-between border-b border-[var(--mio-border)]/70 bg-[var(--mio-surface-low)]/60 px-4 backdrop-blur-md"
    >
      <div className="flex min-w-0 items-center gap-2">
        <IconButton
          label="返回聊天"
          size="md"
          onClick={onBack}
          className="rounded-full"
        >
          <AppIcons.Back className="h-5 w-5" />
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
