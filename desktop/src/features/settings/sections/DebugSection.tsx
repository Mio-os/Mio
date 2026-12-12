import { useEffect, useState } from "react";
import type { NetworkLogEntry, SessionLogRecord } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, GHOST_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard, formatBytes } from "@/shared/node/DisconnectedCard";

function prettyBody(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return "";
  if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return raw;
    }
  }
  return raw;
}

/**
 * 设置分区：网络抓包（直连总插座 `/api/v1/network-logs` 与 `/network-logs/{id}/request-body`）。
 */
export function NetcaptureSection() {
  const client = useNodeStore((s) => s.client);
  const [logs, setLogs] = useState<NetworkLogEntry[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [bodyTab, setBodyTab] = useState<"response" | "request" | "headers">("response");
  const [reqBodies, setReqBodies] = useState<Record<string, string>>({});
  const [loadingReq, setLoadingReq] = useState(false);
  const [confirmClear, setConfirmClear] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const list = await client.listNetworkLogs();
    setLogs(list);
    setReqBodies({});
    setSelectedId((prev) => (list.some((x) => x.id === prev) ? prev : (list[0]?.id ?? null)));
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || bodyTab !== "request" || !selectedId || selectedId in reqBodies) return;
    let cancelled = false;
    setLoadingReq(true);
    client
      .fetchNetworkRequestBody(selectedId)
      .then((text) => {
        if (!cancelled) {
          setReqBodies((prev) => ({ ...prev, [selectedId]: text }));
        }
      })
      .catch((e) => {
        if (!cancelled) {
          setReqBodies((prev) => ({
            ...prev,
            [selectedId]: `读取请求体失败：${e instanceof Error ? e.message : String(e)}`,
          }));
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingReq(false);
      });
    return () => {
      cancelled = true;
    };
  }, [client, bodyTab, selectedId, reqBodies]);

  if (!client) return <DisconnectedCard />;
  const selected = logs.find((l) => l.id === selectedId) ?? null;

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} />
      <CardGroup
        title={`网络请求抓包（${logs.length}）`}
        titleAction={
          <>
            <button type="button" onClick={() => void reload()} className={GHOST_BTN_CLS}>
              刷新
            </button>
            <button
              type="button"
              disabled={logs.length === 0}
              onClick={() => setConfirmClear(true)}
              className={GHOST_BTN_CLS}
            >
              清空
            </button>
          </>
        }
        padding={logs.length === 0 ? "md" : "none"}
        bodyClassName={logs.length === 0 ? "py-8" : "overflow-hidden"}
      >
        {logs.length === 0 ? (
          <EmptyState />
        ) : (
          <div className="grid grid-cols-1 items-start divide-y divide-[var(--mio-border)]/60 lg:grid-cols-[260px_1fr] lg:divide-x lg:divide-y-0">
            <div className="flex max-h-[420px] flex-col gap-1 overflow-y-auto p-2.5">
              {logs.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setSelectedId(item.id)}
                  className={`mio-pressable flex cursor-pointer flex-col gap-0.5 rounded-[10px] px-2.5 py-2 text-left text-[12px] ${
                    item.id === selectedId
                      ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                      : "text-[var(--mio-text)]"
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-mono font-semibold">{item.method}</span>
                    <span className="font-mono text-[11px] opacity-80">
                      {item.responseCode ?? "ERR"} · {item.durationMs ?? "-"}ms
                    </span>
                  </div>
                  <span className="truncate font-mono text-[11px] opacity-80">{item.url}</span>
                </button>
              ))}
            </div>

            {selected && (
              <div className="flex min-w-0 flex-col gap-3 overflow-hidden p-4">
                <div className="select-text break-all font-mono text-[12px] font-semibold text-[var(--mio-text)]">
                  {selected.method} {selected.url}
                </div>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                    状态：{selected.responseCode ?? "失败"} · 耗时：{selected.durationMs ?? "-"}ms ·
                    请求：{formatBytes(selected.requestBodyBytes ?? 0)} · 响应：
                    {formatBytes(selected.responseBodyBytes)}
                  </div>
                  <div className="flex items-center gap-1.5">
                    <div className="flex items-center gap-1 rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 p-0.5 text-[11.5px]">
                      {(
                        [
                          { id: "response", label: "响应体" },
                          { id: "request", label: "请求体" },
                          { id: "headers", label: "请求/响应头" },
                        ] as const
                      ).map((tab) => (
                        <button
                          key={tab.id}
                          type="button"
                          onClick={() => setBodyTab(tab.id)}
                          className={`mio-pressable cursor-pointer rounded-full px-2.5 py-0.5 transition-colors ${
                            bodyTab === tab.id
                              ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent-soft-fg)]"
                              : "text-[var(--mio-text-muted)]"
                          }`}
                        >
                          {tab.label}
                        </button>
                      ))}
                    </div>
                    <button
                      type="button"
                      onClick={() => {
                        const payload = JSON.stringify(
                          { ...selected, requestBody: reqBodies[selected.id] ?? null },
                          null,
                          2,
                        );
                        const blob = new Blob([payload], { type: "application/json" });
                        const url = URL.createObjectURL(blob);
                        const a = document.createElement("a");
                        a.href = url;
                        a.download = `mio-netlog-${selected.id}.json`;
                        a.click();
                        URL.revokeObjectURL(url);
                      }}
                      className={GHOST_BTN_CLS}
                    >
                      导出
                    </button>
                  </div>
                </div>
                {bodyTab === "headers" ? (
                  <div className="flex max-h-[300px] flex-col gap-3 overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                    <div>
                      <div className="mb-1 font-sans text-[11px] font-semibold text-[var(--mio-text-muted)]">
                        Request Headers
                      </div>
                      {Object.keys(selected.requestHeaders ?? {}).length === 0 ? (
                        <div className="text-[var(--mio-text-muted)]">(空)</div>
                      ) : (
                        Object.entries(selected.requestHeaders).map(([k, v]) => (
                          <div key={k} className="break-all">
                            <span className="text-[var(--mio-accent)]">{k}</span>: {v}
                          </div>
                        ))
                      )}
                    </div>
                    <div>
                      <div className="mb-1 font-sans text-[11px] font-semibold text-[var(--mio-text-muted)]">
                        Response Headers
                      </div>
                      {Object.keys(selected.responseHeaders ?? {}).length === 0 ? (
                        <div className="text-[var(--mio-text-muted)]">(空)</div>
                      ) : (
                        Object.entries(selected.responseHeaders).map(([k, v]) => (
                          <div key={k} className="break-all">
                            <span className="text-[var(--mio-accent)]">{k}</span>: {v}
                          </div>
                        ))
                      )}
                    </div>
                  </div>
                ) : (
                  <pre className="max-h-[300px] select-text overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                    {bodyTab === "request"
                      ? loadingReq && !(selected.id in reqBodies)
                        ? "正在加载完整请求体…"
                        : prettyBody(reqBodies[selected.id] ?? "") || "(无请求体)"
                      : prettyBody(selected.responseBody || "") || selected.error || "(无正文)"}
                  </pre>
                )}
              </div>
            )}
          </div>
        )}
      </CardGroup>

      <ConfirmDialog
        open={confirmClear}
        title="清空网络抓包记录？"
        description="确定清空当前节点缓存的全部网络请求日志？"
        confirmLabel="清空"
        danger
        onClose={() => setConfirmClear(false)}
        onConfirm={() => {
          setConfirmClear(false);
          void client.clearNetworkLogs().then(() => reload());
        }}
      />
    </div>
  );
}

/**
 * 设置分区：会话运行日志与 Chromium DevTools 调试入口（直连总插座 `/api/v1/session-logs/{sessionId}`）。
 */
export function LogsSection() {
  const client = useNodeStore((s) => s.client);
  const sessions = useChatStore((s) => s.sessions);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const [targetSid, setTargetSid] = useState(activeSessionId ?? sessions[0]?.id ?? "");
  const [records, setRecords] = useState<SessionLogRecord[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const valid = targetSid && sessions.some((s) => s.id === targetSid);
    if (!valid) {
      const next =
        (activeSessionId && sessions.some((s) => s.id === activeSessionId) ? activeSessionId : null) ??
        sessions[0]?.id ??
        "";
      if (next !== targetSid) setTargetSid(next);
    }
  }, [sessions, activeSessionId, targetSid]);

  async function reload(sid: string) {
    if (!client || !sid) return;
    setRecords(await client.readSessionLogs(sid));
  }

  useEffect(() => {
    if (!client || !targetSid) {
      setRecords([]);
      setError(null);
      return;
    }
    let cancelled = false;
    client
      .readSessionLogs(targetSid)
      .then((list) => {
        if (!cancelled) {
          setRecords(list);
          setError(null);
        }
      })
      .catch((e) => {
        if (!cancelled) setError(String(e));
      });
    return () => {
      cancelled = true;
    };
  }, [client, targetSid]);

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="Chromium DevTools（内置调试工具）">
        <div className="text-[12.5px] text-[var(--mio-text-muted)]">
          桌面端基于 WebView2 / Chromium，按 F12 或 Ctrl+Shift+I 可直接呼出原生 DevTools（Network / Console / Performance）。
        </div>
      </CardGroup>

      {!client ? (
        <DisconnectedCard />
      ) : (
        <>
          <StatusBanner error={error} />
          <CardGroup
            title="会话运行日志"
            titleAction={
              <>
                <select
                  value={targetSid}
                  onChange={(e) => setTargetSid(e.target.value)}
                  className={`${FIELD_CLS} max-w-[240px]`}
                >
                  <option value="">选择会话</option>
                  {sessions.map((s) => (
                    <option key={s.id} value={s.id}>
                      {s.title || s.id}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  disabled={!targetSid}
                  onClick={() => void reload(targetSid)}
                  className={GHOST_BTN_CLS}
                >
                  刷新
                </button>
              </>
            }
          >
            {records.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              <pre className="max-h-[340px] select-text overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                {JSON.stringify(records, null, 2)}
              </pre>
            )}
          </CardGroup>
        </>
      )}
    </div>
  );
}
