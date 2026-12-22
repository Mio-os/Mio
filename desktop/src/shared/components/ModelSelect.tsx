import { useMemo } from "react";
import type { ModelInfo } from "@/api/types";
import {
  Select,
  type SelectOption,
  type SelectVariant,
} from "@/designsystem";
import { buildModelSelectOptions, type ModelEmptyOption } from "./ModelOptionList";

export interface ModelSelectProps {
  models: readonly ModelInfo[];
  value: string;
  onValueChange: (modelId: string) => void;
  variant?: SelectVariant;
  /** 可选置顶空值项（例如「不指定」「跟随聊天模型」）；传 null 不渲染空项。 */
  emptyOption?: ModelEmptyOption | null;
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
 * 富媒体模型选择器：复用 `buildModelSelectOptions` 单一选项构造源（品牌图标、按 providerId 分组、
 * 展示 wireId 副标题、超过 8 个模型自动开搜索、零外框高亮选择态）。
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
  const options = useMemo<SelectOption[]>(
    () => buildModelSelectOptions(models, value, emptyOption),
    [models, value, emptyOption],
  );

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
