import type { ReactNode } from "react";

export interface ListRowProps {
  /** 左侧图标/头像槽 */
  leading?: ReactNode;
  /** 主标题 */
  title: ReactNode;
  /** 标题旁胶囊标签（类型/协议/数量等） */
  badge?: ReactNode;
  /** 次级说明行（单行截断） */
  subtitle?: ReactNode;
  /** 右侧动作区（开关 / 箭头 / 编辑删除按钮） */
  trailing?: ReactNode;
  /** 点击整行回调；未传则整行不可点 */
  onClick?: () => void;
  /** 选中态（克制柔和主题底色） */
  active?: boolean;
  /** 停用/弱化态 */
  dimmed?: boolean;
  /** `grouped` 融入容器无独立边框；`standalone` 自带极淡发丝边框 */
  appearance?: "grouped" | "standalone";
  /** 点击右侧动作区时是否阻止冒泡至整行点击（含开关/删除按钮时建议开启） */
  stopTrailingPropagation?: boolean;
  className?: string;
}

/**
 * 全站唯一标准列表行：统一 9px 桌面圆角、清晰悬停反馈与主从层级。
 */
export function ListRow({
  leading,
  title,
  badge,
  subtitle,
  trailing,
  onClick,
  active = false,
  dimmed = false,
  appearance = "grouped",
  stopTrailingPropagation = false,
  className = "",
}: ListRowProps) {
  const clickable = Boolean(onClick);
  const surfaceCls =
    appearance === "standalone"
      ? active
        ? "rounded-[var(--mio-radius-sm)] border border-[var(--mio-accent)]/60 bg-[var(--mio-field-bg)] px-3 py-2"
        : "rounded-[var(--mio-radius-sm)] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2"
      : "rounded-[var(--mio-radius-sm)] px-2.5 py-2";

  const interactiveCls = clickable ? "mio-pressable cursor-pointer" : "";
  const dimCls = dimmed ? "opacity-55" : "";

  const content = (
    <>
      <div className="flex min-w-0 flex-1 items-center gap-2.5">
        {leading && <div className="shrink-0">{leading}</div>}
        <div className="min-w-0 flex-1">
          <div className="flex items-center gap-2">
            <span
              className={`truncate text-mio-base ${
                active ? "font-semibold text-[var(--mio-accent)]" : "font-medium text-[var(--mio-text)]"
              }`}
            >
              {title}
            </span>
            {badge && <span className="shrink-0">{badge}</span>}
          </div>
          {subtitle && (
            <div className="mt-0.5 truncate text-mio-xs text-[var(--mio-text-muted)]">
              {subtitle}
            </div>
          )}
        </div>
      </div>
      {trailing && (
        <div
          data-list-trailing={stopTrailingPropagation ? "true" : undefined}
          className="flex shrink-0 items-center gap-1.5"
          onClick={stopTrailingPropagation ? (e) => e.stopPropagation() : undefined}
        >
          {trailing}
        </div>
      )}
    </>
  );

  if (clickable && !stopTrailingPropagation) {
    return (
      <button
        type="button"
        data-list-row="true"
        data-selected={active ? "true" : "false"}
        onClick={onClick}
        className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${interactiveCls} ${dimCls} ${className}`.trim()}
      >
        {content}
      </button>
    );
  }

  return (
    <div
      role={clickable ? "button" : undefined}
      tabIndex={clickable ? 0 : undefined}
      data-list-row={clickable ? "true" : undefined}
      data-selected={active ? "true" : "false"}
      onClick={onClick}
      onKeyDown={
        clickable
          ? (e) => {
              if (e.target !== e.currentTarget) return;
              if (e.key === "Enter" || e.key === " ") {
                e.preventDefault();
                onClick?.();
              }
            }
          : undefined
      }
      className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${interactiveCls} ${dimCls} ${className}`.trim()}
    >
      {content}
    </div>
  );
}
