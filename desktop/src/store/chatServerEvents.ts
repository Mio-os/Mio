import type { MioBackendClient } from "@/api/mioClient";
import { applyPartPatches } from "@/api/partPatch";
import { normalizeActiveGoal } from "@/api/sessionGoal";
import { useCreationStore } from "@/features/creation/creationStore";
import { filterSessionsByWorkspace } from "./chatModelHelpers";
import { pruneWorkspaceCaches } from "./chatSessionConfigActions";
import {
  applyServerPendingQueue,
  reconcilePendingQueueOnTerminal,
} from "./chatPendingActions";
import { applySnapshotPatch } from "./chatSnapshotSync";
import type { ChatState } from "./chatStateTypes";
import {
  bumpLifecycleTick,
  bumpSessionDomain,
  captureSessionDomainVersions,
  clearPendingSessionError,
  clearSessionInteractions,
  clearSessionStreamingPatch,
  flattenBySession,
  getLifecycleTick,
  isReplyTerminated,
  isRunTerminated,
  markReplyTerminated,
  markRunTerminated,
  recordPendingSessionError,
} from "./chatStreamLifecycle";
import {
  mergeCommittedMessage,
  reconcileServerTimeline,
  shouldClearLiveReplyOnCommit,
} from "./chatTimelineMerge";
import { useObserverStore } from "./observerStore";
import { usePageCacheStore } from "./pageCacheStore";
import type {
  ChatMessage,
  ChatMessagePart,
  GenerationStats,
  LiveViewInfo,
  PendingMessageItem,
  PendingQuestionInfo,
  ServerEventEnvelope,
  SessionPermissionState,
  TodoItemInfo,
  TokenUsage,
  ToolApprovalInfo,
} from "@/api/types";

export { applySnapshotPatch, clearSessionInteractions };
export type { BannerErrorRetry, ChatState, LiveReplyOverlay } from "./chatStateTypes";

export function makeClientId(prefix: string): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function isTrackedInteractionSession(state: ChatState, sid: string): boolean {
  if (!state.activeSessionId) return false;
  if (sid === state.activeSessionId) return true;
  if (state.activeSubagents.some((sub) => sub.id === sid)) return true;
  if (state.sessions.some((s) => s.id === sid && s.parentSessionId === state.activeSessionId)) {
    return true;
  }
  // 容错竞态：子代理刚拉起、listSubagentSessions 尚未返回时，非主会话的审批仍放行到主会话弹窗
  const isOtherMain = state.sessions.some((s) => s.id === sid && s.id !== state.activeSessionId);
  if (!isOtherMain && state.generatingSessions[state.activeSessionId]) {
    return true;
  }
  return false;
}

type SetState = (
  partial: Partial<ChatState> | ((state: ChatState) => Partial<ChatState>),
) => void;

let timelineFetchSeq = 0;

interface InvalidateDispatchContext {
  set: SetState;
  get: () => ChatState;
  client: MioBackendClient | null;
  ev: Record<string, unknown>;
  targetId: string | null;
  activeSid: string | null;
  pageCache: ReturnType<typeof usePageCacheStore.getState>;
  isStale: () => boolean;
}

type InvalidateHandler = (ctx: InvalidateDispatchContext) => void;

const handleBackgroundRefresh: InvalidateHandler = ({ set, activeSid, pageCache }) => {
  pageCache.markSessionLogsStale(activeSid);
  set((s) => ({ backgroundRevision: s.backgroundRevision + 1 }));
};

const handleCreationProfileInvalidate: InvalidateHandler = ({ client }) => {
  if (!client) return;
  useCreationStore.getState().invalidateProfiles();
  void useCreationStore.getState().hydrate(client, true);
};

function refreshClientField<K extends keyof ChatState>(
  ctx: InvalidateDispatchContext,
  loader: (client: MioBackendClient) => Promise<ChatState[K]>,
  field: K,
) {
  if (!ctx.client) return;
  loader(ctx.client)
    .then((value) => {
      if (!ctx.isStale()) ctx.set({ [field]: value } as Partial<ChatState>);
    })
    .catch(() => {});
}

