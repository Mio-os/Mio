import { useEffect, useRef, useState } from "react";
import type {
  WebSearchConnection,
  WebSearchEngine,
  WebSearchServiceConfig,
} from "@/api/configTypes";
import type { WebSearchQueryResult } from "@/api/runtimeTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
  showToast,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";

const ENGINE_OPTIONS: { id: WebSearchEngine; label: string; hint: string }[] = [
  { id: "ZHIPU", label: "智谱搜索 (Zhipu)", hint: "需智谱 API Key，可选 search_pro / search_std" },
  { id: "BRAVE", label: "Brave Search", hint: "需 Brave Search API Key" },
  { id: "EXA", label: "Exa Search", hint: "需 Exa API Key，适合语义与论文检索" },
  { id: "DEEPSEEK", label: "DeepSeek Search", hint: "需对应搜索密钥" },
  { id: "SEARXNG", label: "SearXNG（自建实例）", hint: "填写自建实例地址（支持 JSON 格式输出）" },
];

interface WebSearchPanelProps {
  createSignal: number;
  onChanged?: () => void;
}

function defaultConnection(engine: WebSearchEngine = "ZHIPU"): WebSearchConnection {
  return {
    engine,
    apiKey: "",
    instanceUrl: "",
    zhipuEngine: "search_pro",
  };
}

/**
 * 设置 → 联网搜索服务全量管理（新增 / 编辑 / 启停 / 删除 / 实时检索测试）。
 */
