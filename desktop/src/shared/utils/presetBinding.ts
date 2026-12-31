import { BUILTIN_PRESET_ID, type TavernPreset } from "@/api/configTypes";

export const DEFAULT_PRESET_LABEL = "默认预设";
export const PRESET_BOUND_FALLBACK_LABEL = "已绑定预设";

export type PresetLabelItem = Pick<TavernPreset, "id" | "name">;

export interface PresetSelectOption {
  value: string;
  label: string;
}

/** 归一化必填提示预设 ID：空/空白一律收敛为内置 `builtin_default`。 */
export function resolveEffectivePresetId(presetId?: string | null): string {
  const trimmed = presetId?.trim();
  return trimmed ? trimmed : BUILTIN_PRESET_ID;
}

/** 构建提示预设下拉选项：严禁包含空项，列表缺失时自动补全 `builtin_default -> 默认预设` 兜底项。 */
export function buildPresetSelectOptions(
  presets: readonly PresetLabelItem[],
  selectedPresetId?: string | null,
): PresetSelectOption[] {
  const seen = new Set<string>();
  const options: PresetSelectOption[] = [];
  for (const preset of presets) {
    const id = preset.id?.trim();
    if (!id || seen.has(id)) continue;
    seen.add(id);
    const cleanName = preset.name?.trim();
    options.push({
      value: id,
      label: cleanName || (id === BUILTIN_PRESET_ID ? DEFAULT_PRESET_LABEL : id),
    });
  }
  if (!seen.has(BUILTIN_PRESET_ID)) {
    options.unshift({ value: BUILTIN_PRESET_ID, label: DEFAULT_PRESET_LABEL });
    seen.add(BUILTIN_PRESET_ID);
  }
  const effectiveId = resolveEffectivePresetId(selectedPresetId);
  if (!seen.has(effectiveId)) {
    options.push({ value: effectiveId, label: effectiveId });
  }
  return options;
}

/** 解析提示预设展示名称（预设已加载时展示真实名称，未加载时默认预设显示「默认预设」、自定义显示「已绑定预设」）。 */
export function resolvePresetDisplayName(
  presetId: string | null | undefined,
  presets: readonly PresetLabelItem[] = [],
): string {
  const effectiveId = resolveEffectivePresetId(presetId);
  const matched = presets.find((p) => p.id === effectiveId)?.name?.trim();
  if (matched) return matched;
  return effectiveId === BUILTIN_PRESET_ID
    ? DEFAULT_PRESET_LABEL
    : PRESET_BOUND_FALLBACK_LABEL;
}

/** 格式化顶栏配置盒「绑定」摘要：预设恒展示（默认/真实预设名），助手可选。 */
export function formatBindingSummary(options: {
  assistantName?: string | null;
  presetId?: string | null;
  presets?: readonly PresetLabelItem[];
}): string {
  const cleanAssistant = options.assistantName?.trim() || "";
  const presetLabel = resolvePresetDisplayName(options.presetId, options.presets ?? []);
  return cleanAssistant ? `${cleanAssistant} · ${presetLabel}` : presetLabel;
}
