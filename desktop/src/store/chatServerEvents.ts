import type { MioBackendClient } from "@/api/mioClient";
import { applyPartPatches } from "@/api/partPatch";
import { normalizeActiveGoal } from "@/api/sessionGoal";
import {
  INVALIDATE_DISPATCH,
  handleInteractionsEvent,
  makeClientId,
  reconcileOptimisticIfNeeded,
  resetChatServerEventState,
  syncEventEpoch,
  triggerWatchResync,
  type ChatSetState,
} from "./chatEventHelpers";
import {
  applyServerPendingQueue,
  reconcilePendingQueueOnTerminal,
} from "./chatPendingActions";
import { applySnapshotPatch } from "./chatSnapshotSync";
import type { ChatState } from "./chatStateTypes";
import {
  bumpLifecycleTick,
  bumpSessionDomain,
  clearPendingSessionError,
  clearSessionInteractions,
  clearSessionStreamingPatch,
  isReplyTerminated,
  isRunTerminated,
  markReplyTerminated,
  markRunTerminated,
  recordPendingSessionError,
} from "./chatStreamLifecycle";
import { useObserverStore } from "./observerStore";
import { usePageCacheStore } from "./pageCacheStore";
import type {
  ChatMessagePart,
  GenerationStats,
  LiveViewInfo,
  PendingMessageItem,
  ServerEventEnvelope,
  SessionPermissionState,
  TodoItemInfo,
  TokenUsage,
} from "@/api/types";

export { applySnapshotPatch, clearSessionInteractions, makeClientId, resetChatServerEventState };
export type { BannerErrorRetry, ChatState, LiveReplyOverlay } from "./chatStateTypes";

