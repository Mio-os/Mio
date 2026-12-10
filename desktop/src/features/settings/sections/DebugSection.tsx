import { useEffect, useState } from "react";
import type { NetworkLogEntry, SessionLogRecord } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { DisconnectedCard, FIELD_CLS, GHOST_BTN_CLS, StatusBanner, formatBytes } from "./SocketGuard";

/**
 * 设置分区：网络抓包（直连总插座 `/api/v1/network-logs`）。
 */
export function NetcaptureSection() {
  const client = useNodeStore((s) => s.client);
  const [logs, setLogs] = useState<NetworkLogEntry[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const list = await client.listNetworkLogs();
    setLogs(list);
    setSelectedId((prev) => (list.some((x) => x.id === prev) ? prev : (list[0]?.id ?? null)));
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;
  const selected = logs.find((l) => l.id === selectedId) ?? null;

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} />
      <EntityCard className="flex items-center justify-between gap-2">
        <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          网络请求抓包（{logs.length}）
        </span>
        <div className="flex items-center gap-2">
          <button type="button" onClick={() => void reload()} className={GHOST_BTN_CLS}>
            刷新
          </button>
          <button
            type="button"
            disabled={logs.length === 0}
            onClick={() => void client.clearNetworkLogs().then(() => reload())}
            className={GHOST_BTN_CLS}
          >
            清空
          </button>
        </div>
      </EntityCard>

      {logs.length === 0 ? (
        <EntityCard className="py-8">
          <EmptyState />
        </EntityCard>
      ) : (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-[260px_1fr]">
          <EntityCard padding="sm" className="flex max-h-[420px] flex-col gap-1 overflow-y-auto">
            {logs.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => setSelectedId(item.id)}
                className={`flex cursor-pointer flex-col gap-0.5 rounded-[10px] px-2.5 py-2 text-left text-[12px] ${
                  item.id === selectedId
                    ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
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
          </EntityCard>

          {selected && (
            <EntityCard className="flex flex-col gap-3 overflow-hidden">
              <div className="break-all font-mono text-[12px] font-semibold text-[var(--mio-text)]">
                {selected.method} {selected.url}
              </div>
              <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                状态：{selected.responseCode ?? "失败"} · 耗时：{selected.durationMs ?? "-"}ms ·
                请求：{formatBytes(selected.requestBodyBytes ?? 0)} · 响应：
                {formatBytes(selected.responseBodyBytes)}
              </div>
              <pre className="max-h-[260px] overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                {selected.responseBody || selected.error || "(无正文)"}
              </pre>
            </EntityCard>
          )}
        </div>
      )}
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
    if (!targetSid && sessions[0]?.id) setTargetSid(sessions[0].id);
  }, [sessions, targetSid]);

  async function reload(sid: string) {
    if (!client || !sid) return;
    setRecords(await client.readSessionLogs(sid));
  }

  useEffect(() => {
    if (!client || !targetSid) return;
    reload(targetSid).catch((e) => setError(String(e)));
  }, [client, targetSid]);

  return (
    <div className="flex flex-col gap-4">
      <EntityCard className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
            Chromium DevTools（内置谷歌调试工具）
          </div>
          <div className="mt-0.5 text-[12px] text-[var(--mio-text-muted)]">
            桌面端基于 WebView2 / Chromium，按 F12 或 Ctrl+Shift+I 可直接呼出原生 DevTools（Network / Console / Performance）。
          </div>
        </div>
      </EntityCard>

      {!client ? (
        <DisconnectedCard />
      ) : (
        <>
          <StatusBanner error={error} />
          <EntityCard className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">会话运行日志</span>
              <div className="flex items-center gap-2">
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
              </div>
            </div>

            {records.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              <pre className="max-h-[340px] overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                {JSON.stringify(records, null, 2)}
              </pre>
            )}
          </EntityCard>
        </>
      )}
    </div>
  );
}
