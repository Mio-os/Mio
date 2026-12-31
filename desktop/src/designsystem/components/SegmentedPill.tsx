import type { ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";

export interface SegmentedOption<T extends string> {
  value: T;
  label: string;
  icon?: ReactNode;
}

export interface SegmentedPillProps<T extends string = string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  size?: "sm" | "md";
  fullWidth?: boolean;
  ariaLabelledBy?: string;
  className?: string;
}

/** 分段控制器纯派发门面（直调当前激活 `StylePack.controls.SegmentedPill`）。 */
export function SegmentedPill<T extends string>(props: SegmentedPillProps<T>) {
  const Impl = useStylePackControl("SegmentedPill");
  return <Impl {...props} />;
}