/** 统一 SSE 事件投影器：将服务端推送的运行态、流式分片、子代理审批、待办队列与失效信号投影回聊天 Store。 */
export function dispatchServerEvent(
  set: ChatSetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  env: ServerEventEnvelope,
  onHeartbeat: (ms: number) => void,
  getEpoch?: () => number,
) {
  const evEpoch = getEpoch?.() ?? 0;
  if (getEpoch !== undefined) {
    syncEventEpoch(evEpoch);
  }
  const isStale = () => getEpoch !== undefined && getEpoch() !== evEpoch;
  useObserverStore.getState().ingestServerEvent(env);
  const ev = env.event;
  switch (ev.type) {
    case "heartbeat": {
      const ms = typeof ev.serverTimeMs === "number" ? ev.serverTimeMs : env.timestampMs;
      onHeartbeat(ms);
      break;
    }
    case "display_started": {
      const sid = String(ev.sessionId);
      const evReplyId = ev.replyId ? String(ev.replyId) : null;
      if (evReplyId && isReplyTerminated(sid, evReplyId)) break;
      bumpLifecycleTick();
      bumpSessionDomain(sid, "liveState");
      clearPendingSessionError(sid);
      const replyId = evReplyId ?? makeClientId("live");
      set((s) => {
        const keepReplacing =
          s.liveReply?.sessionId === sid && s.liveReply.replyId === replyId
            ? s.liveReply.replacingMessageId
            : null;
        return {
          generatingSessions: { ...s.generatingSessions, [sid]: true },
          liveReply:
            s.activeSessionId === sid
              ? {
                  sessionId: sid,
                  replyId,
                  parts: [],
                  rev: 0,
                  startedAt: Date.now(),
                  replacingMessageId: keepReplacing,
                }
              : s.liveReply,
          ...(s.activeSessionId === sid ? { liveStats: null, bannerErrorRetry: null } : {}),
        };
      });
      break;
    }
    case "display_parts": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      const evReplyId = ev.replyId ? String(ev.replyId) : null;
      if (evReplyId && isReplyTerminated(sid, evReplyId)) break;
      bumpSessionDomain(sid, "liveState");
      const replyId = evReplyId ?? get().liveReply?.replyId ?? makeClientId("live");
      const parts = (ev.parts as ChatMessagePart[]) ?? [];
      set((s) => ({
        generatingSessions: { ...s.generatingSessions, [sid]: true },
        liveReply: {
          sessionId: sid,
          replyId,
          parts,
          rev: (s.liveReply?.rev ?? 0) + 1,
          startedAt: s.liveReply?.startedAt ?? Date.now(),
          replacingMessageId:
            s.liveReply?.sessionId === sid && s.liveReply.replyId === replyId
              ? s.liveReply.replacingMessageId
              : null,
        },
      }));
      break;
    }
    case "display_parts_delta": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      const evReplyId = ev.replyId ? String(ev.replyId) : null;
      if (evReplyId && isReplyTerminated(sid, evReplyId)) break;
      const replyId = evReplyId ?? get().liveReply?.replyId ?? makeClientId("live");
      const ops = (ev.ops as Parameters<typeof applyPartPatches>[1]) ?? [];
      const rev = typeof ev.rev === "number" ? ev.rev : 0;
      const baseRev = typeof ev.baseRev === "number" ? ev.baseRev : null;
      let applied = false;
      let needResync = false;
      set((s) => {
        const sameLive = s.liveReply && s.liveReply.sessionId === sid && s.liveReply.replyId === replyId;
        // 丢弃已应用过的重复帧，避免 watchSession 与 SSE 重叠回放导致文本双写
        if (sameLive && rev > 0 && rev <= s.liveReply!.rev) {
          return {};
        }
        // baseRev 断档（且非 reset 整帧）时触发 watchSession 快照自愈，不盲拼坏增量
        const localRev = sameLive ? s.liveReply!.rev : 0;
        if (baseRev !== null && baseRev > 0 && baseRev !== localRev && ops[0]?.type !== "reset") {
          needResync = true;
          return {};
        }
        applied = true;
        return {
          generatingSessions: { ...s.generatingSessions, [sid]: true },
          liveReply: {
            sessionId: sid,
            replyId,
            parts: applyPartPatches(sameLive ? s.liveReply!.parts : [], ops),
            rev,
            startedAt: s.liveReply?.startedAt ?? Date.now(),
            replacingMessageId: sameLive ? s.liveReply!.replacingMessageId : null,
          },
        };
      });
      if (applied) {
        bumpSessionDomain(sid, "liveState");
      }
      if (needResync) {
        triggerWatchResync(set, get, client, sid, isStale);
      }
      break;
    }
    case "display_stats": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      set({
        liveStats: {
          replyId: ev.replyId ? String(ev.replyId) : null,
          usage: (ev.usage as TokenUsage) ?? {},
          stats: (ev.stats as GenerationStats) ?? {},
        },
      });
      break;
    }
    case "display_ended": {
      const sid = String(ev.sessionId);
      const evReplyId = ev.replyId ? String(ev.replyId) : null;
      markReplyTerminated(sid, evReplyId);
      let cleared = false;
      set((s) => {
        if (evReplyId && s.liveReply?.sessionId === sid && s.liveReply.replyId !== evReplyId) {
          return {};
        }
        cleared = true;
        return clearSessionStreamingPatch(s, sid);
      });
      if (cleared) {
        bumpSessionDomain(sid, "liveState");
        bumpSessionDomain(sid, "interactions");
      }
      reconcileOptimisticIfNeeded(set, get, client, sid, isStale);
      reconcilePendingQueueOnTerminal(set, get, client, sid, isStale);
      break;
    }
    case "display_failed": {
      const sid = String(ev.sessionId);
      const evRunId = ev.runId ? String(ev.runId) : null;
      const msg = String(ev.message || "生成失败");
      markRunTerminated(sid, evRunId, null);
      bumpSessionDomain(sid, "liveState");
      bumpSessionDomain(sid, "interactions");
      if (get().activeSessionId !== sid) {
        recordPendingSessionError(sid, msg, evRunId);
      }
      set((s) => ({
        ...clearSessionStreamingPatch(s, sid),
        ...(s.activeSessionId === sid
          ? { bannerError: msg, bannerErrorRetry: { sessionId: sid, error: msg } }
          : {}),
      }));
      reconcileOptimisticIfNeeded(set, get, client, sid, isStale);
      reconcilePendingQueueOnTerminal(set, get, client, sid, isStale);
      break;
    }
    case "interactions": {
      handleInteractionsEvent(set, get, client, String(ev.sessionId), ev as Record<string, unknown>, isStale);
      break;
    }
    case "pending_queue": {
      const sid = String(ev.sessionId);
      const items = Array.isArray(ev.items) ? (ev.items as PendingMessageItem[]) : [];
      applyServerPendingQueue(set, get, sid, items);
      break;
    }
    case "todo_state": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      bumpSessionDomain(sid, "todos");
      const items = Array.isArray(ev.items) ? (ev.items as TodoItemInfo[]) : [];
      set({ todos: items });
      break;
    }
    case "terminal": {
      const sid = String(ev.sessionId);
      const evRunId = ev.runId ? String(ev.runId) : null;
      const evReplyId = ev.replyId ? String(ev.replyId) : null;
      const kind = String(ev.kind ?? "").toUpperCase();
      const termMsg = typeof ev.message === "string" && ev.message.trim() ? ev.message.trim() : null;
      markRunTerminated(sid, evRunId, evReplyId);
      bumpSessionDomain(sid, "liveState");
      bumpSessionDomain(sid, "interactions");
      if (kind === "FAILED" && termMsg && get().activeSessionId !== sid) {
        recordPendingSessionError(sid, termMsg, evRunId);
      }
      set((s) => {
        const isCurrent = s.activeSessionId === sid;
        if (kind === "FAILED") {
          return {
            ...clearSessionStreamingPatch(s, sid),
            ...(isCurrent && termMsg && !s.bannerError
              ? { bannerError: termMsg, bannerErrorRetry: { sessionId: sid, error: termMsg } }
              : {}),
          };
        }
        return {
          ...clearSessionStreamingPatch(s, sid),
          ...(isCurrent || s.bannerErrorRetry?.sessionId === sid
            ? { bannerErrorRetry: null }
            : {}),
        };
      });
      reconcileOptimisticIfNeeded(set, get, client, sid, isStale);
      reconcilePendingQueueOnTerminal(set, get, client, sid, isStale);
      break;
    }
    case "live_state": {
      const sid = String(ev.sessionId);
      const running = Boolean(ev.running);
      const liveView = ev.live as LiveViewInfo | null | undefined;
      if (
        running &&
        (isRunTerminated(sid, liveView?.runId) || isReplyTerminated(sid, liveView?.replyId))
      ) {
        break;
      }
      bumpLifecycleTick();
      bumpSessionDomain(sid, "liveState");
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        if (running) nextGen[sid] = true;
        else delete nextGen[sid];
        const isCurrent = s.activeSessionId === sid;
        return {
          generatingSessions: nextGen,
          liveReply: !running && s.liveReply?.sessionId === sid ? null : s.liveReply,
          ...(isCurrent
            ? {
                activeRunId: running ? (liveView?.runId ?? s.activeRunId) : null,
                liveView: running ? (liveView ?? s.liveView) : null,
                ...(!running ? { liveStats: null } : {}),
                ...(ev.goal !== undefined ? { activeGoal: normalizeActiveGoal(ev.goal) } : {}),
              }
            : {}),
        };
      });
      break;
    }
    case "permission_state": {
      const sid = String(ev.sessionId);
      const perm = ev.state as SessionPermissionState | undefined;
      if (get().activeSessionId === sid && perm?.mode) {
        bumpSessionDomain(sid, "permission");
        set({
          sessionPermission: perm.mode,
          permissionChallengeId: perm.challengeId ?? null,
        });
      }
      break;
    }
    case "invalidate": {
      const scope = String(ev.scope || "");
      const targetId = ev.id ? String(ev.id) : null;
      const pageCache = usePageCacheStore.getState();
      if (scope) pageCache.bumpScope(scope);
      INVALIDATE_DISPATCH[scope]?.({
        set,
        get,
        client,
        ev: ev as Record<string, unknown>,
        targetId,
        activeSid: get().activeSessionId,
        pageCache,
        isStale,
      });
      break;
    }
  }
}
