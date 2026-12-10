interface EmptyStateProps {
  label?: string;
  className?: string;
}

/** 统一空态组件（遵循 Mio 极简文案铁律：默认「暂无」）。 */
export function EmptyState({ label = "暂无", className = "" }: EmptyStateProps) {
  return (
    <div
      className={`select-none text-[13px] text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {label}
    </div>
  );
}
