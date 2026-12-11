import { useEffect, useRef, useState } from "react";
import type { RemoteModelEntry } from "@/api/configTypes";
import type { ModelInfo, ModelType, Provider, ProviderType } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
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

interface ProvidersSectionProps {
  createSignal: number;
}

/**
 * 设置分区：提供商与模型（清爽提供商列表 + 右上角 `+` 弹窗新建 + 点击卡片弹窗配置连接与模型）。
 */
export function ProvidersSection({ createSignal }: ProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [providers, setProviders] = useState<Provider[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [draft, setDraft] = useState<Provider | null>(null);
  const [remoteModels, setRemoteModels] = useState<RemoteModelEntry[]>([]);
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
    setProviders(pList);
    setModels(mList);
    useChatStore.setState({ providers: pList, models: mList });
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setRemoteModels([]);
      setNewWireId("");
      setNewModelName("");
      setDraft({
        id: `prov-${Date.now()}`,
        name: "新提供商",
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

  if (!client) return <DisconnectedCard />;

  const draftModels = draft ? models.filter((m) => m.providerId === draft.id) : [];

  async function handleSaveProvider() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.upsertProvider(draft);
      await reload();
      setNotice("提供商已保存");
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
      await client.upsertModel({
        id: `m-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        wireId: wireId.trim(),
        name: (name || wireId).trim(),
        providerId: draft.id,
        providerName: draft.name,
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

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          模型提供商（{providers.length}）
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
                  onClick={() => {
                    setRemoteModels([]);
                    setDraft({ ...p });
                  }}
                  className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <AppIcons.Model className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {p.name || p.id}
                        </span>
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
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

      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[640px]">
        {draft && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {providers.some((p) => p.id === draft.id) ? "编辑提供商与模型" : "新建提供商"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>

            <div className="flex max-h-[75vh] flex-col gap-4 overflow-y-auto p-5">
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

              <div className="flex flex-wrap justify-end gap-2">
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

              <div className="h-px bg-[var(--mio-border)]/70" />

              <div className="flex flex-col gap-3">
                <div className="text-[13px] font-semibold text-[var(--mio-text)]">
                  模型列表（{draftModels.length}）
                </div>
                <div className="grid grid-cols-1 gap-2 sm:grid-cols-[1fr_1fr_105px_auto]">
                  <input
                    value={newWireId}
                    onChange={(e) => setNewWireId(e.target.value)}
                    placeholder="模型 ID"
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
                        className="mio-tactile cursor-pointer rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1 font-mono text-[11px] text-[var(--mio-text)]"
                      >
                        + {rm.id}
                      </button>
                    ))}
                  </div>
                )}

                {draftModels.length === 0 ? (
                  <EmptyState className="py-4" />
                ) : (
                  <div className="divide-y divide-[var(--mio-border)]/60">
                    {draftModels.map((m) => (
                      <div key={m.id} className="flex items-center justify-between gap-2 py-2 text-[12.5px]">
                        <div className="min-w-0">
                          <span className="font-medium text-[var(--mio-text)]">{m.name || m.wireId}</span>
                          <span className="ml-2 font-mono text-[11px] text-[var(--mio-text-muted)]">
                            {m.wireId}
                          </span>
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
              </div>
            </div>
          </>
        )}
      </ModalDialog>
    </div>
  );
}
