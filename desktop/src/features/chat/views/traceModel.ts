import type { NetworkLogEntry, SessionLogRecord } from "@/api/configTypes";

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
  runId?: string;
  model: string;
  startMs: number;
  endMs: number;
  reason: string;
  spans: TraceSpan[];
}

const PRE_TURN_HOOK_EVENTS = new Set(["turn_before"]);
const POST_TURN_HOOK_EVENTS = new Set(["turn_committed", "turn_after", "turn_error"]);

function recTime(r: SessionLogRecord): number {
  return typeof r.ts === "number" ? r.ts : typeof r.timestamp === "number" ? r.timestamp : 0;
}

function recType(r: SessionLogRecord): string {
  return String(r.type || r.kind || "event");
}

function recRunId(r: SessionLogRecord, p: Record<string, unknown>): string {
  if (typeof p.runId === "string" && p.runId.trim()) return p.runId.trim();
  if (typeof r.runId === "string" && r.runId.trim()) return r.runId.trim();
  return "";
}

const TRACE_REASON_LABELS: Record<string, string> = {
  completed: "完成", done: "完成", ok: "完成", success: "完成", 完成: "完成",
  running: "运行中", in_progress: "运行中", active: "运行中", 运行中: "运行中",
  aborted: "中止", cancelled: "中止", canceled: "中止", stopped: "中止", 中止: "中止",
  failed: "失败", error: "失败", 失败: "失败",
  doom_loop_tripped: "死循环已熔断", 死循环已熔断: "死循环已熔断",
  blocked: "已拦截", denied: "已拦截", 已拦截: "已拦截",
  queued: "排队中", pending: "排队中", 排队中: "排队中",
  timeout: "超时", 超时: "超时",
};

const ERROR_TRACE_REASONS = new Set([
  "failed", "error", "doom_loop_tripped", "blocked", "denied", "timeout",
  "失败", "死循环已熔断", "已拦截", "超时",
]);

/** 将回合终态或运行状态统一映射为规范中文徽章文案，杜绝裸英文 `running` 等泄露到界面。 */
export function formatTraceTurnReason(reason: string): string {
  const raw = String(reason ?? "").trim();
  if (!raw) return "运行中";
  return TRACE_REASON_LABELS[raw.toLowerCase()] ?? TRACE_REASON_LABELS[raw] ?? (/[\u4e00-\u9fff]/.test(raw) ? raw : "异常结束");
}

/** 判定回合终态是否属于异常/阻断态（用于「异常」筛选与危险徽章着色）。 */
export function isErrorTraceTurnReason(reason: string): boolean {
  const raw = String(reason ?? "").trim();
  return ERROR_TRACE_REASONS.has(raw.toLowerCase()) || ERROR_TRACE_REASONS.has(raw);
}

/**
 * 将全局网络抓包过滤为仅归属当前会话的请求：
 * - 无当前会话时直接返回空数组；
 * - 抓包条目携带 `sessionId`（新内核权威字段）时严格按 `entry.sessionId === sessionId` 匹配；
 * - 兼容无 `sessionId` 的旧节点：仅当 `entry.runId` 或 `entry.id` 命中当前会话日志中的 `runId` / `requestId` 时纳入，
 *   严格排除其他会话请求与设置页「测试连通 / 获取远端模型」等全局无归属请求。
 */
