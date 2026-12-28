import type { ReactNode } from "react";
import { useStylePackControl } from "../theme/stylePackContext";
import { Surface } from "./Surface";

export interface CardGroupProps {
  /** 分组标题（1:1 对齐安卓 `CardGroup.kt`：主题色高亮 + 舒适左缩进，壁纸与深浅模式下清晰分界） */
  title?: ReactNode;
  /** 标题行右侧快捷操作（如统计数、自动保存态、重置、刷新） */
  titleAction?: ReactNode;
  /** 材质层级：主页面用 `card`；面板内部嵌套用 `inset`（绝不双层毛玻璃套娃） */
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
  sm: "p-3.5",
  md: "px-3.5 py-3.5 sm:px-5 sm:py-4",
  list: "p-2",
};

/** `CardGroup` 默认实现。 */
export function DefaultCardGroup({
  title,
  titleAction,
  variant = "card",
  padding = "md",
  divided = false,
  className = "",
  bodyClassName = "",
  children,
}: CardGroupProps) {
  const radius = variant === "inset" ? "md" : "lg";
  const divideClass = divided ? "mio-group-divided divide-y-mio-hairline divide-[var(--mio-hairline)]" : "";

  return (
    <section className={`mio-group-shell flex min-w-0 flex-col gap-2 ${className}`.trim()}>
      {(title || titleAction) && (
        <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1.5 px-3 pt-0.5">
          {title ? (
            <h3 className="m-0 min-w-0 text-mio-base font-semibold tracking-[0.01em] text-[var(--mio-accent)]">
              {title}
            </h3>
          ) : (
            <span />
          )}
          {titleAction && (
            <div className="flex max-w-full flex-wrap items-center gap-1.5">{titleAction}</div>
          )}
        </div>
      )}
      <Surface
        slot={variant}
        radius={radius}
        className={`${BODY_PAD[padding]} ${divideClass} ${bodyClassName}`.trim()}
      >
        {children}
      </Surface>
    </section>
  );
}

/**
 * 全站标准分组容器（1:1 对齐安卓 `CardGroup.kt` 视觉层次，支持 `StylePack.controls.CardGroup` 覆写）：
 * - 主题色分区标题 + 与圆角协调的左侧缩进 + 上疏下密呼吸节奏；
 * - 主舞台认领 `card` 槽，内部轻量分组认领 `inset` 槽，告别满屏高饱和描边。
 */
export function CardGroup(props: CardGroupProps) {
  const Override = useStylePackControl("CardGroup");
  if (Override) return <Override {...props} />;
  return <DefaultCardGroup {...props} />;
}
