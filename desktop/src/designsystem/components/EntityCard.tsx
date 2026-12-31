import type { HTMLAttributes, ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

export interface EntityCardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode;
  interactive?: boolean;
  active?: boolean;
  padding?: "none" | "sm" | "md";
}

/** 全站唯一标准列表/面板卡片纯派发门面（直调当前激活 `StylePack.controls.EntityCard`）。 */
export function EntityCard(props: EntityCardProps) {
  const Impl = useStylePackControl("EntityCard");
  return <Impl {...props} />;
}
