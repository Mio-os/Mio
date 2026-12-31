import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";
import type { SegmentedOption } from "./SegmentedPill";

export interface SettingsSubTabsProps<T extends string = string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  /** 右侧仅用于真正属于整栏全局的摘要或辅助操作（局部卡片/列表新建严禁上浮至此） */
  trailing?: ReactNode;
  className?: string;
}

/** 设置二级页吸顶胶囊分段栏纯派发门面（直调当前激活 `StylePack.controls.SettingsSubTabs`）。 */
export function SettingsSubTabs<T extends string>(props: SettingsSubTabsProps<T>) {
  const Impl = useStylePackControl("SettingsSubTabs");
  return <Impl {...props} />;
}
