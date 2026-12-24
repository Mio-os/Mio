import { create } from "zustand";
import {
  isTerminalFlowPhase,
  type FlowModuleId,
  type FlowSignal,
  type FlowSnapshot,
  type FlowStreamScope,
} from "@/api/flowTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { captureEpoch } from "./epochGuard";
import { registerNodeScopeReset } from "./nodeScopeReset";
import {
  applyContextBreakdown,
  applySignalToModules,
  computeDerivedMetrics,
  createEmptyMetrics,
  createEmptyModuleSummaries,
  estimateStreamTokens,
  FLOW_FLARE_MS,
  isLlmStreamSignal,
  isToolExecutionSignal,
  MAX_RECENT_FLOWS,
  rebuildFromSnapshot,
  upsertEdgeHistory,
  type ContextBusChannel,
  type ContextBusSlice,
  type FlowEdgeRecord,
  type FlowMetrics,
  type FlowModuleSummary,
} from "./flowTapReducer";

export {
  buildFlowEdgeKey,
  FLOW_FLARE_MS,
  MAX_RECENT_FLOWS,
  resolveContextBusChannel,
  type ContextBusChannel,
  type ContextBusSlice,
  type FlowEdgeRecord,
  type FlowMetrics,
  type FlowModuleSummary,
} from "./flowTapReducer";

interface StreamSpeedSample {
  ts: number;
  tokens: number;
}

let activeUnsub: (() => void) | null = null;
let flareTimer: number | null = null;
let rafId: number | null = null;
let pendingSignals: FlowSignal[] = [];
let flowEpoch = 0;
const streamSamplesByFlow = new Map<string, StreamSpeedSample[]>();
const MAX_STREAM_SAMPLE_FLOWS = 64;
const MAX_PENDING_FLOW_SIGNALS = 2048;

function clearTimers() {
  if (flareTimer !== null && typeof window !== "undefined") {
    window.clearTimeout(flareTimer);
    flareTimer = null;
  }
  if (rafId !== null && typeof window !== "undefined") {
    window.cancelAnimationFrame(rafId);
    rafId = null;
  }
  pendingSignals = [];
  streamSamplesByFlow.clear();
}

function updateStreamSpeed(sig: FlowSignal, now: number): number | null {
  if (!isLlmStreamSignal(sig)) return null;
  if (isTerminalFlowPhase(sig.phase)) {
    streamSamplesByFlow.delete(sig.flowId);
    return null;
  }
  const tokens = estimateStreamTokens(sig);
  if (tokens <= 0) return null;
  const list = streamSamplesByFlow.get(sig.flowId) ?? [];
  const sampleTs = sig.ts || now;
  list.push({ ts: sampleTs, tokens });
  const pruned = list.filter((s) => s.ts >= sampleTs - 2200);
  if (!streamSamplesByFlow.has(sig.flowId) && streamSamplesByFlow.size >= MAX_STREAM_SAMPLE_FLOWS) {
    const oldestKey = streamSamplesByFlow.keys().next().value;
    if (oldestKey !== undefined) streamSamplesByFlow.delete(oldestKey);
  }
  streamSamplesByFlow.set(sig.flowId, pruned);
  if (pruned.length < 2) {
    if (sig.durationMs && sig.durationMs > 80) {
      return Math.round((tokens / (sig.durationMs / 1000)) * 10) / 10;
    }
    return null;
  }
  const dtSec = (pruned[pruned.length - 1].ts - pruned[0].ts) / 1000;
  const dTok = pruned[pruned.length - 1].tokens - pruned[0].tokens;
  if (dtSec < 0.08 || dTok <= 0) return null;
  return Math.round((dTok / dtSec) * 10) / 10;
}

interface FlowTapState {
  scope: FlowStreamScope;
  connected: boolean;
  connecting: boolean;
  error: string | null;
  serverTimeMs: number;
  flareTick: number;
  activeByFlowId: Record<string, FlowSignal>;
  edgeHistory: Record<string, FlowEdgeRecord>;
  recentFlows: FlowSignal[];
  modules: Record<FlowModuleId, FlowModuleSummary>;
  contextBreakdown: Partial<Record<ContextBusChannel, ContextBusSlice>>;
  metrics: FlowMetrics;

  setScope: (scope: FlowStreamScope) => void;
  connect: (client: MioBackendClient, sessionId: string | null, scope: FlowStreamScope) => void;
  disconnect: () => void;
  resetForNodeSwitch: () => void;
  refreshSnapshot: (client: MioBackendClient, sessionId: string | null) => Promise<void>;
  clearTrails: () => void;
}

