import { useEffect, useMemo, useRef, useState } from "react";
import type { ModelInfo, ModelType, Provider, ProviderType } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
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
// 对齐 ProviderKind.MODEL.modelTypes()：通用模型提供商仅允许挂载这 4 类模型
const MODEL_TYPES: ModelType[] = ["CHAT", "EMBEDDING", "IMAGE", "RERANK"];

type DetailTab = "config" | "models";
const DETAIL_TABS: readonly SegmentedOption<DetailTab>[] = [
  { value: "config", label: "连接配置" },
  { value: "models", label: "模型列表" },
];

interface ProvidersSectionProps {
  createSignal: number;
}

/**
 * 提供商分栏 1：通用模型提供商（严格隔离 `kind !== "VOICE"`，详情拆为「连接配置 / 模型列表」两页签，
 * 远端模型拉取严格解析 `ModelInfo.wireId` 并提供完整可搜索勾选面板）。
 */
export function ProvidersSection({ createSignal }: ProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [providers, setProviders] = useState<Provider[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [draft, setDraft] = useState<Provider | null>(null);
  const [detailTab, setDetailTab] = useState<DetailTab>("config");
  const [remoteModels, setRemoteModels] = useState<ModelInfo[]>([]);
  const [remoteSearch, setRemoteSearch] = useState("");
  const [pickerOpen, setPickerOpen] = useState(false);
  const [newWireId, setNewWireId] = useState("");
  const [newModelName, setNewModelName] = useState("");
  const [newModelType, setNewModelType] = useState<ModelType>("CHAT");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [pList, mList] = await Promise.all([client.listProviders(), client.listModels()]);
    const generalOnly = pList.filter((p) => p.kind !== "VOICE");
    setProviders(generalOnly);
    setModels(mList);
    useChatStore.setState({ providers: pList, models: mList });
    const chatState = useChatStore.getState();
    const curValid = chatState.selectedModelId && mList.some((m) => m.id === chatState.selectedModelId);
    if (!curValid) {
      const firstChat = mList.find((m) => m.type === "CHAT") ?? mList[0];
      if (firstChat) {
        void chatState.selectModel(client, firstChat.id);
      }
    }
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setDetailTab("config");
      setRemoteModels([]);
      setRemoteSearch("");
      setPickerOpen(false);
      setNewWireId("");
      setNewModelName("");
      setNotice(null);
      setError(null);
      setDraft({
        id: `prov-${Date.now()}`,
        name: "",
        type: "OpenAI",
        baseUrl: "https://api.openai.com/v1",
        apiKey: "",
        path: "",
        enabled: true,
        kind: "MODEL",
        thinkingPassback: true,
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  const draftModels = useMemo(
    () => (draft ? models.filter((m) => m.providerId === draft.id) : []),
    [draft, models],
  );

  const addedWireMap = useMemo(() => {
    const map = new Map<string, ModelInfo>();
    for (const m of draftModels) {
      map.set(m.wireId, m);
    }
    return map;
  }, [draftModels]);

  const filteredRemote = useMemo(() => {
    const q = remoteSearch.trim().toLowerCase();
    if (!q) return remoteModels;
    return remoteModels.filter(
      (rm) =>
        rm.wireId.toLowerCase().includes(q) || (rm.name || "").toLowerCase().includes(q),
    );
  }, [remoteModels, remoteSearch]);

  if (!client) return <DisconnectedCard />;

  function openProvider(p: Provider) {
    setDetailTab("config");
    setRemoteModels([]);
    setRemoteSearch("");
    setPickerOpen(false);
    setNotice(null);
    setError(null);
    setDraft({ ...p });
  }

  async function ensureProviderSaved(current: Provider): Promise<Provider> {
    if (!client) return current;
    const exists = providers.some((p) => p.id === current.id);
    if (exists) return current;
    const normalized: Provider = {
      ...current,
      name: current.name.trim() || current.type,
      kind: "MODEL",
    };
    const saved = await client.upsertProvider(normalized);
    setDraft(saved);
    return saved;
  }

  async function handleSaveProvider() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const normalized: Provider = {
        ...draft,
        name: draft.name.trim() || draft.type,
        kind: "MODEL",
      };
      const saved = await client.upsertProvider(normalized);
      setDraft(saved);
      await reload();
      setNotice("提供商配置已保存");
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
      setRemoteSearch("");
      setPickerOpen(true);
      setNotice(`已获取 ${valid.length} 个远端模型`);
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
      const savedProv = await ensureProviderSaved(draft);
      await client.upsertModel({
        id: `m-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        wireId: wireId.trim(),
        name: (name || wireId).trim(),
        providerId: savedProv.id,
        providerName: savedProv.name,
        type,
      });
      setNewWireId("");
      setNewModelName("");
      await reload();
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
        await reload();
      } catch (e) {
        setError(e instanceof Error ? e.message : String(e));
      } finally {
        setBusy(false);
      }
      return;
    }
    const resolvedType: ModelType = MODEL_TYPES.includes(rm.type as ModelType)
      ? (rm.type as ModelType)
      : "CHAT";
    await handleAddModel(rm.wireId, rm.name || rm.wireId, resolvedType);
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          通用模型提供商（{providers.length}）
        </div>
        {providers.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {providers.map((p) => {
              const count = models.filter((m) => m.providerId === p.id).length;
              return (
                <div
                  key={p.id}
                  onClick={() => openProvider(p)}
                  className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <AppIcons.Model className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {p.name || p.id}
                        </span>
                        <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                          {p.type}
                        </span>
                      </div>
                      <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                        {p.baseUrl || "默认地址"} · {count} 个模型
                      </div>
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-2" onClick={(e) => e.stopPropagation()}>
                    <TactileSwitch
                      checked={p.enabled}
                      onChange={(enabled) =>
                        void client.upsertProvider({ ...p, enabled }).then(() => reload())
                      }
                      label={p.name || p.id}
                    />
                    <IconButton
                      label="删除提供商"
                      size="sm"
                      danger
                      onClick={() => void client.deleteProvider(p.id).then(() => reload())}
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

      {/* 提供商详情弹窗：严格分「连接配置」与「模型列表」两页签 */}
      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[660px]">
        {draft && (
          <>
            <div className="flex h-[54px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <div className="flex items-center gap-3">
                <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                  {draft.name.trim() || "新建提供商"}
                </span>
                <SegmentedPill
                  value={detailTab}
                  options={DETAIL_TABS}
                  onChange={setDetailTab}
                  size="sm"
                />
              </div>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>

            <div className="flex max-h-[75vh] flex-col gap-4 overflow-y-auto p-5">
              <StatusBanner error={error} notice={notice} />

              {detailTab === "config" ? (
                <>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <FieldLabel label="名称">
                      <input
                        autoFocus
                        value={draft.name}
                        onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                        placeholder="如：OpenAI / DeepSeek"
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
                    <button type="button" disabled={busy} onClick={() => void handleSaveProvider()} className={PRIMARY_BTN_CLS}>
                      保存配置
                    </button>
                  </div>
                </>
              ) : (
                <>
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-[13px] font-semibold text-[var(--mio-text)]">
                      已添加模型（{draftModels.length}）
                    </span>
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => void handleFetchRemote()}
                      className={PRIMARY_BTN_CLS}
                    >
                      <AppIcons.Refresh className={`h-3.5 w-3.5 ${busy ? "animate-spin" : ""}`} />
                      <span>{busy ? "获取中…" : "获取远端模型"}</span>
                    </button>
                  </div>

                  {/* 完整可搜索远端模型勾选面板（零截断，严格展示 wireId） */}
                  {pickerOpen && (
                    <div className="flex flex-col gap-2.5 rounded-[14px] border border-[var(--mio-accent)]/35 bg-[var(--mio-surface-container)]/50 p-3">
                      <div className="flex items-center justify-between gap-2">
                        <div className="relative flex-1">
                          <input
                            value={remoteSearch}
                            onChange={(e) => setRemoteSearch(e.target.value)}
                            placeholder={`搜索远端模型（共 ${remoteModels.length} 个）`}
                            className={`${FIELD_CLS} pl-8`}
                          />
                          <AppIcons.Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--mio-text-muted)]" />
                        </div>
                        <IconButton label="收起远端列表" size="sm" onClick={() => setPickerOpen(false)}>
                          <AppIcons.Close className="h-3.5 w-3.5" />
                        </IconButton>
                      </div>

                      {filteredRemote.length === 0 ? (
                        <EmptyState className="py-5" />
                      ) : (
                        <div className="flex max-h-[240px] flex-col gap-1 overflow-y-auto pr-1">
                          {filteredRemote.map((rm) => {
                            const added = addedWireMap.has(rm.wireId);
                            const display = rm.name && rm.name !== rm.wireId ? rm.name : rm.wireId;
                            return (
                              <button
                                key={rm.wireId}
                                type="button"
                                disabled={busy}
                                onClick={() => void handleToggleRemoteModel(rm)}
                                className={`mio-tactile flex w-full cursor-pointer items-center justify-between gap-2 rounded-[10px] border px-3 py-2 text-left ${
                                  added
                                    ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]"
                                    : "border-[var(--mio-border)]/70 bg-[var(--mio-surface)]/80 text-[var(--mio-text)]"
                                }`}
                              >
                                <span className="flex min-w-0 items-center gap-2.5">
                                  <ModelBrandIcon wireId={rm.wireId} name={display} className="h-4 w-4 shrink-0" />
                                  <span className="min-w-0">
                                    <span className="block truncate text-[12.5px] font-medium">
                                      {display}
                                    </span>
                                    {display !== rm.wireId && (
                                      <span className="block truncate font-mono text-[10.5px] opacity-75">
                                        {rm.wireId}
                                      </span>
                                    )}
                                  </span>
                                </span>
                                <span className="shrink-0 text-[11.5px] font-medium">
                                  {added ? "已添加" : "+ 添加"}
                                </span>
                              </button>
                            );
                          })}
                        </div>
                      )}
                    </div>
                  )}

                  {/* 手动添加模型 */}
                  <div className="grid grid-cols-1 gap-2 sm:grid-cols-[1fr_1fr_105px_auto]">
                    <input
                      value={newWireId}
                      onChange={(e) => setNewWireId(e.target.value)}
                      placeholder="手动输入模型 ID"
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

                  {/* 已添加模型列表 */}
                  {draftModels.length === 0 ? (
                    <EmptyState className="py-6" />
                  ) : (
                    <div className="divide-y divide-[var(--mio-border)]/60">
                      {draftModels.map((m) => (
                        <div key={m.id} className="flex items-center justify-between gap-2 py-2.5 text-[12.5px]">
                          <div className="flex min-w-0 items-center gap-2.5">
                            <ModelBrandIcon wireId={m.wireId} name={m.name} className="h-4 w-4 shrink-0" />
                            <div className="min-w-0">
                              <div className="truncate font-medium text-[var(--mio-text)]">
                                {m.name || m.wireId}
                              </div>
                              <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                                {m.wireId}
                              </div>
                            </div>
                          </div>
                          <div className="flex shrink-0 items-center gap-1.5">
                            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                              {m.type}
                            </span>
                            <IconButton
                              label="删除模型"
                              size="sm"
                              danger
                              onClick={() => void client.deleteModel(m.id).then(() => reload())}
                            >
                              <AppIcons.Delete className="h-3.5 w-3.5" />
                            </IconButton>
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </>
              )}
            </div>
          </>
        )}
      </ModalDialog>
    </div>
  );
}