export function filterSessionNetworkLogs(
  netLogs: NetworkLogEntry[],
  records: SessionLogRecord[],
  sessionId: string | null | undefined,
): NetworkLogEntry[] {
  const targetSid = typeof sessionId === "string" ? sessionId.trim() : "";
  if (!targetSid || netLogs.length === 0) return [];

  const sessionRunIds = new Set<string>();
  const sessionRequestIds = new Set<string>();
  for (const r of records) {
    const p = (r.payload ?? {}) as Record<string, unknown>;
    const rid = recRunId(r, p);
    if (rid) sessionRunIds.add(rid);
    const reqId = typeof p.requestId === "string" ? p.requestId.trim() : "";
    if (reqId) sessionRequestIds.add(reqId);
  }

  return netLogs.filter((entry) => {
    const entrySid = typeof entry.sessionId === "string" ? entry.sessionId.trim() : "";
    if (entrySid) {
      return entrySid === targetSid;
    }
    const entryRunId = typeof entry.runId === "string" ? entry.runId.trim() : "";
    if (entryRunId && sessionRunIds.has(entryRunId)) {
      return true;
    }
    if (entry.id && sessionRequestIds.has(entry.id)) {
      return true;
    }
    return false;
  });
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

function isPreTurnHookSpan(span: TraceSpan): boolean {
  const raw = span.raw as SessionLogRecord | undefined;
  if (!raw || recType(raw) !== "hook/run") return false;
  const ev = String((raw.payload as Record<string, unknown> | undefined)?.event ?? "").toLowerCase();
  return PRE_TURN_HOOK_EVENTS.has(ev);
}

interface TraceBuildContext {
  record: SessionLogRecord;
  payload: Record<string, unknown>;
  ts: number;
  key: string;
  turn: TraceTurn;
  spanScope: string;
  openSteps: Map<string, TraceSpan>;
  openTools: Map<string, TraceSpan>;
  openNodes: Map<string, TraceSpan>;
  touchTurnBounds: (turn: TraceTurn, ts: number) => void;
  closeTurnIfCurrent: (turn: TraceTurn) => void;
}

type TraceEventHandler = (ctx: TraceBuildContext) => void;

function stringifyTraceField(raw: unknown): string {
  if (typeof raw === "string") return raw;
  if (raw === undefined || raw === null) return "";
  try { return JSON.stringify(raw); } catch { return String(raw); }
}

function closeOpenSpan(map: Map<string, TraceSpan>, mapKey: string, ts: number) {
  const existing = map.get(mapKey);
  if (existing) {
    existing.endMs = Math.max(existing.startMs, ts);
    map.delete(mapKey);
  }
}

function handleTurnEnd({ record, payload: p, ts, key, turn, closeTurnIfCurrent }: TraceBuildContext) {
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
      sublabel: formatTraceTurnReason(reason),
      startMs: ts,
      endMs: ts,
      isError: true,
      detailText: String(p.error),
      raw: record,
    });
  }
  closeTurnIfCurrent(turn);
}

