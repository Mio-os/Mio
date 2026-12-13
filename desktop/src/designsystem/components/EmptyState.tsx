interface EmptyStateProps {
  label?: string;
  className?: string;
}

/** 统一空态组件（1:1 对齐安卓 `EmptyStateHint`：默认「暂无」，盒内上下左右双轴居中）。 */
export function EmptyState({ label = "暂无", className = "" }: EmptyStateProps) {
  return (
    <div
      className={`flex min-h-[44px] w-full flex-1 select-none items-center justify-center text-center text-[13px] text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {label}
    </div>
  );
}
