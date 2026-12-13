import { useEffect, useState } from "react";
import type { SessionLogRecord } from "@/api/configTypes";
import { CardGroup, EmptyState, FIELD_CLS, GHOST_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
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
  const [error, setError] = useState<string | null>(null);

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
          桌面端基于 WebView2 / Chromium，按 F12 或 Ctrl+Shift+I 可直接呼出原生 DevTools（Network /
          Console / Performance）。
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