export const useFlowTapStore = create<FlowTapState>((set, get) => {
  function scheduleFlareTick() {
    if (typeof window === "undefined") return;
    if (flareTimer !== null) {
      window.clearTimeout(flareTimer);
      flareTimer = null;
    }
    const now = Date.now();
    let earliest = Number.POSITIVE_INFINITY;
    for (const rec of Object.values(get().edgeHistory)) {
      if (rec.justEndedUntil > now && rec.justEndedUntil < earliest) {
        earliest = rec.justEndedUntil;
      }
    }
    if (!Number.isFinite(earliest)) return;
    flareTimer = window.setTimeout(() => {
      flareTimer = null;
      set((s) => ({ flareTick: s.flareTick + 1 }));
      scheduleFlareTick();
    }, Math.max(50, earliest - now + 24));
  }

  function flushPendingSignals() {
    rafId = null;
    if (pendingSignals.length === 0) return;
    const batch = pendingSignals;
    pendingSignals = [];
    const now = Date.now();
    let hasTerminal = false;

    set((state) => {
      const nextActive = { ...state.activeByFlowId };
      let nextEdges = state.edgeHistory;
      let nextRecent = state.recentFlows;
      let nextModules = state.modules;
      let nextBreakdown = state.contextBreakdown;
      let toolCallCount = state.metrics.toolCallCount;
      let streamTokPerSec = state.metrics.streamTokPerSec;
      let runStartedAt = state.metrics.runStartedAt;
      let lastRunElapsedMs = state.metrics.lastRunElapsedMs;
      let serverTimeMs = state.serverTimeMs;

      for (const sig of batch) {
        const terminal = isTerminalFlowPhase(sig.phase);
        if (terminal) hasTerminal = true;
        const ts = sig.ts || now;
        serverTimeMs = Math.max(serverTimeMs, ts);

        if (terminal) {
          delete nextActive[sig.flowId];
          if (isToolExecutionSignal(sig)) toolCallCount += 1;
          if (runStartedAt !== null && Object.keys(nextActive).length === 0) {
            lastRunElapsedMs = Math.max(0, ts - runStartedAt);
          } else if (sig.from === "prompt" && sig.to === "llm" && sig.durationMs && sig.durationMs > 0) {
            lastRunElapsedMs = sig.durationMs;
          }
        } else {
          if (Object.keys(nextActive).length === 0) runStartedAt = ts;
          nextActive[sig.flowId] = sig;
        }

        const speed = updateStreamSpeed(sig, now);
        if (speed !== null) streamTokPerSec = speed;

        const isCountedStep = sig.phase === "start" || terminal;
        nextModules = applySignalToModules(nextModules, sig, isCountedStep);
        nextEdges = upsertEdgeHistory(nextEdges, sig, isCountedStep, terminal ? now + FLOW_FLARE_MS : 0);
        nextBreakdown = applyContextBreakdown(nextBreakdown, sig);

        if (sig.phase === "stream") {
          const idx = nextRecent.findIndex((r) => r.flowId === sig.flowId && r.phase === "stream");
          if (idx >= 0) {
            nextRecent = [...nextRecent];
            nextRecent[idx] = sig;
          } else {
            nextRecent = [sig, ...nextRecent].slice(0, MAX_RECENT_FLOWS);
          }
        } else {
          nextRecent = [
            sig,
            ...nextRecent.filter((r) => !(r.flowId === sig.flowId && r.phase === "stream")),
          ].slice(0, MAX_RECENT_FLOWS);
        }
      }

      return {
        connected: true,
        connecting: false,
        error: null,
        serverTimeMs,
        activeByFlowId: nextActive,
        edgeHistory: nextEdges,
        recentFlows: nextRecent,
        modules: nextModules,
        contextBreakdown: nextBreakdown,
        metrics: computeDerivedMetrics(
          nextActive,
          nextEdges,
          nextModules,
          toolCallCount,
          streamTokPerSec,
          runStartedAt,
          lastRunElapsedMs,
        ),
      };
    });

    if (hasTerminal) scheduleFlareTick();
  }

  function enqueueSignal(sig: FlowSignal) {
    if (pendingSignals.length >= MAX_PENDING_FLOW_SIGNALS) {
      // 后台标签页 rAF 挂起期间防止无界堆爆：优先保留尾部最新信号与终态信号
      pendingSignals = pendingSignals.slice(pendingSignals.length - MAX_PENDING_FLOW_SIGNALS + 1);
    }
    pendingSignals.push(sig);
    if (typeof window === "undefined") {
      flushPendingSignals();
      return;
    }
    if (rafId === null) {
      rafId = window.requestAnimationFrame(flushPendingSignals);
    }
  }

  function ingestSnapshot(snapshot: FlowSnapshot) {
    pendingSignals = [];
    if (rafId !== null && typeof window !== "undefined") {
      window.cancelAnimationFrame(rafId);
      rafId = null;
    }
    streamSamplesByFlow.clear();
    const built = rebuildFromSnapshot(snapshot);
    set({
      connected: true,
      connecting: false,
      error: null,
      serverTimeMs: snapshot.serverTimeMs,
      activeByFlowId: built.activeByFlowId,
      edgeHistory: built.edgeHistory,
      recentFlows: built.recentFlows,
      modules: built.modules,
      contextBreakdown: built.contextBreakdown,
      metrics: built.metrics,
    });
  }

  return {
    scope: "session",
    connected: false,
    connecting: false,
    error: null,
    serverTimeMs: 0,
    flareTick: 0,
    activeByFlowId: {},
    edgeHistory: {},
    recentFlows: [],
    modules: createEmptyModuleSummaries(),
    contextBreakdown: {},
    metrics: createEmptyMetrics(),

    setScope(scope) {
      set({ scope });
    },

    connect(client, sessionId, scope) {
      flowEpoch += 1;
      const guard = captureEpoch(() => flowEpoch);
      activeUnsub?.();
      activeUnsub = null;
      clearTimers();
      const targetSessionId = scope === "session" ? sessionId : null;
      set({
        scope,
        connecting: true,
        connected: false,
        error: null,
        activeByFlowId: {},
        edgeHistory: {},
        recentFlows: [],
        modules: createEmptyModuleSummaries(),
        contextBreakdown: {},
        metrics: createEmptyMetrics(),
      });
      activeUnsub = client.subscribeFlowStream(targetSessionId, {
        onSnapshot: (snap) => {
          guard.apply(() => ingestSnapshot(snap));
        },
        onSignal: (sig) => {
          guard.apply(() => enqueueSignal(sig));
        },
        onHeartbeat: (ts) => {
          guard.apply(() =>
            set({ connected: true, connecting: false, error: null, serverTimeMs: ts }),
          );
        },
        onError: (err) => {
          guard.apply(() => set({ connected: false, connecting: false, error: err.message }));
        },
      });
    },

    disconnect() {
      flowEpoch += 1;
      activeUnsub?.();
      activeUnsub = null;
      clearTimers();
      set({ connected: false, connecting: false, activeByFlowId: {} });
    },

    resetForNodeSwitch() {
      flowEpoch += 1;
      activeUnsub?.();
      activeUnsub = null;
      clearTimers();
      set({
        connected: false,
        connecting: false,
        error: null,
        serverTimeMs: 0,
        activeByFlowId: {},
        edgeHistory: {},
        recentFlows: [],
        modules: createEmptyModuleSummaries(),
        contextBreakdown: {},
        metrics: createEmptyMetrics(),
      });
    },

    async refreshSnapshot(client, sessionId) {
      const guard = captureEpoch(() => flowEpoch);
      const targetSessionId = get().scope === "session" ? sessionId : null;
      try {
        const snap = await client.getFlowSnapshot(targetSessionId);
        if (snap) {
          guard.apply(() => {
            set({ error: null });
            ingestSnapshot(snap);
          });
        }
      } catch (err) {
        guard.apply(() =>
          set({ error: err instanceof Error ? err.message : String(err) }),
        );
      }
    },

    clearTrails() {
      streamSamplesByFlow.clear();
      set((state) => {
        let modules = createEmptyModuleSummaries();
        let edgeHistory: Record<string, FlowEdgeRecord> = {};
        let runStartedAt: number | null = null;
        for (const sig of Object.values(state.activeByFlowId)) {
          modules = applySignalToModules(modules, sig, true);
          edgeHistory = upsertEdgeHistory(edgeHistory, sig, true, 0);
          if (sig.ts && (runStartedAt === null || sig.ts < runStartedAt)) runStartedAt = sig.ts;
        }
        return {
          edgeHistory,
          recentFlows: Object.values(state.activeByFlowId),
          modules,
          contextBreakdown: {},
          metrics: computeDerivedMetrics(
            state.activeByFlowId,
            edgeHistory,
            modules,
            0,
            null,
            runStartedAt,
            null,
          ),
        };
      });
    },
  };
});

registerNodeScopeReset(() => {
  useFlowTapStore.getState().resetForNodeSwitch();
});
