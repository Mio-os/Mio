import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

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

/** 全站标准分组容器纯派发门面（直调当前激活 `StylePack.controls.CardGroup`）。 */
export function CardGroup(props: CardGroupProps) {
  const Impl = useStylePackControl("CardGroup");
  return <Impl {...props} />;
}
