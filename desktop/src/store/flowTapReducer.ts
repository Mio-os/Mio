import {
  FLOW_MODULE_IDS,
  FLOW_PORTS,
  isFlowModuleId,
  isTerminalFlowPhase,
  type FlowModuleId,
  type FlowSignal,
  type FlowSnapshot,
} from "@/api/flowTypes";

/** 终态光纤收口后短暂高亮余晖时长，之后柔和沉降为持久半透明历史光纤束。 */
export const FLOW_FLARE_MS = 720;
export const MAX_RECENT_FLOWS = 256;

export type ContextBusChannel =
  | "preset"
  | "history"
  | "memory"
  | "skills"
  | "tools"
  | "knowledge"
  | "tool_result";

export interface ContextBusSlice {
  channel: ContextBusChannel;
  bytes: number;
  count: number;
  label: string;
  ts: number;
}

export interface FlowEdgeRecord {
  edgeKey: string;
  from: string;
  to: string;
  fromPort: string | null;
  toPort: string | null;
  subTarget: string | null;
  hitCount: number;
  totalBytes: number;
  lastDurationMs: number | null;
  lastPhase: string;
  lastTs: number;
  justEndedUntil: number;
  lastSignal: FlowSignal;
}

export interface FlowModuleSummary {
  totalCount: number;
  lastActiveAt: number;
  lastPhase: string;
  lastLabel: string;
  lastSubTarget: string | null;
  lastDurationMs: number | null;
  lastBytes: number | null;
}

export interface FlowMetrics {
  activeCount: number;
  activeModuleCount: number;
  edgeCount: number;
  toolCallCount: number;
  streamTokPerSec: number | null;
  runStartedAt: number | null;
  lastRunElapsedMs: number | null;
}

export function buildFlowEdgeKey(sig: FlowSignal): string {
  const fp = sig.fromPort?.trim() || "";
  const tp = sig.toPort?.trim() || "";
  if (fp || tp) return `${sig.from}:${fp || "*"}->${sig.to}:${tp || "*"}`;
  const sub = sig.subTarget?.trim() || "";
  return sub ? `${sig.from}->${sig.to}@${sub}` : `${sig.from}->${sig.to}`;
}

export function resolveContextBusChannel(sig: FlowSignal): ContextBusChannel | null {
  if (sig.to !== "prompt") return null;
  const tp = sig.toPort?.trim();
  if (tp === FLOW_PORTS.BUS_PRESET || sig.subTarget === "context.preset") return "preset";
  if (tp === FLOW_PORTS.BUS_HISTORY || sig.subTarget === "context.history") return "history";
  if (tp === FLOW_PORTS.BUS_MEMORY || sig.subTarget === "context.memory" || sig.from === "memory") return "memory";
  if (tp === FLOW_PORTS.BUS_SKILLS || sig.subTarget === "context.skills") return "skills";
  if (tp === FLOW_PORTS.BUS_TOOLS || sig.subTarget === "context.tools") return "tools";
  if (tp === FLOW_PORTS.BUS_KNOWLEDGE || sig.subTarget === "context.knowledge" || sig.from === "knowledge") {
    return "knowledge";
  }
  if (tp === FLOW_PORTS.BUS_TOOL_RESULT || sig.subTarget === "context.tool_result") return "tool_result";
  return null;
}

export function isToolExecutionSignal(sig: FlowSignal): boolean {
  return (
    (sig.from === "tools" && sig.fromPort === FLOW_PORTS.TOOLS_EXEC) ||
    (sig.from === "llm" && sig.to === "tools") ||
    sig.to === "runtime"
  );
}

export function isLlmStreamSignal(sig: FlowSignal): boolean {
  return (
    sig.from === "llm" &&
    sig.to === "client" &&
    (sig.subTarget === "thinking_stream" ||
      sig.subTarget === "text_stream" ||
      sig.fromPort === FLOW_PORTS.LLM_THINKING ||
      sig.fromPort === FLOW_PORTS.LLM_REPLY)
  );
}

