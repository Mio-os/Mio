import type { ComponentPropsWithRef } from "react";
import { useStylePackControl } from "../core/stylePackContext";

export {
  Select,
  type SelectChangeEvent,
  type SelectOption,
  type SelectProps,
  type SelectVariant,
} from "./Select";

export { NativeInput, NativeTextArea } from "./formInputBase";

export interface TextInputProps extends ComponentPropsWithRef<"input"> {
  mono?: boolean;
  invalid?: boolean;
}

/** 全站唯一标准单行输入框纯派发门面（直调当前激活 `StylePack.controls.TextInput`）。 */
export function TextInput(props: TextInputProps) {
  const Impl = useStylePackControl("TextInput");
  return <Impl {...props} />;
}

export interface TextAreaProps extends ComponentPropsWithRef<"textarea"> {
  mono?: boolean;
  unstyled?: boolean;
}

/** 全站唯一标准多行文本域纯派发门面（直调当前激活 `StylePack.controls.TextArea`）。 */
export function TextArea(props: TextAreaProps) {
  const Impl = useStylePackControl("TextArea");
  return <Impl {...props} />;
}

export interface NumberFieldProps
  extends Omit<ComponentPropsWithRef<"input">, "type" | "className"> {
  suffix?: string;
  widthClass?: string;
  className?: string;
}

/** 紧凑带单位数字框纯派发门面（直调当前激活 `StylePack.controls.NumberField`）。 */
export function NumberField(props: NumberFieldProps) {
  const Impl = useStylePackControl("NumberField");
  return <Impl {...props} />;
}

export interface SliderProps {
  value: number;
  min: number;
  max: number;
  step?: number;
  label?: string;
  disabled?: boolean;
  onChange: (value: number) => void;
  className?: string;
}

/** 全站唯一标准滑条纯派发门面（直调当前激活 `StylePack.controls.Slider`）。 */
export function Slider(props: SliderProps) {
  const Impl = useStylePackControl("Slider");
  return <Impl {...props} />;
}

export interface CheckboxProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label?: string;
  danger?: boolean;
  disabled?: boolean;
  className?: string;
  stopPropagation?: boolean;
}

/** 全站唯一标准复选框纯派发门面（直调当前激活 `StylePack.controls.Checkbox`）。 */
export function Checkbox(props: CheckboxProps) {
  const Impl = useStylePackControl("Checkbox");
  return <Impl {...props} />;
}
