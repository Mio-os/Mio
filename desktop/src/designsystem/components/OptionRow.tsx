import type { ReactNode } from "react";
import { useStylePackComposite, useStylePackControl } from "../core/stylePackContext";

export interface OptionRowProps {
  /** 左侧图标或品牌头像槽 */
  leading?: ReactNode;
  /** 主标题 */
  title: ReactNode;
  /** 次级说明行（单行截断） */
  subtitle?: ReactNode;
  /** 次级说明是否使用等宽字体（如模型 wireId / 路径） */
  subtitleMono?: boolean;
  /** 右侧附加文案或图标（位于选中对勾之前） */
  trailing?: ReactNode;
  /** 全局统一高亮选择态 */
  selected?: boolean;
  /** 是否在选中时自动渲染行尾主题色小对勾（默认 true） */
  showSelectedCheck?: boolean;
  /** 键盘导航聚焦态 */
  active?: boolean;
  /** 处于分组段头下时增加左侧缩进，靠间距表达归属层级 */
  indented?: boolean;
  /** 禁用态 */
  disabled?: boolean;
  /** 危险动作行（如右键菜单删除，标题与图标使用危险色） */
  danger?: boolean;
  /** 可选 ARIA 语义角色 */
  role?: "option" | "menuitem" | "menuitemradio";
  /** 可选数据值属性（便于自动化测试精准定位） */
  dataValue?: string;
  /** 悬停原生提示 */
  titleAttr?: string;
  onClick?: () => void;
  onMouseEnter?: () => void;
  className?: string;
}

/** 全站唯一浮层 / 菜单 / 选择列表选项行纯派发门面（直调当前激活 `StylePack.controls.OptionRow`）。 */
export function OptionRow(props: OptionRowProps) {
  const Impl = useStylePackControl("OptionRow");
  return <Impl {...props} />;
}

export interface OptionSectionHeaderProps {
  /** 可选段头小图标（如提供商图标） */
  icon?: ReactNode;
  /** 分组标题文本 */
  label: ReactNode;
  /** 是否为列表首段（首段上边距更紧凑） */
  first?: boolean;
  className?: string;
}

/** 浮层与菜单内分组段头纯派发门面（直调当前激活 `StylePack.composites.OptionSectionHeader`）。 */
export function OptionSectionHeader(props: OptionSectionHeaderProps) {
  const Impl = useStylePackComposite("OptionSectionHeader");
  return <Impl {...props} />;
}

export interface MenuDividerProps {
  className?: string;
}

/** 浮层/弹出菜单内部极细分隔线纯派发门面（直调当前激活 `StylePack.composites.MenuDivider`）。 */
export function MenuDivider(props: MenuDividerProps) {
  const Impl = useStylePackComposite("MenuDivider");
  return <Impl {...props} />;
}

export interface MenuSubHeaderProps {
  title: ReactNode;
  onBack: () => void;
  className?: string;
}

/** 浮层二级子页统一返回顶栏纯派发门面（直调当前激活 `StylePack.composites.MenuSubHeader`）。 */
export function MenuSubHeader(props: MenuSubHeaderProps) {
  const Impl = useStylePackComposite("MenuSubHeader");
  return <Impl {...props} />;
}
