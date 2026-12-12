import { useEffect, useRef, useState } from "react";
import type { KnowledgeBase, KnowledgeDocument, KnowledgeSearchHit } from "@/api/configTypes";
import type { ModelInfo } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

type KbDetailTab = "docs" | "config";
const DETAIL_TABS: readonly SegmentedOption<KbDetailTab>[] = [
  { value: "docs", label: "文档与检索" },
  { value: "config", label: "知识库配置" },
];

interface KnowledgeSectionProps {
  createSignal: number;
}

/**
 * 设置分区：知识库（清爽列表 + 右上角 `+` 弹窗新建 + 点击项弹窗管理文档与检索）。
 */
export function KnowledgeSection({ createSignal }: KnowledgeSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [bases, setBases] = useState<KnowledgeBase[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [createOpen, setCreateOpen] = useState(false);
  const [newName, setNewName] = useState("");
  const [newEmbeddingId, setNewEmbeddingId] = useState("");
  const [newRerankId, setNewRerankId] = useState("");
  const [activeBase, setActiveBase] = useState<KnowledgeBase | null>(null);
  const [detailTab, setDetailTab] = useState<KbDetailTab>("docs");
  const [configDraft, setConfigDraft] = useState<KnowledgeBase | null>(null);
  const [savingConfig, setSavingConfig] = useState(false);
  const [docs, setDocs] = useState<KnowledgeDocument[]>([]);
  const [staleCount, setStaleCount] = useState(0);
  const [renamingDoc, setRenamingDoc] = useState<{ id: string; name: string } | null>(null);
  const [query, setQuery] = useState("");
  const [hits, setHits] = useState<KnowledgeSearchHit[]>([]);
  const [deleteKbTarget, setDeleteKbTarget] = useState<KnowledgeBase | null>(null);
  const [deleteDocTarget, setDeleteDocTarget] = useState<KnowledgeDocument | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [bList, mList] = await Promise.all([
      client.listKnowledgeBases(),
      client.listModels().catch(() => [] as ModelInfo[]),
    ]);
    setBases(bList);
    setModels(mList);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setNewEmbeddingId(models.find((m) => m.type === "EMBEDDING")?.id ?? "");
      setNewRerankId("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, models]);

  if (!client) return <DisconnectedCard />;

  const embeddingModels = models.filter((m) => m.type === "EMBEDDING");
  const rerankModels = models.filter((m) => m.type === "RERANK");

  async function refreshActiveBase(baseId: string) {
    if (!client) return;
    const [nextDocs, stale] = await Promise.all([
      client.listKnowledgeDocuments(baseId),
      client.getKnowledgeStaleCount(baseId),
    ]);
    setDocs(nextDocs);
    setStaleCount(stale);
  }

  async function openDetail(kb: KnowledgeBase) {
    if (!client) return;
    setActiveBase(kb);
    setConfigDraft({ ...kb });
    setDetailTab("docs");
    setQuery("");
    setHits([]);
    setRenamingDoc(null);
    await refreshActiveBase(kb.id);
  }

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    await client.upsertKnowledgeBase({
      id: `kb-${Date.now()}`,
      name: newName.trim(),
      embeddingModelId: newEmbeddingId,
      rerankModelId: newRerankId,
      topK: 5,
      threshold: 0.5,
      dimensions: null,
      createdAt: Date.now(),
    });
    setCreateOpen(false);
    await reload();
    setNotice("已新建知识库");
  }

  async function handleSaveConfig() {
    if (!client || !configDraft || !configDraft.name.trim()) return;
    setSavingConfig(true);
    setError(null);
    try {
      const saved = await client.upsertKnowledgeBase({
        ...configDraft,
        name: configDraft.name.trim(),
        topK: Math.max(1, Math.min(50, Math.round(configDraft.topK || 5))),
        threshold: Math.max(0, Math.min(1, Number(configDraft.threshold) || 0)),
      });
      setActiveBase(saved);
      setConfigDraft({ ...saved });
      await reload();
      await refreshActiveBase(saved.id);
      setNotice("知识库配置已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingConfig(false);
    }
  }

  async function handleUploadFile(file: File) {
    if (!client || !activeBase) return;
    const buf = await file.arrayBuffer();
    const bytes = new Uint8Array(buf);
    let binary = "";
    for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
    await client.uploadKnowledgeDocument(
      activeBase.id,
      file.name,
      file.type || "text/plain",
      btoa(binary),
    );
    setDocs(await client.listKnowledgeDocuments(activeBase.id));
    setNotice(`已导入文档：${file.name}`);
  }

  async function handleSearch() {
    if (!client || !activeBase || !query.trim()) return;
    try {
      setHits(await client.searchKnowledgeBase(activeBase.id, query.trim()));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup title={`知识库（${bases.length}）`} padding="list" divided>
        {bases.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          bases.map((b) => (
            <ListRow
              key={b.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => void openDetail(b)}
              leading={<AppIcons.Knowledge className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
              title={b.name}
              subtitle={`TopK ${b.topK} · 阈值 ${b.threshold}`}
              trailing={
                <IconButton
                  label="删除知识库"
                  size="sm"
                  danger
                  onClick={() => setDeleteKbTarget(b)}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[400px]">
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建知识库</span>
          <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-4 p-5">
          <FieldLabel label="知识库名称">
            <input
              autoFocus
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
              placeholder="如：产品文档"
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="Embedding 嵌入模型">
            <select
              value={newEmbeddingId}
              onChange={(e) => setNewEmbeddingId(e.target.value)}
              className={FIELD_CLS}
            >
              <option value="">暂不绑定（稍后配置）</option>
              {embeddingModels.map((m) => (
                <option key={m.id} value={m.id}>
                  {m.name || m.wireId}
                </option>
              ))}
            </select>
          </FieldLabel>
          <FieldLabel label="Rerank 重排模型（可选）">
            <select
              value={newRerankId}
              onChange={(e) => setNewRerankId(e.target.value)}
              className={FIELD_CLS}
            >
              <option value="">不使用重排</option>
              {rerankModels.map((m) => (
                <option key={m.id} value={m.id}>
                  {m.name || m.wireId}
                </option>
              ))}
            </select>
          </FieldLabel>
          <div className="flex justify-end gap-2">
            <button type="button" onClick={() => setCreateOpen(false)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!newName.trim()}
              onClick={() => void handleCreate()}
              className={PRIMARY_BTN_CLS}
            >
              创建
            </button>
          </div>
        </div>
      </ModalDialog>

      <ModalDialog
        open={activeBase !== null}
        onClose={() => setActiveBase(null)}
        maxWidthClass="max-w-[600px]"
      >
        {activeBase && (
          <>
            <div className="flex h-[52px] items-center justify-between gap-2 border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
                {activeBase.name}
              </span>
              <div className="flex shrink-0 items-center gap-2">
                <SegmentedPill
                  value={detailTab}
                  options={DETAIL_TABS}
                  onChange={setDetailTab}
                  size="sm"
                />
                <IconButton label="关闭" size="sm" onClick={() => setActiveBase(null)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
            </div>
            {detailTab === "config" && configDraft ? (
              <div className="flex max-h-[72vh] flex-col gap-3.5 overflow-y-auto p-5">
                <FieldLabel label="知识库名称">
                  <input
                    value={configDraft.name}
                    onChange={(e) => setConfigDraft({ ...configDraft, name: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <FieldLabel label="Embedding 嵌入模型">
                    <select
                      value={configDraft.embeddingModelId}
                      onChange={(e) =>
                        setConfigDraft({ ...configDraft, embeddingModelId: e.target.value })
                      }
                      className={FIELD_CLS}
                    >
                      <option value="">未绑定</option>
                      {embeddingModels.map((m) => (
                        <option key={m.id} value={m.id}>
                          {m.name || m.wireId}
                        </option>
                      ))}
                    </select>
                  </FieldLabel>
                  <FieldLabel label="Rerank 重排模型">
                    <select
                      value={configDraft.rerankModelId}
                      onChange={(e) =>
                        setConfigDraft({ ...configDraft, rerankModelId: e.target.value })
                      }
                      className={FIELD_CLS}
                    >
                      <option value="">不使用重排</option>
                      {rerankModels.map((m) => (
                        <option key={m.id} value={m.id}>
                          {m.name || m.wireId}
                        </option>
                      ))}
                    </select>
                  </FieldLabel>
                </div>
                <div className="grid grid-cols-3 gap-3">
                  <FieldLabel label="召回 TopK">
                    <input
                      type="number"
                      min={1}
                      max={50}
                      value={configDraft.topK}
                      onChange={(e) =>
                        setConfigDraft({ ...configDraft, topK: Number(e.target.value) || 5 })
                      }
                      className={FIELD_CLS}
                    />
                  </FieldLabel>
                  <FieldLabel label="相似度阈值 (0-1)">
                    <input
                      type="number"
                      min={0}
                      max={1}
                      step={0.05}
                      value={configDraft.threshold}
                      onChange={(e) =>
                        setConfigDraft({ ...configDraft, threshold: Number(e.target.value) || 0 })
                      }
                      className={FIELD_CLS}
                    />
                  </FieldLabel>
                  <FieldLabel label="向量维度（可选）">
                    <input
                      type="number"
                      min={64}
                      value={configDraft.dimensions ?? ""}
                      onChange={(e) =>
                        setConfigDraft({
                          ...configDraft,
                          dimensions: e.target.value === "" ? null : Number(e.target.value),
                        })
                      }
                      placeholder="模型默认"
                      className={FIELD_CLS}
                    />
                  </FieldLabel>
                </div>
                <div className="flex justify-end gap-2 pt-1">
                  <button
                    type="button"
                    disabled={savingConfig || !configDraft.name.trim()}
                    onClick={() => void handleSaveConfig()}
                    className={PRIMARY_BTN_CLS}
                  >
                    {savingConfig ? "保存中…" : "保存配置"}
                  </button>
                </div>
              </div>
            ) : (
            <div className="flex max-h-[72vh] flex-col gap-4 overflow-y-auto p-5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="text-[13px] font-semibold text-[var(--mio-text)]">
                    文档（{docs.length}）
                  </span>
                  {staleCount > 0 && (
                    <span className="rounded-full bg-[var(--mio-accent-soft)]/80 px-2 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]">
                      {staleCount} 份待重建索引
                    </span>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <label className={GHOST_BTN_CLS}>
                    <span>导入文档</span>
                    <input
                      type="file"
                      className="hidden"
                      onChange={(e) => {
                        const f = e.target.files?.[0];
                        if (f) void handleUploadFile(f);
                        e.target.value = "";
                      }}
                    />
                  </label>
                  <button
                    type="button"
                    onClick={() =>
                      void client
                        .rebuildKnowledgeBase(activeBase.id)
                        .then(() => {
                          setNotice("已触发索引重建");
                          return refreshActiveBase(activeBase.id);
                        })
                    }
                    className={GHOST_BTN_CLS}
                  >
                    重建索引
                  </button>
                </div>
              </div>

              {docs.length === 0 ? (
                <EmptyState className="py-4" />
              ) : (
                <div className="divide-y divide-[var(--mio-border)]/60">
                  {docs.map((d) => (
                    <div key={d.id} className="flex items-center justify-between gap-2 py-2 text-[12.5px]">
                      {renamingDoc?.id === d.id ? (
                        <input
                          autoFocus
                          value={renamingDoc.name}
                          onChange={(e) => setRenamingDoc({ ...renamingDoc, name: e.target.value })}
                          onBlur={() => {
                            const nextName = renamingDoc.name.trim();
                            setRenamingDoc(null);
                            if (nextName && nextName !== d.name) {
                              void client
                                .renameKnowledgeDocument(d.id, nextName)
                                .then(() => refreshActiveBase(activeBase.id));
                            }
                          }}
                          onKeyDown={(e) => {
                            if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                            if (e.key === "Escape") setRenamingDoc(null);
                          }}
                          className={`${FIELD_CLS} flex-1 py-1`}
                        />
                      ) : (
                        <span className="truncate text-[var(--mio-text)]">{d.name}</span>
                      )}
                      <div className="flex shrink-0 items-center gap-1.5">
                        <span className="text-[11px] text-[var(--mio-text-muted)]">
                          {d.status === "READY"
                            ? "就绪"
                            : d.status === "INDEXING"
                              ? "索引中"
                              : d.status === "PENDING"
                                ? "等待索引"
                                : d.status === "FAILED"
                                  ? "失败"
                                  : d.status}
                        </span>
                        <IconButton
                          label="重试索引"
                          size="sm"
                          onClick={() =>
                            void client
                              .retryKnowledgeDocument(d.id)
                              .then(() => {
                                setNotice(`已重试索引：${d.name}`);
                                return refreshActiveBase(activeBase.id);
                              })
                          }
                        >
                          <AppIcons.Refresh className="h-3.5 w-3.5" />
                        </IconButton>
                        <IconButton
                          label="重命名文档"
                          size="sm"
                          onClick={() => setRenamingDoc({ id: d.id, name: d.name })}
                        >
                          <AppIcons.Edit className="h-3.5 w-3.5" />
                        </IconButton>
                        <IconButton
                          label="删除文档"
                          size="sm"
                          danger
                          onClick={() => setDeleteDocTarget(d)}
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      </div>
                    </div>
                  ))}
                </div>
              )}

              <div className="h-px bg-[var(--mio-border)]/70" />

              <div className="flex flex-col gap-2.5">
                <span className="text-[13px] font-semibold text-[var(--mio-text)]">检索测试</span>
                <div className="flex gap-2">
                  <input
                    value={query}
                    onChange={(e) => setQuery(e.target.value)}
                    onKeyDown={(e) => e.key === "Enter" && void handleSearch()}
                    placeholder="输入检索关键词"
                    className={FIELD_CLS}
                  />
                  <button type="button" onClick={() => void handleSearch()} className={PRIMARY_BTN_CLS}>
                    检索
                  </button>
                </div>
                {hits.map((h, i) => (
                  <div
                    key={h.chunkId || i}
                    className="mio-slot-inset rounded-[10px] p-2.5 text-[12px]"
                  >
                    <div className="flex justify-between text-[11px] text-[var(--mio-text-muted)]">
                      <span>{h.docName || "命中片段"}</span>
                      <span>{(h.score * 100).toFixed(1)}%</span>
                    </div>
                    <div className="mt-1 whitespace-pre-wrap text-[var(--mio-text)]">{h.text}</div>
                  </div>
                ))}
              </div>
            </div>
            )}
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={deleteKbTarget !== null}
        title="删除知识库？"
        description={
          deleteKbTarget
            ? `确定删除知识库「${deleteKbTarget.name}」及其全部文档与向量索引？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteKbTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteKbTarget) return;
          const target = deleteKbTarget;
          setDeleteKbTarget(null);
          await client.deleteKnowledgeBase(target.id);
          if (activeBase?.id === target.id) setActiveBase(null);
          await reload();
          setNotice(`已删除知识库：${target.name}`);
        }}
      />

      <ConfirmDialog
        open={deleteDocTarget !== null}
        title="删除知识文档？"
        description={
          deleteDocTarget
            ? `确定从知识库中删除文档「${deleteDocTarget.name}」及其索引分块？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteDocTarget(null)}
        onConfirm={async () => {
          if (!client || !activeBase || !deleteDocTarget) return;
          const doc = deleteDocTarget;
          setDeleteDocTarget(null);
          await client.deleteKnowledgeDocument(doc.id);
          await refreshActiveBase(activeBase.id);
          setNotice(`已删除文档：${doc.name}`);
        }}
      />
    </div>
  );
}