const TRACE_EVENT_HANDLERS: Record<string, TraceEventHandler> = {
  "turn/end": handleTurnEnd,
  "run/end": handleTurnEnd,
  "turn/doom_loop": ({ record, payload: p, ts, key, turn }) => {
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
      raw: record,
    });
  },
  "hook/run": ({ record, payload: p, ts, key, turn, touchTurnBounds }) => {
    const hookId = String(p.hookId || "hook");
    const dur = Math.max(0, Number(p.durationMs ?? 0));
    const outcome = String(p.outcome || "completed");
    const spanStart = Math.max(0, ts - dur);
    touchTurnBounds(turn, spanStart);
    turn.spans.push({
      id: `hook-${key}`,
      category: "context",
      label: `钩子 · ${hookId}`,
      sublabel: `${String(p.event || "")} · ${outcome}`,
      startMs: spanStart,
      endMs: ts,
      isError: /fail|error|deny|block/i.test(outcome),
      detailText: `钩子：${hookId}\n阶段：${String(p.event || "—")}\n结果：${outcome}\n耗时：${dur}ms`,
      raw: record,
    });
  },
  "request/start": ({ record, payload: p, ts, key, turn, spanScope, openSteps }) => {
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
      raw: { start: record },
    };
    openSteps.set(`${spanScope}req:${reqId}`, span);
    turn.spans.push(span);
  },
  "request/first": ({ payload: p, ts, spanScope, openSteps }) => {
    const reqId = String(p.requestId || "");
    const existing = openSteps.get(`${spanScope}req:${reqId}`);
    if (existing) {
      existing.sublabel = `首字 ${fmtTraceDuration(Number(p.firstMs ?? 0))}`;
      existing.endMs = Math.max(existing.endMs, ts);
    }
  },
  "request/end": ({ record, payload: p, ts, key, turn, spanScope, openSteps }) => {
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
    const existing = openSteps.get(`${spanScope}req:${reqId}`);
    if (existing) {
      existing.endMs = Math.max(existing.startMs, ts);
      existing.isError = isErr;
      existing.sublabel = isErr ? "失败" : `入 ${inTok} / 出 ${outTok}`;
      existing.detailText = detail;
      existing.raw = { ...(existing.raw as object), end: record };
      openSteps.delete(`${spanScope}req:${reqId}`);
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
        raw: record,
      });
    }
  },
  "message/committed": ({ record, payload: p, ts, key, turn }) => {
    turn.spans.push({
      id: `msg-${key}`,
      category: "other",
      label: `消息落库 · ${String(p.role || "Message")}`,
      sublabel: p.source ? String(p.source) : undefined,
      startMs: ts,
      endMs: ts + 6,
      detailText: `消息 ID：${String(p.messageId || "—")}\n角色：${String(p.role || "—")}`,
      raw: record,
    });
  },
  "step/start": ({ record, payload: p, ts, key, turn, spanScope, openSteps }) => {
    const stepKey = String(p.step ?? key);
    const span: TraceSpan = {
      id: `step-${key}`,
      category: "llm",
      label: `推理步 #${stepKey}`,
      startMs: ts,
      endMs: ts,
      raw: record,
    };
    openSteps.set(`${spanScope}${stepKey}`, span);
    turn.spans.push(span);
  },
  "step/end": ({ payload: p, ts, spanScope, openSteps }) => {
    closeOpenSpan(openSteps, `${spanScope}${String(p.step ?? "")}`, ts);
  },
  "prompt/assembled": ({ record, payload: p, ts, key, turn }) => {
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
      raw: record,
    });
  },
  "assistant/message": ({ record, payload: p, ts, key, turn }) => {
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
      raw: record,
    });
  },
  "tool/call": ({ record, payload: p, ts, key, turn, spanScope, openTools }) => {
    const callId = String(p.callId || key);
    const name = String(p.name || "tool");
    // 同时兼容 Rust 线协议 `args` 与 JVM 线协议 `arguments`
    const args = stringifyTraceField(p.args ?? p.arguments);
    const span: TraceSpan = {
      id: `tool-${callId}-${key}`,
      category: "tool",
      label: `工具 · ${name}`,
      startMs: ts,
      endMs: ts,
      detailText: args ? `入参：\n${args}` : undefined,
      raw: { call: record },
    };
    openTools.set(`${spanScope}${callId}`, span);
    turn.spans.push(span);
  },
  "tool/result": ({ record, payload: p, ts, key, turn, spanScope, openTools }) => {
    const callId = String(p.callId || "");
    const isError = Boolean(p.isError);
    // 同时兼容 Rust 线协议 `preview`/`resultChars` 与 JVM 线协议 `text`/`bytes`
    const text = stringifyTraceField(p.preview ?? p.text);
    const rawSize = p.resultChars ?? p.bytes;
    const bytes = typeof rawSize === "number" && Number.isFinite(rawSize) ? rawSize : text.length;
    const existing = openTools.get(`${spanScope}${callId}`);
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
      existing.raw = { ...(existing.raw as object), result: record };
      openTools.delete(`${spanScope}${callId}`);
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
        raw: record,
      });
    }
  },
  "node/start": ({ record, payload: p, ts, key, turn, spanScope, openNodes }) => {
    const nodeId = String(p.nodeId || p.name || key);
    const span: TraceSpan = { id: `node-${key}`, category: "node", label: `编排节点 · ${nodeId}`, startMs: ts, endMs: ts, raw: record };
    openNodes.set(`${spanScope}${nodeId}`, span);
    turn.spans.push(span);
  },
  "node/end": ({ payload: p, ts, spanScope, openNodes }) => {
    closeOpenSpan(openNodes, `${spanScope}${String(p.nodeId || p.name || "")}`, ts);
  },
};

