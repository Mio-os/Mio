import { useEffect, useMemo, useRef, useState } from "react";
import type { ModelInfo, ModelType, Provider } from "@/api/types";
import { formatSingleLineSummary, useClientScope, validateHttpUrl } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { GENERAL_MODEL_TYPES } from "./providerModelHelpers";
import { DEFAULT_BASE_URL_BY_TYPE } from "./providerTemplates";

export type ProviderDetailTab = "config" | "models";

function formatError(err: unknown): string {
  return err instanceof Error ? err.message : String(err);
}

/**
 * 通用模型提供商分栏状态与节点隔离控制器。
 * 所有异步请求经 `useClientScope(client)` 守卫，切换节点时立即清空草稿与凭据以杜绝跨节点 API Key 串写。
 */
export function useProvidersSection(
  createSignal: number,
  onHideCreateButtonChange?: (hidden: boolean) => void,
) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("providers", "models");
  const scope = useClientScope(client);

  const [providers, setProviders] = useState<Provider[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<Provider | null>(null);
  const [detailTab, setDetailTab] = useState<ProviderDetailTab>("config");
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
  const selectedIdRef = useRef<string | null>(selectedId);
  selectedIdRef.current = selectedId;
  const draftRef = useRef<Provider | null>(draft);
  draftRef.current = draft;
  const busyRef = useRef(false);

  function acquireBusy(): boolean {
    if (busyRef.current) return false;
    busyRef.current = true;
    setBusy(true);
    return true;
  }

  function releaseBusy(run: { apply: (fn: () => void) => void }) {
    run.apply(() => {
      busyRef.current = false;
      setBusy(false);
    });
  }

  function applyForProvider(
    run: { apply: (fn: () => void) => void },
    targetProviderId: string,
    fn: () => void,
  ) {
    run.apply(() => {
      if (draftRef.current?.id === targetProviderId) fn();
    });
  }

  async function reload(preferProviderId?: string | null) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const res = await run.awaitCurrent(
      Promise.all([run.client.listProviders(), run.client.listModels()]),
    );
    if (!res.ok) return;
    const [pList, mList] = res.value;

    const generalOnly = pList.filter((p) => p.kind !== "VOICE");
    setProviders(generalOnly);
    setModels(mList);
    useChatStore.setState({ providers: pList, models: mList });

    const nextId = preferProviderId === undefined ? selectedIdRef.current : preferProviderId;
    const matched = generalOnly.find((p) => p.id === nextId) ?? generalOnly[0] ?? null;
    if (matched) {
      setSelectedId(matched.id);
      setDraft({ ...matched });
    } else if (!draftRef.current || preferProviderId === null) {
      setSelectedId(null);
      setDraft(null);
    }

    const chatState = useChatStore.getState();
    const curValid =
      chatState.selectedModelId && mList.some((m) => m.id === chatState.selectedModelId);
    if (!curValid) {
      const firstChat = mList.find((m) => m.type === "CHAT") ?? mList[0];
      if (firstChat && run.isCurrent()) {
        void chatState.selectModel(run.client, firstChat.id);
      }
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("providerOp");
    prevSavedIdRef.current = null;
    selectedIdRef.current = null;
    draftRef.current = null;
    setProviders([]);
    setModels([]);
    setSelectedId(null);
    setDraft(null);
    setDetailTab("config");
    setEditingModel(null);
    setRemoteModels([]);
    setPickerOpen(false);
    setConfirmDeleteOpen(false);
    busyRef.current = false;
    setBusy(false);
    setNotice(null);
    setNoticeTone("info");
    setError(null);
    return () => {
      scope.invalidateChannel("load");
      scope.invalidateChannel("providerOp");
      busyRef.current = false;
    };
  }, [client, scope]);

  useEffect(() => {
    if (!client) return;
    const reqClient = client;
    reload().catch((e) => {
      if (scope.isCurrentClient(reqClient)) {
        setError(formatError(e));
      }
    });
  }, [client, scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      scope.invalidateChannel("providerOp");
      busyRef.current = false;
      setBusy(false);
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

  const isSavedProvider = Boolean(draft && providers.some((p) => p.id === draft.id));

  function selectProvider(p: Provider) {
    scope.invalidateChannel("providerOp");
    busyRef.current = false;
    setBusy(false);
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
    scope.invalidateChannel("providerOp");
    busyRef.current = false;
    setBusy(false);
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

  async function ensureProviderSaved(
    reqClient: NonNullable<typeof client>,
    isCurrent: () => boolean,
    current: Provider,
  ): Promise<Provider> {
    if (providers.some((p) => p.id === current.id)) return current;
    const trimmedName = current.name.trim();
    if (!trimmedName) throw new Error("请填写提供商名称");
    const urlErr = validateHttpUrl(current.baseUrl ?? "", "Base URL");
    if (urlErr) throw new Error(urlErr);
    const saved = await reqClient.upsertProvider({
      ...current,
      name: trimmedName,
      baseUrl: (current.baseUrl ?? "").trim(),
      kind: "MODEL",
    });
    if (isCurrent()) {
      setDraft(saved);
      setSelectedId(saved.id);
    }
    return saved;
  }

  async function handleDeleteModel(modelId: string) {
    if (!draft || busyRef.current) return;
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return;
    const targetProviderId = draft.id;
    setError(null);
    setNotice(null);
    try {
      await run.client.deleteModel(modelId);
      if (!run.isCurrent() || draftRef.current?.id !== targetProviderId) return;
      await reload(targetProviderId);
      applyForProvider(run, targetProviderId, () => {
        setNoticeTone("info");
        setNotice("模型已删除");
      });
    } catch (e) {
      applyForProvider(run, targetProviderId, () => setError(formatError(e)));
    } finally {
      releaseBusy(run);
    }
  }

  async function handleSaveProvider() {
    if (!draft || busyRef.current) return;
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
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return;
    const targetProviderId = draft.id;
    setError(null);
    setNotice(null);
    setNoticeTone("info");
    try {
      const saved = await run.client.upsertProvider({
        ...draft,
        name: trimmedName,
        baseUrl: (draft.baseUrl ?? "").trim(),
        kind: "MODEL",
      });
      if (!run.isCurrent() || draftRef.current?.id !== targetProviderId) return;
      setDraft(saved);
      await reload(saved.id);
      applyForProvider(run, saved.id, () => {
        setNoticeTone("info");
        setNotice("提供商配置已保存");
      });
    } catch (e) {
      applyForProvider(run, targetProviderId, () => setError(formatError(e)));
    } finally {
      releaseBusy(run);
    }
  }

  async function handleToggleEnabled(enabled: boolean) {
    if (!draft) return;
    setDraft({ ...draft, enabled });
    const persisted = providers.find((p) => p.id === draft.id);
    const run = scope.begin();
    if (!run || !persisted) return;
    try {
      await run.client.upsertProvider({ ...persisted, enabled });
      run.apply(() => {
        setProviders((prev) => prev.map((p) => (p.id === persisted.id ? { ...p, enabled } : p)));
      });
    } catch (e) {
      run.apply(() => {
        setDraft((prev) =>
          prev && prev.id === persisted.id ? { ...prev, enabled: persisted.enabled } : prev,
        );
        setError(formatError(e));
      });
    }
  }

  async function handleDeleteProvider(id: string) {
    if (busyRef.current) return;
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return;
    setError(null);
    setNotice(null);
    try {
      await run.client.deleteProvider(id);
      if (!run.isCurrent()) return;
      if (draftRef.current?.id === id) {
        setDraft(null);
        setEditingModel(null);
      }
      await reload(null);
      run.apply(() => setNotice("提供商已删除"));
    } catch (e) {
      applyForProvider(run, id, () => setError(formatError(e)));
    } finally {
      releaseBusy(run);
    }
  }

  async function handleMoveProvider(delta: -1 | 1) {
    const run = scope.begin();
    if (!run || !draft) return;
    const idx = providers.findIndex((p) => p.id === draft.id);
    const nextIdx = idx + delta;
    if (idx < 0 || nextIdx < 0 || nextIdx >= providers.length) return;
    const next = [...providers];
    const [picked] = next.splice(idx, 1);
    next.splice(nextIdx, 0, picked);
    setProviders(next);
    const targetId = draft.id;
    try {
      await run.client.reorderProviders(next.map((p) => p.id));
    } catch (e) {
      if (!run.isCurrent()) return;
      setError(formatError(e));
      const preferId = draftRef.current?.id === targetId ? targetId : undefined;
      await reload(preferId).catch((reloadErr) => {
        if (run.isCurrent()) setError(formatError(reloadErr));
      });
    }
  }

  async function handleTest() {
    if (!draft || busyRef.current) return;
    const urlErr = validateHttpUrl(draft.baseUrl ?? "", "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return;
    const targetProviderId = draft.id;
    setError(null);
    setNotice(null);
    const startedAt = typeof performance !== "undefined" ? performance.now() : Date.now();
    try {
      const chatModel = draftModels.find((m) => m.type === "CHAT");
      const res = await run.client.testProviderConnection(draft, chatModel?.wireId ?? "");
      const elapsedMs = Math.max(
        1,
        Math.round((typeof performance !== "undefined" ? performance.now() : Date.now()) - startedAt),
      );
      run.apply(() => {
        if (draftRef.current?.id !== targetProviderId) return;
        if (res.ok) {
          const summary = formatSingleLineSummary(res.text ?? "");
          setNoticeTone("success");
          setNotice(
            summary ? `连通成功（${elapsedMs} ms）：${summary}` : `连通成功（${elapsedMs} ms）`,
          );
        } else {
          const reason = (res.error || "未知错误").trim();
          setError(reason.startsWith("连通失败") ? reason : `连通失败：${reason}`);
        }
      });
    } catch (e) {
      run.apply(() => {
        if (draftRef.current?.id !== targetProviderId) return;
        const reason = formatError(e);
        setError(reason.startsWith("连通失败") ? reason : `连通失败：${reason}`);
      });
    } finally {
      releaseBusy(run);
    }
  }

  async function handleFetchRemote() {
    if (!draft || busyRef.current) return;
    const urlErr = validateHttpUrl(draft.baseUrl ?? "", "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return;
    const targetProviderId = draft.id;
    setError(null);
    setNotice(null);
    setNoticeTone("info");
    try {
      const raw = await run.client.fetchRemoteModels(draft, true);
      const valid = raw.filter(
        (rm) => typeof rm.wireId === "string" && rm.wireId.trim().length > 0,
      );
      run.apply(() => {
        if (draftRef.current?.id !== targetProviderId) return;
        setRemoteModels(valid);
        setPickerOpen(true);
        setNoticeTone("info");
        setNotice(`已获取 ${valid.length} 个远端模型`);
      });
    } catch (e) {
      run.apply(() => {
        if (draftRef.current?.id !== targetProviderId) return;
        const reason = formatError(e).trim() || "未知错误";
        setError(reason.startsWith("获取远端模型失败") ? reason : `获取远端模型失败：${reason}`);
      });
    } finally {
      releaseBusy(run);
    }
  }

  async function handleAddModel(wireId: string, name: string, type: ModelType): Promise<boolean> {
    if (!draft || !wireId.trim() || busyRef.current) return false;
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return false;
    const targetProviderId = draft.id;
    const isTargetCurrent = () => run.isCurrent() && draftRef.current?.id === targetProviderId;
    setError(null);
    try {
      const savedProv = await ensureProviderSaved(run.client, isTargetCurrent, draft);
      if (!run.isCurrent() || (draftRef.current?.id !== targetProviderId && draftRef.current?.id !== savedProv.id)) {
        return false;
      }
      await run.client.upsertModel({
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
      if (!run.isCurrent() || draftRef.current?.id !== savedProv.id) return false;
      await reload(savedProv.id);
      return true;
    } catch (e) {
      applyForProvider(run, targetProviderId, () => setError(formatError(e)));
      return false;
    } finally {
      releaseBusy(run);
    }
  }

  async function handleToggleRemoteModel(rm: ModelInfo) {
    if (!draft) return;
    const existing = addedWireMap.get(rm.wireId);
    if (existing) {
      if (busyRef.current) return;
      const run = scope.beginChannel("providerOp");
      if (!run || !acquireBusy()) return;
      const targetProviderId = draft.id;
      try {
        await run.client.deleteModel(existing.id);
        if (!run.isCurrent() || draftRef.current?.id !== targetProviderId) return;
        if (editingModel?.id === existing.id) setEditingModel(null);
        await reload(targetProviderId);
      } catch (e) {
        applyForProvider(run, targetProviderId, () => setError(formatError(e)));
      } finally {
        releaseBusy(run);
      }
      return;
    }
    const resolvedType: ModelType = GENERAL_MODEL_TYPES.includes(rm.type as ModelType)
      ? (rm.type as ModelType)
      : "CHAT";
    await handleAddModel(rm.wireId, rm.name || rm.wireId, resolvedType);
  }

  async function handleSaveModel(next: ModelInfo) {
    if (!draft || busyRef.current) return;
    const run = scope.beginChannel("providerOp");
    if (!run || !acquireBusy()) return;
    const targetProviderId = draft.id;
    const isTargetCurrent = () => run.isCurrent() && draftRef.current?.id === targetProviderId;
    setError(null);
    setNotice(null);
    try {
      const savedProv = await ensureProviderSaved(run.client, isTargetCurrent, draft);
      if (!run.isCurrent() || (draftRef.current?.id !== targetProviderId && draftRef.current?.id !== savedProv.id)) {
        return;
      }
      await run.client.upsertModel({
        ...next,
        providerId: savedProv.id,
        providerName: savedProv.name,
      });
      if (!run.isCurrent() || draftRef.current?.id !== savedProv.id) return;
      setEditingModel(null);
      await reload(savedProv.id);
      applyForProvider(run, savedProv.id, () => setNotice(`已保存模型「${next.name || next.wireId}」`));
    } catch (e) {
      applyForProvider(run, targetProviderId, () => setError(formatError(e)));
    } finally {
      releaseBusy(run);
    }
  }

  return {
    client,
    providers,
    models,
    draft,
    setDraft,
    detailTab,
    setDetailTab,
    editingModel,
    setEditingModel,
    remoteModels,
    pickerOpen,
    setPickerOpen,
    confirmDeleteOpen,
    setConfirmDeleteOpen,
    busy,
    notice,
    noticeTone,
    error,
    clearBanner: () => {
      setError(null);
      setNotice(null);
    },
    draftModels,
    isSavedProvider,
    selectProvider,
    handleCancelDraft,
    handleDeleteModel,
    handleSaveProvider,
    handleToggleEnabled,
    handleDeleteProvider,
    handleMoveProvider,
    handleTest,
    handleFetchRemote,
    handleAddModel,
    handleToggleRemoteModel,
    handleSaveModel,
  };
}
