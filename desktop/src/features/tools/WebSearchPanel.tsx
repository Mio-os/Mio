import { useEffect, useRef, useState } from "react";
import type {
  WebSearchConnection,
  WebSearchEngine,
  WebSearchServiceConfig,
} from "@/api/configTypes";
import type { WebSearchQueryResult } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  Select,
  showToast,
  StatusBanner,
  TactileSwitch,
  TextInput,
} from "@/designsystem";
import { validateWebSearchInstanceUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import {
  DEFAULT_SEARCH_DETAIL_TABS,
  defaultConnection,
  ENGINE_OPTIONS,
  normalizeService,
  type SearchDetailTab,
} from "./webSearchModel";
import { WebSearchTestTab } from "./WebSearchTestTab";

interface WebSearchPanelProps {
  createSignal: number;
  onChanged?: () => void;
}

/**
 * 工具集合 · 联网搜索（主从双栏 + 右主区分段原位配置与实时测活，彻底消灭双弹窗）。
 */
export function WebSearchPanel({ createSignal, onChanged }: WebSearchPanelProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("web_search");
  const [services, setServices] = useState<WebSearchServiceConfig[]>([]);
  const [draft, setDraft] = useState<{ service: WebSearchServiceConfig; creating: boolean } | null>(
    null,
  );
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
  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);
  const toggleSeqRef = useRef(0);
  const testSeqRef = useRef(0);

  async function reload(preferId?: string | null, preserveUi = false) {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const settings = await reqClient.getWebSearchSettings();
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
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
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    toggleSeqRef.current += 1;
    testSeqRef.current += 1;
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
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return null;

  async function handleSave() {
    if (!client || !draft || saving) return;
    const normalized = normalizeService(draft.service);
    const conn = normalized.connection!;
    const displayName = normalized.displayName.trim();
    const toolName = normalized.toolName.trim() || `web_search_${normalized.id.slice(-4)}`;
    if (!displayName) {
      setError("请填写显示名称");
      setNotice(null);
      return;
    }
    const urlError = validateWebSearchInstanceUrl(conn.engine, conn.instanceUrl ?? "");
    if (urlError) {
      setError(urlError);
      setNotice(null);
      return;
    }
    const reqClient = client;
    const creating = draft.creating;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const trimmedConn: WebSearchConnection = {
        ...conn,
        instanceUrl: (conn.instanceUrl ?? "").trim(),
      };
      await reqClient.saveWebSearchService(
        {
          ...normalized,
          displayName,
          toolName,
          description: normalized.description.trim(),
          connection: trimmedConn,
        },
        creating,
      );
      if (clientRef.current !== reqClient) return;
      setTestResult(null);
      await reload(normalized.id);
      if (clientRef.current !== reqClient) return;
      onChanged?.();
      showToast("搜索服务已保存", "success");
    } catch (e) {
      if (clientRef.current === reqClient) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (clientRef.current === reqClient) setSaving(false);
    }
  }

  async function handleRunTest() {
    if (!client || !draft) return;
    const query = testQuery.trim();
    if (!query) return;
    const conn = normalizeService(draft.service).connection!;
    const urlError = validateWebSearchInstanceUrl(conn.engine, conn.instanceUrl ?? "");
    if (urlError) {
      setTestResult({
        query,
        results: [],
        error: urlError,
      });
      return;
    }
    const reqClient = client;
    const seq = ++testSeqRef.current;
    setTestBusy(true);
    setTestResult(null);
    try {
      const res = await reqClient.queryWebSearch(
        { ...conn, instanceUrl: (conn.instanceUrl ?? "").trim() },
        query,
        5,
      );
      if (seq !== testSeqRef.current || clientRef.current !== reqClient) return;
      setTestResult(res);
    } catch (e) {
      if (seq !== testSeqRef.current || clientRef.current !== reqClient) return;
      setTestResult({
        query,
        results: [],
        error: e instanceof Error ? e.message : String(e),
      });
    } finally {
      if (seq === testSeqRef.current && clientRef.current === reqClient) setTestBusy(false);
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
    const reqClient = client;
    const seq = ++toggleSeqRef.current;
    setToggling(true);
    setError(null);
    try {
      await reqClient.toggleWebSearchService(targetId, enabled);
      if (clientRef.current !== reqClient) return;
      onChanged?.();
      await reload(targetId, true);
    } catch (e) {
      if (clientRef.current === reqClient) {
        setDraft((cur) =>
          cur && cur.service.id === targetId
            ? { ...cur, service: { ...cur.service, enabled: prevEnabled } }
            : cur,
        );
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (clientRef.current === reqClient && seq === toggleSeqRef.current) setToggling(false);
    }
  }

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
                setDraft({ creating: false, service: normalizeService(svc) });
                setTestResult(null);
                setNotice(null);
                setError(null);
              }}
              leading={<AppIcons.Browser className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
              title={title}
              badge={
                svc.connection?.engine ? (
                  <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--mio-text-muted)]">
                    {svc.connection.engine}
                  </span>
                ) : undefined
              }
              subtitle={<span className="font-mono">{svc.toolName}</span>}
            />
          );
        })}
        detailContent={
          !draft ? null : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Browser className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={draft.service.displayName.trim() || "新建联网搜索引擎"}
                subtitle={<span className="font-mono">{draft.service.toolName}</span>}
                actions={
                  <SegmentedPill
                    value={detailTab}
                    options={DEFAULT_SEARCH_DETAIL_TABS}
                    onChange={setDetailTab}
                    size="sm"
                  />
                }
              />

              {detailTab === "config" ? (
                <>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <FieldLabel label="显示名称">
                      <TextInput
                        value={draft.service.displayName}
                        onChange={(e) =>
                          setDraft({
                            ...draft,
                            service: { ...draft.service, displayName: e.target.value },
                          })
                        }
                        placeholder="如：智谱搜索"
                      />
                    </FieldLabel>
                    <FieldLabel label="工具名（供模型调用）">
                      <TextInput
                        value={draft.service.toolName}
                        onChange={(e) =>
                          setDraft({
                            ...draft,
                            service: { ...draft.service, toolName: e.target.value },
                          })
                        }
                        placeholder="web_search_zhipu"
                        mono
                      />
                    </FieldLabel>
                  </div>

                  <FieldLabel label="搜索引擎类型">
                    <Select
                      value={draft.service.connection?.engine || "ZHIPU"}
                      onChange={(e) => {
                        const nextEngine = e.target.value as WebSearchEngine;
                        setDraft({
                          ...draft,
                          service: {
                            ...draft.service,
                            connection: {
                              ...defaultConnection(nextEngine),
                              apiKey: draft.service.connection?.apiKey ?? "",
                              instanceUrl: "",
                              zhipuEngine: draft.service.connection?.zhipuEngine || "search_pro",
                            },
                          },
                        });
                        setError(null);
                        setNotice(null);
                        setTestResult(null);
                      }}
                    >
                      {ENGINE_OPTIONS.map((opt) => (
                        <option key={opt.id} value={opt.id}>
                          {opt.label}
                        </option>
                      ))}
                    </Select>
                  </FieldLabel>

                  {draft.service.connection?.engine === "SEARXNG" && (
                    <FieldLabel label="SearXNG 实例地址">
                      <TextInput
                        value={draft.service.connection.instanceUrl ?? ""}
                        invalid={Boolean(
                          error &&
                            (error.includes("SearXNG 实例地址") ||
                              error.includes("搜索引擎实例地址")),
                        )}
                        onChange={(e) =>
                          setDraft({
                            ...draft,
                            service: {
                              ...draft.service,
                              connection: {
                                ...draft.service.connection!,
                                instanceUrl: e.target.value,
                              },
                            },
                          })
                        }
                        placeholder="https://searx.example.com"
                        mono
                      />
                    </FieldLabel>
                  )}

                  {draft.service.connection?.engine === "ZHIPU" && (
                    <FieldLabel label="智谱搜索档位">
                      <Select
                        value={draft.service.connection.zhipuEngine || "search_pro"}
                        onChange={(e) =>
                          setDraft({
                            ...draft,
                            service: {
                              ...draft.service,
                              connection: {
                                ...draft.service.connection!,
                                zhipuEngine: e.target.value,
                              },
                            },
                          })
                        }
                      >
                        <option value="search_pro">search_pro（高阶）</option>
                        <option value="search_std">search_std（标准）</option>
                        <option value="search_pro_sogou">search_pro_sogou（搜狗）</option>
                        <option value="search_pro_quark">search_pro_quark（夸克）</option>
                      </Select>
                    </FieldLabel>
                  )}

                  <FieldLabel label="API Key">
                    <TextInput
                      type="password"
                      value={draft.service.connection?.apiKey ?? ""}
                      onChange={(e) =>
                        setDraft({
                          ...draft,
                          service: {
                            ...draft.service,
                            connection: {
                              ...draft.service.connection!,
                              apiKey: e.target.value,
                            },
                          },
                        })
                      }
                      placeholder={
                        draft.service.connection?.engine === "SEARXNG"
                          ? "可选（公开实例留空）"
                          : "输入引擎 API Key"
                      }
                    />
                  </FieldLabel>

                  <FieldLabel label="工具描述（可选）">
                    <TextInput
                      value={draft.service.description}
                      onChange={(e) =>
                        setDraft({
                          ...draft,
                          service: { ...draft.service, description: e.target.value },
                        })
                      }
                      placeholder="说明该搜索服务的用途与适用范围"
                    />
                  </FieldLabel>

                  <div className="flex items-center justify-between rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30 px-3.5 py-2.5 text-[12.5px]">
                    <span className="text-[var(--mio-text)]">启用此搜索服务</span>
                    <TactileSwitch
                      checked={draft.service.enabled}
                      disabled={toggling}
                      onChange={(enabled) => void handleToggleEnabled(enabled)}
                      label="启用此搜索服务"
                    />
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                    <div>
                      {!draft.creating && (
                        <Button
                          onClick={() => setDeleteTarget(draft.service)}
                          variant="danger"
                        >
                          删除服务
                        </Button>
                      )}
                    </div>
                    <Button
                      disabled={saving || !draft.service.displayName.trim()}
                      onClick={() => void handleSave()}
                      variant="primary"
                    >
                      {saving ? "保存中…" : "保存服务"}
                    </Button>
                  </div>
                </>
              ) : (
                <WebSearchTestTab
                  query={testQuery}
                  busy={testBusy}
                  result={testResult}
                  onChangeQuery={setTestQuery}
                  onRunTest={() => void handleRunTest()}
                />
              )}
            </CardGroup>
          )
        }
      />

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
          if (!client || !deleteTarget) return;
          const reqClient = client;
          const target = deleteTarget;
          setError(null);
          setNotice(null);
          try {
            await reqClient.deleteWebSearchService(target.id);
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            setError(e instanceof Error ? e.message : String(e));
            throw e;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteTarget(null);
          onChanged?.();
          setNotice("已删除搜索服务");
          await reload(null).catch((e) => {
            if (clientRef.current === reqClient) {
              setError(e instanceof Error ? e.message : String(e));
            }
          });
        }}
      />
    </div>
  );
}