export function WebSearchPanel({ createSignal, onChanged }: WebSearchPanelProps) {
  const client = useNodeStore((s) => s.client);
  const [services, setServices] = useState<WebSearchServiceConfig[]>([]);
  const [editing, setEditing] = useState<{ service: WebSearchServiceConfig; creating: boolean } | null>(
    null,
  );
  const [testTarget, setTestTarget] = useState<WebSearchServiceConfig | null>(null);
  const [testQuery, setTestQuery] = useState("最新 AI 进展");
  const [testBusy, setTestBusy] = useState(false);
  const [testResult, setTestResult] = useState<WebSearchQueryResult | null>(null);
  const [saving, setSaving] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<WebSearchServiceConfig | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const settings = await client.getWebSearchSettings();
    setServices(settings.services ?? []);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  function openCreate() {
    const id = `ws-${Date.now()}`;
    setEditing({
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
  }

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      openCreate();
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return null;

  async function handleSave() {
    if (!client || !editing) return;
    const svc = editing.service;
    const displayName = svc.displayName.trim();
    const toolName = svc.toolName.trim() || `web_search_${svc.id.slice(-4)}`;
    if (!displayName) return;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      await client.saveWebSearchService(
        {
          ...svc,
          displayName,
          toolName,
          description: svc.description.trim(),
        },
        editing.creating,
      );
      setEditing(null);
      await reload();
      onChanged?.();
      showToast("搜索服务已保存", "success");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  async function handleRunTest() {
    if (!client || !testTarget || !testQuery.trim()) return;
    setTestBusy(true);
    setTestResult(null);
    try {
      const conn: WebSearchConnection = {
        engine: (testTarget.connection?.engine as WebSearchEngine) || "ZHIPU",
        apiKey: testTarget.connection?.apiKey ?? "",
        instanceUrl: testTarget.connection?.instanceUrl ?? "",
        zhipuEngine: testTarget.connection?.zhipuEngine || "search_pro",
      };
      const res = await client.queryWebSearch(conn, testQuery.trim(), 5);
      setTestResult(res);
    } catch (e) {
      setTestResult({
        query: testQuery.trim(),
        results: [],
        error: e instanceof Error ? e.message : String(e),
      });
    } finally {
      setTestBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup
        title={`联网搜索服务（${services.length}）`}
        padding="list"
        divided
      >
        {services.length === 0 ? (
          <EmptyState label="暂无搜索服务，点右上角添加搜索引擎" className="py-8" />
        ) : (
          services.map((svc) => {
            const title = svc.displayName || svc.toolName || svc.id;
            const engine = svc.connection?.engine || "";
            return (
              <div key={svc.id} className="flex items-center justify-between gap-2 px-4 py-3">
                <div className="flex min-w-0 items-center gap-2.5">
                  <AppIcons.Browser className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="truncate text-[13.5px] font-medium text-[var(--mio-text)]">
                        {title}
                      </span>
                      {engine && (
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                          {engine}
                        </span>
                      )}
                    </div>
                    <div className="mt-0.5 truncate text-[11.5px] text-[var(--mio-text-muted)]">
                      <span className="font-mono">{svc.toolName}</span>
                      {svc.description ? ` · ${svc.description}` : ""}
                    </div>
                  </div>
                </div>

                <div className="flex shrink-0 items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => {
                      setTestTarget(svc);
                      setTestResult(null);
                    }}
                    className={GHOST_BTN_CLS}
                  >
                    测试
                  </button>
                  <IconButton
                    label="编辑搜索服务"
                    size="sm"
                    onClick={() =>
                      setEditing({
                        creating: false,
                        service: {
                          ...svc,
                          connection: {
                            engine: (svc.connection?.engine as WebSearchEngine) || "ZHIPU",
                            apiKey: svc.connection?.apiKey ?? "",
                            instanceUrl: svc.connection?.instanceUrl ?? "",
                            zhipuEngine: svc.connection?.zhipuEngine || "search_pro",
                          },
                        },
                      })
                    }
                  >
                    <AppIcons.Edit className="h-3.5 w-3.5" />
                  </IconButton>
                  <TactileSwitch
                    checked={svc.enabled}
                    onChange={(enabled) =>
                      void client
                        .toggleWebSearchService(svc.id, enabled)
                        .then(() => {
                          onChanged?.();
                          return reload();
                        })
                    }
                    label={title}
                  />
                  <IconButton
                    label="删除搜索服务"
                    size="sm"
                    danger
                    onClick={() => setDeleteTarget(svc)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </div>
              </div>
            );
          })
        )}
      </CardGroup>

      {/* 新增 / 编辑搜索服务弹窗 */}
      <ModalDialog open={editing !== null} onClose={() => setEditing(null)} maxWidthClass="max-w-[480px]">
        {editing && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {editing.creating ? "添加联网搜索引擎" : "编辑联网搜索引擎"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setEditing(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="显示名称">
                  <input
                    autoFocus
                    value={editing.service.displayName}
                    onChange={(e) =>
                      setEditing({
                        ...editing,
                        service: { ...editing.service, displayName: e.target.value },
                      })
                    }
                    placeholder="如：智谱搜索"
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="工具名（供模型调用）">
                  <input
                    value={editing.service.toolName}
                    onChange={(e) =>
                      setEditing({
                        ...editing,
                        service: { ...editing.service, toolName: e.target.value },
                      })
                    }
                    placeholder="web_search_zhipu"
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>

              <FieldLabel label="搜索引擎类型">
                <select
                  value={editing.service.connection?.engine || "ZHIPU"}
                  onChange={(e) =>
                    setEditing({
                      ...editing,
                      service: {
                        ...editing.service,
                        connection: {
                          ...defaultConnection(e.target.value as WebSearchEngine),
                          apiKey: editing.service.connection?.apiKey ?? "",
                          instanceUrl: editing.service.connection?.instanceUrl ?? "",
                          zhipuEngine: editing.service.connection?.zhipuEngine || "search_pro",
                        },
                      },
                    })
                  }
                  className={FIELD_CLS}
                >
                  {ENGINE_OPTIONS.map((opt) => (
                    <option key={opt.id} value={opt.id}>
                      {opt.label}
                    </option>
                  ))}
                </select>
              </FieldLabel>

              {editing.service.connection?.engine === "SEARXNG" && (
                <FieldLabel label="SearXNG 实例地址">
                  <input
                    value={editing.service.connection.instanceUrl ?? ""}
                    onChange={(e) =>
                      setEditing({
                        ...editing,
                        service: {
                          ...editing.service,
                          connection: {
                            ...editing.service.connection!,
                            instanceUrl: e.target.value,
                          },
                        },
                      })
                    }
                    placeholder="https://searx.example.com"
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              )}

              {editing.service.connection?.engine === "ZHIPU" && (
                <FieldLabel label="智谱搜索档位">
                  <select
                    value={editing.service.connection.zhipuEngine || "search_pro"}
                    onChange={(e) =>
                      setEditing({
                        ...editing,
                        service: {
                          ...editing.service,
                          connection: {
                            ...editing.service.connection!,
                            zhipuEngine: e.target.value,
                          },
                        },
                      })
                    }
                    className={FIELD_CLS}
                  >
                    <option value="search_pro">search_pro（高阶）</option>
                    <option value="search_std">search_std（标准）</option>
                    <option value="search_pro_sogou">search_pro_sogou（搜狗）</option>
                    <option value="search_pro_quark">search_pro_quark（夸克）</option>
                  </select>
                </FieldLabel>
              )}

              <FieldLabel label="API Key">
                <input
                  type="password"
                  value={editing.service.connection?.apiKey ?? ""}
                  onChange={(e) =>
                    setEditing({
                      ...editing,
                      service: {
                        ...editing.service,
                        connection: {
                          ...editing.service.connection!,
                          apiKey: e.target.value,
                        },
                      },
                    })
                  }
                  placeholder={
                    editing.service.connection?.engine === "SEARXNG"
                      ? "可选（公开实例留空）"
                      : "输入引擎 API Key"
                  }
                  className={FIELD_CLS}
                />
              </FieldLabel>

              <FieldLabel label="工具描述（可选）">
                <input
                  value={editing.service.description}
                  onChange={(e) =>
                    setEditing({
                      ...editing,
                      service: { ...editing.service, description: e.target.value },
                    })
                  }
                  placeholder="说明该搜索服务的用途与适用范围"
                  className={FIELD_CLS}
                />
              </FieldLabel>

              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={saving || !editing.service.displayName.trim()}
                  onClick={() => void handleSave()}
                  className={PRIMARY_BTN_CLS}
                >
                  {saving ? "保存中…" : "保存服务"}
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      {/* 在线测活弹窗 */}
      <ModalDialog open={testTarget !== null} onClose={() => setTestTarget(null)} maxWidthClass="max-w-[540px]">
        {testTarget && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
                检索测试 · {testTarget.displayName || testTarget.toolName}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setTestTarget(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3 p-5">
              <div className="flex items-center gap-2">
                <input
                  value={testQuery}
                  onChange={(e) => setTestQuery(e.target.value)}
                  onKeyDown={(e) => e.key === "Enter" && void handleRunTest()}
                  placeholder="输入关键词测试连通性…"
                  className={`${FIELD_CLS} flex-1`}
                />
                <button
                  type="button"
                  disabled={testBusy || !testQuery.trim()}
                  onClick={() => void handleRunTest()}
                  className={PRIMARY_BTN_CLS}
                >
                  {testBusy ? "检索中…" : "测试检索"}
                </button>
              </div>

              {testResult?.error && (
                <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
                  {testResult.error}
                </div>
              )}

              {testResult && !testResult.error && (
                <div className="mio-scroll-hidden flex max-h-[300px] flex-col gap-2 overflow-y-auto">
                  {testResult.results.length === 0 ? (
                    <EmptyState label="未返回匹配结果" className="py-6" />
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
          </>
        )}
      </ModalDialog>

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
          await client.deleteWebSearchService(target.id);
          onChanged?.();
          setNotice("已删除搜索服务");
          await reload();
        }}
      />
    </div>
  );
}
