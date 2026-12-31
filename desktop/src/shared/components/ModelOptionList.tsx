import { useMemo, useState } from "react";
import type { ModelInfo } from "@/api/types";
import {
  AppIcons,
  EmptyState,
  EntityIcon,
  IconButton,
  MenuDivider,
  ModelBrandIcon,
  OptionRow,
  OptionSectionHeader,
  TextInput,
  type SelectOption,
} from "@/designsystem";

export interface ModelEmptyOption {
  value?: string;
  label: string;
  description?: string;
}

export interface ModelGroupSection {
  key: string;
  providerName: string;
  models: ModelInfo[];
}

/**
 * 1:1 对齐安卓 `ModelSelectMenu.kt` 分组口径：
 * 按 `providerId` 分组（重名提供商绝不误合并），组内保持原序。
 */
export function groupModelsByProvider(models: readonly ModelInfo[]): ModelGroupSection[] {
  const sections: ModelGroupSection[] = [];
  const indexByKey = new Map<string, number>();
  for (const m of models) {
    const key = m.providerId?.trim() || `__name:${m.providerName?.trim() || "other"}`;
    let idx = indexByKey.get(key);
    if (idx === undefined) {
      idx = sections.length;
      indexByKey.set(key, idx);
      sections.push({
        key,
        providerName: m.providerName?.trim() || "其他提供商",
        models: [],
      });
    }
    sections[idx].models.push(m);
  }
  return sections;
}

/**
 * 单一模型选项构造源：供 `ModelSelect` 下拉框复用，保证提供商分组、图标与已删模型回退 100% 同源。
 */
export function buildModelSelectOptions(
  models: readonly ModelInfo[],
  value: string,
  emptyOption?: ModelEmptyOption | null,
): SelectOption[] {
  const list: SelectOption[] = [];
  if (emptyOption) {
    list.push({
      value: emptyOption.value ?? "",
      label: emptyOption.label,
      description: emptyOption.description,
    });
  }

  const hasProviderMeta = models.some((m) => Boolean(m.providerName?.trim()));
  let foundCurrent = !value || (emptyOption != null && value === (emptyOption.value ?? ""));

  for (const m of models) {
    if (m.id === value) foundCurrent = true;
    const displayName = m.name?.trim() || m.wireId;
    const subtitle = m.wireId && m.wireId !== displayName ? m.wireId : undefined;
    const providerName = m.providerName?.trim() || "其他提供商";
    const groupKey = hasProviderMeta
      ? m.providerId?.trim() || `__name:${providerName}`
      : undefined;

    list.push({
      value: m.id,
      label: displayName,
      description: subtitle,
      group: hasProviderMeta ? providerName : undefined,
      groupKey,
      groupIcon: hasProviderMeta ? (
        <EntityIcon name={providerName} brandType="provider" size={16} flat />
      ) : undefined,
      icon: <ModelBrandIcon wireId={m.wireId} name={m.name} className="h-mio-icon-md w-mio-icon-md" />,
      keywords: `${m.providerName ?? ""} ${m.wireId} ${m.name ?? ""}`,
    });
  }

  // 保留已保存但暂不在当前列表中的模型 ID，防止打开配置页误丢配置
  if (value && !foundCurrent) {
    list.push({
      value,
      label: value,
      description: "当前提供商列表中未找到",
      group: hasProviderMeta ? "已配置" : undefined,
      groupKey: hasProviderMeta ? "__saved_missing__" : undefined,
    });
  }
  return list;
}

export interface ModelOptionListProps {
  models: readonly ModelInfo[];
  selectedModelId: string;
  onSelect: (modelId: string) => void;
  /** 顶部可选小标题（如「切换模型」） */
  title?: string;
  /** 无可见标题时为 `role="listbox"` 提供的无障碍名称 */
  ariaLabel?: string;
  /** 是否允许顶部搜索框；不传时超过 8 个模型自动开启 */
  searchable?: boolean;
  /** 是否在模型名下展示 wireId 副标题（默认仅当 name 与 wireId 不同时展示） */
  showWireId?: boolean;
  /** 最大滚动高度样式类 */
  maxHeightClass?: string;
  className?: string;
}

