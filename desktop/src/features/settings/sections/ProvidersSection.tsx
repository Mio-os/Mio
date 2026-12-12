import { useEffect, useMemo, useRef, useState } from "react";
import type { ModelInfo, ModelType, Provider, ProviderType } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { ModelEditorPanel } from "./ModelEditorPanel";
import { ProviderModelsTab } from "./ProviderModelsTab";
import { Button, ConfirmDialog, FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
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
 * 提供商分栏 1：通用模型提供商。
 * 左侧仅纯净展示提供商（统一走 `EntityIcon` 品牌/首字派发）；启停开关、配置、删除与模型列表全部收口在右侧详情区。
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
  const [confirmDeleteOpen, setConfirmDeleteOpen] = useState(false);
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

  const isSavedProvider = Boolean(draft && providers.some((p) => p.id === draft.id));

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

  async function handleToggleEnabled(enabled: boolean) {
    if (!draft) return;
    const next = { ...draft, enabled };
    setDraft(next);
    if (!client || !isSavedProvider) return;
    try {
      await client.upsertProvider(next);
      await reload(next.id);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleDeleteProvider(id: string) {
    if (!client) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.deleteProvider(id);
      setDraft(null);
      setEditingModel(null);
      await reload(null);
      setNotice("提供商已删除");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleMoveProvider(delta: -1 | 1) {
    if (!client || !draft) return;
    const idx = providers.findIndex((p) => p.id === draft.id);
    const nextIdx = idx + delta;
    if (idx < 0 || nextIdx < 0 || nextIdx >= providers.length) return;
    const next = [...providers];
    const [picked] = next.splice(idx, 1);
    next.splice(nextIdx, 0, picked);
    setProviders(next);
    try {
      await client.reorderProviders(next.map((p) => p.id));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      await reload(draft.id);
    }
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

      <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-[224px_minmax(0,1fr)]">
        {/* 左侧纯提供商列表：按实际内容高度自然贴顶，绝不随右侧拉长 */}
        <CardGroup
          title={`提供商（${providers.length}）`}
          padding="list"
          className="lg:sticky lg:top-0"
          bodyClassName="flex flex-col gap-1"
        >
          {providers.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            providers.map((p) => {
              const active = draft?.id === p.id;
              const count = models.filter((m) => m.providerId === p.id).length;
              return (
                <ListRow
                  key={p.id}
                  appearance="grouped"
                  active={active}
                  dimmed={!p.enabled}
                  onClick={() => selectProvider(p)}
                  leading={<EntityIcon name={p.name || p.id} brandType="provider" size={32} />}
                  title={p.name || p.id}
                  badge={
                    !p.enabled ? (
                      <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                        停用
                      </span>
                    ) : undefined
                  }
                  subtitle={`${p.type} · ${count} 个模型`}
                />
              );
            })
          )}
        </CardGroup>

        {/* 右侧提供商内容区：编辑模型时直接铺开平级 CardGroup，杜绝双层毛玻璃套娃 */}
        <div className="min-w-0">
          {!draft ? (
            <CardGroup title="提供商详情">
              <EmptyState className="py-10" />
            </CardGroup>
          ) : editingModel ? (
            <ModelEditorPanel
              provider={draft}
              model={editingModel}
              busy={busy}
              onBack={() => setEditingModel(null)}
              onSave={handleSaveModel}
            />
          ) : (
            <CardGroup
              title={detailTab === "config" ? "提供商配置" : "模型列表"}
              bodyClassName="flex min-w-0 flex-col gap-4"
            >
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--mio-border)]/65 pb-3">
                <div className="flex min-w-0 items-center gap-3">
                  <EntityIcon
                    name={draft.name.trim() || draft.type}
                    brandType="provider"
                    size={38}
                  />
                  <div className="min-w-0">
                    <div className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
                      {draft.name.trim() || "新建提供商"}
                    </div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {draft.baseUrl || "默认地址"}
                    </div>
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  {isSavedProvider && providers.length > 1 && (
                    <div className="flex items-center gap-0.5">
                      <IconButton
                        label="排序上移"
                        size="sm"
                        disabled={providers[0]?.id === draft.id}
                        onClick={() => void handleMoveProvider(-1)}
                      >
                        <AppIcons.Promote className="h-3.5 w-3.5" />
                      </IconButton>
                      <IconButton
                        label="排序下移"
                        size="sm"
                        disabled={providers[providers.length - 1]?.id === draft.id}
                        onClick={() => void handleMoveProvider(1)}
                      >
                        <AppIcons.Demote className="h-3.5 w-3.5" />
                      </IconButton>
                    </div>
                  )}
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

                  <div className="flex flex-col gap-2.5 pt-0.5">
                    <div className="flex items-center justify-between">
                      <span className="text-[12.5px] text-[var(--mio-text)]">启用该提供商</span>
                      <TactileSwitch
                        checked={draft.enabled}
                        onChange={(v) => void handleToggleEnabled(v)}
                        label="启用提供商"
                      />
                    </div>
                    <div className="flex items-center justify-between">
                      <span className="text-[12.5px] text-[var(--mio-text)]">历史轮思考内容回传</span>
                      <TactileSwitch
                        checked={draft.thinkingPassback ?? true}
                        onChange={(v) => setDraft({ ...draft, thinkingPassback: v })}
                        label="思考回传"
                      />
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-2 pt-2">
                    <div>
                      {isSavedProvider && (
                        <Button
                          variant="danger"
                          disabled={busy}
                          onClick={() => setConfirmDeleteOpen(true)}
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                          <span>删除提供商</span>
                        </Button>
                      )}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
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
            </CardGroup>
          )}
        </div>
      </div>

      <ConfirmDialog
        open={confirmDeleteOpen && Boolean(draft)}
        title="删除提供商"
        description={
          draft
            ? `确定删除「${draft.name.trim() || draft.id}」？该提供商下的已添加模型将一并移除。`
            : undefined
        }
        confirmLabel="确认删除"
        danger
        busy={busy}
        onConfirm={() => {
          if (!draft) return;
          setConfirmDeleteOpen(false);
          void handleDeleteProvider(draft.id);
        }}
        onClose={() => setConfirmDeleteOpen(false)}
      />
    </div>
  );
}
