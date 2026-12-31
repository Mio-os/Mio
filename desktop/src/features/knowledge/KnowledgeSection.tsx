import { useEffect, useRef, useState } from "react";
import type { KnowledgeBase, KnowledgeDocument, KnowledgeSearchHit } from "@/api/configTypes";
import type { ModelInfo } from "@/api/types";
import {
  AppIcons,
  CardGroup,
  DetailPanelHeader,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  type SegmentedOption,
} from "@/designsystem";
import {
  DisconnectedCard,
  parseAndValidateKnowledgeConfig,
  useClientScope,
  type KnowledgeConfigFieldErrors,
} from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import {
  KnowledgeConfigForm,
  toKnowledgeFormDraft,
  type KnowledgeFormDraft,
} from "./KnowledgeConfigForm";
import {
  createNewKnowledgeDraft,
  fileToBase64,
  KnowledgeConfirmDialogs,
} from "./KnowledgeConfirmDialogs";
import { KnowledgeDocsTab } from "./KnowledgeDocsTab";

type KbDetailTab = "docs" | "config";
const DETAIL_TABS: readonly SegmentedOption<KbDetailTab>[] = [
  { value: "docs", label: "文档与检索" },
  { value: "config", label: "知识库配置" },
];

interface KnowledgeSectionProps {
  createSignal: number;
}

/**
 * 功能配置 · 知识库（独立模块 `features/knowledge`，主从双栏原位管理文档/检索/配置，零编辑弹窗）。
 */