/**
 * 全站唯一浮层/面板模型选择列表（1:1 对齐安卓 `ModelSelectMenu.kt`）：
 * - 按 `providerId` 分区（段头展示提供商图标+名称，模型行靠缩进表达归属）；
 * - 选中态统一走 `OptionRow`（高亮主色文字 + 行尾小对勾，零外层底色框）。
 */
export function ModelOptionList({
  models,
  selectedModelId,
  onSelect,
  title,
  ariaLabel,
  searchable,
  showWireId = false,
  maxHeightClass = "max-h-[var(--mio-popover-max-h)]",
  className = "",
}: ModelOptionListProps) {
  const [query, setQuery] = useState("");
  const showSearch = searchable ?? models.length > 8;

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return models;
    return models.filter((m) => {
      const hay = `${m.providerName ?? ""} ${m.name ?? ""} ${m.wireId}`.toLowerCase();
      return hay.includes(q);
    });
  }, [models, query]);

  const sections = useMemo(() => groupModelsByProvider(filtered), [filtered]);
  const hasProviderHeaders = useMemo(
    () => filtered.some((m) => Boolean(m.providerName?.trim())),
    [filtered],
  );

  return (
    <div className={`flex w-full min-w-0 flex-col ${className}`.trim()}>
      {title && (
        <div className="px-2.5 pb-1 pt-0.5 text-mio-xs font-medium text-[var(--mio-text-muted)]">
          {title}
        </div>
      )}

      {showSearch && (
        <>
          <div className="flex min-w-0 items-center gap-mio-md px-mio-compact pb-mio-xs pt-mio-2xs">
            <AppIcons.Search className="h-mio-icon-xs w-mio-icon-xs shrink-0 text-[var(--mio-text-muted)]" />
            <TextInput
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="搜索模型或提供商…"
              aria-label="搜索模型或提供商"
              className="min-w-0 flex-1 w-full border-0 bg-transparent px-0 py-0 text-mio-sm shadow-none focus:shadow-none"
            />
            {query && (
              <IconButton
                label="清空搜索"
                size="sm"
                shape="circle"
                onClick={() => setQuery("")}
                className="h-mio-control-xs w-mio-control-xs shrink-0"
              >
                <AppIcons.Close className="h-mio-icon-xs w-mio-icon-xs" />
              </IconButton>
            )}
          </div>
          <MenuDivider className="mt-0 mb-mio-xs" />
        </>
      )}

      <div
        role="listbox"
        aria-label={ariaLabel ?? title ?? "模型列表"}
        className={`mio-scroll-hidden flex w-full min-w-0 ${maxHeightClass} flex-col gap-0.5 overflow-y-auto py-0.5`}
      >
        {filtered.length === 0 ? (
          <EmptyState className="px-2 py-3" />
        ) : hasProviderHeaders ? (
          sections.map((sec, secIdx) => (
            <div key={sec.key} className="flex min-w-0 flex-col gap-0.5">
              <OptionSectionHeader
                first={secIdx === 0}
                icon={<EntityIcon name={sec.providerName} brandType="provider" size={16} flat />}
                label={sec.providerName}
              />
              {sec.models.map((m) => {
                const displayName = m.name?.trim() || m.wireId;
                const subtitle =
                  showWireId && m.wireId && m.wireId !== displayName ? m.wireId : undefined;
                return (
                  <OptionRow
                    key={m.id}
                    role="option"
                    dataValue={m.id}
                    indented
                    selected={m.id === selectedModelId}
                    leading={<ModelBrandIcon wireId={m.wireId} name={m.name} className="h-mio-icon-md w-mio-icon-md" />}
                    title={displayName}
                    subtitle={subtitle}
                    subtitleMono={Boolean(subtitle)}
                    onClick={() => onSelect(m.id)}
                  />
                );
              })}
            </div>
          ))
        ) : (
          filtered.map((m) => {
            const displayName = m.name?.trim() || m.wireId;
            const subtitle =
              showWireId && m.wireId && m.wireId !== displayName ? m.wireId : undefined;
            return (
              <OptionRow
                key={m.id}
                role="option"
                dataValue={m.id}
                selected={m.id === selectedModelId}
                leading={<ModelBrandIcon wireId={m.wireId} name={m.name} className="h-mio-icon-md w-mio-icon-md" />}
                title={displayName}
                subtitle={subtitle}
                subtitleMono={Boolean(subtitle)}
                onClick={() => onSelect(m.id)}
              />
            );
          })
        )}
      </div>
    </div>
  );
}
