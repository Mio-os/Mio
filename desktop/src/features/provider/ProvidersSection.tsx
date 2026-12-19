import { useEffect, useMemo, useRef, useState } from "react";
import type { ModelInfo, ModelType, Provider } from "@/api/types";
import {
  AppIcons,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EntityIcon,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  type SegmentedOption,
} from "@/designsystem";
import { DisconnectedCard, formatSingleLineSummary, validateHttpUrl } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { ModelEditorPanel } from "./ModelEditorPanel";
import { PROVIDER_TYPE_LABELS, ProviderConfigForm } from "./ProviderConfigForm";
import { ProviderModelsTab } from "./ProviderModelsTab";
import { GENERAL_MODEL_TYPES } from "./providerModelHelpers";
import { DEFAULT_BASE_URL_BY_TYPE } from "./providerTemplates";

type DetailTab = "config" | "models";
const DETAIL_TABS: readonly SegmentedOption<DetailTab>[] = [
  { value: "config", label: "提供商配置" },
  { value: "models", label: "模型列表" },
];

interface ProvidersSectionProps {
  createSignal: number;
  onHideCreateButtonChange?: (hidden: boolean) => void;
}

/**
 * 提供商分栏 1：通用模型提供商。
 * 左侧仅纯净展示提供商（统一走 `EntityIcon` 品牌/首字派发）；启停开关、配置、删除与模型列表全部收口在右侧详情区。
 */
