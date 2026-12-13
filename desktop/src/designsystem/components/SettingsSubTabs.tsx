import type { ReactNode } from "react";
import { SegmentedPill, type SegmentedOption } from "./SegmentedPill";

export interface SettingsSubTabsProps<T extends string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  /** 右侧可选摘要或辅助操作 */
  trailing?: ReactNode;
  className?: string;
}

/**
 * 设置二级页顶部分段栏（用于偏好设置 5 分层、提供商 5 渠道、提示注入 2 页签、工具集合 4 分段），
 * 让左侧设置导航树严格保持最多两级，不嵌套三/四级子菜单。
 */
export function SettingsSubTabs<T extends string>({
  value,
  options,
  onChange,
  trailing,
  className,
}: SettingsSubTabsProps<T>) {
  return (
    <div className={`flex flex-wrap items-center justify-between gap-2.5 ${className ?? ""}`}>
      <SegmentedPill value={value} options={options} onChange={onChange} size="md" />
      {trailing && <div className="flex shrink-0 items-center gap-2">{trailing}</div>}
    </div>
  );
}
