import { useEffect, useState } from "react";
import type { InstalledPlugin, PluginSettingSpec } from "@/api/configTypes";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface PluginConfigModalProps {
  plugin: InstalledPlugin | null;
  onClose: () => void;
  onNotice: (msg: string) => void;
  onError: (msg: string) => void;
}

/**
 * 插件配置弹窗（对齐安卓 `PluginSettingsSection.kt`）：
 * - 清单声明了 `settings` Schema 时自动渲染 TEXT / SECRET / BOOLEAN / SELECT / ASSISTANT / SESSION 强类型表单；
 * - 未声明 `settings` 的旧插件优雅回退自定义键值编辑器。
 */
export function PluginConfigModal({
  plugin,
  onClose,
  onNotice,
  onError,
}: PluginConfigModalProps) {
  const client = useNodeStore((s) => s.client);
  const assistants = useChatStore((s) => s.assistants);
  const sessions = useChatStore((s) => s.sessions);

  const [values, setValues] = useState<Record<string, string>>({});
  const [revealedSecrets, setRevealedSecrets] = useState<Record<string, boolean>>({});
  const [newKey, setNewKey] = useState("");
  const [newVal, setNewVal] = useState("");
  const [saving, setSaving] = useState(false);

  const pluginId = plugin?.manifest.id ?? "";
  const schemaSpecs: PluginSettingSpec[] = plugin?.manifest.settings ?? [];

  useEffect(() => {
    if (!plugin || !client) return;
    let cancelled = false;
    setNewKey("");
    setNewVal("");
    setRevealedSecrets({});
    client
      .getPluginConfig(plugin.manifest.id)
      .then((map) => {
        if (!cancelled) setValues(map);
      })
      .catch((e) => {
        if (!cancelled) {
          setValues({});
          onError(e instanceof Error ? e.message : String(e));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client, plugin, onError]);

  async function saveKey(key: string, value: string) {
    if (!client || !pluginId || !key.trim()) return;
    setSaving(true);
    try {
      await client.setPluginConfig(pluginId, key.trim(), value);
      const next = await client.getPluginConfig(pluginId);
      setValues(next);
      onNotice(`已保存配置项：${key.trim()}`);
    } catch (e) {
      onError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  const schemaKeys = new Set(schemaSpecs.map((s) => s.key));
  const extraEntries = Object.entries(values).filter(([k]) => !schemaKeys.has(k));

  return (
    <ModalDialog open={Boolean(plugin)} onClose={onClose} maxWidthClass="max-w-[520px]">
      {plugin && (
        <>
          <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
              配置：{plugin.manifest.name || plugin.manifest.id}
            </span>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>

          <div className="mio-scroll-reserved flex max-h-[70vh] flex-col gap-4 py-4 pl-5 pr-[14px]">
            {schemaSpecs.length > 0 && (
              <div className="flex flex-col gap-3">
                {schemaSpecs.map((spec) => {
                  const label = spec.label?.trim() || spec.key;
                  const current = values[spec.key] ?? spec.default ?? "";

                  if (spec.type === "boolean") {
                    const checked = current.toLowerCase() === "true";
                    return (
                      <div
                        key={spec.key}
                        className="flex items-center justify-between gap-3 rounded-[12px] border border-[var(--mio-border)]/70 px-3.5 py-2.5"
                      >
                        <div className="min-w-0">
                          <div className="text-[13px] font-medium text-[var(--mio-text)]">{label}</div>
                          {spec.description && (
                            <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                              {spec.description}
                            </div>
                          )}
                        </div>
                        <TactileSwitch
                          checked={checked}
                          disabled={saving}
                          onChange={(v) => {
                            setValues((prev) => ({ ...prev, [spec.key]: String(v) }));
                            void saveKey(spec.key, String(v));
                          }}
                          label={label}
                        />
                      </div>
                    );
                  }

                  if (spec.type === "select" || spec.type === "assistant" || spec.type === "session") {
                    const opts =
                      spec.type === "select"
                        ? (spec.options ?? []).map((o) => ({ id: o, label: o }))
                        : spec.type === "assistant"
                          ? assistants.map((a) => ({ id: a.id, label: a.name || a.id }))
                          : sessions
                              .filter((s) => s.sessionType !== "SUBAGENT")
                              .map((s) => ({ id: s.id, label: s.title || s.id }));
                    return (
                      <FieldLabel key={spec.key} label={`${label}${spec.required ? " *" : ""}`}>
                        <select
                          value={current}
                          disabled={saving}
                          onChange={(e) => {
                            const v = e.target.value;
                            setValues((prev) => ({ ...prev, [spec.key]: v }));
                            void saveKey(spec.key, v);
                          }}
                          className={FIELD_CLS}
                        >
                          <option value="">未选择</option>
                          {opts.map((o) => (
                            <option key={o.id} value={o.id}>
                              {o.label}
                            </option>
                          ))}
                        </select>
                        {spec.description && (
                          <div className="mt-1 text-[11px] text-[var(--mio-text-muted)]">
                            {spec.description}
                          </div>
                        )}
                      </FieldLabel>
                    );
                  }

                  const isSecret = spec.type === "secret";
                  const revealed = Boolean(revealedSecrets[spec.key]);
                  return (
                    <FieldLabel key={spec.key} label={`${label}${spec.required ? " *" : ""}`}>
                      <div className="flex items-center gap-2">
                        <input
                          type={isSecret && !revealed ? "password" : "text"}
                          value={current}
                          onChange={(e) =>
                            setValues((prev) => ({ ...prev, [spec.key]: e.target.value }))
                          }
                          placeholder={spec.default || undefined}
                          className={`${FIELD_CLS} font-mono`}
                        />
                        {isSecret && (
                          <button
                            type="button"
                            onClick={() =>
                              setRevealedSecrets((prev) => ({ ...prev, [spec.key]: !revealed }))
                            }
                            className={GHOST_BTN_CLS}
                          >
                            {revealed ? "隐藏" : "显示"}
                          </button>
                        )}
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => void saveKey(spec.key, current)}
                          className={GHOST_BTN_CLS}
                        >
                          保存
                        </button>
                      </div>
                      {spec.description && (
                        <div className="mt-1 text-[11px] text-[var(--mio-text-muted)]">
                          {spec.description}
                        </div>
                      )}
                    </FieldLabel>
                  );
                })}
              </div>
            )}

            {schemaSpecs.length === 0 && (
              <>
                {extraEntries.length === 0 ? (
                  <EmptyState className="py-4" />
                ) : (
                  <div className="flex max-h-[220px] flex-col gap-2 overflow-y-auto">
                    {extraEntries.map(([key, val]) => (
                      <div key={key} className="flex items-center gap-2">
                        <span className="w-[120px] shrink-0 truncate font-mono text-[12px] text-[var(--mio-text-muted)]">
                          {key}
                        </span>
                        <input
                          value={val}
                          onChange={(e) =>
                            setValues((prev) => ({ ...prev, [key]: e.target.value }))
                          }
                          className={`${FIELD_CLS} font-mono`}
                        />
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => void saveKey(key, val)}
                          className={GHOST_BTN_CLS}
                        >
                          保存
                        </button>
                      </div>
                    ))}
                  </div>
                )}

                <div className="h-px bg-[var(--mio-border)]/70" />
                <div className="grid grid-cols-2 gap-2">
                  <FieldLabel label="新增键名">
                    <input
                      value={newKey}
                      onChange={(e) => setNewKey(e.target.value)}
                      placeholder="api_key"
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                  <FieldLabel label="配置值">
                    <input
                      value={newVal}
                      onChange={(e) => setNewVal(e.target.value)}
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                </div>
                <div className="flex justify-end gap-2">
                  <button type="button" onClick={onClose} className={GHOST_BTN_CLS}>
                    关闭
                  </button>
                  <button
                    type="button"
                    disabled={saving || !newKey.trim()}
                    onClick={() => {
                      const k = newKey.trim();
                      const v = newVal;
                      setNewKey("");
                      setNewVal("");
                      void saveKey(k, v);
                    }}
                    className={PRIMARY_BTN_CLS}
                  >
                    添加配置
                  </button>
                </div>
              </>
            )}

            {schemaSpecs.length > 0 && (
              <div className="flex justify-end pt-1">
                <button type="button" onClick={onClose} className={GHOST_BTN_CLS}>
                  完成
                </button>
              </div>
            )}
          </div>
        </>
      )}
    </ModalDialog>
  );
}