export function ProvidersSection({
  createSignal,
  onHideCreateButtonChange,
}: ProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("providers", "models");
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
  const [noticeTone, setNoticeTone] = useState<"info" | "success">("info");
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);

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
  }, [client, scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draft && providers.some((p) => p.id === draft.id)) {
        prevSavedIdRef.current = draft.id;
      }
      const fresh: Provider = {
        id: `prov-${Date.now()}`,
        name: "",
        type: "OpenAI",
        baseUrl: DEFAULT_BASE_URL_BY_TYPE.OpenAI,
        apiKey: "",
        path: "",
        enabled: true,
        kind: "MODEL",
        thinkingPassback: true,
        protocolConfig: "",
      };
      setSelectedId(fresh.id);
      setDraft(fresh);
      setDetailTab("config");
      setEditingModel(null);
      setRemoteModels([]);
      setPickerOpen(false);
      setNotice(null);
      setNoticeTone("info");
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  useEffect(() => {
    onHideCreateButtonChange?.(Boolean(editingModel));
  }, [editingModel, onHideCreateButtonChange]);

  useEffect(() => {
    return () => onHideCreateButtonChange?.(false);
  }, [onHideCreateButtonChange]);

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
    setNoticeTone("info");
    setError(null);
  }

  function handleCancelDraft() {
    setError(null);
    setNotice(null);
    setNoticeTone("info");
    const prev =
      (prevSavedIdRef.current && providers.find((p) => p.id === prevSavedIdRef.current)) ||
      providers[0] ||
      null;
    if (prev) {
      selectProvider(prev);
    } else {
      setSelectedId(null);
      setDraft(null);
    }
  }

  async function ensureProviderSaved(current: Provider): Promise<Provider> {
    if (!client) return current;
    if (providers.some((p) => p.id === current.id)) return current;
    const trimmedName = current.name.trim();
    if (!trimmedName) {
      throw new Error("请填写提供商名称");
    }
    const urlErr = validateHttpUrl(current.baseUrl ?? "", "Base URL");
    if (urlErr) {
      throw new Error(urlErr);
    }
    const saved = await client.upsertProvider({
      ...current,
      name: trimmedName,
      baseUrl: (current.baseUrl ?? "").trim(),
      kind: "MODEL",
    });
    setDraft(saved);
    setSelectedId(saved.id);
    return saved;
  }

  async function handleDeleteModel(modelId: string) {
    if (!client || !draft) return;
    const targetProviderId = draft.id;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.deleteModel(modelId);
      await reload(targetProviderId);
      setNoticeTone("info");
      setNotice("模型已删除");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleSaveProvider() {
    if (!client || !draft) return;
    const trimmedName = draft.name.trim();
    if (!trimmedName) {
      setError("请填写提供商名称");
      setNotice(null);
      return;
    }
    const urlErr = validateHttpUrl(draft.baseUrl ?? "", "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    setBusy(true);
    setError(null);
    setNotice(null);
    setNoticeTone("info");
    try {
      const saved = await client.upsertProvider({
        ...draft,
        name: trimmedName,
        baseUrl: (draft.baseUrl ?? "").trim(),
        kind: "MODEL",
      });
      setDraft(saved);
      await reload(saved.id);
      setNoticeTone("info");
      setNotice("提供商配置已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleToggleEnabled(enabled: boolean) {
    if (!draft) return;
    setDraft({ ...draft, enabled });
    const persisted = providers.find((p) => p.id === draft.id);
    if (!client || !persisted) return;
    try {
      await client.upsertProvider({ ...persisted, enabled });
      setProviders((prev) => prev.map((p) => (p.id === persisted.id ? { ...p, enabled } : p)));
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
    const urlErr = validateHttpUrl(draft.baseUrl ?? "", "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    setBusy(true);
    setError(null);
    setNotice(null);
    const startedAt = typeof performance !== "undefined" ? performance.now() : Date.now();
    try {
      const chatModel = draftModels.find((m) => m.type === "CHAT");
      const modelId = chatModel?.wireId ?? "";
      const res = await client.testProviderConnection(draft, modelId);
      const elapsedMs = Math.max(
        1,
        Math.round((typeof performance !== "undefined" ? performance.now() : Date.now()) - startedAt),
      );
      if (res.ok) {
        const summary = formatSingleLineSummary(res.text ?? "");
        setNoticeTone("success");
        setNotice(summary ? `连通成功（${elapsedMs} ms）：${summary}` : `连通成功（${elapsedMs} ms）`);
      } else {
        const reason = (res.error || "未知错误").trim();
        setError(reason.startsWith("连通失败") ? reason : `连通失败：${reason}`);
      }
    } catch (e) {
      const reason = e instanceof Error ? e.message : String(e);
      setError(reason.startsWith("连通失败") ? reason : `连通失败：${reason}`);
    } finally {
      setBusy(false);
    }
  }

  async function handleFetchRemote() {
    if (!client || !draft) return;
    const urlErr = validateHttpUrl(draft.baseUrl ?? "", "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    setBusy(true);
    setError(null);
    setNotice(null);
    setNoticeTone("info");
    try {
      const raw = await client.fetchRemoteModels(draft, true);
      const valid = raw.filter((rm) => typeof rm.wireId === "string" && rm.wireId.trim().length > 0);
      setRemoteModels(valid);
      setPickerOpen(true);
      setNoticeTone("info");
      setNotice(`已获取 ${valid.length} 个远端模型`);
    } catch (e) {
      const reason = (e instanceof Error ? e.message : String(e)).trim() || "未知错误";
      setError(reason.startsWith("获取远端模型失败") ? reason : `获取远端模型失败：${reason}`);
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
        contextTokens: 0,
        capabilityConfig: "",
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
      <StatusBanner
        error={error}
        notice={notice}
        noticeTone={noticeTone}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        leftWidth={236}
        listTitle={`提供商（${providers.length}）`}
        emptyIcon="Model"
        listEmpty={providers.length === 0}
        listContent={providers.map((p) => {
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
              subtitle={`${PROVIDER_TYPE_LABELS[p.type] ?? p.type} · ${count} 个模型`}
            />
          );
        })}
        detailContent={
          !draft ? null : editingModel ? (
            <ModelEditorPanel
              provider={draft}
              model={editingModel}
              busy={busy}
              onBack={() => setEditingModel(null)}
              onSave={handleSaveModel}
            />
          ) : (
            <CardGroup bodyClassName="flex min-w-0 flex-col gap-4">
              <DetailPanelHeader
                leading={
                  <EntityIcon
                    name={draft.name.trim() || draft.type}
                    brandType="provider"
                    size={38}
                  />
                }
                title={draft.name.trim() || "新建提供商"}
                subtitle={<span className="font-mono">{draft.baseUrl || "默认地址"}</span>}
                actions={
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
                }
              />

              {detailTab === "config" ? (
                <ProviderConfigForm
                  draft={draft}
                  isSavedProvider={isSavedProvider}
                  busy={busy}
                  onChangeDraft={setDraft}
                  onToggleEnabled={(v) => void handleToggleEnabled(v)}
                  onRequestDelete={() => setConfirmDeleteOpen(true)}
                  onCancel={handleCancelDraft}
                  onTest={() => void handleTest()}
                  onSave={() => void handleSaveProvider()}
                />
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
                  onDeleteModel={(id) => void handleDeleteModel(id)}
                />
              )}
            </CardGroup>
          )
        }
      />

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
