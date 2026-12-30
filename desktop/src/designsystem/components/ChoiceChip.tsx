import type { CSSProperties, ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { useStylePackControl } from "../core/stylePackContext";

export interface ChoiceChipProps {
  /** 是否处于选中态：高亮文字 + 细描边，绝不套外层 accent-soft 浓底色 */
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

const SHAPE_CLS: Record<NonNullable<ChoiceChipProps["shape"]>, string> = {
  pill: "rounded-mio-pill",
  rounded: "rounded-[var(--mio-radius-sm)]",
  circle: "h-[var(--mio-control-h-xs)] w-[var(--mio-control-h-xs)] justify-center rounded-mio-pill p-0",
};

const SIZE_CLS: Record<NonNullable<ChoiceChipProps["size"]>, string> = {
  xs: "px-2.5 py-0.5 text-mio-xs",
  sm: "px-2.5 py-1 text-mio-sm",
  md: "px-3 py-1.5 text-mio-sm",
};

/** `ChoiceChip` 默认实现。 */
export function DefaultChoiceChip({
  selected,
  onClick,
  disabled = false,
  shape = "pill",
  size = "sm",
  showCheck = false,
  title,
  style,
  className = "",
  children,
}: ChoiceChipProps) {
  const padCls = shape === "circle" ? "" : SIZE_CLS[size];

  return (
    <button
      type="button"
      disabled={disabled}
      title={title}
      style={style}
      aria-pressed={selected}
      data-selected={selected ? "true" : "false"}
      onClick={onClick}
      className={`mio-tactile mio-choice-chip ${SHAPE_CLS[shape]} ${padCls} ${
        selected ? "mio-choice-chip-selected" : ""
      } ${className}`.trim()}
    >
      {showCheck && selected && (
        <AppIcons.Copied aria-hidden="true" className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
      )}
      {children}
    </button>
  );
}

/**
 * 全站唯一单选 / 多选胶囊芯片原语（与 `OptionRow` 同源的全局高亮选择态，支持 `StylePack.controls.ChoiceChip` 覆写）：
 * 选中 = 主题高亮文字 + 细描边（+ 可选小对勾），零 `accent-soft` 外层浓底色。
 */
export function ChoiceChip(props: ChoiceChipProps) {
  const Override = useStylePackControl("ChoiceChip");
  if (Override) return <Override {...props} />;
  return <DefaultChoiceChip {...props} />;
}
