import { useCallback, useEffect, useRef, useState } from "react";
import type { WebSearchConnection, WebSearchServiceConfig } from "@/api/configTypes";
import type { WebSearchQueryResult } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  EmptyState,
  ListRow,
  MasterDetailLayout,
  showToast,
  StatusBanner,
  Surface,
} from "@/designsystem";
import {
  useClientScope,
  validateWebSearchInstanceUrl,
  validateWebSearchToolName,
} from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { defaultConnection, normalizeService, type SearchDetailTab } from "./webSearchModel";
import { WebSearchServiceForm, type WebSearchDraft } from "./WebSearchServiceForm";

interface WebSearchPanelProps {
  createSignal: number;
  onChanged?: () => void;
  /** 嵌入「本地工具 → 网络搜索」右侧主区时为 true，使用顶部紧凑服务切换条避免双层 MasterDetail 嵌套。 */
  embedded?: boolean;
}

/**
 * 联网搜索服务管理面板（每条已启用且配置完备的搜索服务会自动动态注册为 `web_search` 分组下的独立工具）。
 */
export function WebSearchPanel({
  createSignal,
  onChanged,
  embedded = false,
}: WebSearchPanelProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("web_search");
  const [services, setServices] = useState<WebSearchServiceConfig[]>([]);
  const [draft, setDraft] = useState<WebSearchDraft | null>(null);
  const [detailTab, setDetailTab] = useState<SearchDetailTab>("config");
  const [testQuery, setTestQuery] = useState("最新 AI 进展");
  const [testBusy, setTestBusy] = useState(false);
  const [testResult, setTestResult] = useState<WebSearchQueryResult | null>(null);
  const [saving, setSaving] = useState(false);
  const [toggling, setToggling] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<WebSearchServiceConfig | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const scope = useClientScope(client);

  const startCreate = useCallback(() => {
    scope.invalidateChannel("test");
    setTestBusy(false);
    const id = `ws-${Date.now()}`;
    setDraft({
      creating: true,
      service: {
        id,
        toolName: `web_search_${id.slice(-4)}`,
        displayName: "",
        description: "",
        enabled: true,
        connection: defaultConnection("ZHIPU"),
      },
    });
    setDetailTab("config");
    setTestResult(null);
    setNotice(null);
    setError(null);
  }, [scope]);

  async function reload(preferId?: string | null, preserveUi = false) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const res = await run.awaitCurrent(run.client.getWebSearchSettings());
    if (!res.ok) return;
    const settings = res.value;
    run.apply(() => {
      const list = settings.services ?? [];
      setServices(list);
      const currentDraft = draftRef.current;
      const targetId = preferId === undefined ? currentDraft?.service.id : preferId;
      const matched = list.find((s) => s.id === targetId) ?? list[0] ?? null;
      if (preserveUi) {
        if (currentDraft?.creating) return;
        if (matched && currentDraft?.service.id === matched.id) return;
      }
      if (matched) {
        setDraft({ creating: false, service: normalizeService(matched) });
      } else {
        setDraft(null);
      }
    });
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("toggle");
    scope.invalidateChannel("test");
    setServices([]);
    setDraft(null);
    setDetailTab("config");
    setTestResult(null);
    setTestBusy(false);
    setSaving(false);
    setToggling(false);
    setDeleteTarget(null);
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
      startCreate();
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, startCreate]);

  if (!client) return null;

  async function handleSave() {
    if (!draft || saving) return;
    const run = scope.begin();
    if (!run) return;
    const normalized = normalizeService(draft.service);
    const conn = normalized.connection!;
    const displayName = normalized.displayName.trim();
    const toolName = normalized.toolName.trim() || `web_search_${normalized.id.slice(-4)}`;
    if (!displayName) {
      setError("请填写显示名称");
      setNotice(null);
      return;
    }
    const toolNameError = validateWebSearchToolName(toolName);
    if (toolNameError) {
      setError(toolNameError);
      setNotice(null);
      return;
    }
    const urlError = validateWebSearchInstanceUrl(conn.engine, conn.instanceUrl ?? "");
    if (urlError) {
      setError(urlError);
      setNotice(null);
      return;
    }
    const creating = draft.creating;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const trimmedConn: WebSearchConnection = {
        ...conn,
        instanceUrl: (conn.instanceUrl ?? "").trim(),
      };
      await run.client.saveWebSearchService(
        {
          ...normalized,
          displayName,
          toolName,
          description: normalized.description.trim(),
          connection: trimmedConn,
        },
        creating,
      );
      if (!run.isCurrent()) return;
      setTestResult(null);
      await reload(normalized.id);
      run.apply(() => {
        onChanged?.();
        showToast("搜索服务已保存", "success");
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSaving(false));
    }
  }

  async function handleRunTest() {
    if (!client || !draft) return;
    const query = testQuery.trim();
    if (!query) return;
    const conn = normalizeService(draft.service).connection!;
    const urlError = validateWebSearchInstanceUrl(conn.engine, conn.instanceUrl ?? "");
    if (urlError) {
      setTestResult({ query, results: [], error: urlError });
      return;
    }
    const run = scope.beginChannel("test");
    if (!run) return;
    setTestBusy(true);
    setTestResult(null);
    try {
      const res = await run.client.queryWebSearch(
        { ...conn, instanceUrl: (conn.instanceUrl ?? "").trim() },
        query,
        5,
      );
      run.apply(() => setTestResult(res));
    } catch (e) {
      run.apply(() =>
        setTestResult({
          query,
          results: [],
          error: e instanceof Error ? e.message : String(e),
        }),
      );
    } finally {
      run.apply(() => setTestBusy(false));
    }
  }

  async function handleToggleEnabled(enabled: boolean) {
    if (!client || !draft || toggling) return;
    const targetId = draft.service.id;
    const prevEnabled = draft.service.enabled;
    setDraft((cur) =>
      cur && cur.service.id === targetId ? { ...cur, service: { ...cur.service, enabled } } : cur,
    );
    if (draft.creating) return;
    const run = scope.beginChannel("toggle");
    if (!run) return;
    setToggling(true);
    setError(null);
    try {
      await run.client.toggleWebSearchService(targetId, enabled);
      if (!run.isCurrent()) return;
      onChanged?.();
      await reload(targetId, true);
    } catch (e) {
      run.apply(() => {
        setDraft((cur) =>
          cur && cur.service.id === targetId
            ? { ...cur, service: { ...cur.service, enabled: prevEnabled } }
            : cur,
        );
        setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setToggling(false));
    }
  }

  const formNode = draft ? (
    <WebSearchServiceForm
      draft={draft}
      detailTab={detailTab}
      error={error}
      saving={saving}
      toggling={toggling}
      testQuery={testQuery}
      testBusy={testBusy}
      testResult={testResult}
      onChangeDetailTab={setDetailTab}
      onChangeDraft={setDraft}
      onEngineSwitched={() => {
        scope.invalidateChannel("test");
        setTestBusy(false);
        setError(null);
        setNotice(null);
        setTestResult(null);
      }}
      onToggleEnabled={(enabled) => void handleToggleEnabled(enabled)}
      onSave={() => void handleSave()}
      onRequestDelete={setDeleteTarget}
      onChangeTestQuery={setTestQuery}
      onRunTest={() => void handleRunTest()}
    />
  ) : null;

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      {embedded ? (
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-1.5">
              {services.map((svc) => {
                const active = !draft?.creating && draft?.service.id === svc.id;
                const title = svc.displayName || svc.toolName || svc.id;
                return (
                  <Button
                    key={svc.id}
                    size="sm"
                    variant="secondary"
                    onClick={() => {
                      scope.invalidateChannel("test");
                      setTestBusy(false);
                      setDraft({ creating: false, service: normalizeService(svc) });
                      setTestResult(null);
                      setNotice(null);
                      setError(null);
                    }}
                    className={[
                      active
                        ? "border-[var(--mio-accent)]/60 font-semibold text-[var(--mio-accent)]"
                        : "",
                      svc.enabled ? "" : "opacity-60",
                    ]
                      .filter(Boolean)
                      .join(" ") || undefined}
                  >
                    <span>{title}</span>
                    {svc.connection?.engine && (
                      <Badge tone={active ? "accent" : "neutral"} size="xs">
                        {svc.connection.engine}
                      </Badge>
                    )}
                  </Button>
                );
              })}
              {draft?.creating && (
                <Badge tone="accent" size="sm">
                  新建搜索引擎
                </Badge>
              )}
            </div>
            <Button size="sm" variant="primary" onClick={startCreate}>
              <AppIcons.Add className="h-3.5 w-3.5" />
              新建搜索引擎
            </Button>
          </div>

          {formNode ? (
            <Surface slot="controlInset" radius="md" className="flex flex-col gap-3.5 p-3.5">
              {formNode}
            </Surface>
          ) : (
            <EmptyState className="py-8" />
          )}
        </div>
      ) : (
        <MasterDetailLayout
          listTitle={`搜索引擎（${services.length}）`}
          emptyIcon="Browser"
          listEmpty={services.length === 0}
          listContent={services.map((svc) => {
            const title = svc.displayName || svc.toolName || svc.id;
            return (
              <ListRow
                key={svc.id}
                appearance="grouped"
                active={draft?.service.id === svc.id}
                dimmed={!svc.enabled}
                onClick={() => {
                  scope.invalidateChannel("test");
                  setTestBusy(false);
                  setDraft({ creating: false, service: normalizeService(svc) });
                  setTestResult(null);
                  setNotice(null);
                  setError(null);
                }}
                leading={<AppIcons.Browser className="h-mio-icon-md w-mio-icon-md text-[var(--mio-accent)]" />}
                title={title}
                badge={
                  svc.connection?.engine ? (
                    <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-1.5 py-0.5 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                      {svc.connection.engine}
                    </span>
                  ) : undefined
                }
                subtitle={<span className="font-mono">{svc.toolName}</span>}
              />
            );
          })}
          detailContent={
            formNode ? <CardGroup bodyClassName="flex flex-col gap-3.5">{formNode}</CardGroup> : null
          }
        />
      )}

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除联网搜索服务？"
        description={
          deleteTarget
            ? `确定删除搜索引擎「${deleteTarget.displayName || deleteTarget.toolName || deleteTarget.id}」？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!deleteTarget) return;
          const run = scope.begin();
          if (!run) return;
          const target = deleteTarget;
          setError(null);
          setNotice(null);
          try {
            await run.client.deleteWebSearchService(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            setError(e instanceof Error ? e.message : String(e));
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteTarget(null);
          onChanged?.();
          setNotice("已删除搜索服务");
          await reload(null).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
      />
    </div>
  );
}