export function estimateStreamTokens(sig: FlowSignal): number {
  if (sig.count && sig.count > 0) return sig.count;
  if (sig.bytes && sig.bytes > 0) return Math.max(1, Math.round(sig.bytes / 3.2));
  return 0;
}

export function createEmptyModuleSummaries(): Record<FlowModuleId, FlowModuleSummary> {
  const out = {} as Record<FlowModuleId, FlowModuleSummary>;
  for (const id of FLOW_MODULE_IDS) {
    out[id] = {
      totalCount: 0,
      lastActiveAt: 0,
      lastPhase: "idle",
      lastLabel: "待命",
      lastSubTarget: null,
      lastDurationMs: null,
      lastBytes: null,
    };
  }
  return out;
}

export function createEmptyMetrics(): FlowMetrics {
  return {
    activeCount: 0,
    activeModuleCount: 0,
    edgeCount: 0,
    toolCallCount: 0,
    streamTokPerSec: null,
    runStartedAt: null,
    lastRunElapsedMs: null,
  };
}

export function applySignalToModules(
  prev: Record<FlowModuleId, FlowModuleSummary>,
  sig: FlowSignal,
  increment: boolean,
): Record<FlowModuleId, FlowModuleSummary> {
  const targets: FlowModuleId[] = [];
  if (isFlowModuleId(sig.from)) targets.push(sig.from);
  if (isFlowModuleId(sig.to) && sig.to !== sig.from) targets.push(sig.to);
  if (targets.length === 0) return prev;

  const next = { ...prev };
  for (const id of targets) {
    const cur = next[id];
    const shouldSub = id === "runtime" || Boolean(sig.subTarget);
    next[id] = {
      totalCount: cur.totalCount + (increment ? 1 : 0),
      lastActiveAt: Math.max(cur.lastActiveAt, sig.ts || Date.now()),
      lastPhase: sig.phase,
      lastLabel: sig.label || cur.lastLabel,
      lastSubTarget: shouldSub && sig.subTarget ? sig.subTarget : cur.lastSubTarget,
      lastDurationMs: sig.durationMs ?? cur.lastDurationMs,
      lastBytes: sig.bytes ?? cur.lastBytes,
    };
  }
  return next;
}

export function upsertEdgeHistory(
  prev: Record<string, FlowEdgeRecord>,
  sig: FlowSignal,
  incrementHit: boolean,
  justEndedUntil: number,
): Record<string, FlowEdgeRecord> {
  const edgeKey = buildFlowEdgeKey(sig);
  const existing = prev[edgeKey];
  const sigBytes = sig.bytes && sig.bytes > 0 ? sig.bytes : 0;
  return {
    ...prev,
    [edgeKey]: {
      edgeKey,
      from: sig.from,
      to: sig.to,
      fromPort: sig.fromPort?.trim() || existing?.fromPort || null,
      toPort: sig.toPort?.trim() || existing?.toPort || null,
      subTarget: sig.subTarget?.trim() || existing?.subTarget || null,
      hitCount: (existing?.hitCount ?? 0) + (incrementHit ? 1 : 0),
      totalBytes:
        sig.phase === "stream"
          ? Math.max(existing?.totalBytes ?? 0, sigBytes)
          : (existing?.totalBytes ?? 0) + sigBytes,
      lastDurationMs: sig.durationMs ?? existing?.lastDurationMs ?? null,
      lastPhase: sig.phase,
      lastTs: sig.ts || Date.now(),
      justEndedUntil: Math.max(existing?.justEndedUntil ?? 0, justEndedUntil),
      lastSignal: sig,
    },
  };
}

