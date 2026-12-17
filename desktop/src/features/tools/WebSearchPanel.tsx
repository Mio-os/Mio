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
  EmptyState,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  Select,
  showToast,
  StatusBanner,
  TactileSwitch,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { validateWebSearchInstanceUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

const ENGINE_OPTIONS: { id: WebSearchEngine; label: string }[] = [
  { id: "ZHIPU", label: "智谱搜索 (Zhipu)" },
  { id: "BRAVE", label: "Brave Search" },
  { id: "EXA", label: "Exa Search" },
  { id: "DEEPSEEK", label: "DeepSeek Search" },
  { id: "SEARXNG", label: "SearXNG（自建实例）" },
];

type SearchDetailTab = "config" | "test";
const DETAIL_TABS: readonly SegmentedOption<SearchDetailTab>[] = [
  { value: "config", label: "引擎配置" },
  { value: "test", label: "检索测试" },
];

function defaultConnection(engine: WebSearchEngine = "ZHIPU"): WebSearchConnection {
  return { engine, apiKey: "", instanceUrl: "", zhipuEngine: "search_pro" };
}

function normalizeService(svc: WebSearchServiceConfig): WebSearchServiceConfig {
  return {
    ...svc,
    connection: {
      engine: (svc.connection?.engine as WebSearchEngine) || "ZHIPU",
      apiKey: svc.connection?.apiKey ?? "",
      instanceUrl: svc.connection?.instanceUrl ?? "",
      zhipuEngine: svc.connection?.zhipuEngine || "search_pro",
    },
  };
}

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
  const [deleteTarget, setDeleteTarget] = useState<WebSearchServiceConfig | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const draftRef = useRef(draft);
  draftRef.current = draft;

  async function reload(preferId?: string | null, preserveUi = false) {
    if (!client) return;
    const settings = await client.getWebSearchSettings();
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
    if (!client) return;
    reload(null).catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    reload(undefined, true).catch((e) => setError(e instanceof Error ? e.message : String(e)));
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
    if (!client || !draft) return;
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
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const trimmedConn: WebSearchConnection = {
        ...conn,
        instanceUrl: (conn.instanceUrl ?? "").trim(),
      };
      await client.saveWebSearchService(
        {
          ...normalized,
          displayName,
          toolName,
          description: normalized.description.trim(),
          connection: trimmedConn,
        },
        draft.creating,
      );
      setTestResult(null);
      await reload(normalized.id);
      onChanged?.();
      showToast("搜索服务已保存", "success");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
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
    setTestBusy(true);
    setTestResult(null);
    try {
      const res = await client.queryWebSearch(
        { ...conn, instanceUrl: (conn.instanceUrl ?? "").trim() },
        query,
        5,
      );
      setTestResult(res);
    } catch (e) {
      setTestResult({
        query,
        results: [],
        error: e instanceof Error ? e.message : String(e),
      });
    } finally {
      setTestBusy(false);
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
                    options={DETAIL_TABS}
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
                      onChange={(enabled) => {
                        setDraft({ ...draft, service: { ...draft.service, enabled } });
                        if (!draft.creating) {
                          void client
                            .toggleWebSearchService(draft.service.id, enabled)
                            .then(() => {
                              onChanged?.();
                              return reload(draft.service.id);
                            })
                            .catch((e) => setError(e instanceof Error ? e.message : String(e)));
                        }
                      }}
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
                <div className="flex flex-col gap-3">
                  <div className="flex items-center gap-2">
                    <TextInput
                      value={testQuery}
                      onChange={(e) => setTestQuery(e.target.value)}
                      onKeyDown={(e) => e.key === "Enter" && void handleRunTest()}
                      placeholder="输入关键词测试连通性…"
                      className="flex-1"
                    />
                    <Button
                      disabled={testBusy || !testQuery.trim()}
                      onClick={() => void handleRunTest()}
                      variant="primary"
                    >
                      {testBusy ? "检索中…" : "测试检索"}
                    </Button>
                  </div>

                  {testResult?.error && (
                    <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
                      {testResult.error}
                    </div>
                  )}

                  {testResult && !testResult.error && (
                    <div className="flex flex-col gap-2">
                      {testResult.results.length === 0 ? (
                        <EmptyState className="py-6" />
                      ) : (
                        testResult.results.map((hit, i) => (
                          <a
                            key={`${hit.url}-${i}`}
                            href={hit.url}
                            target="_blank"
                            rel="noreferrer"
                            className="mio-pressable block rounded-[12px] border border-[var(--mio-border)]/70 px-3 py-2"
                          >
                            <div className="truncate text-[13px] font-medium text-[var(--mio-accent)]">
                              {hit.title || hit.url}
                            </div>
                            {hit.snippet && (
                              <div className="mt-1 line-clamp-2 text-[12px] text-[var(--mio-text-muted)]">
                                {hit.snippet}
                              </div>
                            )}
                          </a>
                        ))
                      )}
                    </div>
                  )}
                </div>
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
          const target = deleteTarget;
          setDeleteTarget(null);
          setError(null);
          setNotice(null);
          try {
            await client.deleteWebSearchService(target.id);
            onChanged?.();
            await reload(null);
            setNotice("已删除搜索服务");
          } catch (e) {
            setError(e instanceof Error ? e.message : String(e));
          }
        }}
      />
    </div>
  );
}
