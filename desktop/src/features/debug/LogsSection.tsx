import { useEffect, useRef, useState } from "react";
import type { SessionLogRecord } from "@/api/configTypes";
import { Button, CardGroup, EmptyState, Select, StatusBanner } from "@/designsystem";
import { DisconnectedCard, useClientScope } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { DevStylePackToggleCard } from "./DevStylePackToggleCard";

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
  const scope = useClientScope(client);
  const targetSidRef = useRef(targetSid);
  targetSidRef.current = targetSid;

  function beginLoadForSession(sid: string) {
    const run = scope.beginChannel("load");
    if (!run) return null;
    const isCurrent = () => run.isCurrent() && targetSidRef.current === sid;
    return {
      client: run.client,
      isCurrent,
      apply(fn: () => void) {
        if (!isCurrent()) return false;
        fn();
        return true;
      },
    };
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    setRecords([]);
    setRefreshing(false);
    setError(null);
  }, [client, scope]);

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
    if (!sid) return;
    const run = beginLoadForSession(sid);
    if (!run) return;
    setRefreshing(true);
    setError(null);
    try {
      const list = await run.client.readSessionLogs(sid);
      run.apply(() => setRecords(list));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setRefreshing(false));
    }
  }

  useEffect(() => {
    if (!client || !targetSid) {
      scope.invalidateChannel("load");
      setRecords([]);
      setRefreshing(false);
      setError(null);
      return;
    }
    const run = beginLoadForSession(targetSid);
    if (!run) {
      setRefreshing(false);
      return;
    }
    setRefreshing(false);
    setError(null);
    run.client
      .readSessionLogs(targetSid)
      .then((list) => {
        run.apply(() => {
          setRecords(list);
          setError(null);
        });
      })
      .catch((e) => {
        run.apply(() => setError(e instanceof Error ? e.message : String(e)));
      });
    return () => {
      scope.invalidateChannel("load");
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [client, targetSid]);

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="Chromium DevTools（内置调试工具）">
        <div className="text-mio-sm text-[var(--mio-text-muted)]">
          桌面端基于 WebView2 / Chromium，按 F12 或 Ctrl+Shift+I 可直接呼出原生 DevTools（Network /
          Console / Performance）。
        </div>
      </CardGroup>

      <DevStylePackToggleCard />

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
              <pre className="max-h-[56dvh] select-text overflow-auto rounded-mio-sm bg-[var(--mio-surface-container)]/70 p-3 font-mono text-mio-xs text-[var(--mio-text)]">
                {JSON.stringify(records, null, 2)}
              </pre>
            )}
          </CardGroup>
        </>
      )}
    </div>
  );
}
