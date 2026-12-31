import {
  DEFAULT_BASE_URL_BY_TYPE_GENERATED,
  PROVIDER_CATALOG_TEMPLATES,
  PROVIDER_PROTOCOL_META,
} from "@/api/generated/providerCatalog.generated";
import type { ProviderType } from "@/api/types";

export interface ProviderTemplate {
  id: string;
  label: string;
  name: string;
  type: ProviderType;
  baseUrl: string;
  path: string;
  iconName?: string;
  presetId?: string;
}

/** 单源目录驱动的快捷提供商模板（对齐 `docs/specs/provider_catalog.json` 与安卓 `ProviderTemplate.kt`）。 */
export const PROVIDER_TEMPLATES: readonly ProviderTemplate[] = PROVIDER_CATALOG_TEMPLATES.map(
  (tpl) => ({
    id: tpl.id,
    label: tpl.label,
    name: tpl.name,
    type: tpl.type,
    baseUrl: tpl.baseUrl,
    path: tpl.path,
    iconName: tpl.iconName,
    presetId: tpl.presetId,
  }),
);

export const DEFAULT_BASE_URL_BY_TYPE: Record<ProviderType, string> = {
  ...DEFAULT_BASE_URL_BY_TYPE_GENERATED,
};

/** 非协议默认方言 Preset 时返回最小声明式补丁 JSON；默认 Preset 返回空串。 */
export function initialProtocolConfigForTemplate(tpl: ProviderTemplate): string {
  const presetId = tpl.presetId?.trim();
  if (!presetId) return "";
  const defaultPreset = PROVIDER_PROTOCOL_META[tpl.type]?.defaultPresetId;
  if (presetId !== defaultPreset) {
    return JSON.stringify({ presetId });
  }
  return "";
}
