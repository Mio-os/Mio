import { useStylePackControl } from "../theme/stylePackContext";
import {
  buildButtonClass,
  ButtonLabel,
  DefaultButton,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
  type ButtonVariant,
} from "./buttonBase";

export {
  buildButtonClass,
  ButtonLabel,
  DefaultButton,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonProps,
  type ButtonSize,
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
