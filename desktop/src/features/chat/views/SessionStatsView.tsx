import { memo, useEffect, useMemo } from "react";
import { effectiveContextWindowTokens } from "@/api/capabilities";
import type { ChatMessage, ModelInfo } from "@/api/types";
import { EmptyState, EntityCard, resolveStyleKit } from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { useThemeStore } from "@/store/themeStore";

interface ToolStatRow {
  name: string;
  calls: number;
  errors: number;
  totalDurationMs: number;
  timedCalls: number;
}

interface SessionStatsViewProps {
  sessionId: string | null;
  messages: ChatMessage[];
  activeModel: ModelInfo | null;
  visible?: boolean;
}

function fmtDur(ms: number): string {
  if (ms <= 0) return "—";
  if (ms < 1000) return `${Math.round(ms)}ms`;
  return `${(ms / 1000).toFixed(2)}s`;
}

/**
 * 升级版会话统计视图：消息/Token 占比、上下文窗口占用条、分工具耗时与成功率统计、分轮性能明细。
 */
export const SessionStatsView = memo(function SessionStatsView({
  sessionId,
  messages,
  activeModel,
  visible = true,
}: SessionStatsViewProps) {
  const client = useNodeStore((s) => s.client);
  const styleKitId = useThemeStore((s) => s.styleKitId);
  const isLiveContentChrome = resolveStyleKit(styleKitId).chromeBlurTarget === "live_content";
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const cachedLogs = usePageCacheStore((s) => (sessionId ? s.sessionLogs[sessionId]?.records : undefined));
  const ensureSessionInsights = usePageCacheStore((s) => s.ensureSessionInsights);
  const logs = cachedLogs ?? [];

  useEffect(() => {
    if (!visible || !client || !sessionId) return;
    void ensureSessionInsights(client, activeNodeId, sessionId);
  }, [visible, client, activeNodeId, sessionId, ensureSessionInsights]);

  const summary = useMemo(() => {
    const userCount = messages.filter((m) => m.role === "User").length;
    const assistantList = messages.filter((m) => m.role === "Assistant");

    let promptTokens = 0;
    let completionTokens = 0;
    let totalDurationMs = 0;
    let totalModelTimeMs = 0;
    let ttftSum = 0;
    let ttftCount = 0;
    let latestPromptTokens = 0;

    const toolMap = new Map<string, ToolStatRow>();

    for (const m of assistantList) {
      const pTok = m.usage?.promptTokens ?? 0;
      const cTok = m.usage?.completionTokens ?? 0;
      promptTokens += pTok;
      completionTokens += cTok;
      if (pTok > 0) latestPromptTokens = pTok;

      const modelMs = m.stats?.modelTimeMs ?? 0;
      const toolMs = m.stats?.toolTimeMs ?? 0;
      const dur =
        modelMs + toolMs > 0
          ? modelMs + toolMs
          : m.finishedAt && m.createdAt && m.finishedAt > m.createdAt
            ? m.finishedAt - m.createdAt
            : 0;
      totalDurationMs += dur;
      totalModelTimeMs += modelMs > 0 ? modelMs : dur;

      if (m.stats?.ttftSumMs && m.stats.ttftCount && m.stats.ttftCount > 0) {
        ttftSum += m.stats.ttftSumMs;
        ttftCount += m.stats.ttftCount;
      }

      for (const part of m.parts) {
        if (part.type === "tool") {
          const cur = toolMap.get(part.name) ?? {
            name: part.name,
            calls: 0,
            errors: 0,
            totalDurationMs: 0,
            timedCalls: 0,
          };
          cur.calls += 1;
          toolMap.set(part.name, cur);
        }
      }
    }

    // 用真实 session-logs 的 tool/call ↔ tool/result 配对补充工具耗时与错误率
    const pendingCalls = new Map<string, { name: string; ts: number }>();
    const logToolCounts = new Map<string, number>();
    for (const rec of logs) {
      const type = String(rec.type || "");
      const ts = typeof rec.ts === "number" ? rec.ts : 0;
      const payload = (rec.payload ?? {}) as Record<string, unknown>;
      if (type === "tool/call") {
        const callId = String(payload.callId || "");
        const name = String(payload.name || "tool");
        if (callId) pendingCalls.set(callId, { name, ts });
        logToolCounts.set(name, (logToolCounts.get(name) ?? 0) + 1);
      } else if (type === "tool/result") {
        const callId = String(payload.callId || "");
        const opened = pendingCalls.get(callId);
        if (opened) {
          pendingCalls.delete(callId);
          const cur = toolMap.get(opened.name) ?? {
            name: opened.name,
            calls: 0,
            errors: 0,
            totalDurationMs: 0,
            timedCalls: 0,
          };
          if (Boolean(payload.isError)) cur.errors += 1;
          if (ts >= opened.ts && opened.ts > 0) {
            cur.totalDurationMs += ts - opened.ts;
            cur.timedCalls += 1;
          }
          toolMap.set(opened.name, cur);
        }
      }
    }
    for (const [name, cnt] of logToolCounts.entries()) {
      const cur = toolMap.get(name);
      if (cur && cnt > cur.calls) cur.calls = cnt;
    }

    const toolRows = [...toolMap.values()].sort((a, b) => b.calls - a.calls);
    const totalToolCalls = toolRows.reduce((acc, r) => acc + r.calls, 0);

    return {
      userCount,
      assistantList,
      promptTokens,
      completionTokens,
      totalTokens: promptTokens + completionTokens,
      latestPromptTokens,
      avgDurationMs: assistantList.length > 0 ? totalDurationMs / assistantList.length : 0,
      avgTtftMs: ttftCount > 0 ? ttftSum / ttftCount : 0,
      avgTps:
        completionTokens > 0 && totalModelTimeMs > 0
          ? completionTokens / (totalModelTimeMs / 1000)
          : 0,
      toolRows,
      totalToolCalls,
    };
  }, [messages, logs]);

  const contextLimit = activeModel ? effectiveContextWindowTokens(activeModel.contextTokens) : 0;
  const contextPct =
    contextLimit > 0 ? Math.min(100, (summary.latestPromptTokens / contextLimit) * 100) : 0;

  return (
    <div
      className={`mio-scroll-reserved min-h-0 flex-1 pb-8 pl-6 pr-mio-xl ${
        isLiveContentChrome
          ? "pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]"
          : "mio-scroll-top-fade mt-[var(--mio-top-bar-inset)] pt-4"
      }`}
    >
      <div className="mx-auto flex w-full max-w-[1060px] flex-col gap-4">
        <div className="mio-ink-heading text-mio-md font-semibold">会话统计</div>

        {/* 1. 核心 4 指标卡 */}
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <EntityCard>
            <div className="text-mio-sm text-[var(--mio-text-muted)]">消息 / 轮次</div>
            <div className="mio-ink-metric mt-1.5 font-mono text-mio-xl font-semibold">
              {messages.length}
            </div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              用户 {summary.userCount} · 助手 {summary.assistantList.length}
            </div>
          </EntityCard>

          <EntityCard>
            <div className="text-mio-sm text-[var(--mio-text-muted)]">累计 Token</div>
            <div className="mio-ink-metric mt-1.5 font-mono text-mio-xl font-semibold">
              {summary.totalTokens.toLocaleString()}
            </div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              入 {summary.promptTokens.toLocaleString()} · 出{" "}
              {summary.completionTokens.toLocaleString()}
            </div>
          </EntityCard>

          <EntityCard>
            <div className="text-mio-sm text-[var(--mio-text-muted)]">平均耗时 / 首字</div>
            <div className="mio-ink-metric mt-1.5 font-mono text-mio-xl font-semibold">
              {fmtDur(summary.avgDurationMs)}
            </div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              平均首字 {fmtDur(summary.avgTtftMs)}
            </div>
          </EntityCard>

          <EntityCard>
            <div className="text-mio-sm text-[var(--mio-text-muted)]">平均速率 / 工具调用</div>
            <div className="mt-1.5 font-mono text-mio-xl font-semibold">
              <span className="mio-ink-metric">
                {summary.avgTps > 0 ? `${summary.avgTps.toFixed(1)}` : "—"}
              </span>
              {summary.avgTps > 0 && (
                <span className="ml-1 text-mio-sm font-normal text-[var(--mio-text-muted)]">
                  tok/s
                </span>
              )}
            </div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              工具调用 {summary.totalToolCalls} 次
            </div>
          </EntityCard>
        </div>

        {/* 2. 上下文窗口占用仪表 */}
        {contextLimit > 0 && (
          <EntityCard className="flex flex-col gap-2">
            <div className="flex items-center justify-between text-mio-sm">
              <span className="font-medium text-[var(--mio-text)]">
                上下文窗口占用（{activeModel?.name}）
              </span>
              <span className="font-mono text-mio-sm text-[var(--mio-text-muted)]">
                {summary.latestPromptTokens.toLocaleString()} / {contextLimit.toLocaleString()} (
                {contextPct.toFixed(1)}%)
              </span>
            </div>
            <div className="h-2.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
              <div
                style={{ width: `${Math.max(contextPct > 0 ? 1.5 : 0, contextPct)}%` }}
                className={`h-full rounded-full transition-all ${
                  contextPct >= 80 ? "bg-[var(--mio-danger)]" : "bg-[var(--mio-accent)]"
                }`}
              />
            </div>
          </EntityCard>
        )}

        {/* 3. 分工具调用明细与成功率 */}
        <EntityCard className="flex flex-col gap-3">
          <div className="flex items-center justify-between">
            <span className="text-mio-base font-semibold text-[var(--mio-text)]">
              工具执行统计（{summary.toolRows.length} 个工具）
            </span>
            <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">
              总调用 {summary.totalToolCalls} 次
            </span>
          </div>

          {summary.toolRows.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="mio-scroll-hidden overflow-x-auto">
            <div className="flex min-w-[528px] flex-col gap-2">
              {summary.toolRows.map((row) => {
                const ratio =
                  summary.totalToolCalls > 0 ? (row.calls / summary.totalToolCalls) * 100 : 0;
                const avgMs = row.timedCalls > 0 ? row.totalDurationMs / row.timedCalls : 0;
                const okRate =
                  row.calls > 0 ? Math.round(((row.calls - row.errors) / row.calls) * 100) : 100;
                return (
                  <div
                    key={row.name}
                    className="grid grid-cols-[minmax(140px,1.2fr)_minmax(120px,1.5fr)_76px_76px_68px] items-center gap-3 rounded-mio-sm border border-[var(--mio-border)]/60 px-3 py-2 text-mio-sm"
                  >
                    <span className="truncate font-mono font-medium text-[var(--mio-text)]">
                      {row.name}
                    </span>
                    <div className="h-2 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                      <div
                        style={{ width: `${Math.max(4, ratio)}%` }}
                        className={`h-full rounded-full ${
                          row.errors > 0 ? "bg-[var(--mio-danger)]" : "bg-[var(--mio-accent)]"
                        }`}
                      />
                    </div>
                    <span className="text-right font-mono text-mio-xs text-[var(--mio-text)]">
                      {row.calls} 次
                    </span>
                    <span className="text-right font-mono text-mio-xs text-[var(--mio-text-muted)]">
                      {fmtDur(avgMs)}
                    </span>
                    <span
                      className={`text-right font-mono text-mio-xs ${
                        row.errors > 0 ? "text-[var(--mio-danger)]" : "text-[var(--mio-success)]"
                      }`}
                    >
                      {okRate}%
                    </span>
                  </div>
                );
              })}
            </div>
            </div>
          )}
        </EntityCard>

        {/* 4. 最近回复分轮指标 */}
        {summary.assistantList.length > 0 && (
          <EntityCard className="flex flex-col gap-2.5">
            <div className="text-mio-base font-semibold text-[var(--mio-text)]">分轮生成明细</div>
            <div className="flex flex-col gap-1.5">
              {[...summary.assistantList]
                .reverse()
                .slice(0, 12)
                .map((m, i) => {
                  const turnNo = summary.assistantList.length - i;
                  const toolCount = m.parts.filter((p) => p.type === "tool").length;
                  const modelMs = m.stats?.modelTimeMs ?? 0;
                  const toolMs = m.stats?.toolTimeMs ?? 0;
                  const dur =
                    modelMs + toolMs > 0
                      ? modelMs + toolMs
                      : m.finishedAt && m.createdAt && m.finishedAt > m.createdAt
                        ? m.finishedAt - m.createdAt
                        : 0;
                  const turnTtft =
                    m.stats?.ttftSumMs && m.stats.ttftCount && m.stats.ttftCount > 0
                      ? m.stats.ttftSumMs / m.stats.ttftCount
                      : 0;
                  const cTok = m.usage?.completionTokens ?? 0;
                  const tpsBaseMs = modelMs > 0 ? modelMs : dur;
                  const turnTps = cTok > 0 && tpsBaseMs > 0 ? cTok / (tpsBaseMs / 1000) : 0;
                  return (
                    <div
                      key={m.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded-mio-sm border border-[var(--mio-border)]/55 px-3 py-1.5 font-mono text-mio-xs"
                    >
                      <span className="font-sans font-medium text-[var(--mio-text)]">
                        回复 #{turnNo}
                      </span>
                      <div className="flex flex-wrap items-center gap-3 text-[var(--mio-text-muted)]">
                        <span>
                          入 {(m.usage?.promptTokens ?? 0).toLocaleString()} / 出{" "}
                          {cTok.toLocaleString()}
                        </span>
                        <span>首字 {fmtDur(turnTtft)}</span>
                        <span>耗时 {fmtDur(dur)}</span>
                        {turnTps > 0 ? (
                          <span className="text-[var(--mio-accent)]">
                            {turnTps.toFixed(1)} tok/s
                          </span>
                        ) : null}
                        {toolCount > 0 && <span>{toolCount} 工具</span>}
                      </div>
                    </div>
                  );
                })}
            </div>
          </EntityCard>
        )}
      </div>
    </div>
  );
});
