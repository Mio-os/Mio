import { useEffect, useState } from "react";
import type { KnowledgeBase, KnowledgeDocument, KnowledgeSearchHit } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

/**
 * 设置分区：知识库（直连总插座 `/api/v1/knowledge/bases/*`）。
 */
export function KnowledgeSection() {
  const client = useNodeStore((s) => s.client);
  const [bases, setBases] = useState<KnowledgeBase[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [docs, setDocs] = useState<KnowledgeDocument[]>([]);
  const [newName, setNewName] = useState("");
  const [query, setQuery] = useState("");
  const [hits, setHits] = useState<KnowledgeSearchHit[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload(keepId?: string | null) {
    if (!client) return;
    const list = await client.listKnowledgeBases();
    setBases(list);
    const target = list.find((b) => b.id === (keepId ?? activeId)) ?? list[0] ?? null;
    setActiveId(target?.id ?? null);
    if (target) {
      setDocs(await client.listKnowledgeDocuments(target.id));
    } else {
      setDocs([]);
    }
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  const activeBase = bases.find((b) => b.id === activeId) ?? null;

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    const kb: KnowledgeBase = {
      id: `kb-${Date.now()}`,
      name: newName.trim(),
      embeddingModelId: "",
      rerankModelId: "",
      topK: 5,
      threshold: 0.5,
      createdAt: Date.now(),
    };
    await client.upsertKnowledgeBase(kb);
    setNewName("");
    await reload(kb.id);
    setNotice("已新建知识库");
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
    await reload(activeBase.id);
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

      <EntityCard className="flex flex-wrap items-end gap-2.5">
        <div className="min-w-[200px] flex-1">
          <FieldLabel label="新建知识库">
            <input
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              placeholder="知识库名称"
              className={FIELD_CLS}
            />
          </FieldLabel>
        </div>
        <button
          type="button"
          disabled={!newName.trim()}
          onClick={() => void handleCreate()}
          className={PRIMARY_BTN_CLS}
        >
          创建
        </button>
      </EntityCard>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[210px_1fr]">
        <EntityCard padding="sm" className="flex flex-col gap-1">
          {bases.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            bases.map((b) => (
              <div
                key={b.id}
                onClick={() => void reload(b.id)}
                className={`flex cursor-pointer items-center justify-between gap-1 rounded-[10px] px-2.5 py-2 text-[12.5px] ${
                  b.id === activeId
                    ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                }`}
              >
                <span className="truncate">{b.name}</span>
                <IconButton
                  label="删除知识库"
                  size="sm"
                  danger
                  onClick={(e) => {
                    e.stopPropagation();
                    void client.deleteKnowledgeBase(b.id).then(() => reload(null));
                  }}
                >
                  <AppIcons.Delete className="h-3 w-3" />
                </IconButton>
              </div>
            ))
          )}
        </EntityCard>

        {activeBase ? (
          <div className="flex flex-col gap-4">
            <EntityCard className="flex flex-col gap-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  {activeBase.name} · 文档（{docs.length}）
                </span>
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
                        .then(() => setNotice("已触发索引重建"))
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
                      <span className="truncate text-[var(--mio-text)]">{d.name}</span>
                      <div className="flex items-center gap-2">
                        <span className="text-[11px] text-[var(--mio-text-muted)]">{d.status}</span>
                        <IconButton
                          label="删除文档"
                          size="sm"
                          danger
                          onClick={() =>
                            void client.deleteKnowledgeDocument(d.id).then(() => reload(activeBase.id))
                          }
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </EntityCard>

            <EntityCard className="flex flex-col gap-3">
              <div className="text-[13px] font-semibold text-[var(--mio-text)]">检索测试</div>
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
              {hits.length > 0 && (
                <div className="flex flex-col gap-2">
                  {hits.map((h, i) => (
                    <div key={i} className="rounded-[10px] bg-[var(--mio-surface-container)]/60 p-2.5 text-[12px]">
                      <div className="flex justify-between text-[11px] text-[var(--mio-text-muted)]">
                        <span>{h.documentName || "命中片段"}</span>
                        <span>{(h.score * 100).toFixed(1)}%</span>
                      </div>
                      <div className="mt-1 whitespace-pre-wrap text-[var(--mio-text)]">{h.content}</div>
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
