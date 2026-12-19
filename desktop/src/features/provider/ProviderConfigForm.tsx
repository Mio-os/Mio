import {
  DEFAULT_PATH_BY_TYPE_GENERATED,
  PROVIDER_PROTOCOL_ORDER,
  PROVIDER_TYPE_LABELS_GENERATED,
} from "@/api/generated/providerCatalog.generated";
import type { Provider, ProviderType } from "@/api/types";
import {
  AppIcons,
  Button,
  FieldLabel,
  Select,
  TactileSwitch,
  TextInput,
} from "@/designsystem";
import { DialectProfileEditor } from "./DialectProfileEditor";
import {
  DEFAULT_BASE_URL_BY_TYPE,
  initialProtocolConfigForTemplate,
  PROVIDER_TEMPLATES,
} from "./providerTemplates";

const PROVIDER_TYPES: readonly ProviderType[] = PROVIDER_PROTOCOL_ORDER;

export const PROVIDER_TYPE_LABELS: Record<ProviderType, string> = {
  ...PROVIDER_TYPE_LABELS_GENERATED,
};

interface ProviderConfigFormProps {
  draft: Provider;
  isSavedProvider: boolean;
  busy: boolean;
  onChangeDraft: (next: Provider) => void;
  onToggleEnabled: (enabled: boolean) => void;
  onRequestDelete: () => void;
  onCancel?: () => void;
  onTest: () => void;
  onSave: () => void;
}

/** 通用提供商右侧「提供商配置」表单（单源目录快捷模板 + 已保存协议只读锁 + 独立启停）。 */
export function ProviderConfigForm({
  draft,
  isSavedProvider,
  busy,
  onChangeDraft,
  onToggleEnabled,
  onRequestDelete,
  onCancel,
  onTest,
  onSave,
}: ProviderConfigFormProps) {
  return (
    <div className="flex flex-col gap-3.5">
      {!isSavedProvider && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-[11.5px] text-[var(--mio-text-muted)]">快捷模板：</span>
          {PROVIDER_TEMPLATES.map((tpl) => (
            <button
              key={tpl.id}
              type="button"
              onClick={() =>
                onChangeDraft({
                  ...draft,
                  name: tpl.name,
                  type: tpl.type,
                  baseUrl: tpl.baseUrl,
                  path: tpl.path,
                  protocolConfig: initialProtocolConfigForTemplate(tpl),
                })
              }
              className="mio-tactile mio-pressable cursor-pointer rounded-[8px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-2.5 py-1 text-[11.5px] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            >
              {tpl.label}
            </button>
          ))}
        </div>
      )}

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="名称">
          <TextInput
            value={draft.name}
            onChange={(e) => onChangeDraft({ ...draft, name: e.target.value })}
            placeholder="提供商名称"
          />
        </FieldLabel>
        <FieldLabel label="API 协议格式">
          <Select
            value={draft.type}
            disabled={isSavedProvider}
            onChange={(e) => {
              const nextType = e.target.value as ProviderType;
              onChangeDraft({
                ...draft,
                type: nextType,
                baseUrl: DEFAULT_BASE_URL_BY_TYPE[nextType] ?? draft.baseUrl ?? "",
                protocolConfig: "",
              });
            }}
            className="disabled:opacity-60"
          >
            {PROVIDER_TYPES.map((t) => (
              <option key={t} value={t}>
                {PROVIDER_TYPE_LABELS[t]}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
        <FieldLabel label="Base URL">
          <TextInput
            value={draft.baseUrl ?? ""}
            onChange={(e) => onChangeDraft({ ...draft, baseUrl: e.target.value })}
            placeholder={DEFAULT_BASE_URL_BY_TYPE[draft.type] ?? DEFAULT_BASE_URL_BY_TYPE.OpenAI}
            mono
          />
        </FieldLabel>
        <FieldLabel label="自定义路径（可选）">
          <TextInput
            value={draft.path ?? ""}
            onChange={(e) => onChangeDraft({ ...draft, path: e.target.value })}
            placeholder={
              DEFAULT_PATH_BY_TYPE_GENERATED[draft.type] ?? DEFAULT_PATH_BY_TYPE_GENERATED.OpenAI
            }
            mono
          />
        </FieldLabel>
      </div>

      <FieldLabel label="API Key">
        <TextInput
          type="password"
          value={draft.apiKey ?? ""}
          onChange={(e) => onChangeDraft({ ...draft, apiKey: e.target.value })}
          placeholder="sk-..."
          mono
        />
      </FieldLabel>

      <div className="divide-y divide-[var(--mio-hairline)] rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5">
        <div className="flex items-center justify-between py-2.5">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">启用该提供商</span>
          <TactileSwitch
            checked={draft.enabled}
            onChange={onToggleEnabled}
            label="启用提供商"
          />
        </div>
        <div className="flex items-center justify-between py-2.5">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">历史轮思考内容回传</span>
          <TactileSwitch
            checked={draft.thinkingPassback ?? true}
            onChange={(v) => onChangeDraft({ ...draft, thinkingPassback: v })}
            label="思考回传"
          />
        </div>
      </div>

      <DialectProfileEditor
        protocol={draft.type}
        value={draft.protocolConfig ?? ""}
        onChange={(protocolConfig) => onChangeDraft({ ...draft, protocolConfig })}
      />

      <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-hairline)] pt-3">
        <div>
          {isSavedProvider && (
            <Button variant="danger" disabled={busy} onClick={onRequestDelete}>
              <AppIcons.Delete className="h-3.5 w-3.5" />
              <span>删除提供商</span>
            </Button>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {!isSavedProvider && onCancel && (
            <Button disabled={busy} onClick={onCancel} variant="secondary">
              取消
            </Button>
          )}
          <Button disabled={busy} onClick={onTest} variant="secondary">
            测试连通
          </Button>
          <Button disabled={busy || !draft.name.trim()} onClick={onSave} variant="primary">
            保存配置
          </Button>
        </div>
      </div>
    </div>
  );
}
