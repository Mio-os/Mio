import type { ReactNode } from "react";
import { useStylePackControl } from "../theme/stylePackContext";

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

/** `ListRow` 默认实现。 */
export function DefaultListRow({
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
        ? "rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-accent)]/60 bg-[var(--mio-field-bg)] px-3 py-2"
        : "rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2"
      : "rounded-[var(--mio-radius-sm)] px-2.5 py-2";

  const interactiveCls = clickable ? "mio-pressable cursor-pointer" : "";
  const dimCls = dimmed ? "opacity-55" : "";

  const mainContent = (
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
        {mainContent}
        {trailing && <div className="flex shrink-0 items-center gap-1.5">{trailing}</div>}
      </button>
    );
  }

  if (clickable && stopTrailingPropagation) {
    return (
      <div
        data-list-row="true"
        data-selected={active ? "true" : "false"}
        className={`mio-pressable flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
      >
        <button
          type="button"
          onClick={onClick}
          className="flex min-w-0 flex-1 cursor-pointer items-center gap-2.5 text-left"
        >
          {mainContent}
        </button>
        {trailing && (
          <div
            data-list-trailing="true"
            className="flex shrink-0 items-center gap-1.5"
            onClick={(e) => e.stopPropagation()}
          >
            {trailing}
          </div>
        )}
      </div>
    );
  }

  return (
    <div
      data-selected={active ? "true" : "false"}
      className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
    >
      {mainContent}
      {trailing && <div className="flex shrink-0 items-center gap-1.5">{trailing}</div>}
    </div>
  );
}

/**
 * 全站唯一标准列表行（支持 `StylePack.controls.ListRow` 覆写）：统一桌面圆角、清晰悬停反馈与主从层级。
 */
export function ListRow(props: ListRowProps) {
  const Override = useStylePackControl("ListRow");
  if (Override) return <Override {...props} />;
  return <DefaultListRow {...props} />;
}