export function applyContextBreakdown(
  prev: Partial<Record<ContextBusChannel, ContextBusSlice>>,
  sig: FlowSignal,
): Partial<Record<ContextBusChannel, ContextBusSlice>> {
  const ch = resolveContextBusChannel(sig);
  if (!ch) return prev;
  const bytes = sig.bytes && sig.bytes > 0 ? sig.bytes : 0;
  const count = sig.count && sig.count > 0 ? sig.count : 0;
  if (bytes === 0 && count === 0) return prev;
  return {
    ...prev,
    [ch]: { channel: ch, bytes, count, label: sig.label || ch, ts: sig.ts || Date.now() },
  };
}

export function computeDerivedMetrics(
  activeByFlowId: Record<string, FlowSignal>,
  edgeHistory: Record<string, FlowEdgeRecord>,
  modules: Record<FlowModuleId, FlowModuleSummary>,
  toolCallCount: number,
  streamTokPerSec: number | null,
  runStartedAt: number | null,
  lastRunElapsedMs: number | null,
): FlowMetrics {
  const activeCount = Object.keys(activeByFlowId).length;
  let activeModuleCount = 0;
  for (const id of FLOW_MODULE_IDS) {
    if (modules[id].totalCount > 0) activeModuleCount += 1;
  }
  const edgeKeys = new Set(Object.keys(edgeHistory));
  for (const sig of Object.values(activeByFlowId)) {
    edgeKeys.add(buildFlowEdgeKey(sig));
  }
  return {
    activeCount,
    activeModuleCount,
    edgeCount: edgeKeys.size,
    toolCallCount,
    streamTokPerSec: activeCount > 0 ? streamTokPerSec : null,
    runStartedAt: activeCount > 0 ? runStartedAt : null,
    lastRunElapsedMs,
  };
}

export function rebuildFromSnapshot(snapshot: FlowSnapshot) {
  const activeByFlowId: Record<string, FlowSignal> = {};
  let modules = createEmptyModuleSummaries();
  let edgeHistory: Record<string, FlowEdgeRecord> = {};
  let contextBreakdown: Partial<Record<ContextBusChannel, ContextBusSlice>> = {};
  let toolCallCount = 0;
  let runStartedAt: number | null = null;
  let lastRunElapsedMs: number | null = null;

  const sortedRecent = [...snapshot.recentFlows].sort((a, b) => (b.seq || b.ts) - (a.seq || a.ts));
  for (let i = sortedRecent.length - 1; i >= 0; i--) {
    const sig = sortedRecent[i];
    const counted = sig.phase === "start" || isTerminalFlowPhase(sig.phase);
    modules = applySignalToModules(modules, sig, counted);
    edgeHistory = upsertEdgeHistory(edgeHistory, sig, counted, 0);
    contextBreakdown = applyContextBreakdown(contextBreakdown, sig);
    if (isTerminalFlowPhase(sig.phase) && isToolExecutionSignal(sig)) toolCallCount += 1;
    if (sig.from === "prompt" && sig.to === "llm" && sig.durationMs && sig.durationMs > 0) {
      lastRunElapsedMs = sig.durationMs;
    }
  }
  for (const sig of snapshot.activeFlows) {
    if (!isTerminalFlowPhase(sig.phase)) {
      activeByFlowId[sig.flowId] = sig;
      modules = applySignalToModules(modules, sig, true);
      edgeHistory = upsertEdgeHistory(edgeHistory, sig, true, 0);
      contextBreakdown = applyContextBreakdown(contextBreakdown, sig);
      if (sig.ts && (runStartedAt === null || sig.ts < runStartedAt)) runStartedAt = sig.ts;
    }
  }

  return {
    activeByFlowId,
    edgeHistory,
    recentFlows: sortedRecent.slice(0, MAX_RECENT_FLOWS),
    modules,
    contextBreakdown,
    metrics: computeDerivedMetrics(
      activeByFlowId,
      edgeHistory,
      modules,
      toolCallCount,
      null,
      runStartedAt,
      lastRunElapsedMs,
    ),
  };
}
