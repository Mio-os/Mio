import { useStylePackControl } from "../core/stylePackContext";

export interface TactileSwitchProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  label: string;
  disabled?: boolean;
}

/** 全站唯一触感开关纯派发门面（直调当前激活 `StylePack.controls.TactileSwitch`）。 */
export function TactileSwitch(props: TactileSwitchProps) {
  const Impl = useStylePackControl("TactileSwitch");
  return <Impl {...props} />;
}
