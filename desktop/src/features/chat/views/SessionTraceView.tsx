import { useCallback, useEffect, useMemo, useState } from "react";
import type { SessionLogRecord } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

type TraceFilter = "all" | "tool" | "llm" | "error";
type TraceSource = "waterfall" | "network";

interface TraceSpan {
  id: string;
  category: "context" | "llm" | "tool" | "node" | "other";
  label: string;
  sublabel?: string;
  startMs: number;
  endMs: number;
  isError?: boolean;
  detailText?: string;
  raw: unknown;
}

interface TraceTurn {
  index: number;
  model: string;
  startMs: number;
  endMs: number;
  reason: string;
  spans: TraceSpan[];
}

function recTime(r: SessionLogRecord): number {
  return typeof r.ts === "number" ? r.ts : typeof r.timestamp === "number" ? r.timestamp : 0;
}

function recType(r: SessionLogRecord): string {
  return String(r.type || r.kind || "event");
}

function fmtDur(ms: number): string {
  if (ms < 0) return "0ms";
  if (ms < 1000) return `${Math.round(ms)}ms`;
  return `${(ms / 1000).toFixed(2)}s`;
}

function fmtClock(ts: number): string {
  if (!ts) return "—";
  return new Date(ts).toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}

function buildTurns(records: SessionLogRecord[]): TraceTurn[] {
  const turns: TraceTurn[] = [];
  let cur: TraceTurn | null = null;
  const openSteps = new Map<string, TraceSpan>();
  const openTools = new Map<string, TraceSpan>();
  const openNodes = new Map<string, TraceSpan>();

  const ensureTurn = (ts: number, model = "") => {
    if (!cur) {
      cur = {
        index: turns.length + 1,
        model,
        startMs: ts,
        endMs: ts,
        reason: "running",
        spans: [],
      };
      turns.push(cur);
    }
    if (ts > cur.endMs) cur.endMs = ts;
    if (cur.startMs === 0 && ts > 0) cur.startMs = ts;
    return cur;
  };

  for (let i = 0; i < records.length; i++) {
    const r = records[i];
    const type = recType(r);
    const ts = recTime(r);
    const p = (r.payload ?? {}) as Record<string, unknown>;
    const key = String(r.seq ?? i);

    if (type === "turn/start" || (type === "run/start" && !cur)) {
      cur = {
        index: turns.length + 1,
        model: String(p.modelWireId || p.model || ""),
        startMs: ts,
        endMs: ts,
        reason: "running",
        spans: [],
      };
      turns.push(cur);
      openSteps.clear();
      openTools.clear();
      openNodes.clear();
      continue;
    }

    if (type === "run/queued") continue;

    const turn = ensureTurn(ts);

    if (type === "turn/end" || type === "run/end") {
      turn.endMs = Math.max(turn.endMs, ts);
      const reason = String(p.reason || p.status || "completed");
      turn.reason = reason;
      if (p.error) {
        turn.spans.push({
          id: `err-${key}`,
          category: "other",
          label: "运行异常",
          sublabel: reason,
          startMs: ts,
          endMs: ts,
          isError: true,
          detailText: String(p.error),
          raw: r,
        });
      }
      if (type === "run/end" || type === "turn/end") cur = null;
    } else if (type === "hook/run") {
      const hookId = String(p.hookId || "hook");
      const dur = Number(p.durationMs ?? 0);
      const outcome = String(p.outcome || "completed");
      turn.spans.push({
        id: `hook-${key}`,
        category: "context",
        label: `钩子 · ${hookId}`,
        sublabel: `${String(p.event || "")} · ${outcome}`,
        startMs: Math.max(turn.startMs, ts - dur),
        endMs: ts,
        isError: /fail|error|deny|block/i.test(outcome),
        detailText: `钩子：${hookId}\n阶段：${String(p.event || "—")}\n结果：${outcome}\n耗时：${dur}ms`,
        raw: r,
      });
    } else if (type === "request/start") {
      const reqId = String(p.requestId || key);
      const model = String(p.model || turn.model || "LLM");
      if (!turn.model && p.model) turn.model = String(p.model);
      const span: TraceSpan = {
        id: `req-${reqId}-${key}`,
        category: "llm",
        label: `模型请求 · ${model}`,
        sublabel: p.provider ? String(p.provider) : undefined,
        startMs: ts,
        endMs: ts,
        raw: { start: r },
      };
      openSteps.set(`req:${reqId}`, span);
      turn.spans.push(span);
    } else if (type === "request/first") {
      const reqId = String(p.requestId || "");
      const existing = openSteps.get(`req:${reqId}`);
      if (existing) {
        existing.sublabel = `首字 ${fmtDur(Number(p.firstMs ?? 0))}`;
        existing.endMs = Math.max(existing.endMs, ts);
      }
    } else if (type === "request/end") {
      const reqId = String(p.requestId || "");
      const dur = Number(p.durationMs ?? 0);
      const firstMs = Number(p.firstMs ?? 0);
      const inTok = Number(p.input ?? 0);
      const outTok = Number(p.output ?? 0);
      const isErr = String(p.status || "") === "failed" || Boolean(p.error);
      const detail = [
        `模型：${String(p.model || "—")} (${String(p.provider || "—")})`,
        `耗时：${fmtDur(dur)} · 首字：${fmtDur(firstMs)} · 解码：${fmtDur(Number(p.decodeMs ?? 0))}`,
        `Token：入 ${inTok} / 出 ${outTok}${p.cacheRead ? ` / 缓存读 ${String(p.cacheRead)}` : ""}`,
        p.error ? `错误：${String(p.error)}` : "",
      ]
        .filter(Boolean)
        .join("\n");
      const existing = openSteps.get(`req:${reqId}`);
      if (existing) {
        existing.endMs = Math.max(existing.startMs, ts);
        existing.isError = isErr;
        existing.sublabel = isErr ? "失败" : `入 ${inTok} / 出 ${outTok}`;
        existing.detailText = detail;
        existing.raw = { ...(existing.raw as object), end: r };
        openSteps.delete(`req:${reqId}`);
      } else {
        turn.spans.push({
          id: `reqend-${key}`,
          category: "llm",
          label: `模型请求 · ${String(p.model || "LLM")}`,
          sublabel: isErr ? "失败" : `入 ${inTok} / 出 ${outTok}`,
          startMs: Math.max(turn.startMs, ts - dur),
          endMs: ts,
          isError: isErr,
          detailText: detail,
          raw: r,
        });
      }
    } else if (type === "message/committed") {
      turn.spans.push({
        id: `msg-${key}`,
        category: "other",
        label: `消息落库 · ${String(p.role || "Message")}`,
        sublabel: p.source ? String(p.source) : undefined,
        startMs: ts,
        endMs: ts + 6,
        detailText: `消息 ID：${String(p.messageId || "—")}\n角色：${String(p.role || "—")}`,
        raw: r,
      });
    } else if (type === "step/start") {
      const stepKey = String(p.step ?? key);
      const span: TraceSpan = {
        id: `step-${key}`,
        category: "llm",
        label: `推理步 #${stepKey}`,
        startMs: ts,
        endMs: ts,
        raw: r,
      };
      openSteps.set(stepKey, span);
      turn.spans.push(span);
    } else if (type === "step/end") {
      const stepKey = String(p.step ?? "");
      const existing = openSteps.get(stepKey);
      if (existing) {
        existing.endMs = Math.max(existing.startMs, ts);
        openSteps.delete(stepKey);
      }
    } else if (type === "prompt/assembled") {
      const bytes = Number(p.bytes ?? 0);
      const msgCount = Number(p.messageCount ?? 0);
      turn.spans.push({
        id: `prompt-${key}`,
        category: "context",
        label: `Prompt 组装 · ${msgCount} 条上下文`,
        sublabel: `${(bytes / 1024).toFixed(1)} KB`,
        startMs: ts,
        endMs: ts + 10,
        detailText: `模型：${String(p.modelWireId || "—")}\n快照哈希：${String(p.hash || "—")}\n体积：${bytes} 字节`,
        raw: r,
      });
    } else if (type === "assistant/message") {
      const text = String(p.text || "");
      const tc = Array.isArray(p.toolCallIds) ? p.toolCallIds.length : 0;
      turn.spans.push({
        id: `asst-${key}`,
        category: "llm",
        label: tc > 0 ? `模型产出 · 发起 ${tc} 个工具调用` : "模型产出正文",
        sublabel: text ? `${text.length} 字` : undefined,
        startMs: ts,
        endMs: ts + 10,
        detailText: text.slice(0, 1200) || undefined,
        raw: r,
      });
    } else if (type === "tool/call") {
      const callId = String(p.callId || key);
      const name = String(p.name || "tool");
      const args = String(p.arguments || "");
      const span: TraceSpan = {
        id: `tool-${callId}-${key}`,
        category: "tool",
        label: `工具 · ${name}`,
        startMs: ts,
        endMs: ts,
        detailText: args ? `入参：\n${args}` : undefined,
        raw: { call: r },
      };
      openTools.set(callId, span);
      turn.spans.push(span);
    } else if (type === "tool/result") {
      const callId = String(p.callId || "");
      const isError = Boolean(p.isError);
      const text = String(p.text || "");
      const bytes = Number(p.bytes ?? text.length);
      const existing = openTools.get(callId);
      if (existing) {
        existing.endMs = Math.max(existing.startMs, ts);
        existing.isError = isError;
        existing.sublabel = isError ? "失败" : `${bytes} B`;
        existing.detailText = [existing.detailText, `返回（${bytes} B）：\n${text || "（长结果已归档至消息分片）"}`]
          .filter(Boolean)
          .join("\n\n");
        existing.raw = { ...(existing.raw as object), result: r };
        openTools.delete(callId);
      } else {
        turn.spans.push({
          id: `tresult-${key}`,
          category: "tool",
          label: isError ? "工具异常返回" : "工具返回",
          sublabel: `${bytes} B`,
          startMs: ts,
          endMs: ts,
          isError,
          detailText: text,
          raw: r,
        });
      }
    } else if (type === "node/start") {
      const nodeId = String(p.nodeId || p.name || key);
      const span: TraceSpan = {
        id: `node-${key}`,
        category: "node",
        label: `编排节点 · ${nodeId}`,
        startMs: ts,
        endMs: ts,
        raw: r,
      };
      openNodes.set(nodeId, span);
      turn.spans.push(span);
    } else if (type === "node/end") {
      const nodeId = String(p.nodeId || p.name || "");
      const existing = openNodes.get(nodeId);
      if (existing) {
        existing.endMs = Math.max(existing.startMs, ts);
        openNodes.delete(nodeId);
      }
    } else {
      turn.spans.push({
        id: `other-${key}`,
        category: "other",
        label: type,
        startMs: ts,
        endMs: ts,
        detailText: r.summary || r.detail || undefined,
        raw: r,
      });
    }
  }

  // 未闭合的 step/tool 补齐到回合末
  for (const t of turns) {
    for (const s of t.spans) {
      if (s.endMs < s.startMs) s.endMs = s.startMs;
    }
  }

  return turns.reverse();
}

