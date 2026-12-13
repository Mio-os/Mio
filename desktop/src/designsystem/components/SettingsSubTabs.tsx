import type { ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { PRIMARY_BTN_CLS } from "./Button";
import { SegmentedPill, type SegmentedOption } from "./SegmentedPill";
import { useSettingsCreateAction } from "./SettingsActionContext";

export interface SettingsSubTabsProps<T extends string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  /** 右侧可选摘要或辅助操作（未传时自动承接设置壳层派发的 `+ 新建` 主操作） */
  trailing?: ReactNode;
  className?: string;
}

/**
 * 设置二级页顶部分段栏（用于偏好设置 5 分层、提供商 5 渠道、提示注入 2 页签、工具集合 4 分段）：
 * 左侧紧凑分段胶囊 + 右侧主操作按钮同排平齐，彻底消灭多余的重复页头大标题。
 */
export function SettingsSubTabs<T extends string>({
  value,
  options,
  onChange,
  trailing,
  className,
}: SettingsSubTabsProps<T>) {
  const createAction = useSettingsCreateAction("subtabs");
  const rightSlot =
    trailing || createAction ? (
      <div className="flex shrink-0 items-center gap-2">
        {trailing}
        {createAction && (
          <button type="button" onClick={createAction.onClick} className={PRIMARY_BTN_CLS}>
            <AppIcons.Add className="h-3.5 w-3.5" />
            <span>{createAction.label}</span>
          </button>
        )}
      </div>
    ) : null;

  return (
    <div className={`flex flex-wrap items-center justify-between gap-2.5 ${className ?? ""}`}>
      <SegmentedPill value={value} options={options} onChange={onChange} size="md" />
      {rightSlot}
    </div>
  );
}
