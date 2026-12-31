import type { ReactNode } from "react";
import { useStylePackComposite } from "../core/stylePackContext";

export interface FieldLabelProps {
  label: string;
  htmlFor?: string;
  labelId?: string;
  hint?: string;
  error?: string | null;
  children: ReactNode;
}

/** 标准表单字段标签容器纯派发门面（直调当前激活 `StylePack.composites.FieldLabel`）。 */
export function FieldLabel(props: FieldLabelProps) {
  const Impl = useStylePackComposite("FieldLabel");
  return <Impl {...props} />;
}

export interface SettingRowProps {
  label: string;
  description?: string;
  badge?: ReactNode;
  children: ReactNode;
  className?: string;
}

/** 横向设置行纯派发门面（直调当前激活 `StylePack.composites.SettingRow`）。 */
export function SettingRow(props: SettingRowProps) {
  const Impl = useStylePackComposite("SettingRow");
  return <Impl {...props} />;
}

export interface SwitchRowProps {
  label: string;
  description?: string;
  checked: boolean;
  onChange: (next: boolean) => void;
  disabled?: boolean;
  className?: string;
}

/** 标准开关行纯派发门面（直调当前激活 `StylePack.composites.SwitchRow`）。 */
export function SwitchRow(props: SwitchRowProps) {
  const Impl = useStylePackComposite("SwitchRow");
  return <Impl {...props} />;
}

export interface StatusBannerProps {
  error?: string | null;
  notice?: string | null;
  noticeTone?: "info" | "success";
  onDismiss?: () => void;
}

/** 页内状态提示横幅纯派发门面（直调当前激活 `StylePack.composites.StatusBanner`）。 */
export function StatusBanner(props: StatusBannerProps) {
  const Impl = useStylePackComposite("StatusBanner");
  return <Impl {...props} />;
}
