import { useMemo } from "react";
import type { ModelInfo } from "@/api/types";
import {
  ModelBrandIcon,
  Select,
  type SelectOption,
  type SelectVariant,
} from "@/designsystem";

export interface ModelSelectProps {
  models: readonly ModelInfo[];
  value: string;
  onValueChange: (modelId: string) => void;
  variant?: SelectVariant;
  /** 可选置顶空值项（例如「不指定」「跟随聊天模型」）；传 null 不渲染空项。 */
  emptyOption?: { value?: string; label: string; description?: string } | null;
  placeholder?: string;
  disabled?: boolean;
  searchable?: boolean;
  align?: "left" | "right";
  menuMinWidth?: number;
  className?: string;
  id?: string;
  "aria-label"?: string;
}

/**
 * 富媒体模型选择器：自动带品牌图标、按提供商分组、展示 wireId 副标题，超过 8 个模型自动开搜索。
 */
export function ModelSelect({
  models,
  value,
  onValueChange,
  variant = "field",
  emptyOption = { value: "", label: "不指定" },
  placeholder = "选择模型…",
  disabled = false,
  searchable,
  align,
  menuMinWidth = 280,
  className = "",
  id,
  "aria-label": ariaLabel,
}: ModelSelectProps) {
  const options = useMemo<SelectOption[]>(() => {
    const list: SelectOption[] = [];
    if (emptyOption) {
      list.push({
        value: emptyOption.value ?? "",
        label: emptyOption.label,
        description: emptyOption.description,
      });
    }
    const providerNames = new Set(models.map((m) => m.providerName?.trim()).filter(Boolean));
    const useGrouping = providerNames.size >= 1;
    let foundCurrent = !value || (emptyOption && value === (emptyOption.value ?? ""));

    for (const m of models) {
      if (m.id === value) foundCurrent = true;
      const displayName = m.name?.trim() || m.wireId;
      const subtitle = m.wireId && m.wireId !== displayName ? m.wireId : undefined;
      list.push({
        value: m.id,
        label: displayName,
        description: subtitle,
        group: useGrouping ? m.providerName?.trim() || "其他提供商" : undefined,
        icon: <ModelBrandIcon wireId={m.wireId} name={m.name} className="h-[18px] w-[18px]" />,
        keywords: `${m.providerName ?? ""} ${m.wireId} ${m.name ?? ""}`,
      });
    }

    // 保留已保存但暂不在当前列表中的模型 ID，防止用户打开页面误丢配置
    if (value && !foundCurrent) {
      list.push({
        value,
        label: value,
        description: "当前提供商列表中未找到",
        group: useGrouping ? "已配置" : undefined,
      });
    }
    return list;
  }, [models, value, emptyOption]);

  return (
    <Select
      id={id}
      value={value}
      options={options}
      onValueChange={onValueChange}
      variant={variant}
      placeholder={placeholder}
      searchPlaceholder="搜索模型或提供商…"
      emptyLabel="暂无匹配模型"
      disabled={disabled}
      searchable={searchable}
      align={align}
      menuMinWidth={menuMinWidth}
      className={className}
      aria-label={ariaLabel}
    />
  );
}
