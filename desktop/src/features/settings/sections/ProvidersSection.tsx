import { useEffect, useMemo, useRef, useState } from "react";
import type { ModelInfo, ModelType, Provider, ProviderType } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { ModelEditorPanel } from "./ModelEditorPanel";
import { ProviderModelsTab } from "./ProviderModelsTab";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";
import { GENERAL_MODEL_TYPES } from "./providerModelHelpers";

const PROVIDER_TYPES: ProviderType[] = ["OpenAI", "OpenAIResponses", "Google", "Claude"];

type DetailTab = "config" | "models";
const DETAIL_TABS: readonly SegmentedOption<DetailTab>[] = [
  { value: "config", label: "提供商配置" },
  { value: "models", label: "模型列表" },
];

interface ProvidersSectionProps {
  createSignal: number;
}

/**
 * 提供商分栏 1：通用模型提供商（内容区内左右两栏：左侧提供商列表 + 右侧「提供商配置 / 模型列表」与模型完整编辑）。
 */
export function ProvidersSection({ createSignal }: ProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [providers, setProviders] = useState<Provider[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<Provider | null>(null);
  const [detailTab, setDetailTab] = useState<DetailTab>("config");
  const [editingModel, setEditingModel] = useState<ModelInfo | null>(null);
  const [remoteModels, setRemoteModels] = useState<ModelInfo[]>([]);
  const [pickerOpen, setPickerOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload(preferProviderId?: string | null) {
    if (!client) return;
    const [pList, mList] = await Promise.all([client.listProviders(), client.listModels()]);
    const generalOnly = pList.filter((p) => p.kind !== "VOICE");
    setProviders(generalOnly);
    setModels(mList);
    useChatStore.setState({ providers: pList, models: mList });

    const nextId = preferProviderId ?? selectedId;
    const matched = generalOnly.find((p) => p.id === nextId) ?? generalOnly[0] ?? null;
    if (matched) {
      setSelectedId(matched.id);
      setDraft({ ...matched });
    } else if (!draft) {
      setSelectedId(null);
    }

    const chatState = useChatStore.getState();
    const curValid = chatState.selectedModelId && mList.some((m) => m.id === chatState.selectedModelId);
    if (!curValid) {
      const firstChat = mList.find((m) => m.type === "CHAT") ?? mList[0];
      if (firstChat) void chatState.selectModel(client, firstChat.id);
    }
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      const fresh: Provider = {
        id: `prov-${Date.now()}`,
        name: "",
        type: "OpenAI",
        baseUrl: "https://api.openai.com/v1",
        apiKey: "",
        path: "",
        enabled: true,
        kind: "MODEL",
        thinkingPassback: true,
      };
      setSelectedId(fresh.id);
      setDraft(fresh);
      setDetailTab("config");
      setEditingModel(null);
      setRemoteModels([]);
      setPickerOpen(false);
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  const draftModels = useMemo(
    () => (draft ? models.filter((m) => m.providerId === draft.id) : []),
    [draft, models],
  );

  const addedWireMap = useMemo(() => {
    const map = new Map<string, ModelInfo>();
    for (const m of draftModels) map.set(m.wireId, m);
    return map;
  }, [draftModels]);

  if (!client) return <DisconnectedCard />;

  function selectProvider(p: Provider) {
    setSelectedId(p.id);
    setDraft({ ...p });
    setEditingModel(null);
    setRemoteModels([]);
    setPickerOpen(false);
    setNotice(null);
    setError(null);
  }

  async function ensureProviderSaved(current: Provider): Promise<Provider> {
    if (!client) return current;
    if (providers.some((p) => p.id === current.id)) return current;
    const saved = await client.upsertProvider({
      ...current,
      name: current.name.trim() || current.type,
      kind: "MODEL",
    });
    setDraft(saved);
    setSelectedId(saved.id);
    return saved;
  }

  async function handleSaveProvider() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const saved = await client.upsertProvider({
        ...draft,
        name: draft.name.trim() || draft.type,
        kind: "MODEL",
      });
      setDraft(saved);
      await reload(saved.id);
      setNotice("提供商配置已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteProvider(id: string) {
    if (!client) return;
    await client.deleteProvider(id);
    if (selectedId === id) {
      setDraft(null);
      setEditingModel(null);
    }
    await reload(selectedId === id ? null : selectedId);
  }

  async function handleTest() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const modelId = draftModels[0]?.wireId ?? "";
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
    setNotice(null);
    try {
      const raw = await client.fetchRemoteModels(draft, true);
      const valid = raw.filter((rm) => typeof rm.wireId === "string" && rm.wireId.trim().length > 0);
      setRemoteModels(valid);
      setPickerOpen(true);
      setNotice(`已获取 ${valid.length} 个远端模型`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleAddModel(wireId: string, name: string, type: ModelType) {
    if (!client || !draft || !wireId.trim()) return;
    setBusy(true);
    setError(null);
    try {
      const savedProv = await ensureProviderSaved(draft);
      await client.upsertModel({
        id: `m-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        wireId: wireId.trim(),
        name: (name || wireId).trim(),
        providerId: savedProv.id,
        providerName: savedProv.name,
        type,
        inputModalities: ["TEXT"],
        outputModalities: ["TEXT"],
      });
      await reload(savedProv.id);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleToggleRemoteModel(rm: ModelInfo) {
    if (!client || !draft) return;
    const existing = addedWireMap.get(rm.wireId);
    if (existing) {
      setBusy(true);
      try {
        await client.deleteModel(existing.id);
        if (editingModel?.id === existing.id) setEditingModel(null);
        await reload(draft.id);
      } catch (e) {
        setError(e instanceof Error ? e.message : String(e));
      } finally {
        setBusy(false);
      }
      return;
    }
    const resolvedType: ModelType = GENERAL_MODEL_TYPES.includes(rm.type as ModelType)
      ? (rm.type as ModelType)
      : "CHAT";
    await handleAddModel(rm.wireId, rm.name || rm.wireId, resolvedType);
  }

  async function handleSaveModel(next: ModelInfo) {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const savedProv = await ensureProviderSaved(draft);
      await client.upsertModel({
        ...next,
        providerId: savedProv.id,
        providerName: savedProv.name,
      });
      setEditingModel(null);
      await reload(savedProv.id);
      setNotice(`已保存模型「${next.name || next.wireId}」`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-[248px_minmax(0,1fr)]">
        <EntityCard className="flex flex-col gap-2">
          <div className="px-1 text-[12.5px] font-semibold text-[var(--mio-text-muted)]">
            提供商列表（{providers.length}）
          </div>
          {providers.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {providers.map((p) => {
                const active = draft?.id === p.id;
                const count = models.filter((m) => m.providerId === p.id).length;
                return (
                  <div
                    key={p.id}
                    onClick={() => selectProvider(p)}
                    className={`mio-tactile flex cursor-pointer items-center justify-between gap-2 rounded-[12px] border px-3 py-2.5 ${
                      active
                        ? "border-[var(--mio-accent)]/55 bg-[var(--mio-accent-soft)]/50"
                        : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30"
                    }`}
                  >
                    <div className="flex min-w-0 items-center gap-2.5">
                      <AppIcons.Model
                        className={`h-4 w-4 shrink-0 ${
                          active ? "text-[var(--mio-accent)]" : "text-[var(--mio-text-muted)]"
                        }`}
                      />
                      <div className="min-w-0">
                        <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {p.name || p.id}
                        </div>
                        <div className="truncate text-[11px] text-[var(--mio-text-muted)]">
                          {p.type} · {count} 个模型
                        </div>
                      </div>
                    </div>
                    <div
                      className="flex shrink-0 items-center gap-1"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <TactileSwitch
                        checked={p.enabled}
                        onChange={(enabled) =>
                          void client.upsertProvider({ ...p, enabled }).then(() => reload(draft?.id))
                        }
                        label={p.name || p.id}
                      />
                      <IconButton
                        label="删除提供商"
                        size="sm"
                        danger
                        onClick={() => void handleDeleteProvider(p.id)}
                      >
                        <AppIcons.Delete className="h-3.5 w-3.5" />
                      </IconButton>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </EntityCard>

        <EntityCard className="flex min-w-0 flex-col gap-4">
          {!draft ? (
            <EmptyState className="py-12" />
          ) : editingModel ? (
            <ModelEditorPanel
              provider={draft}
              model={editingModel}
              busy={busy}
              onBack={() => setEditingModel(null)}
              onSave={handleSaveModel}
            />
          ) : (
            <>
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--mio-border)]/65 pb-3">
                <div className="min-w-0">
                  <div className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
                    {draft.name.trim() || "新建提供商"}
                  </div>
                  <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {draft.baseUrl || "默认地址"}
                  </div>
                </div>
                <SegmentedPill
                  value={detailTab}
                  options={DETAIL_TABS}
                  onChange={(t) => {
                    setDetailTab(t);
                    setEditingModel(null);
                  }}
                  size="sm"
                />
              </div>

              {detailTab === "config" ? (
                <div className="flex flex-col gap-3.5">
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <FieldLabel label="名称">
                      <input
                        value={draft.name}
                        onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                        placeholder="提供商名称"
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

                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                    <FieldLabel label="Base URL">
                      <input
                        value={draft.baseUrl ?? ""}
                        onChange={(e) => setDraft({ ...draft, baseUrl: e.target.value })}
                        placeholder="https://api.openai.com/v1"
                        className={`${FIELD_CLS} font-mono`}
                      />
                    </FieldLabel>
                    <FieldLabel label="自定义路径（可选）">
                      <input
                        value={draft.path ?? ""}
                        onChange={(e) => setDraft({ ...draft, path: e.target.value })}
                        placeholder="/chat/completions"
                        className={`${FIELD_CLS} font-mono`}
                      />
                    </FieldLabel>
                  </div>

                  <FieldLabel label="API Key">
                    <input
                      type="password"
                      value={draft.apiKey ?? ""}
                      onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                      placeholder="sk-..."
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>

                  <div className="flex items-center justify-between pt-0.5">
                    <span className="text-[12.5px] text-[var(--mio-text)]">历史轮思考内容回传</span>
                    <TactileSwitch
                      checked={draft.thinkingPassback ?? true}
                      onChange={(v) => setDraft({ ...draft, thinkingPassback: v })}
                      label="思考回传"
                    />
                  </div>

                  <div className="flex flex-wrap justify-end gap-2 pt-1">
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => void handleTest()}
                      className={GHOST_BTN_CLS}
                    >
                      测试连通
                    </button>
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => void handleSaveProvider()}
                      className={PRIMARY_BTN_CLS}
                    >
                      保存配置
                    </button>
                  </div>
                </div>
              ) : (
                <ProviderModelsTab
                  models={draftModels}
                  remoteModels={remoteModels}
                  pickerOpen={pickerOpen}
                  busy={busy}
                  onClosePicker={() => setPickerOpen(false)}
                  onFetchRemote={() => void handleFetchRemote()}
                  onToggleRemote={(rm) => void handleToggleRemoteModel(rm)}
                  onAddModel={handleAddModel}
                  onEditModel={setEditingModel}
                  onDeleteModel={(id) => void client.deleteModel(id).then(() => reload(draft.id))}
                />
              )}
            </>
          )}
        </EntityCard>
      </div>
    </div>
  );
}
