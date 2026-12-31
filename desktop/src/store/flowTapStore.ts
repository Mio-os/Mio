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
let pendingHead = 0;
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
  pendingHead = 0;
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
    if (pendingHead >= pendingSignals.length) {
      pendingSignals = [];
      pendingHead = 0;
      return;
    }
    const batch = pendingHead === 0 ? pendingSignals : pendingSignals.slice(pendingHead);
    pendingSignals = [];
    pendingHead = 0;
    const now = Date.now();
    let hasTerminal = false;

    set((state) => {
      const nextActive = { ...state.activeByFlowId };
      let nextEdges = state.edgeHistory;
      let nextRecent = state.recentFlows.slice();
      const streamRecentIdx = new Map<string, number>();
      for (let i = 0; i < nextRecent.length; i++) {
        if (nextRecent[i].phase === "stream") {
          streamRecentIdx.set(nextRecent[i].flowId, i);
        }
      }
      let nextModules = state.modules;
      let nextBreakdown = state.contextBreakdown;
      let toolCallCount = state.metrics.toolCallCount;
      let streamTokPerSec = state.metrics.streamTokPerSec;
      let runStartedAt = state.metrics.runStartedAt;
      let lastRunElapsedMs = state.metrics.lastRunElapsedMs;
      let serverTimeMs = state.serverTimeMs;
      let activeCount = Object.keys(nextActive).length;

      for (const sig of batch) {
        const terminal = isTerminalFlowPhase(sig.phase);
        if (terminal) hasTerminal = true;
        const ts = sig.ts || now;
        serverTimeMs = Math.max(serverTimeMs, ts);

        if (terminal) {
          if (sig.flowId in nextActive) {
            delete nextActive[sig.flowId];
            activeCount -= 1;
          }
          if (isToolExecutionSignal(sig)) toolCallCount += 1;
          if (runStartedAt !== null && activeCount === 0) {
            lastRunElapsedMs = Math.max(0, ts - runStartedAt);
          } else if (sig.from === "prompt" && sig.to === "llm" && sig.durationMs && sig.durationMs > 0) {
            lastRunElapsedMs = sig.durationMs;
          }
        } else {
          if (activeCount === 0) runStartedAt = ts;
          if (!(sig.flowId in nextActive)) activeCount += 1;
          nextActive[sig.flowId] = sig;
        }

        const speed = updateStreamSpeed(sig, now);
        if (speed !== null) streamTokPerSec = speed;

        const isCountedStep = sig.phase === "start" || terminal;
        nextModules = applySignalToModules(nextModules, sig, isCountedStep);
        nextEdges = upsertEdgeHistory(nextEdges, sig, isCountedStep, terminal ? now + FLOW_FLARE_MS : 0);
        nextBreakdown = applyContextBreakdown(nextBreakdown, sig);

        if (sig.phase === "stream") {
          const idx = streamRecentIdx.get(sig.flowId);
          if (idx !== undefined && idx < nextRecent.length) {
            nextRecent[idx] = sig;
          } else {
            nextRecent.unshift(sig);
            if (nextRecent.length > MAX_RECENT_FLOWS) nextRecent.length = MAX_RECENT_FLOWS;
            streamRecentIdx.clear();
            for (let i = 0; i < nextRecent.length; i++) {
              if (nextRecent[i].phase === "stream") streamRecentIdx.set(nextRecent[i].flowId, i);
            }
          }
        } else {
          const oldStreamIdx = streamRecentIdx.get(sig.flowId);
          if (oldStreamIdx !== undefined && oldStreamIdx < nextRecent.length) {
            nextRecent.splice(oldStreamIdx, 1);
          }
          nextRecent.unshift(sig);
          if (nextRecent.length > MAX_RECENT_FLOWS) nextRecent.length = MAX_RECENT_FLOWS;
          streamRecentIdx.clear();
          for (let i = 0; i < nextRecent.length; i++) {
            if (nextRecent[i].phase === "stream") streamRecentIdx.set(nextRecent[i].flowId, i);
          }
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
    pendingSignals.push(sig);
    // O(1) 队头推进替代每次 slice(1) 复制 2047 项；仅当废弃前缀达到上限时一次性压缩。
    if (pendingSignals.length - pendingHead > MAX_PENDING_FLOW_SIGNALS) {
      pendingHead = pendingSignals.length - MAX_PENDING_FLOW_SIGNALS;
      if (pendingHead >= MAX_PENDING_FLOW_SIGNALS) {
        pendingSignals = pendingSignals.slice(pendingHead);
        pendingHead = 0;
      }
    }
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
