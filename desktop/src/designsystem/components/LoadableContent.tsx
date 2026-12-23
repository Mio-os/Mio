import type { ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";

export interface ShimmerBoxProps {
  /** 宽高及圆角类，默认单行圆角骨架条 */
  className?: string;
}

/** 统一骨架屏微光占位原语（对齐安卓 `ShimmerBox.kt`，服从 `prefers-reduced-motion`）。 */
export function ShimmerBox({ className = "h-4 w-full rounded-mio-sm" }: ShimmerBoxProps) {
  return <div aria-hidden="true" className={`mio-shimmer ${className}`.trim()} />;
}

export interface LoadableContentProps {
  /** 加载中态：优先渲染骨架屏 */
  loading?: boolean;
  /** 错误文案：非空时优先展示错误与重试按钮，绝不伪装成「暂无」 */
  error?: string | null;
  /** 空数据态：加载完成且无错误时展示统一「暂无」 */
  empty?: boolean;
  /** 空态文案（默认「暂无」） */
  emptyText?: string;
  /** 错误态重试回调；传入后显示「重试」按钮 */
  onRetry?: () => void;
  /** 重试按钮文案（默认「重试」） */
  retryLabel?: string;
  /** 自定义加载骨架；默认三行标准骨架条 */
  skeleton?: ReactNode;
  className?: string;
  children: ReactNode;
}

/**
 * 全站唯一异步四态内容壳（1:1 对齐安卓 `LoadableContent.kt`）：
 * 严格按「加载中 → 报错（可重试）→ 空态（暂无）→ 正文」四态派发，杜绝各页面手写零散分支或用「暂无」掩盖接口失败。
 */
export function LoadableContent({
  loading = false,
  error = null,
  empty = false,
  emptyText = "暂无",
  onRetry,
  retryLabel = "重试",
  skeleton,
  className = "",
  children,
}: LoadableContentProps) {
  if (loading) {
    return (
      <div role="status" aria-busy="true" aria-label="加载中" className={className}>
        {skeleton ?? (
          <div className="flex flex-col gap-2.5 p-2">
            <ShimmerBox className="h-4 w-2/5 rounded-mio-xs" />
            <ShimmerBox className="h-10 w-full rounded-mio-sm" />
            <ShimmerBox className="h-10 w-5/6 rounded-mio-sm" />
          </div>
        )}
      </div>
    );
  }

  if (error) {
    return (
      <div
        role="alert"
        className={`flex flex-col items-center justify-center gap-2.5 px-4 py-6 text-center ${className}`.trim()}
      >
        <AppIcons.WorkenvInfo className="h-5 w-5 text-[var(--mio-danger)]" />
        <p className="m-0 max-w-[var(--mio-popover-w-lg)] text-mio-sm leading-relaxed text-[var(--mio-danger)]">
          {error}
        </p>
        {onRetry && (
          <Button variant="secondary" size="sm" onClick={onRetry}>
            <AppIcons.Refresh className="h-3.5 w-3.5" />
            <span>{retryLabel}</span>
          </Button>
        )}
      </div>
    );
  }

  if (empty) {
    return <EmptyState label={emptyText} className={className} />;
  }

  return <>{children}</>;
}