export function buildTraceTurns(records: SessionLogRecord[]): TraceTurn[] {
  const turns: TraceTurn[] = [];
  const turnsByRunId = new Map<string, TraceTurn>();
  let cur: TraceTurn | null = null;
  const openSteps = new Map<string, TraceSpan>();
  const openTools = new Map<string, TraceSpan>();
  const openNodes = new Map<string, TraceSpan>();

  const touchTurnBounds = (turn: TraceTurn, ts: number) => {
    if (ts > 0 && (turn.startMs === 0 || ts < turn.startMs)) turn.startMs = ts;
    if (ts > turn.endMs) turn.endMs = ts;
  };

  const closeTurnIfCurrent = (turn: TraceTurn) => {
    if (cur === turn) cur = null;
  };

  const createTurn = (ts: number, runId: string, model = ""): TraceTurn => {
    const created: TraceTurn = {
      index: turns.length + 1,
      runId: runId || undefined,
      model,
      startMs: ts,
      endMs: ts,
      reason: "running",
      spans: [],
    };
    turns.push(created);
    if (runId) turnsByRunId.set(runId, created);
    return created;
  };

  const resolveTurn = (
    ts: number,
    runId: string,
    type: string,
    p: Record<string, unknown>,
  ): TraceTurn => {
    if (runId) {
      const existing = turnsByRunId.get(runId);
      if (existing) {
        touchTurnBounds(existing, ts);
        return existing;
      }
      if (cur && !cur.runId && cur.reason === "running" && cur.spans.every(isPreTurnHookSpan)) {
        cur.runId = runId;
        turnsByRunId.set(runId, cur);
        touchTurnBounds(cur, ts);
        return cur;
      }
      cur = createTurn(ts, runId);
      return cur;
    }

    // 兼容无 runId 的旧日志：将 turn/end 之后到达的后置钩子归并回上一轮
    if (!cur && turns.length > 0 && type === "hook/run") {
      const hookEv = String(p.event ?? "").toLowerCase();
      if (POST_TURN_HOOK_EVENTS.has(hookEv)) {
        const last = turns[turns.length - 1];
        touchTurnBounds(last, ts);
        return last;
      }
    }

    if (!cur) {
      cur = createTurn(ts, "");
    } else {
      touchTurnBounds(cur, ts);
    }
    return cur;
  };

  for (let i = 0; i < records.length; i++) {
    const r = records[i];
    const type = recType(r);
    const ts = recTime(r);
    const p = (r.payload ?? {}) as Record<string, unknown>;
    const key = String(r.seq ?? i);
    const runId = recRunId(r, p);

    if (type === "run/queued") continue;

    if (type === "turn/start" || type === "run/start") {
      const model = String(p.modelWireId || p.model || "");
      const byRun = runId ? turnsByRunId.get(runId) : undefined;
      if (byRun) {
        if (!byRun.model && model) byRun.model = model;
        touchTurnBounds(byRun, ts);
        cur = byRun;
        continue;
      }
      if (
        !runId &&
        cur &&
        !cur.runId &&
        cur.reason === "running" &&
        cur.spans.every(isPreTurnHookSpan)
      ) {
        if (!cur.model && model) cur.model = model;
        touchTurnBounds(cur, ts);
        continue;
      }
      if (type === "run/start" && cur && (!runId || !cur.runId || cur.runId === runId)) {
        if (runId && !cur.runId) {
          cur.runId = runId;
          turnsByRunId.set(runId, cur);
        }
        if (!cur.model && model) cur.model = model;
        touchTurnBounds(cur, ts);
        continue;
      }
      cur = createTurn(ts, runId, model);
      continue;
    }

    const turn = resolveTurn(ts, runId, type, p);
    const handler = TRACE_EVENT_HANDLERS[type];
    if (handler) {
      handler({
        record: r,
        payload: p,
        ts,
        key,
        turn,
        spanScope: `${turn.index}:`,
        openSteps,
        openTools,
        openNodes,
        touchTurnBounds,
        closeTurnIfCurrent,
      });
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
