import { useEffect, useId, useRef, useState } from "react";
import type { InstalledPlugin, PluginSettingSpec } from "@/api/configTypes";
import { extractPluginSettings } from "@/api/pluginAdapter";
import {
  EmptyState,
  FieldLabel,
  TactileSwitch,
  Select,
  TextInput,
  Button,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface PluginConfigPanelProps {
  plugin: InstalledPlugin;
  onNotice: (msg: string) => void;
  onError: (msg: string) => void;
}

/**
 * 插件右侧原位配置面板（替代旧 `PluginConfigModal`）：
 * 清单声明 `settings` Schema 时自动渲染强类型控件，否则平滑回退键值编辑，零弹窗。
 */
export function PluginConfigPanel({ plugin, onNotice, onError }: PluginConfigPanelProps) {
  const client = useNodeStore((s) => s.client);
  const fieldIdPrefix = useId();
  const scope = useClientScope(client);
  const assistants = useChatStore((s) => s.assistants);
  const sessions = useChatStore((s) => s.sessions);

  const [values, setValues] = useState<Record<string, string>>({});
  const [revealedSecrets, setRevealedSecrets] = useState<Record<string, boolean>>({});
  const [newKey, setNewKey] = useState("");
  const [newVal, setNewVal] = useState("");
  const [saving, setSaving] = useState(false);

  const pluginId = plugin.manifest.id;
  const pluginIdRef = useRef(pluginId);
  pluginIdRef.current = pluginId;
  const schemaSpecs: PluginSettingSpec[] =
    plugin.parsedSettings ?? extractPluginSettings(plugin.manifest);

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("save");
    setValues({});
    setNewKey("");
    setNewVal("");
    setRevealedSecrets({});
    setSaving(false);
    const run = scope.beginChannel("load");
    if (!run) {
      return () => {
        scope.invalidateChannel("load");
        scope.invalidateChannel("save");
      };
    }
    const targetPluginId = pluginId;
    run.client
      .getPluginConfig(targetPluginId)
      .then((map) => {
        if (run.isCurrent() && pluginIdRef.current === targetPluginId) {
          setValues(map);
        }
      })
      .catch((e) => {
        if (run.isCurrent() && pluginIdRef.current === targetPluginId) {
          setValues({});
          onError(e instanceof Error ? e.message : String(e));
        }
      });
    return () => {
      scope.invalidateChannel("load");
      scope.invalidateChannel("save");
    };
  }, [client, scope, pluginId, onError]);

  async function saveKey(
    key: string,
    value: string,
    rollback?: { hadPrev: boolean; prev: string | undefined },
  ): Promise<boolean> {
    const run = scope.beginChannel("save");
    if (!run || !pluginId || !key.trim()) return false;
    const targetPluginId = pluginId;
    const trimmedKey = key.trim();
    const isStillActive = () => run.isCurrent() && pluginIdRef.current === targetPluginId;
    setSaving(true);
    try {
      await run.client.setPluginConfig(targetPluginId, trimmedKey, value);
      if (!isStillActive()) return false;
      const next = await run.client.getPluginConfig(targetPluginId);
      if (!isStillActive()) return false;
      setValues(next);
      onNotice(`已保存配置项：${trimmedKey}`);
      return true;
    } catch (e) {
      if (isStillActive()) {
        if (rollback) {
          setValues((prevMap) => {
            const restored = { ...prevMap };
            if (rollback.hadPrev && rollback.prev !== undefined) {
              restored[trimmedKey] = rollback.prev;
            } else {
              delete restored[trimmedKey];
            }
            return restored;
          });
        }
        onError(e instanceof Error ? e.message : String(e));
      }
      return false;
    } finally {
      if (isStillActive()) {
        setSaving(false);
      }
    }
  }

  const schemaKeys = new Set(schemaSpecs.map((s) => s.key));
  const extraEntries = Object.entries(values).filter(([k]) => !schemaKeys.has(k));

  return (
    <div className="flex flex-col gap-3.5">
      {schemaSpecs.length > 0 ? (
        <div className="flex flex-col gap-3">
          {schemaSpecs.map((spec) => {
            const label = spec.label?.trim() || spec.key;
            const current = values[spec.key] ?? spec.default ?? "";

            if (spec.type === "boolean") {
              const checked = current.toLowerCase() === "true";
              return (
                <div
                  key={spec.key}
                  className="flex items-center justify-between gap-3 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 px-3.5 py-2.5"
                >
                  <div className="min-w-0">
                    <div className="text-mio-base font-medium text-[var(--mio-text)]">{label}</div>
                    {spec.description && (
                      <div className="text-mio-xs text-[var(--mio-text-muted)]">
                        {spec.description}
                      </div>
                    )}
                  </div>
                  <TactileSwitch
                    checked={checked}
                    disabled={saving}
                    onChange={(v) => {
                      const rollback = {
                        hadPrev: Object.prototype.hasOwnProperty.call(values, spec.key),
                        prev: values[spec.key],
                      };
                      setValues((prev) => ({ ...prev, [spec.key]: String(v) }));
                      void saveKey(spec.key, String(v), rollback);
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
                  <Select
                    value={current}
                    disabled={saving}
                    onChange={(e) => {
                      const v = e.target.value;
                      const rollback = {
                        hadPrev: Object.prototype.hasOwnProperty.call(values, spec.key),
                        prev: values[spec.key],
                      };
                      setValues((prev) => ({ ...prev, [spec.key]: v }));
                      void saveKey(spec.key, v, rollback);
                    }}
                  >
                    <option value="">未选择</option>
                    {opts.map((o) => (
                      <option key={o.id} value={o.id}>
                        {o.label}
                      </option>
                    ))}
                  </Select>
                  {spec.description && (
                    <div className="mt-1 text-mio-xs text-[var(--mio-text-muted)]">
                      {spec.description}
                    </div>
                  )}
                </FieldLabel>
              );
            }

            const isSecret = spec.type === "secret";
            const revealed = Boolean(revealedSecrets[spec.key]);
            const inputId = `${fieldIdPrefix}-${spec.key}`;
            return (
              <FieldLabel
                key={spec.key}
                label={`${label}${spec.required ? " *" : ""}`}
                htmlFor={inputId}
              >
                <div className="flex flex-wrap items-center gap-2 sm:flex-nowrap">
                  <TextInput
                    id={inputId}
                    type={isSecret && !revealed ? "password" : "text"}
                    value={current}
                    onChange={(e) =>
                      setValues((prev) => ({ ...prev, [spec.key]: e.target.value }))
                    }
                    placeholder={spec.default || undefined}
                    mono
                    className="min-w-[140px] flex-1"
                  />
                  {isSecret && (
                    <Button
                      onClick={() =>
                        setRevealedSecrets((prev) => ({ ...prev, [spec.key]: !revealed }))
                      }
                      variant="secondary"
                    >
                      {revealed ? "隐藏" : "显示"}
                    </Button>
                  )}
                  <Button
                    disabled={saving}
                    onClick={() => void saveKey(spec.key, current)}
                    variant="secondary"
                  >
                    保存
                  </Button>
                </div>
                {spec.description && (
                  <div className="mt-1 text-mio-xs text-[var(--mio-text-muted)]">
                    {spec.description}
                  </div>
                )}
              </FieldLabel>
            );
          })}
        </div>
      ) : (
        <>
          {extraEntries.length === 0 ? (
            <EmptyState className="py-5" />
          ) : (
            <div className="flex flex-col gap-2">
              {extraEntries.map(([key, val]) => (
                <div key={key} className="flex flex-wrap items-center gap-2 sm:flex-nowrap">
                  <span className="w-full truncate font-mono text-mio-sm text-[var(--mio-text-muted)] sm:w-[128px] sm:shrink-0">
                    {key}
                  </span>
                  <TextInput
                    value={val}
                    onChange={(e) => setValues((prev) => ({ ...prev, [key]: e.target.value }))}
                    mono
                    className="min-w-[120px] flex-1"
                  />
                  <Button
                    disabled={saving}
                    onClick={() => void saveKey(key, val)}
                    variant="secondary"
                  >
                    保存
                  </Button>
                </div>
              ))}
            </div>
          )}

          <div className="grid grid-cols-1 gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3 sm:grid-cols-2">
            <FieldLabel label="新增键名">
              <TextInput
                value={newKey}
                onChange={(e) => setNewKey(e.target.value)}
                placeholder="api_key"
                mono
              />
            </FieldLabel>
            <FieldLabel label="配置值">
              <TextInput
                value={newVal}
                onChange={(e) => setNewVal(e.target.value)}
                mono
              />
            </FieldLabel>
          </div>
          <div className="flex justify-end">
            <Button
              disabled={saving || !newKey.trim()}
              onClick={async () => {
                const k = newKey.trim();
                const v = newVal;
                const ok = await saveKey(k, v);
                if (ok) {
                  setNewKey("");
                  setNewVal("");
                }
              }}
              variant="primary"
            >
              添加配置
            </Button>
          </div>
        </>
      )}
    </div>
  );
}