export function KnowledgeSection({ createSignal }: KnowledgeSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("knowledge");
  const [bases, setBases] = useState<KnowledgeBase[]>([]);
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [activeBase, setActiveBase] = useState<KnowledgeBase | null>(null);
  const [creating, setCreating] = useState(false);
  const [detailTab, setDetailTab] = useState<KbDetailTab>("docs");
  const [configDraft, setConfigDraft] = useState<KnowledgeFormDraft | null>(null);
  const [fieldErrors, setFieldErrors] = useState<KnowledgeConfigFieldErrors>({});
  const [savingConfig, setSavingConfig] = useState(false);
  const [docs, setDocs] = useState<KnowledgeDocument[]>([]);
  const [staleCount, setStaleCount] = useState(0);
  const [renamingDoc, setRenamingDoc] = useState<{ id: string; name: string } | null>(null);
  const [query, setQuery] = useState("");
  const [hits, setHits] = useState<KnowledgeSearchHit[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchedQuery, setSearchedQuery] = useState<string | null>(null);
  const [uploading, setUploading] = useState(false);
  const [rebuilding, setRebuilding] = useState(false);
  const [renamingBusy, setRenamingBusy] = useState(false);
  const [retryingDocId, setRetryingDocId] = useState<string | null>(null);
  const [deleteKbTarget, setDeleteKbTarget] = useState<KnowledgeBase | null>(null);
  const [deleteDocTarget, setDeleteDocTarget] = useState<KnowledgeDocument | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevBaseIdRef = useRef<string | null>(null);
  const creatingRef = useRef(creating);
  creatingRef.current = creating;
  const activeBaseRef = useRef(activeBase);
  activeBaseRef.current = activeBase;
  const activeBaseIdRef = useRef<string | null>(activeBase?.id ?? null);
  activeBaseIdRef.current = activeBase?.id ?? null;
  const configDraftRef = useRef(configDraft);
  configDraftRef.current = configDraft;
  const scope = useClientScope(client);
  const dirtyFieldsRef = useRef<Set<keyof KnowledgeConfigFieldErrors>>(new Set());

  async function refreshActiveBase(baseId: string) {
    if (activeBaseIdRef.current !== baseId) return;
    const run = scope.beginChannel("docs");
    if (!run) return;
    try {
      const [nextDocs, stale] = await Promise.all([
        run.client.listKnowledgeDocuments(baseId),
        run.client.getKnowledgeStaleCount(baseId),
      ]);
      run.apply(() => {
        if (activeBaseIdRef.current !== baseId) return;
        setDocs(nextDocs);
        setStaleCount(stale);
      });
    } catch (e) {
      run.apply(() => {
        if (activeBaseIdRef.current === baseId) {
          setError(e instanceof Error ? e.message : String(e));
        }
      });
    }
  }

  async function selectBase(kb: KnowledgeBase) {
    if (!client) return;
    scope.invalidateChannel("search");
    scope.invalidateChannel("docs");
    dirtyFieldsRef.current.clear();
    activeBaseIdRef.current = kb.id;
    setCreating(false);
    setActiveBase(kb);
    setConfigDraft(toKnowledgeFormDraft(kb));
    setFieldErrors({});
    setDetailTab("docs");
    setDocs([]);
    setStaleCount(0);
    setQuery("");
    setHits([]);
    setSearching(false);
    setSearchedQuery(null);
    setRenamingDoc(null);
    setError(null);
    await refreshActiveBase(kb.id);
  }

  async function reload(preferId?: string | null, preserveUi = false) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const [bRes, mRes] = await Promise.allSettled([
      run.client.listKnowledgeBases(),
      run.client.listModels(),
    ]);
    if (!run.isCurrent()) return;
    if (bRes.status === "rejected") throw bRes.reason;
    const bList = bRes.value;
    setBases(bList);
    if (mRes.status === "fulfilled") {
      setModels(mRes.value);
      setError(null);
    } else {
      setError(
        `加载模型列表失败：${mRes.reason instanceof Error ? mRes.reason.message : String(mRes.reason)}`,
      );
    }
    if (preserveUi && creatingRef.current) return;
    const targetId = preferId === undefined ? activeBaseIdRef.current : preferId;
    const matched = bList.find((b) => b.id === targetId) ?? bList[0] ?? null;
    if (preserveUi && matched && activeBaseIdRef.current === matched.id) {
      const prevBase = activeBaseRef.current;
      const curDraft = configDraftRef.current;
      const configDirty = Boolean(
        dirtyFieldsRef.current.size > 0 ||
          (prevBase &&
            curDraft &&
            JSON.stringify(curDraft) !== JSON.stringify(toKnowledgeFormDraft(prevBase))),
      );
      setActiveBase(matched);
      if (!configDirty) {
        setConfigDraft(toKnowledgeFormDraft(matched));
      }
      await refreshActiveBase(matched.id);
      return;
    }
    if (matched) {
      await selectBase(matched);
    } else {
      scope.invalidateChannel("search");
      scope.invalidateChannel("docs");
      dirtyFieldsRef.current.clear();
      activeBaseIdRef.current = null;
      setCreating(false);
      setActiveBase(null);
      setConfigDraft(null);
      setFieldErrors({});
      setDocs([]);
      setStaleCount(0);
      setQuery("");
      setHits([]);
      setSearching(false);
      setSearchedQuery(null);
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("docs");
    scope.invalidateChannel("search");
    dirtyFieldsRef.current.clear();
    prevBaseIdRef.current = null;
    activeBaseIdRef.current = null;
    setBases([]);
    setModels([]);
    setActiveBase(null);
    setCreating(false);
    setDetailTab("docs");
    setConfigDraft(null);
    setFieldErrors({});
    setSavingConfig(false);
    setDocs([]);
    setStaleCount(0);
    setRenamingDoc(null);
    setQuery("");
    setHits([]);
    setSearching(false);
    setSearchedQuery(null);
    setUploading(false);
    setRebuilding(false);
    setRenamingBusy(false);
    setRetryingDocId(null);
    setDeleteKbTarget(null);
    setDeleteDocTarget(null);
    setNotice(null);
    setError(null);
    const run = scope.begin();
    if (!run) return;
    reload(null).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload(undefined, true).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      prevBaseIdRef.current = activeBaseIdRef.current;
      scope.invalidateChannel("search");
      dirtyFieldsRef.current.clear();
      activeBaseIdRef.current = null;
      setCreating(true);
      setActiveBase(null);
      setConfigDraft(createNewKnowledgeDraft(models));
      setFieldErrors({});
      setDetailTab("config");
      setDocs([]);
      setStaleCount(0);
      setQuery("");
      setHits([]);
      setSearching(false);
      setSearchedQuery(null);
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, models]);

  if (!client) return <DisconnectedCard />;

  const embeddingModels = models.filter((m) => m.type === "EMBEDDING");
  const rerankModels = models.filter((m) => m.type === "RERANK");

  function handleDraftChange(
    next: KnowledgeFormDraft,
    clearField?: keyof KnowledgeConfigFieldErrors,
  ) {
    setConfigDraft(next);
    if (clearField) {
      dirtyFieldsRef.current.add(clearField);
      if (fieldErrors[clearField]) {
        setFieldErrors((prev) => ({ ...prev, [clearField]: undefined }));
      }
    }
  }

  function handleBlurField(field: keyof KnowledgeConfigFieldErrors) {
    if (!configDraft) return;
    // 新建态下用户尚未编辑过该字段时（如 autoFocus 后直接点取消或切换其它字段），
    // 不在失焦瞬间插入必填报错导致下方按钮/输入项纵向跳移吞掉首次点击。
    if (creating && !dirtyFieldsRef.current.has(field)) return;
    const res = parseAndValidateKnowledgeConfig(configDraft);
    setFieldErrors((prev) => ({ ...prev, [field]: res.errors[field] }));
  }

  function handleCancelCreate() {
    dirtyFieldsRef.current.clear();
    setError(null);
    setNotice(null);
    setFieldErrors({});
    setCreating(false);
    const prev =
      (prevBaseIdRef.current && bases.find((b) => b.id === prevBaseIdRef.current)) ||
      bases[0] ||
      null;
    if (prev) {
      void selectBase(prev);
    } else {
      activeBaseIdRef.current = null;
      setActiveBase(null);
      setConfigDraft(null);
    }
  }

  async function handleSaveConfig() {
    if (!configDraft || savingConfig) return;
    const run = scope.begin();
    if (!run) return;
    const parsed = parseAndValidateKnowledgeConfig(configDraft);
    if (!parsed.ok) {
      setFieldErrors(parsed.errors);
      setError(parsed.firstError);
      setNotice(null);
      return;
    }
    const wasCreating = creating;
    setFieldErrors({});
    setSavingConfig(true);
    setError(null);
    setNotice(null);
    try {
      const saved = await run.client.upsertKnowledgeBase({
        id: configDraft.id,
        name: parsed.values.name,
        embeddingModelId: configDraft.embeddingModelId,
        rerankModelId: configDraft.rerankModelId,
        topK: parsed.values.topK,
        threshold: parsed.values.threshold,
        dimensions: parsed.values.dimensions,
        createdAt: configDraft.createdAt,
      });
      if (!run.isCurrent()) return;
      setCreating(false);
      await reload(saved.id);
      run.apply(() => setNotice(wasCreating ? "已新建知识库" : "知识库配置已保存"));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSavingConfig(false));
    }
  }

  async function handleUploadFile(file: File) {
    if (!activeBase || uploading) return;
    const run = scope.begin();
    if (!run) return;
    const baseId = activeBase.id;
    setUploading(true);
    setError(null);
    setNotice(null);
    try {
      const b64 = await fileToBase64(file);
      if (!run.isCurrent()) return;
      await run.client.uploadKnowledgeDocument(baseId, file.name, file.type || "text/plain", b64);
      if (!run.isCurrent() || activeBaseIdRef.current !== baseId) return;
      await refreshActiveBase(baseId);
      run.apply(() => {
        if (activeBaseIdRef.current === baseId) setNotice(`已导入文档：${file.name}`);
      });
    } catch (e) {
      run.apply(() => {
        if (activeBaseIdRef.current === baseId) setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setUploading(false));
    }
  }

  async function handleRebuild() {
    if (!activeBase || rebuilding) return;
    const run = scope.begin();
    if (!run) return;
    const baseId = activeBase.id;
    setRebuilding(true);
    setError(null);
    setNotice(null);
    try {
      await run.client.rebuildKnowledgeBase(baseId);
      if (!run.isCurrent() || activeBaseIdRef.current !== baseId) return;
      setNotice("已触发索引重建");
      await refreshActiveBase(baseId);
    } catch (e) {
      run.apply(() => {
        if (activeBaseIdRef.current === baseId) setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setRebuilding(false));
    }
  }

  async function handleRenameDoc(doc: KnowledgeDocument, nextName: string) {
    if (!activeBase || renamingBusy) return;
    const run = scope.begin();
    if (!run) return;
    const baseId = activeBase.id;
    setRenamingBusy(true);
    setError(null);
    try {
      await run.client.renameKnowledgeDocument(doc.id, nextName);
      if (!run.isCurrent() || activeBaseIdRef.current !== baseId) return;
      await refreshActiveBase(baseId);
    } catch (e) {
      run.apply(() => {
        if (activeBaseIdRef.current === baseId) setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setRenamingBusy(false));
    }
  }

  async function handleRetryDoc(doc: KnowledgeDocument) {
    if (!activeBase || retryingDocId) return;
    const run = scope.begin();
    if (!run) return;
    const baseId = activeBase.id;
    setRetryingDocId(doc.id);
    setError(null);
    setNotice(null);
    try {
      await run.client.retryKnowledgeDocument(doc.id);
      if (!run.isCurrent() || activeBaseIdRef.current !== baseId) return;
      setNotice(`已重试索引：${doc.name}`);
      await refreshActiveBase(baseId);
    } catch (e) {
      run.apply(() => {
        if (activeBaseIdRef.current === baseId) setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setRetryingDocId(null));
    }
  }

  async function handleSearch() {
    const q = query.trim();
    if (!activeBase || !q || searching) return;
    const run = scope.beginChannel("search");
    if (!run) return;
    const baseId = activeBase.id;
    setSearching(true);
    setError(null);
    try {
      const nextHits = await run.client.searchKnowledgeBase(baseId, q);
      run.apply(() => {
        if (activeBaseIdRef.current !== baseId) return;
        setHits(nextHits);
        setSearchedQuery(q);
      });
    } catch (e) {
      run.apply(() => {
        if (activeBaseIdRef.current !== baseId) return;
        setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setSearching(false));
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} onDismiss={() => { setError(null); setNotice(null); }} />

      <MasterDetailLayout
        listTitle={`知识库（${bases.length}）`}
        emptyIcon="Knowledge"
        listEmpty={bases.length === 0}
        listContent={bases.map((b) => (
          <ListRow
            key={b.id}
            appearance="grouped"
            active={!creating && activeBase?.id === b.id}
            onClick={() => { setNotice(null); void selectBase(b); }}
            leading={<AppIcons.Knowledge className="h-mio-icon-md w-mio-icon-md text-[var(--mio-accent)]" />}
            title={b.name}
            subtitle={`TopK ${b.topK} · 阈值 ${b.threshold}`}
          />
        ))}
        detailContent={
          !configDraft ? null : (
            <CardGroup bodyClassName="flex flex-col gap-4">
              <DetailPanelHeader
                leading={<AppIcons.Knowledge className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={creating ? "新建知识库" : activeBase?.name || configDraft.name}
                subtitle={
                  creating
                    ? "绑定嵌入与重排模型后点击保存创建"
                    : `TopK ${activeBase?.topK ?? configDraft.topK} · 阈值 ${activeBase?.threshold ?? configDraft.threshold}`
                }
                actions={
                  !creating && activeBase ? (
                    <SegmentedPill
                      value={detailTab}
                      options={DETAIL_TABS}
                      onChange={setDetailTab}
                      size="sm"
                    />
                  ) : undefined
                }
              />

              {creating || detailTab === "config" ? (
                <KnowledgeConfigForm
                  draft={configDraft}
                  creating={creating}
                  saving={savingConfig}
                  embeddingModels={embeddingModels}
                  rerankModels={rerankModels}
                  fieldErrors={fieldErrors}
                  onChange={handleDraftChange}
                  onBlurField={handleBlurField}
                  onCancel={handleCancelCreate}
                  onDelete={activeBase ? () => setDeleteKbTarget(activeBase) : undefined}
                  onSave={() => void handleSaveConfig()}
                />
              ) : (
                activeBase && (
                  <KnowledgeDocsTab
                    docs={docs}
                    staleCount={staleCount}
                    renamingDoc={renamingDoc}
                    query={query}
                    hits={hits}
                    searching={searching}
                    searchedQuery={searchedQuery}
                    uploading={uploading}
                    rebuilding={rebuilding}
                    renamingBusy={renamingBusy}
                    retryingDocId={retryingDocId}
                    onUploadFile={(f) => void handleUploadFile(f)}
                    onRebuild={() => void handleRebuild()}
                    onStartRename={(doc) => setRenamingDoc({ id: doc.id, name: doc.name })}
                    onRenameDraftChange={setRenamingDoc}
                    onCommitRename={(doc, nextName) => void handleRenameDoc(doc, nextName)}
                    onRetryDoc={(doc) => void handleRetryDoc(doc)}
                    onRequestDeleteDoc={setDeleteDocTarget}
                    onQueryChange={setQuery}
                    onSearch={() => void handleSearch()}
                  />
                )
              )}
            </CardGroup>
          )
        }
      />

      <KnowledgeConfirmDialogs
        deleteKbTarget={deleteKbTarget}
        deleteDocTarget={deleteDocTarget}
        onCloseKb={() => setDeleteKbTarget(null)}
        onCloseDoc={() => setDeleteDocTarget(null)}
        onConfirmDeleteKb={async (target) => {
          const run = scope.begin();
          if (!run) return;
          setError(null);
          setNotice(null);
          try {
            await run.client.deleteKnowledgeBase(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteKbTarget(null);
          setNotice(`已删除知识库：${target.name}`);
          await reload(null).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
        onConfirmDeleteDoc={async (doc) => {
          if (!activeBase) return;
          const run = scope.begin();
          if (!run) return;
          const baseId = activeBase.id;
          setError(null);
          setNotice(null);
          try {
            await run.client.deleteKnowledgeDocument(doc.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteDocTarget(null);
          if (activeBaseIdRef.current !== baseId) return;
          setNotice(`已删除文档：${doc.name}`);
          await refreshActiveBase(baseId).catch((e) => {
            run.apply(() => {
              if (activeBaseIdRef.current === baseId) {
                setError(e instanceof Error ? e.message : String(e));
              }
            });
          });
        }}
      />
    </div>
  );
}
