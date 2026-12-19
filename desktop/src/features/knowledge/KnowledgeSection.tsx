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
  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);
  const docsSeqRef = useRef(0);
  const searchSeqRef = useRef(0);
  const dirtyFieldsRef = useRef<Set<keyof KnowledgeConfigFieldErrors>>(new Set());

  async function refreshActiveBase(baseId: string) {
    if (!client) return;
    const reqClient = client;
    const seq = ++docsSeqRef.current;
    try {
      const [nextDocs, stale] = await Promise.all([
        reqClient.listKnowledgeDocuments(baseId),
        reqClient.getKnowledgeStaleCount(baseId),
      ]);
      if (
        seq === docsSeqRef.current &&
        clientRef.current === reqClient &&
        activeBaseIdRef.current === baseId
      ) {
        setDocs(nextDocs);
        setStaleCount(stale);
      }
    } catch (e) {
      if (seq === docsSeqRef.current && clientRef.current === reqClient) {
        setError(e instanceof Error ? e.message : String(e));
      }
    }
  }

  async function selectBase(kb: KnowledgeBase) {
    if (!client) return;
    searchSeqRef.current += 1;
    docsSeqRef.current += 1;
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
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const [bRes, mRes] = await Promise.allSettled([
      reqClient.listKnowledgeBases(),
      reqClient.listModels(),
    ]);
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
    if (bRes.status === "rejected") throw bRes.reason;
    const bList = bRes.value;
    setBases(bList);
    if (mRes.status === "fulfilled") {
      setModels(mRes.value);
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
      searchSeqRef.current += 1;
      docsSeqRef.current += 1;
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
    loadSeqRef.current += 1;
    docsSeqRef.current += 1;
    searchSeqRef.current += 1;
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
    if (!client) return;
    const reqClient = client;
    reload(null).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    const reqClient = client;
    reload(undefined, true).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      prevBaseIdRef.current = activeBaseIdRef.current;
      searchSeqRef.current += 1;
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
    if (!client || !configDraft || savingConfig) return;
    const parsed = parseAndValidateKnowledgeConfig(configDraft);
    if (!parsed.ok) {
      setFieldErrors(parsed.errors);
      setError(parsed.firstError);
      setNotice(null);
      return;
    }
    const reqClient = client;
    const wasCreating = creating;
    setFieldErrors({});
    setSavingConfig(true);
    setError(null);
    setNotice(null);
    try {
      const saved = await reqClient.upsertKnowledgeBase({
        id: configDraft.id,
        name: parsed.values.name,
        embeddingModelId: configDraft.embeddingModelId,
        rerankModelId: configDraft.rerankModelId,
        topK: parsed.values.topK,
        threshold: parsed.values.threshold,
        dimensions: parsed.values.dimensions,
        createdAt: configDraft.createdAt,
      });
      if (clientRef.current !== reqClient) return;
      setCreating(false);
      await reload(saved.id);
      if (clientRef.current === reqClient) {
        setNotice(wasCreating ? "已新建知识库" : "知识库配置已保存");
      }
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setSavingConfig(false);
    }
  }

  async function handleUploadFile(file: File) {
    if (!client || !activeBase || uploading) return;
    const reqClient = client;
    const baseId = activeBase.id;
    setUploading(true);
    setError(null);
    setNotice(null);
    try {
      const b64 = await fileToBase64(file);
      if (clientRef.current !== reqClient) return;
      await reqClient.uploadKnowledgeDocument(baseId, file.name, file.type || "text/plain", b64);
      if (clientRef.current !== reqClient) return;
      await refreshActiveBase(baseId);
      if (clientRef.current === reqClient) setNotice(`已导入文档：${file.name}`);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setUploading(false);
    }
  }

  async function handleRebuild() {
    if (!client || !activeBase || rebuilding) return;
    const reqClient = client;
    const baseId = activeBase.id;
    setRebuilding(true);
    setError(null);
    setNotice(null);
    try {
      await reqClient.rebuildKnowledgeBase(baseId);
      if (clientRef.current !== reqClient) return;
      setNotice("已触发索引重建");
      await refreshActiveBase(baseId);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setRebuilding(false);
    }
  }

  async function handleRenameDoc(doc: KnowledgeDocument, nextName: string) {
    if (!client || !activeBase || renamingBusy) return;
    const reqClient = client;
    const baseId = activeBase.id;
    setRenamingBusy(true);
    setError(null);
    try {
      await reqClient.renameKnowledgeDocument(doc.id, nextName);
      if (clientRef.current !== reqClient) return;
      await refreshActiveBase(baseId);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setRenamingBusy(false);
    }
  }

  async function handleRetryDoc(doc: KnowledgeDocument) {
    if (!client || !activeBase || retryingDocId) return;
    const reqClient = client;
    const baseId = activeBase.id;
    setRetryingDocId(doc.id);
    setError(null);
    setNotice(null);
    try {
      await reqClient.retryKnowledgeDocument(doc.id);
      if (clientRef.current !== reqClient) return;
      setNotice(`已重试索引：${doc.name}`);
      await refreshActiveBase(baseId);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setRetryingDocId(null);
    }
  }

  async function handleSearch() {
    const q = query.trim();
    if (!client || !activeBase || !q || searching) return;
    const reqClient = client;
    const baseId = activeBase.id;
    const seq = ++searchSeqRef.current;
    setSearching(true);
    setError(null);
    try {
      const nextHits = await reqClient.searchKnowledgeBase(baseId, q);
      if (
        searchSeqRef.current === seq &&
        clientRef.current === reqClient &&
        activeBaseIdRef.current === baseId
      ) {
        setHits(nextHits);
        setSearchedQuery(q);
      }
    } catch (e) {
      if (
        searchSeqRef.current === seq &&
        clientRef.current === reqClient &&
        activeBaseIdRef.current === baseId
      ) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (searchSeqRef.current === seq && clientRef.current === reqClient) {
        setSearching(false);
      }
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`知识库（${bases.length}）`}
        emptyIcon="Knowledge"
        listEmpty={bases.length === 0}
        listContent={bases.map((b) => (
          <ListRow
            key={b.id}
            appearance="grouped"
            active={!creating && activeBase?.id === b.id}
            onClick={() => void selectBase(b)}
            leading={<AppIcons.Knowledge className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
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
          const reqClient = client;
          setError(null);
          setNotice(null);
          try {
            await reqClient.deleteKnowledgeBase(target.id);
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            throw e;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteKbTarget(null);
          setNotice(`已删除知识库：${target.name}`);
          await reload(null).catch((e) => {
            if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
          });
        }}
        onConfirmDeleteDoc={async (doc) => {
          if (!activeBase) return;
          const reqClient = client;
          const baseId = activeBase.id;
          setError(null);
          setNotice(null);
          try {
            await reqClient.deleteKnowledgeDocument(doc.id);
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            throw e;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteDocTarget(null);
          setNotice(`已删除文档：${doc.name}`);
          await refreshActiveBase(baseId).catch((e) => {
            if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
          });
        }}
      />
    </div>
  );
}
