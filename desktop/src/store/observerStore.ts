import { create } from "zustand";
import type { BackgroundJobSnapshot, SessionLogRecord } from "@/api/configTypes";
import type { ChatMessage, ChatSession, ServerEventEnvelope, SessionPermission } from "@/api/types";
import { registerNodeScopeReset } from "./nodeScopeReset";
import {
  extractObserverSessionId,
  hydrateHistoricalObserver,
  projectObserverEvent,
} from "./observerProjector";
import {
  createEmptyObserverSession,
  type ObserverEdgeId,
  type ObserverNodeId,
  type ObserverNodeStatus,
  type SessionObserverState,
} from "./observerTypes";

export { createEmptyObserverSession };
export type { ObserverEdgeId, ObserverNodeId, ObserverNodeStatus, SessionObserverState };

interface ObserverStore {
  bySession: Record<string, SessionObserverState>;
  ingestServerEvent: (env: ServerEventEnvelope) => void;
  hydrateHistorical: (
    sessionId: string,
    messages: ChatMessage[],
    logs: SessionLogRecord[],
    subagents: ChatSession[],
    jobs: BackgroundJobSnapshot[],
    permissionMode: SessionPermission,
  ) => void;
  resetAll: () => void;
}

const MAX_OBSERVER_SESSIONS = 32;

function putObserverBounded(
  map: Record<string, SessionObserverState>,
  sid: string,
  value: SessionObserverState,
): Record<string, SessionObserverState> {
  const next: Record<string, SessionObserverState> = {};
  const keys = Object.keys(map).filter((k) => k !== sid);
  const keepFrom = Math.max(0, keys.length - (MAX_OBSERVER_SESSIONS - 1));
  for (let i = keepFrom; i < keys.length; i += 1) {
    const k = keys[i];
    next[k] = map[k];
  }
  next[sid] = value;
  return next;
}

export const useObserverStore = create<ObserverStore>((set) => ({
  bySession: {},

  ingestServerEvent(env) {
    if (env.event.type === "heartbeat") return;
    const sid = extractObserverSessionId(env.event);
    if (!sid) return;
    set((state) => {
      const prev = state.bySession[sid] ?? createEmptyObserverSession();
      return {
        bySession: putObserverBounded(state.bySession, sid, projectObserverEvent(prev, env)),
      };
    });
  },

  hydrateHistorical(sessionId, messages, logs, subagents, jobs, permissionMode) {
    set((state) => ({
      bySession: putObserverBounded(
        state.bySession,
        sessionId,
        hydrateHistoricalObserver(
          state.bySession[sessionId],
          sessionId,
          messages,
          logs,
          subagents,
          jobs,
          permissionMode,
        ),
      ),
    }));
  },

  resetAll() {
    set({ bySession: {} });
  },
}));

registerNodeScopeReset(() => {
  useObserverStore.getState().resetAll();
});
