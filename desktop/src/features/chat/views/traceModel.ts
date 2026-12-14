import type { SessionLogRecord } from "@/api/configTypes";

export type TraceFilter = "all" | "tool" | "llm" | "error";
export type TraceSource = "waterfall" | "network";

export interface TraceSpan {
  id: string;
  category: "context" | "llm" | "tool" | "node" | "other";
  label: string;
  sublabel?: string;
  startMs: number;
  endMs: number;
  isError?: boolean;
  detailText?: string;
  /** `prompt/assembled` 快照内容寻址哈希，可供点击按需拉取完整 Prompt 原文。 */
  snapshotHash?: string;
  raw: unknown;
}

export interface TraceTurn {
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

export function fmtTraceDuration(ms: number): string {
  if (ms < 0) return "0ms";
  if (ms < 1000) return `${Math.round(ms)}ms`;
  return `${(ms / 1000).toFixed(2)}s`;
}

export function fmtTraceClock(ts: number): string {
  if (!ts) return "—";
  return new Date(ts).toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}

export function spanBarColor(span: TraceSpan): string {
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

export function buildTraceTurns(records: SessionLogRecord[]): TraceTurn[] {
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
      const rawReason = String(p.reason || p.status || "completed");
      const reason =
        rawReason === "doom_loop_tripped" || rawReason === "DOOM_LOOP_TRIPPED"
          ? "死循环已熔断"
          : rawReason;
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
      cur = null;
    } else if (type === "turn/doom_loop") {
      const action = String(p.action || "break");
      const reason = String(p.reason || "检测到连续重复无效工具调用");
      const isBreak = action !== "nudge";
      turn.spans.push({
        id: `doom-${key}`,
        category: "other",
        label: isBreak ? "死循环熔断 · 强制中止" : "死循环预警 · 注入纠偏",
        sublabel: p.step !== undefined ? `步 #${String(p.step)}` : undefined,
        startMs: ts,
        endMs: ts + 10,
        isError: isBreak,
        detailText: `动作：${isBreak ? "强制熔断回合" : "注入纠偏提示"}\n原因：${reason}`,
        raw: r,
      });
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
        existing.sublabel = `首字 ${fmtTraceDuration(Number(p.firstMs ?? 0))}`;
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
        `耗时：${fmtTraceDuration(dur)} · 首字：${fmtTraceDuration(firstMs)} · 解码：${fmtTraceDuration(Number(p.decodeMs ?? 0))}`,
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
      const hash = typeof p.hash === "string" && p.hash.trim() ? p.hash.trim() : undefined;
      turn.spans.push({
        id: `prompt-${key}`,
        category: "context",
        label: `Prompt 组装 · ${msgCount} 条上下文`,
        sublabel: `${(bytes / 1024).toFixed(1)} KB`,
        startMs: ts,
        endMs: ts + 10,
        snapshotHash: hash,
        detailText: `模型：${String(p.modelWireId || "—")}\n快照哈希：${hash ?? "—"}\n体积：${bytes} 字节`,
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
        existing.detailText = [
          existing.detailText,
          `返回（${bytes} B）：\n${text || "（长结果已归档至消息分片）"}`,
        ]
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

  for (const t of turns) {
    for (const s of t.spans) {
      if (s.endMs < s.startMs) s.endMs = s.startMs;
    }
  }

  return turns.reverse();
}
