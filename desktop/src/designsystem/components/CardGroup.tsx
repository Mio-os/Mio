import type { ReactNode } from "react";

export interface CardGroupProps {
  /** 分组特殊主题色标题（1:1 对齐安卓 `CardGroup`：始终浮在气泡外左上角，绝不塞进气泡内） */
  title?: ReactNode;
  /** 标题行右侧快捷操作（如统计数、重置、刷新或立即压缩按钮） */
  titleAction?: ReactNode;
  /** 材质层级：主页面用 `card`；弹窗或面板内部嵌套分组用 `inset`（杜绝双层毛玻璃套娃） */
  variant?: "card" | "inset";
  /** 内部留白：`list` 用于条目组、`sm` 紧凑表单、`md` 标准表单、`none` 零边距 */
  padding?: "none" | "sm" | "md" | "list";
  /** 组内条目之间是否自动渲染发丝分隔线 */
  divided?: boolean;
  className?: string;
  bodyClassName?: string;
  children: ReactNode;
}

const BODY_PAD: Record<NonNullable<CardGroupProps["padding"]>, string> = {
  none: "",
  sm: "p-3",
  md: "px-4 py-3.5",
  list: "px-2 py-1.5",
};

/**
 * 全站唯一标准分组气泡容器（1:1 演化自安卓 `client:designsystem/.../CardGroup.kt`）：
 * - 统一以特殊主题色（`--mio-accent`）在气泡外上方展示分组标题；
 * - 主舞台自动认领 `card` 材质槽，弹窗/嵌套场景认领 `inset` 凹槽，全站观感整齐通透。
 */
export function CardGroup({
  title,
  titleAction,
  variant = "card",
  padding = "md",
  divided = false,
  className = "",
  bodyClassName = "",
  children,
}: CardGroupProps) {
  const slotClass =
    variant === "inset" ? "mio-slot-inset rounded-[14px]" : "mio-slot-card rounded-[16px]";
  const divideClass = divided ? "divide-y divide-[var(--mio-border)]/55" : "";

  return (
    <section className={`flex min-w-0 flex-col gap-1.5 ${className}`.trim()}>
      {(title || titleAction) && (
        <div className="flex items-center justify-between gap-2 px-1.5">
          {title ? (
            <h3 className="m-0 text-[12.5px] font-semibold tracking-tight text-[var(--mio-accent)]">
              {title}
            </h3>
          ) : (
            <span />
          )}
          {titleAction && <div className="flex shrink-0 items-center gap-1.5">{titleAction}</div>}
        </div>
      )}
      <div className={`${slotClass} ${BODY_PAD[padding]} ${divideClass} ${bodyClassName}`.trim()}>
        {children}
      </div>
    </section>
  );
}
