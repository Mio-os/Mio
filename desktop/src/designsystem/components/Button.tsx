import { useStylePackControl } from "../core/stylePackContext";
import type {
  ButtonLabelProps,
  ButtonPressFeedback,
  ButtonProps,
  ButtonSize,
  ButtonSurfaceSlot,
  ButtonVariant,
} from "./buttonBase";

export type {
  ButtonLabelProps,
  ButtonPressFeedback,
  ButtonProps,
  ButtonSize,
  ButtonSurfaceSlot,
  ButtonVariant,
};

/** 全站唯一标准按钮纯派发门面（直调当前激活 `StylePack.controls.Button`）。 */
export function Button(props: ButtonProps) {
  const Impl = useStylePackControl("Button");
  return <Impl {...props} />;
}

/** 全站唯一按钮形态 `<label>` 纯派发门面（直调当前激活 `StylePack.controls.ButtonLabel`）。 */
export function ButtonLabel(props: ButtonLabelProps) {
  const Impl = useStylePackControl("ButtonLabel");
  return <Impl {...props} />;
}
