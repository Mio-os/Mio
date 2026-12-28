import { useStylePackControl } from "../theme/stylePackContext";
import {
  buildButtonClass,
  DefaultButton,
  DefaultButtonLabel,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
  type ButtonSurfaceSlot,
  type ButtonVariant,
} from "./buttonBase";

export {
  buildButtonClass,
  DefaultButton,
  DefaultButtonLabel,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
  type ButtonSurfaceSlot,
  type ButtonVariant,
};

/**
 * 全站唯一标准按钮派发组件（默认几何归入 `@layer components`，支持 `StylePack.controls.Button` 覆写）。
 */
export function Button(props: ButtonProps) {
  const Override = useStylePackControl("Button");
  if (Override) return <Override {...props} />;
  return <DefaultButton {...props} />;
}

/**
 * 全站唯一按钮形态 `<label>` 派发组件（严格保留 `<label>` 语义以包裹隐藏 `<input type="file" />`，支持 `StylePack.controls.ButtonLabel` 覆写）。
 */
export function ButtonLabel(props: ButtonLabelProps) {
  const Override = useStylePackControl("ButtonLabel");
  if (Override) return <Override {...props} />;
  return <DefaultButtonLabel {...props} />;
}