const INVALIDATE_DISPATCH: Record<string, InvalidateHandler> = {
  all: ({ get, client, pageCache }) => {
    if (!client) return;
    pageCache.markUsageStale();
    pageCache.markSessionLogsStale(null);
    useCreationStore.getState().invalidateProfiles();
    void get().hydrateFromClient(client).catch(() => {});
  },
  messages: ({ set, get, client, ev, targetId, activeSid, pageCache, isStale }) => {
    pageCache.markUsageStale();
    if (!activeSid || (targetId && activeSid !== targetId)) {
      pageCache.markSessionLogsStale(targetId);
      return;
    }
    pageCache.markSessionLogsStale(activeSid);
    const committed = ev.message as ChatMessage | null | undefined;
    if (committed && committed.id && targetId === activeSid) {
      timelineFetchSeq += 1;
      let clearedLive = false;
      const evReplyId = ev.replyId ? String(ev.replyId) : null;
      set((s) => {
        const evVersions = Array.isArray(ev.versions) ? (ev.versions as string[]) : null;
        const replacingId =
          s.liveReply &&
          (s.liveReply.replyId === evReplyId || s.liveReply.replyId === committed.id)
            ? s.liveReply.replacingMessageId
            : null;
        const merged = mergeCommittedMessage(
          s.messages,
          s.versions,
          committed,
          evReplyId,
          evVersions,
          replacingId,
        );
        clearedLive = shouldClearLiveReplyOnCommit(
          s.liveReply,
          committed.id,
          evReplyId,
          merged.siblingIds,
        );
        return {
          messages: merged.messages,
          versions: merged.versions,
          liveReply: clearedLive ? null : s.liveReply,
        };
      });
      if (clearedLive) {
        markReplyTerminated(activeSid, evReplyId ?? committed.id);
        bumpSessionDomain(activeSid, "liveState");
      }
      if (committed.role !== "User") {
        reconcileOptimisticIfNeeded(set, get, client, activeSid, isStale);
      }
    } else if (client) {
      const fetchSeq = ++timelineFetchSeq;
      client
        .getTimeline(activeSid)
        .then((tl) => {
          if (!isStale() && get().activeSessionId === activeSid && timelineFetchSeq === fetchSeq) {
            set({ messages: tl.messages, versions: tl.versions });
          }
        })
        .catch(() => {});
    }
  },
  sessions: (ctx) => {
    if (!ctx.client) return;
    ctx.pageCache.markUsageStale();
    ctx.pageCache.markSessionLogsStale(ctx.targetId ?? ctx.activeSid);
    ctx.set((s) => ({ backgroundRevision: s.backgroundRevision + 1 }));
    refreshClientField(ctx, (c) => c.listSessions(), "sessions");
    void ctx.get().refreshSubagents(ctx.client);
  },
  background_jobs: handleBackgroundRefresh,
  active_automations: handleBackgroundRefresh,
  providers: (ctx) => refreshClientField(ctx, (c) => c.listProviders(), "providers"),
  assistants: (ctx) => refreshClientField(ctx, (c) => c.listAssistants(), "assistants"),
  models: (ctx) => {
    if (!ctx.client) return;
    useCreationStore.getState().invalidateProfiles();
    refreshClientField(ctx, (c) => c.listModels(), "models");
  },
  config: (ctx) => {
    refreshClientField(ctx, (c) => c.getGlobalConfig(), "globalConfig");
    const wsId = ctx.get().activeWorkspaceId;
    if (ctx.client && wsId && typeof ctx.client.getWorkspaceConfig === "function") {
      ctx.client
        .getWorkspaceConfig(wsId)
        .then((cfg) => {
          if (!ctx.isStale()) {
            ctx.set((s) => ({ workspaceConfigs: { ...s.workspaceConfigs, [wsId]: cfg } }));
          }
        })
        .catch(() => {});
    }
  },
  image_gen: handleCreationProfileInvalidate,
  video_gen: handleCreationProfileInvalidate,
  media: ({ client }) => {
    if (client) void useCreationStore.getState().refreshWorks(client);
  },
  workspace: ({ set, get, client, isStale, targetId }) => {
    if (!client) return;
    client
      .listWorkspaces()
      .then((workspaces) => {
        if (isStale()) return;
        const cur = get().activeWorkspaceId;
        const keepIds = new Set(workspaces.map((w) => w.id));
        const nextActive = keepIds.has(cur ?? "") ? cur : (workspaces[0]?.id ?? null);
        set((s) => ({
          workspaces,
          activeWorkspaceId: nextActive,
          ...pruneWorkspaceCaches(s, keepIds),
        }));
        if (nextActive !== cur && typeof get().selectSession === "function") {
          const scoped = filterSessionsByWorkspace(get().sessions ?? [], workspaces, nextActive);
          void get().selectSession(client, scoped[0]?.id ?? null);
        }
        const wsToRefresh = targetId && keepIds.has(targetId) ? targetId : nextActive;
        if (wsToRefresh && typeof client.getWorkspaceConfig === "function") {
          client
            .getWorkspaceConfig(wsToRefresh)
            .then((cfg) => {
              if (!isStale()) {
                set((s) => ({ workspaceConfigs: { ...s.workspaceConfigs, [wsToRefresh]: cfg } }));
              }
            })
            .catch(() => {});
        }
      })
      .catch(() => {});
  },
};

