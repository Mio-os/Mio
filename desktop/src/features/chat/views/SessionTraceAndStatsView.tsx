import { useEffect, useState } from "react";
import type { SessionLogRecord } from "@/api/configTypes";
import type { ChatMessage } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";

/** 会话轨迹视图（左上角切换「轨迹」展示当前会话运行事件流） */
export function SessionTraceView({ sessionId }: { sessionId: string | null }) {
  const client = useNodeStore((s) => s.client);
  const [records, setRecords] = useState<SessionLogRecord[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (!client || !sessionId) {
      setRecords([]);
      return;
    }
    let cancelled = false;
    setLoading(true);
    client
      .readSessionLogs(sessionId)
      .then((list) => {
        if (!cancelled) setRecords(list);
      })
      .catch(() => {
        if (!cancelled) setRecords([]);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [client, sessionId]);

  return (
    <div className="min-h-0 flex-1 overflow-y-auto px-6 pb-8 pt-16">
      <div className="mx-auto flex w-full max-w-[var(--mio-chat-column)] flex-col gap-3">
        <div className="text-[14px] font-semibold text-[var(--mio-text)]">会话轨迹</div>
        {loading ? (
          <div className="flex justify-center py-12">
            <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
          </div>
        ) : records.length === 0 ? (
          <EntityCard className="py-10">
            <EmptyState />
          </EntityCard>
        ) : (
          records.map((rec, i) => (
            <EntityCard key={rec.seq ?? i} padding="sm" className="flex flex-col gap-1">
              <div className="flex items-center justify-between gap-2 text-[12px]">
                <span className="font-mono font-semibold text-[var(--mio-accent)]">
                  {rec.kind || rec.type || "EVENT"}
                </span>
                {rec.timestamp && (
                  <span className="font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {new Date(rec.timestamp).toLocaleTimeString()}
                  </span>
                )}
              </div>
              <div className="text-[12.5px] text-[var(--mio-text)]">
                {rec.summary || rec.detail || JSON.stringify(rec)}
              </div>
            </EntityCard>
          ))
        )}
      </div>
    </div>
  );
}

/** 会话统计视图（左上角切换「统计」展示当前会话的消息、Token 与生成速度汇总） */
export function SessionStatsView({ messages }: { messages: ChatMessage[] }) {
  const userCount = messages.filter((m) => m.role === "User").length;
  const assistantList = messages.filter((m) => m.role === "Assistant");

  let promptTokens = 0;
  let completionTokens = 0;
  let totalDurationMs = 0;
  for (const m of assistantList) {
    promptTokens += m.usage?.promptTokens ?? 0;
    completionTokens += m.usage?.completionTokens ?? 0;
    totalDurationMs +=
      m.stats?.durationMs ??
      (m.finishedAt && m.createdAt && m.finishedAt > m.createdAt
        ? m.finishedAt - m.createdAt
        : 0);
  }
  const avgSec =
    assistantList.length > 0 ? (totalDurationMs / assistantList.length / 1000).toFixed(1) : "0.0";

  return (
    <div className="min-h-0 flex-1 overflow-y-auto px-6 pb-8 pt-16">
      <div className="mx-auto flex w-full max-w-[var(--mio-chat-column)] flex-col gap-4">
        <div className="text-[14px] font-semibold text-[var(--mio-text)]">会话统计</div>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <EntityCard>
            <div className="text-[12px] text-[var(--mio-text-muted)]">消息总数</div>
            <div className="mt-1.5 text-[22px] font-semibold">{messages.length}</div>
            <div className="text-[11px] text-[var(--mio-text-muted)]">
              用户 {userCount} · 助手 {assistantList.length}
            </div>
          </EntityCard>
          <EntityCard>
            <div className="text-[12px] text-[var(--mio-text-muted)]">输入 Token</div>
            <div className="mt-1.5 text-[22px] font-semibold">{promptTokens.toLocaleString()}</div>
          </EntityCard>
          <EntityCard>
            <div className="text-[12px] text-[var(--mio-text-muted)]">输出 Token</div>
            <div className="mt-1.5 text-[22px] font-semibold">
              {completionTokens.toLocaleString()}
            </div>
          </EntityCard>
          <EntityCard>
            <div className="text-[12px] text-[var(--mio-text-muted)]">平均耗时</div>
            <div className="mt-1.5 text-[22px] font-semibold">{avgSec}s</div>
          </EntityCard>
        </div>
      </div>
    </div>
  );
}
