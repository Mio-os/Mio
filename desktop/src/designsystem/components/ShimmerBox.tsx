import { useStylePackComposite } from "../core/stylePackContext";

export interface ShimmerBoxProps {
  /** 宽高及圆角类，默认单行圆角骨架条 */
  className?: string;
}

/** 统一骨架屏微光占位纯派发门面（直调当前激活 `StylePack.composites.ShimmerBox`）。 */
export function ShimmerBox(props: ShimmerBoxProps) {
  const Impl = useStylePackComposite("ShimmerBox");
  return <Impl {...props} />;
}