function reconcileOptimisticIfNeeded(
  set: SetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  sid: string,
  isStale: () => boolean,
) {
  if (!client || get().activeSessionId !== sid) return;
  if (!get().messages.some((m) => m.id.startsWith("optimistic-"))) return;
  client
    .getTimeline(sid)
    .then((tl) => {
      if (isStale() || get().activeSessionId !== sid) return;
      set((s) => {
        const rec = reconcileServerTimeline(s.messages, s.versions, tl.messages, tl.versions);
        return rec.reconciled ? { messages: rec.messages, versions: rec.versions } : {};
      });
    })
    .catch(() => {});
}

/** 统一 SSE 事件投影器：将服务端推送的运行态、流式分片、子代理审批、待办队列与失效信号投影回聊天 Store。 */
export function dispatchServerEvent(
  set: SetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  env: ServerEventEnvelope,
  onHeartbeat: (ms: number) => void,
  getEpoch?: () => number,
) {
  const evEpoch = getEpoch?.() ?? 0;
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
      if (needResync && client) {
        const snapStartTick = getLifecycleTick();
        const domainVersions = captureSessionDomainVersions(sid);
        client
          .watchSession(sid)
          .then((snap) => {
            if (!isStale() && get().activeSessionId === sid) {
              set((s) =>
                applySnapshotPatch(s, sid, snap, {
                  startedAtTick: snapStartTick,
                  domainVersions,
                }),
              );
            }
          })
          .catch(() => {});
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
      const sid = String(ev.sessionId);
      const state = get();
      if (!isTrackedInteractionSession(state, sid)) break;
      bumpSessionDomain(sid, "interactions");
      const approvals = (Array.isArray(ev.approvals) ? (ev.approvals as ToolApprovalInfo[]) : []).map(
        (a) => ({ ...a, sessionId: a.sessionId || sid }),
      );
      const questions = (
        Array.isArray(ev.questions) ? (ev.questions as PendingQuestionInfo[]) : []
      ).map((q) => ({ ...q, sessionId: q.sessionId || sid }));
      set((s) => {
        const nextApprovals = { ...s.approvalsBySession, [sid]: approvals };
        const nextQuestions = { ...s.questionsBySession, [sid]: questions };
        if (approvals.length === 0) delete nextApprovals[sid];
        if (questions.length === 0) delete nextQuestions[sid];
        return {
          approvalsBySession: nextApprovals,
          questionsBySession: nextQuestions,
          pendingApprovals: flattenBySession(s.activeSessionId, nextApprovals),
          pendingQuestions: flattenBySession(s.activeSessionId, nextQuestions),
        };
      });
      if (sid !== state.activeSessionId && client && !state.activeSubagents.some((x) => x.id === sid)) {
        void state.refreshSubagents(client);
      }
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
