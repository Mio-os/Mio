import { useEffect, useState } from "react";
import type { RemoteModelEntry } from "@/api/configTypes";
import type { ModelInfo, ModelType, Provider, ProviderType } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

const PROVIDER_TYPES: ProviderType[] = ["OpenAI", "OpenAIResponses", "Google", "Claude"];
const MODEL_TYPES: ModelType[] = ["CHAT", "EMBEDDING", "IMAGE", "RERANK", "TTS", "ASR"];

/**
 * 设置分区：提供商与模型（直连总插座 `/api/v1/providers` & `/api/v1/models`）。
 */
export function ProvidersSection() {
  const client = useNodeStore((s) => s.client);
  const [providers, setProviders] = useState<Provider[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<Provider | null>(null);
  const [remoteModels, setRemoteModels] = useState<RemoteModelEntry[]>([]);
  const [newWireId, setNewWireId] = useState("");
  const [newModelName, setNewModelName] = useState("");
  const [newModelType, setNewModelType] = useState<ModelType>("CHAT");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload(keepId?: string | null) {
    if (!client) return;
    const [pList, mList] = await Promise.all([client.listProviders(), client.listModels()]);
    setProviders(pList);
    setModels(mList);
    useChatStore.setState({ providers: pList, models: mList });
    const target = pList.find((p) => p.id === (keepId ?? selectedId)) ?? pList[0] ?? null;
    setSelectedId(target?.id ?? null);
    setDraft(target ? { ...target } : null);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  const providerModels = models.filter((m) => m.providerId === draft?.id);

  function handleCreateProvider() {
    const id = `prov-${Date.now()}`;
    const created: Provider = {
      id,
      name: "新提供商",
      type: "OpenAI",
      baseUrl: "https://api.openai.com/v1",
      apiKey: "",
      path: "",
      enabled: true,
      kind: "MODEL",
      thinkingPassback: true,
    };
    setSelectedId(id);
    setDraft(created);
    setRemoteModels([]);
  }

  async function handleSaveProvider() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.upsertProvider(draft);
      await reload(draft.id);
      setNotice("提供商已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteProvider(id: string) {
    if (!client) return;
    setBusy(true);
    try {
      await client.deleteProvider(id);
      setRemoteModels([]);
      await reload(null);
      setNotice("已删除提供商");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleTest() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const modelId = providerModels[0]?.wireId ?? "";
      const res = await client.testProviderConnection(draft, modelId);
      if (res.ok) setNotice(res.text || "连通测试成功");
      else setError(res.error || "连通测试失败");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleFetchRemote() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    try {
      const list = await client.fetchRemoteModels(draft, true);
      setRemoteModels(list);
      setNotice(`已拉取 ${list.length} 个远端模型`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleAddModel(wireId: string, name?: string, type: ModelType = newModelType) {
    if (!client || !draft || !wireId.trim()) return;
    setBusy(true);
    setError(null);
    try {
      const m: ModelInfo = {
        id: `m-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        wireId: wireId.trim(),
        name: (name || wireId).trim(),
        providerId: draft.id,
        providerName: draft.name,
        type,
      };
      await client.upsertModel(m);
      setNewWireId("");
      setNewModelName("");
      await reload(draft.id);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteModel(id: string) {
    if (!client || !draft) return;
    await client.deleteModel(id);
    await reload(draft.id);
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[220px_1fr]">
        <EntityCard padding="sm" className="flex flex-col gap-2">
          <div className="flex items-center justify-between px-1">
            <span className="text-[12.5px] font-semibold text-[var(--mio-text)]">提供商</span>
            <button
              type="button"
              onClick={handleCreateProvider}
              className="mio-tactile inline-flex h-7 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)] px-2.5 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]"
            >
              <AppIcons.NewChat className="h-3.5 w-3.5" />
              <span>新增</span>
            </button>
          </div>
          {providers.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            <div className="flex flex-col gap-1">
              {providers.map((p) => {
                const active = p.id === selectedId;
                return (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => {
                      setSelectedId(p.id);
                      setDraft({ ...p });
                      setRemoteModels([]);
                    }}
                    className={`flex cursor-pointer items-center justify-between gap-2 rounded-[10px] px-2.5 py-2 text-left text-[12.5px] transition-colors ${
                      active
                        ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                        : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                    }`}
                  >
                    <span className="truncate">{p.name || p.id}</span>
                    <span className="shrink-0 text-[10.5px] opacity-70">{p.type}</span>
                  </button>
                );
              })}
            </div>
          )}
        </EntityCard>

        {draft ? (
          <div className="flex flex-col gap-4">
            <EntityCard className="flex flex-col gap-3">
              <div className="flex items-center justify-between">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">连接配置</span>
                <div className="flex items-center gap-2">
                  <TactileSwitch
                    checked={draft.enabled}
                    onChange={(v) => setDraft({ ...draft, enabled: v })}
                    label="启用提供商"
                  />
                  {providers.some((p) => p.id === draft.id) && (
                    <IconButton
                      label="删除提供商"
                      size="sm"
                      danger
                      onClick={() => void handleDeleteProvider(draft.id)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  )}
                </div>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <input
                    value={draft.name}
                    onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="API 协议格式">
                  <select
                    value={draft.type}
                    onChange={(e) => setDraft({ ...draft, type: e.target.value })}
                    className={FIELD_CLS}
                  >
                    {PROVIDER_TYPES.map((t) => (
                      <option key={t} value={t}>
                        {t}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              </div>

              <FieldLabel label="Base URL">
                <input
                  value={draft.baseUrl ?? ""}
                  onChange={(e) => setDraft({ ...draft, baseUrl: e.target.value })}
                  placeholder="https://api.openai.com/v1"
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>

              <FieldLabel label="API Key">
                <input
                  type="password"
                  value={draft.apiKey ?? ""}
                  onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                  placeholder="sk-..."
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>

              <div className="flex items-center justify-between">
                <span className="text-[12.5px] text-[var(--mio-text)]">历史轮思考内容回传</span>
                <TactileSwitch
                  checked={draft.thinkingPassback ?? true}
                  onChange={(v) => setDraft({ ...draft, thinkingPassback: v })}
                  label="思考回传"
                />
              </div>

              <div className="flex flex-wrap justify-end gap-2 pt-1">
                <button type="button" disabled={busy} onClick={() => void handleTest()} className={GHOST_BTN_CLS}>
                  测试连通
                </button>
                <button type="button" disabled={busy} onClick={() => void handleFetchRemote()} className={GHOST_BTN_CLS}>
                  拉取远端模型
                </button>
                <button type="button" disabled={busy} onClick={() => void handleSaveProvider()} className={PRIMARY_BTN_CLS}>
                  保存提供商
                </button>
              </div>
            </EntityCard>

            <EntityCard className="flex flex-col gap-3">
              <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                模型列表（{providerModels.length}）
              </div>
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-[1fr_1fr_110px_auto]">
                <input
                  value={newWireId}
                  onChange={(e) => setNewWireId(e.target.value)}
                  placeholder="模型 ID（wireId）"
                  className={`${FIELD_CLS} font-mono`}
                />
                <input
                  value={newModelName}
                  onChange={(e) => setNewModelName(e.target.value)}
                  placeholder="显示名（可选）"
                  className={FIELD_CLS}
                />
                <select
                  value={newModelType}
                  onChange={(e) => setNewModelType(e.target.value as ModelType)}
                  className={FIELD_CLS}
                >
                  {MODEL_TYPES.map((t) => (
                    <option key={t} value={t}>
                      {t}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  disabled={busy || !newWireId.trim()}
                  onClick={() => void handleAddModel(newWireId, newModelName)}
                  className={PRIMARY_BTN_CLS}
                >
                  添加
                </button>
              </div>

              {remoteModels.length > 0 && (
                <div className="flex flex-wrap gap-1.5 rounded-[11px] bg-[var(--mio-surface-container)]/60 p-2.5">
                  {remoteModels.slice(0, 16).map((rm) => (
                    <button
                      key={rm.id}
                      type="button"
                      onClick={() => void handleAddModel(rm.id, rm.name || rm.id, "CHAT")}
                      className="mio-tactile cursor-pointer rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1 font-mono text-[11px] text-[var(--mio-text)] hover:border-[var(--mio-accent)]"
                    >
                      + {rm.id}
                    </button>
                  ))}
                </div>
              )}

              {providerModels.length === 0 ? (
                <EmptyState className="py-4" />
              ) : (
                <div className="divide-y divide-[var(--mio-border)]/60">
                  {providerModels.map((m) => (
                    <div key={m.id} className="flex items-center justify-between gap-2 py-2 text-[12.5px]">
                      <div className="min-w-0">
                        <span className="font-medium text-[var(--mio-text)]">{m.name || m.wireId}</span>
                        <span className="ml-2 font-mono text-[11px] text-[var(--mio-text-muted)]">
                          {m.wireId}
                        </span>
                      </div>
                      <div className="flex shrink-0 items-center gap-2">
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                          {m.type}
                        </span>
                        <IconButton label="删除模型" size="sm" danger onClick={() => void handleDeleteModel(m.id)}>
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </EntityCard>
          </div>
        ) : (
          <EntityCard className="flex items-center justify-center py-12">
            <EmptyState />
          </EntityCard>
        )}
      </div>
    </div>
  );
}