function spanBarColor(span: TraceSpan): string {
  if (span.isError) return "bg-[var(--mio-danger)]";
  switch (span.category) {
    case "tool":
      return "bg-[var(--mio-accent)]";
    case "context":
      return "bg-[var(--mio-success)]";
    case "llm":
      return "bg-[color-mix(in_srgb,var(--mio-accent)_68%,var(--mio-text))]";
    default:
      return "bg-[var(--mio-outline)]";
  }
}

/**
 * 升级版会话轨迹瀑布流（接入共享会话 SWR 缓存：0ms 复用实况/预取日志，后台静默校准不闪转圈）。
 */
export function SessionTraceView({
  sessionId,
  visible = true,
}: {
  sessionId: string | null;
  visible?: boolean;
}) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const cachedLogs = usePageCacheStore((s) => (sessionId ? s.sessionLogs[sessionId] : undefined));
  const netLogs = usePageCacheStore((s) => s.networkLogs);
  const ensureSessionInsights = usePageCacheStore((s) => s.ensureSessionInsights);

  const records = cachedLogs?.records ?? [];
  const [source, setSource] = useState<TraceSource>("waterfall");
  const [filter, setFilter] = useState<TraceFilter>("all");
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const load = useCallback(
    async (force = false) => {
      if (!client) return;
      const hasWarmData = Boolean(cachedLogs) || netLogs.length > 0;
      if (force || !hasWarmData) setLoading(true);
      try {
        await ensureSessionInsights(client, activeNodeId, sessionId, {
          includeNet: true,
          force,
        });
      } finally {
        setLoading(false);
      }
    },
    [client, activeNodeId, sessionId, cachedLogs, netLogs.length, ensureSessionInsights],
  );

  useEffect(() => {
    if (!visible) return;
    void load(false);
  }, [visible, load]);

  const turns = useMemo(() => buildTurns(records), [records]);

  const filteredTurns = useMemo(() => {
    if (filter === "all") return turns;
    return turns
      .map((t) => ({
        ...t,
        spans: t.spans.filter((s) => {
          if (filter === "tool") return s.category === "tool";
          if (filter === "llm") return s.category === "llm" || s.category === "context";
          if (filter === "error") return Boolean(s.isError);
          return true;
        }),
      }))
      .filter((t) => t.spans.length > 0 || (filter === "error" && t.reason === "failed"));
  }, [turns, filter]);

  return (
    <div className="min-h-0 flex-1 overflow-y-auto px-6 pb-8 pt-5">
      <div className="mx-auto flex w-full max-w-[1060px] flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-3">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">会话轨迹</span>
            <SegmentedPill
              size="sm"
              value={source}
              onChange={setSource}
              options={[
                { value: "waterfall", label: `执行瀑布流 (${turns.length} 轮)` },
                { value: "network", label: `网络请求 (${netLogs.length})` },
              ]}
            />
          </div>

          <div className="flex items-center gap-2">
            {source === "waterfall" && (
              <SegmentedPill
                size="sm"
                value={filter}
                onChange={setFilter}
                options={[
                  { value: "all", label: "全部" },
                  { value: "tool", label: "工具" },
                  { value: "llm", label: "推理与上下文" },
                  { value: "error", label: "异常" },
                ]}
              />
            )}
            <IconButton label="刷新轨迹" size="sm" onClick={() => void load(true)} disabled={loading}>
              <AppIcons.Refresh className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
            </IconButton>
          </div>
        </div>

        {loading && records.length === 0 && netLogs.length === 0 ? (
          <div className="flex justify-center py-12">
            <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
          </div>
        ) : source === "network" ? (
          netLogs.length === 0 ? (
            <EntityCard className="py-10">
              <EmptyState />
            </EntityCard>
          ) : (
            <div className="flex flex-col gap-2">
              {netLogs.slice(0, 40).map((entry) => {
                const open = expandedId === entry.id;
                const ok = !entry.error && (!entry.responseCode || entry.responseCode < 400);
                return (
                  <EntityCard key={entry.id} padding="sm" className="flex flex-col gap-2">
                    <button
                      type="button"
                      onClick={() => setExpandedId(open ? null : entry.id)}
                      className="flex w-full cursor-pointer items-center justify-between gap-3 text-left text-[12.5px]"
                    >
                      <div className="flex min-w-0 items-center gap-2">
                        <span
                          className={`rounded-full px-2 py-0.5 font-mono text-[10.5px] font-semibold ${
                            ok
                              ? "bg-[var(--mio-surface-container)] text-[var(--mio-text)]"
                              : "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                          }`}
                        >
                          {entry.method} {entry.responseCode ?? "ERR"}
                        </span>
                        <span className="truncate font-mono text-[12px] text-[var(--mio-text)]">
                          {entry.url}
                        </span>
                      </div>
                      <span className="shrink-0 font-mono text-[11px] text-[var(--mio-text-muted)]">
                        {entry.durationMs != null ? fmtDur(entry.durationMs) : "—"} ·{" "}
                        {fmtClock(entry.timestamp)}
                      </span>
                    </button>
                    {open && (
                      <pre className="m-0 max-h-[260px] overflow-auto rounded-[10px] border border-[var(--mio-border)]/70 bg-[var(--mio-bg)] p-3 font-mono text-[11px] leading-relaxed text-[var(--mio-text)]">
                        {entry.error || entry.responseBody || "（无响应正文）"}
                      </pre>
                    )}
                  </EntityCard>
                );
              })}
            </div>
          )
        ) : filteredTurns.length === 0 ? (
          <EntityCard className="py-10">
            <EmptyState />
          </EntityCard>
        ) : (
          filteredTurns.map((turn) => {
            const totalMs = Math.max(1, turn.endMs - turn.startMs);
            return (
              <EntityCard key={`turn-${turn.index}-${turn.startMs}`} className="flex flex-col gap-3">
                <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--mio-border)]/60 pb-2.5">
                  <div className="flex items-center gap-2">
                    <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                      第 {turn.index} 轮
                    </span>
                    {turn.model && (
                      <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-0.5 font-mono text-[11px] text-[var(--mio-text-muted)]">
                        {turn.model}
                      </span>
                    )}
                    <span
                      className={`rounded-full px-2 py-0.5 text-[11px] font-medium ${
                        turn.reason === "failed"
                          ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                          : "bg-[var(--mio-accent-soft)]/60 text-[var(--mio-accent-soft-fg)]"
                      }`}
                    >
                      {turn.reason === "completed"
                        ? "完成"
                        : turn.reason === "aborted"
                          ? "中止"
                          : turn.reason === "failed"
                            ? "失败"
                            : "运行中"}
                    </span>
                  </div>
                  <span className="font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                    {fmtClock(turn.startMs)} · 总耗时 {fmtDur(turn.endMs - turn.startMs)}
                  </span>
                </div>

                <div className="flex flex-col gap-1.5">
                  {turn.spans.map((span) => {
                    const dur = Math.max(0, span.endMs - span.startMs);
                    const leftPct = Math.min(96, Math.max(0, ((span.startMs - turn.startMs) / totalMs) * 100));
                    const widthPct = Math.min(100 - leftPct, Math.max(2.5, (dur / totalMs) * 100));
                    const open = expandedId === span.id;

                    return (
                      <div key={span.id} className="flex flex-col">
                        <button
                          type="button"
                          onClick={() => setExpandedId(open ? null : span.id)}
                          className="grid w-full cursor-pointer grid-cols-[minmax(180px,1.2fr)_minmax(160px,2fr)_72px] items-center gap-3 rounded-[10px] px-2.5 py-1.5 text-left"
                        >
                          <div className="flex min-w-0 items-center gap-2">
                            <span className={`h-2 w-2 shrink-0 rounded-full ${spanBarColor(span)}`} />
                            <span className="truncate text-[12.5px] text-[var(--mio-text)]">
                              {span.label}
                            </span>
                            {span.sublabel && (
                              <span className="shrink-0 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                                {span.sublabel}
                              </span>
                            )}
                          </div>

                          <div className="relative h-2.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                            <div
                              style={{ left: `${leftPct}%`, width: `${widthPct}%` }}
                              className={`absolute top-0 bottom-0 rounded-full ${spanBarColor(span)}`}
                            />
                          </div>

                          <span className="text-right font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                            {dur > 0 ? fmtDur(dur) : "瞬时"}
                          </span>
                        </button>

                        {open && (
                          <pre className="mx-2.5 my-1.5 max-h-[240px] overflow-auto rounded-[10px] border border-[var(--mio-border)]/70 bg-[var(--mio-bg)] p-3 font-mono text-[11px] leading-relaxed whitespace-pre-wrap text-[var(--mio-text)]">
                            {span.detailText || JSON.stringify(span.raw, null, 2)}
                          </pre>
                        )}
                      </div>
                    );
                  })}
                </div>
              </EntityCard>
            );
          })
        )}
      </div>
    </div>
  );
}
