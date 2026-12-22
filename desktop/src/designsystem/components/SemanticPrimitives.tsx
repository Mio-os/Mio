import type { ReactNode } from "react";

export interface SectionLabelProps {
  /** 段标题文本 */
  children: ReactNode;
  /** 可选右侧附属动作或统计 */
  trailing?: ReactNode;
  /** `muted` 为常规区段小标题，`accent` 为主题强调段标题 */
  tone?: "muted" | "accent";
  className?: string;
}

/** 统一区段微标题原语（对齐安卓 `SectionLabel.kt`）。 */
export function SectionLabel({
  children,
  trailing,
  tone = "muted",
  className = "",
}: SectionLabelProps) {
  const toneCls =
    tone === "accent" ? "text-[var(--mio-accent)]" : "text-[var(--mio-text-muted)]";

  return (
    <div
      className={`flex items-center justify-between gap-2 px-1 text-[12px] font-semibold tracking-[0.01em] ${toneCls} ${className}`.trim()}
    >
      <span className="truncate">{children}</span>
      {trailing && <span className="flex shrink-0 items-center gap-1.5">{trailing}</span>}
    </div>
  );
}

export interface ReadOnlyFieldRowProps {
  /** 左侧属性名称 */
  label: ReactNode;
  /** 右侧只读值；为空时统一回落「暂无」 */
  value?: ReactNode;
  /** 是否使用等宽字体展示值（如 ID / URL / 路径） */
  mono?: boolean;
  /** 空值回落文本（默认「暂无」） */
  emptyText?: string;
  className?: string;
}

/** 统一只读键值对展示行（对齐安卓 `ReadOnlyFieldRow.kt`）。 */
export function ReadOnlyFieldRow({
  label,
  value,
  mono = false,
  emptyText = "暂无",
  className = "",
}: ReadOnlyFieldRowProps) {
  const isEmpty = value === undefined || value === null || value === "";
  return (
    <div
      className={`flex items-baseline justify-between gap-3 py-1.5 text-[12.5px] ${className}`.trim()}
    >
      <span className="shrink-0 text-[var(--mio-text-muted)]">{label}</span>
      <span
        className={`min-w-0 truncate text-right ${
          isEmpty ? "text-[var(--mio-text-muted)]" : "text-[var(--mio-text)]"
        } ${mono ? "font-mono text-[12px]" : ""}`.trim()}
      >
        {isEmpty ? emptyText : value}
      </span>
    </div>
  );
}

export interface CornerCountBadgeProps {
  /** 计数值；≤ 0 时默认隐藏 */
  count: number;
  /** 超过上限显示 `max+`（默认 99） */
  max?: number;
  /** 主题强调色或中性色 */
  tone?: "accent" | "neutral" | "danger";
  className?: string;
}

/** 统一角标 / 紧凑计数原语（对齐安卓 `CornerCountBadge.kt`）。 */
export function CornerCountBadge({
  count,
  max = 99,
  tone = "accent",
  className = "",
}: CornerCountBadgeProps) {
  if (!Number.isFinite(count) || count <= 0) return null;
  const label = count > max ? `${max}+` : String(Math.floor(count));
  const toneCls =
    tone === "danger"
      ? "bg-[var(--mio-danger)] text-[var(--mio-danger-fg)]"
      : tone === "neutral"
        ? "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
        : "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]";

  return (
    <span
      className={`inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full px-1.5 font-mono text-[10px] font-semibold leading-none tabular-nums ${toneCls} ${className}`.trim()}
    >
      {label}
    </span>
  );
}
