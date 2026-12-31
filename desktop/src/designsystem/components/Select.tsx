import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";
import type { SelectOptionItem } from "./selectUtils";

export type SelectVariant = "field" | "inline";
export type SelectOption = SelectOptionItem;

export interface SelectChangeEvent {
  target: { value: string; name?: string };
  currentTarget: { value: string; name?: string };
}

export interface SelectProps {
  value?: string | number;
  defaultValue?: string | number;
  options?: readonly SelectOption[];
  children?: ReactNode;
  onValueChange?: (value: string) => void;
  onChange?: (event: SelectChangeEvent) => void;
  variant?: SelectVariant;
  placeholder?: string;
  searchable?: boolean;
  searchPlaceholder?: string;
  emptyLabel?: string;
  align?: "left" | "right";
  menuMinWidth?: number;
  disabled?: boolean;
  className?: string;
  id?: string;
  name?: string;
  title?: string;
  "aria-label"?: string;
  "aria-labelledby"?: string;
  "aria-describedby"?: string;
}

/** 全站唯一自定义下拉选择器纯派发门面（直调当前激活 `StylePack.controls.Select`）。 */
export function Select(props: SelectProps) {
  const Impl = useStylePackControl("Select");
  return <Impl {...props} />;
}
