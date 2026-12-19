import { useEffect, useRef, useState } from "react";
import type { SessionLogRecord } from "@/api/configTypes";
import { Button, CardGroup, EmptyState, Select, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

/**
 * 功能调试 · 运行日志（独立模块 `features/debug`，会话运行日志与 Chromium DevTools 入口）。
 */
export function LogsSection() {
  const client = useNodeStore((s) => s.client);
  const sessions = useChatStore((s) => s.sessions);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const [targetSid, setTargetSid] = useState(activeSessionId ?? sessions[0]?.id ?? "");
  const [records, setRecords] = useState<SessionLogRecord[]>([]);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const clientRef = useRef(client);
  clientRef.current = client;
  const targetSidRef = useRef(targetSid);
  targetSidRef.current = targetSid;
  const loadSeqRef = useRef(0);

  useEffect(() => {
    loadSeqRef.current += 1;
    setRecords([]);
    setRefreshing(false);
    setError(null);
  }, [client]);

  useEffect(() => {
    const valid = targetSid && sessions.some((s) => s.id === targetSid);
    if (!valid) {
      const next =
        (activeSessionId && sessions.some((s) => s.id === activeSessionId)
          ? activeSessionId
          : null) ??
        sessions[0]?.id ??
        "";
      if (next !== targetSid) setTargetSid(next);
    }
  }, [sessions, activeSessionId, targetSid]);

  async function reload(sid: string) {
    if (!client || !sid) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    setRefreshing(true);
    setError(null);
    try {
      const list = await reqClient.readSessionLogs(sid);
      if (
        seq !== loadSeqRef.current ||
        clientRef.current !== reqClient ||
        targetSidRef.current !== sid
      ) {
        return;
      }
      setRecords(list);
    } catch (e) {
      if (
        seq === loadSeqRef.current &&
        clientRef.current === reqClient &&
        targetSidRef.current === sid
      ) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (
        seq === loadSeqRef.current &&
        clientRef.current === reqClient &&
        targetSidRef.current === sid
      ) {
        setRefreshing(false);
      }
    }
  }

  useEffect(() => {
    if (!client || !targetSid) {
      loadSeqRef.current += 1;
      setRecords([]);
      setRefreshing(false);
      setError(null);
      return;
    }
    let cancelled = false;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    setError(null);
    reqClient
      .readSessionLogs(targetSid)
      .then((list) => {
        if (!cancelled && seq === loadSeqRef.current && clientRef.current === reqClient) {
          setRecords(list);
          setError(null);
        }
      })
      .catch((e) => {
        if (!cancelled && seq === loadSeqRef.current && clientRef.current === reqClient) {
          setError(e instanceof Error ? e.message : String(e));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client, targetSid]);

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="Chromium DevTools（内置调试工具）">
        <div className="text-[12.5px] text-[var(--mio-text-muted)]">
          桌面端基于 WebView2 / Chromium，按 F12 或 Ctrl+Shift+I 可直接呼出原生 DevTools（Network /
          Console / Performance）。
        </div>
      </CardGroup>

      {!client ? (
        <DisconnectedCard />
      ) : (
        <>
          <StatusBanner error={error} onDismiss={() => setError(null)} />
          <CardGroup
            title="会话运行日志"
            titleAction={
              <>
                <Select
                  value={targetSid}
                  onChange={(e) => setTargetSid(e.target.value)}
                  className="max-w-[240px]"
                >
                  <option value="">选择会话</option>
                  {sessions.map((s) => (
                    <option key={s.id} value={s.id}>
                      {s.title || s.id}
                    </option>
                  ))}
                </Select>
                <Button
                  disabled={!targetSid || refreshing}
                  onClick={() => void reload(targetSid)}
                  variant="secondary"
                >
                  {refreshing ? "刷新中…" : "刷新"}
                </Button>
              </>
            }
          >
            {records.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              <pre className="max-h-[420px] select-text overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                {JSON.stringify(records, null, 2)}
              </pre>
            )}
          </CardGroup>
        </>
      )}
    </div>
  );
}
