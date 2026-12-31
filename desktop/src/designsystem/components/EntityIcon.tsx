import { useStylePackComposite } from "../core/stylePackContext";

export type EntityIconShape = "circle" | "rounded";
export type EntityBrandType = "provider" | "model";

export interface EntityIconProps {
  name: string;
  image?: string | null;
  brandType?: EntityBrandType;
  modelWireId?: string;
  /** 像素尺寸或语义基准槽（省略默认绑定 `--mio-avatar-size`；`"chat"` 绑定 `--mio-chat-avatar-size`）。 */
  size?: number | "chat";
  shape?: EntityIconShape;
  accent?: boolean;
  /** 为 true 且命中彩色品牌 SVG 时去除外层圆形底座与阴影，避免品牌色与底座叠加；无图标回落时只渲染单层浅色圆形首字。 */
  bareBrand?: boolean;
  /** 为 true（或 brandType === "provider" 且 size <= 18）时采用平铺无边框无阴影模式。 */
  flat?: boolean;
  className?: string;
}

/** 全站唯一实体图标纯派发门面（直调当前激活 `StylePack.composites.EntityIcon`）。 */
export function EntityIcon(props: EntityIconProps) {
  const Impl = useStylePackComposite("EntityIcon");
  return <Impl {...props} />;
}
