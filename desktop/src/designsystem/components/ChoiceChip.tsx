import type { CSSProperties, ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

export interface ChoiceChipProps {
  /** 是否处于选中态 */
  selected: boolean;
  onClick?: () => void;
  disabled?: boolean;
  /** `pill` 胶囊、`rounded` 圆角矩形、`circle` 圆形（如星期单字按钮） */
  shape?: "pill" | "rounded" | "circle";
  /** 尺寸刻度 */
  size?: "xs" | "sm" | "md";
  /** 选中时是否在左侧展示主题色小对勾 */
  showCheck?: boolean;
  /** 原生提示或字体样式覆盖（如字体预览芯片） */
  title?: string;
  style?: CSSProperties;
  className?: string;
  children: ReactNode;
}

/** 全站唯一单选 / 多选胶囊芯片纯派发门面（直调当前激活 `StylePack.controls.ChoiceChip`）。 */
export function ChoiceChip(props: ChoiceChipProps) {
  const Impl = useStylePackControl("ChoiceChip");
  return <Impl {...props} />;
}
