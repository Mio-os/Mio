import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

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

/** 全站唯一标准列表行纯派发门面（直调当前激活 `StylePack.controls.ListRow`）。 */
export function ListRow(props: ListRowProps) {
  const Impl = useStylePackControl("ListRow");
  return <Impl {...props} />;
}
