import { create } from "zustand";
import {
  FLOW_MODULE_IDS,
  isFlowModuleId,
  isTerminalFlowPhase,
  type FlowModuleId,
  type FlowSignal,
  type FlowSnapshot,
  type FlowStreamScope,
} from "@/api/flowTypes";
import type { MioBackendClient } from "@/api/mioClient";

export const FLOW_TRAIL_MS = 650;
const MAX_RECENT_FLOWS = 80;

export interface FlowTrailItem {
  key: string;
  signal: FlowSignal;
  endedAt: number;
  expiresAt: number;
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

function createEmptyModuleSummaries(): Record<FlowModuleId, FlowModuleSummary> {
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

function applySignalToSummaries(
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

function rebuildFromSnapshot(snapshot: FlowSnapshot): {
  activeByFlowId: Record<string, FlowSignal>;
  recentFlows: FlowSignal[];
  modules: Record<FlowModuleId, FlowModuleSummary>;
} {
  const activeByFlowId: Record<string, FlowSignal> = {};
  let modules = createEmptyModuleSummaries();

  const sortedRecent = [...snapshot.recentFlows].sort(
    (a, b) => (b.seq || b.ts) - (a.seq || a.ts),
  );
  // 按时间正序回放近期快照，让模块摘要与计数自然反映最新状态
  for (let i = sortedRecent.length - 1; i >= 0; i--) {
    modules = applySignalToSummaries(modules, sortedRecent[i], true);
  }
  for (const sig of snapshot.activeFlows) {
    if (!isTerminalFlowPhase(sig.phase)) {
      activeByFlowId[sig.flowId] = sig;
      modules = applySignalToSummaries(modules, sig, true);
    }
  }

  return {
    activeByFlowId,
    recentFlows: sortedRecent.slice(0, MAX_RECENT_FLOWS),
    modules,
  };
}

let activeUnsub: (() => void) | null = null;
let trailPruneTimer: number | null = null;

function clearTrailTimer() {
  if (trailPruneTimer !== null && typeof window !== "undefined") {
    window.clearTimeout(trailPruneTimer);
    trailPruneTimer = null;
  }
}

interface FlowTapState {
  scope: FlowStreamScope;
  connected: boolean;
  connecting: boolean;
  error: string | null;
  serverTimeMs: number;
  activeByFlowId: Record<string, FlowSignal>;
  trails: FlowTrailItem[];
  recentFlows: FlowSignal[];
  modules: Record<FlowModuleId, FlowModuleSummary>;

  setScope: (scope: FlowStreamScope) => void;
  connect: (client: MioBackendClient, sessionId: string | null, scope: FlowStreamScope) => void;
  disconnect: () => void;
  refreshSnapshot: (client: MioBackendClient, sessionId: string | null) => Promise<void>;
}

export const useFlowTapStore = create<FlowTapState>((set, get) => {
  function scheduleTrailPrune() {
    clearTrailTimer();
    const list = get().trails;
    if (list.length === 0 || typeof window === "undefined") return;
    const earliest = Math.min(...list.map((t) => t.expiresAt));
    const waitMs = Math.max(40, earliest - Date.now() + 20);
    trailPruneTimer = window.setTimeout(() => {
      trailPruneTimer = null;
      const now = Date.now();
      const kept = get().trails.filter((t) => t.expiresAt > now);
      set({ trails: kept });
      if (kept.length > 0) scheduleTrailPrune();
    }, waitMs);
  }

  function ingestSnapshot(snapshot: FlowSnapshot) {
    const built = rebuildFromSnapshot(snapshot);
    set({
      connected: true,
      connecting: false,
      error: null,
      serverTimeMs: snapshot.serverTimeMs,
      activeByFlowId: built.activeByFlowId,
      recentFlows: built.recentFlows,
      modules: built.modules,
    });
  }

  function ingestSignal(sig: FlowSignal) {
    const terminal = isTerminalFlowPhase(sig.phase);
    const now = Date.now();

    set((state) => {
      const nextActive = { ...state.activeByFlowId };
      let nextTrails = state.trails;

      if (terminal) {
        delete nextActive[sig.flowId];
        nextTrails = [
          ...state.trails.filter((t) => t.expiresAt > now),
          {
            key: `${sig.flowId}-${sig.seq}-${now}`,
            signal: sig,
            endedAt: now,
            expiresAt: now + FLOW_TRAIL_MS,
          },
        ].slice(-24);
      } else {
        nextActive[sig.flowId] = sig;
      }

      // 近期列表去重：同一条正在 stream 的流原地更新，不刷爆事件流；终态或新流置顶
      let nextRecent = state.recentFlows;
      if (sig.phase === "stream") {
        const idx = nextRecent.findIndex((r) => r.flowId === sig.flowId && r.phase === "stream");
        if (idx >= 0) {
          nextRecent = [...nextRecent];
          nextRecent[idx] = sig;
        } else {
          nextRecent = [sig, ...nextRecent].slice(0, MAX_RECENT_FLOWS);
        }
      } else {
        nextRecent = [sig, ...nextRecent.filter((r) => !(r.flowId === sig.flowId && r.phase === "stream"))].slice(
          0,
          MAX_RECENT_FLOWS,
        );
      }

      const isCountedStep = sig.phase === "start" || terminal;
      const nextModules = applySignalToSummaries(state.modules, sig, isCountedStep);

      return {
        connected: true,
        connecting: false,
        error: null,
        serverTimeMs: sig.ts || now,
        activeByFlowId: nextActive,
        trails: nextTrails,
        recentFlows: nextRecent,
        modules: nextModules,
      };
    });

    if (terminal) {
      scheduleTrailPrune();
    }
  }

  return {
    scope: "session",
    connected: false,
    connecting: false,
    error: null,
    serverTimeMs: 0,
    activeByFlowId: {},
    trails: [],
    recentFlows: [],
    modules: createEmptyModuleSummaries(),

    setScope(scope) {
      set({ scope });
    },

    connect(client, sessionId, scope) {
      activeUnsub?.();
      activeUnsub = null;
      clearTrailTimer();

      const targetSessionId = scope === "session" ? sessionId : null;
      set({
        scope,
        connecting: true,
        connected: false,
        error: null,
        activeByFlowId: {},
        trails: [],
      });

      activeUnsub = client.subscribeFlowStream(targetSessionId, {
        onSnapshot: ingestSnapshot,
        onSignal: ingestSignal,
        onHeartbeat: (ts) => set({ connected: true, connecting: false, serverTimeMs: ts }),
        onError: (err) => set({ connected: false, connecting: false, error: err.message }),
      });
    },

    disconnect() {
      activeUnsub?.();
      activeUnsub = null;
      clearTrailTimer();
      set({
        connected: false,
        connecting: false,
        activeByFlowId: {},
        trails: [],
      });
    },

    async refreshSnapshot(client, sessionId) {
      const targetSessionId = get().scope === "session" ? sessionId : null;
      const snap = await client.getFlowSnapshot(targetSessionId);
      if (snap) ingestSnapshot(snap);
    },
  };
});
