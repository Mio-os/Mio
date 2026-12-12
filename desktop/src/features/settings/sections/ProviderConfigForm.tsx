import type { Provider, ProviderType } from "@/api/types";
import { Button, FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { DEFAULT_BASE_URL_BY_TYPE, PROVIDER_TEMPLATES } from "./providerTemplates";

const PROVIDER_TYPES: ProviderType[] = ["OpenAI", "OpenAIResponses", "Google", "Claude"];

interface ProviderConfigFormProps {
  draft: Provider;
  isSavedProvider: boolean;
  busy: boolean;
  onChangeDraft: (next: Provider) => void;
  onToggleEnabled: (enabled: boolean) => void;
  onRequestDelete: () => void;
  onTest: () => void;
  onSave: () => void;
}

/** 通用提供商右侧「提供商配置」表单（6 套快捷模板 + 已保存协议只读锁 + 独立启停）。 */
export function ProviderConfigForm({
  draft,
  isSavedProvider,
  busy,
  onChangeDraft,
  onToggleEnabled,
  onRequestDelete,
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
                })
              }
              className="mio-tactile cursor-pointer rounded-full border border-[var(--mio-border)] px-2.5 py-0.5 text-[11.5px] text-[var(--mio-text-muted)]"
            >
              {tpl.label}
            </button>
          ))}
        </div>
      )}

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="名称">
          <input
            value={draft.name}
            onChange={(e) => onChangeDraft({ ...draft, name: e.target.value })}
            placeholder="提供商名称"
            className={FIELD_CLS}
          />
        </FieldLabel>
        <FieldLabel label="API 协议格式">
          <select
            value={draft.type}
            disabled={isSavedProvider}
            onChange={(e) => {
              const nextType = e.target.value as ProviderType;
              onChangeDraft({
                ...draft,
                type: nextType,
                baseUrl: DEFAULT_BASE_URL_BY_TYPE[nextType] ?? draft.baseUrl ?? "",
              });
            }}
            className={`${FIELD_CLS} disabled:opacity-60`}
          >
            {PROVIDER_TYPES.map((t) => (
              <option key={t} value={t}>
                {t}
              </option>
            ))}
          </select>
        </FieldLabel>
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
        <FieldLabel label="Base URL">
          <input
            value={draft.baseUrl ?? ""}
            onChange={(e) => onChangeDraft({ ...draft, baseUrl: e.target.value })}
            placeholder="https://api.openai.com/v1"
            className={`${FIELD_CLS} font-mono`}
          />
        </FieldLabel>
        <FieldLabel label="自定义路径（可选）">
          <input
            value={draft.path ?? ""}
            onChange={(e) => onChangeDraft({ ...draft, path: e.target.value })}
            placeholder="/chat/completions"
            className={`${FIELD_CLS} font-mono`}
          />
        </FieldLabel>
      </div>

      <FieldLabel label="API Key">
        <input
          type="password"
          value={draft.apiKey ?? ""}
          onChange={(e) => onChangeDraft({ ...draft, apiKey: e.target.value })}
          placeholder="sk-..."
          className={`${FIELD_CLS} font-mono`}
        />
      </FieldLabel>

      <div className="flex flex-col gap-2.5 pt-0.5">
        <div className="flex items-center justify-between">
          <span className="text-[12.5px] text-[var(--mio-text)]">启用该提供商</span>
          <TactileSwitch
            checked={draft.enabled}
            onChange={onToggleEnabled}
            label="启用提供商"
          />
        </div>
        <div className="flex items-center justify-between">
          <span className="text-[12.5px] text-[var(--mio-text)]">历史轮思考内容回传</span>
          <TactileSwitch
            checked={draft.thinkingPassback ?? true}
            onChange={(v) => onChangeDraft({ ...draft, thinkingPassback: v })}
            label="思考回传"
          />
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 pt-2">
        <div>
          {isSavedProvider && (
            <Button variant="danger" disabled={busy} onClick={onRequestDelete}>
              <AppIcons.Delete className="h-3.5 w-3.5" />
              <span>删除提供商</span>
            </Button>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button type="button" disabled={busy} onClick={onTest} className={GHOST_BTN_CLS}>
            测试连通
          </button>
          <button type="button" disabled={busy} onClick={onSave} className={PRIMARY_BTN_CLS}>
            保存配置
          </button>
        </div>
      </div>
    </div>
  );
}
