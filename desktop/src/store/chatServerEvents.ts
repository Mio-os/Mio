import type { MioBackendClient } from "@/api/mioClient";
import { applyPartPatches } from "@/api/partPatch";
import { useCreationStore } from "@/features/creation/creationStore";
import type { ChatState } from "./chatStateTypes";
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
  SessionGoalInfo,
  SessionPermissionState,
  SessionSnapshot,
  TodoItemInfo,
  TokenUsage,
  ToolApprovalInfo,
} from "@/api/types";

export type { ChatState, LiveReplyOverlay } from "./chatStateTypes";

export function makeClientId(prefix: string): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

function flattenBySession<T extends { id: string }>(
  activeSessionId: string | null,
  bySession: Record<string, T[]>,
): T[] {
  const seen = new Set<string>();
  const out: T[] = [];
  const pushList = (list?: T[]) => {
    if (!list) return;
    for (const item of list) {
      if (!seen.has(item.id)) {
        seen.add(item.id);
        out.push(item);
      }
    }
  };
  if (activeSessionId) pushList(bySession[activeSessionId]);
  for (const [sid, list] of Object.entries(bySession)) {
    if (sid !== activeSessionId) pushList(list);
  }
  return out;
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

export function applySnapshotPatch(
  prev: ChatState,
  sid: string,
  snap: SessionSnapshot,
): Partial<ChatState> {
  const nextGen = { ...prev.generatingSessions };
  if (snap.running) nextGen[sid] = true;
  else delete nextGen[sid];

  const isCurrent = prev.activeSessionId === sid;
  let nextLive = prev.liveReply;
  if (isCurrent) {
    if (snap.running && snap.liveReplyId) {
      const keepReplacing =
        prev.liveReply?.sessionId === sid && prev.liveReply.replyId === snap.liveReplyId
          ? prev.liveReply.replacingMessageId
          : null;
      nextLive = {
        sessionId: sid,
        replyId: snap.liveReplyId,
        parts: snap.liveReplyParts ?? prev.liveReply?.parts ?? [],
        rev: snap.liveReplyRev ?? prev.liveReply?.rev ?? 0,
        startedAt: prev.liveReply?.startedAt ?? Date.now(),
        replacingMessageId: keepReplacing,
      };
    } else if (!snap.running && prev.liveReply?.sessionId === sid) {
      nextLive = null;
    }
  }

  const normalizedApprovals = (Array.isArray(snap.approvals) ? snap.approvals : []).map((a) => ({
    ...a,
    sessionId: a.sessionId || sid,
  }));
  const normalizedQuestions = (Array.isArray(snap.questions) ? snap.questions : []).map((q) => ({
    ...q,
    sessionId: q.sessionId || sid,
  }));

  const nextApprovalsMap = isCurrent
    ? { ...prev.approvalsBySession, [sid]: normalizedApprovals }
    : prev.approvalsBySession;
  const nextQuestionsMap = isCurrent
    ? { ...prev.questionsBySession, [sid]: normalizedQuestions }
    : prev.questionsBySession;

  return {
    generatingSessions: nextGen,
    liveReply: nextLive,
    ...(isCurrent
      ? {
          activeRunId: snap.running ? (snap.live?.runId ?? prev.activeRunId) : null,
          liveView: snap.running ? (snap.live ?? prev.liveView) : null,
          activeGoal: snap.goal ?? null,
          todos: Array.isArray(snap.todos) ? snap.todos : [],
          pendingQueue: Array.isArray(snap.pending) ? snap.pending : [],
          approvalsBySession: nextApprovalsMap,
          questionsBySession: nextQuestionsMap,
          pendingApprovals: flattenBySession(sid, nextApprovalsMap),
          pendingQuestions: flattenBySession(sid, nextQuestionsMap),
          ...(!snap.running ? { liveStats: null } : {}),
        }
      : {}),
    ...(isCurrent && snap.permission
      ? {
          sessionPermission: snap.permission.mode,
          permissionChallengeId: snap.permission.challengeId ?? null,
        }
      : {}),
  };
}

type SetState = (
  partial: Partial<ChatState> | ((state: ChatState) => Partial<ChatState>),
) => void;

function clearSessionInteractions(state: ChatState, sid: string): Partial<ChatState> {
  if (!state.approvalsBySession[sid] && !state.questionsBySession[sid]) return {};
  const nextApprovals = { ...state.approvalsBySession };
  const nextQuestions = { ...state.questionsBySession };
  delete nextApprovals[sid];
  delete nextQuestions[sid];
  return {
    approvalsBySession: nextApprovals,
    questionsBySession: nextQuestions,
    pendingApprovals: flattenBySession(state.activeSessionId, nextApprovals),
    pendingQuestions: flattenBySession(state.activeSessionId, nextQuestions),
  };
}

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
      const replyId = ev.replyId ? String(ev.replyId) : makeClientId("live");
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
          ...(s.activeSessionId === sid ? { liveStats: null } : {}),
        };
      });
      break;
    }
    case "display_parts": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      const replyId =
        ev.replyId ? String(ev.replyId) : get().liveReply?.replyId ?? makeClientId("live");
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
      const replyId =
        ev.replyId ? String(ev.replyId) : get().liveReply?.replyId ?? makeClientId("live");
      const ops = (ev.ops as Parameters<typeof applyPartPatches>[1]) ?? [];
      const rev = typeof ev.rev === "number" ? ev.rev : 0;
      const baseRev = typeof ev.baseRev === "number" ? ev.baseRev : null;
      let needResync = false;
      set((s) => {
        const sameLive = s.liveReply && s.liveReply.sessionId === sid && s.liveReply.replyId === replyId;
        // 丢弃已应用过的重复帧，避免 watchSession 与 SSE 重叠回放导致文本双写
        if (sameLive && rev > 0 && rev <= s.liveReply!.rev) {
          return {};
        }
        // baseRev 断档（且非 reset 整帧）时触发 watchSession 快照自愈，不盲拼坏增量
        if (
          sameLive &&
          baseRev !== null &&
          baseRev > 0 &&
          baseRev !== s.liveReply!.rev &&
          ops[0]?.type !== "reset"
        ) {
          needResync = true;
          return {};
        }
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
      if (needResync && client) {
        client
          .watchSession(sid)
          .then((snap) => {
            if (!isStale() && get().activeSessionId === sid) {
              set((s) => applySnapshotPatch(s, sid, snap));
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
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[sid];
        const isCurrent = s.activeSessionId === sid;
        return {
          generatingSessions: nextGen,
          liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
          ...clearSessionInteractions(s, sid),
          ...(isCurrent ? { activeRunId: null, liveStats: null } : {}),
        };
      });
      reconcileOptimisticIfNeeded(set, get, client, sid, isStale);
      break;
    }
    case "display_failed": {
      const sid = String(ev.sessionId);
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[sid];
        const isCurrent = s.activeSessionId === sid;
        return {
          generatingSessions: nextGen,
          liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
          ...clearSessionInteractions(s, sid),
          ...(isCurrent ? { activeRunId: null, liveStats: null } : {}),
          bannerError: isCurrent ? String(ev.message || "生成失败") : s.bannerError,
        };
      });
      break;
    }
    case "interactions": {
      const sid = String(ev.sessionId);
      const state = get();
      if (!isTrackedInteractionSession(state, sid)) break;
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
      if (get().activeSessionId !== sid) break;
      const items = Array.isArray(ev.items) ? (ev.items as PendingMessageItem[]) : [];
      set({ pendingQueue: items });
      break;
    }
    case "todo_state": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      const items = Array.isArray(ev.items) ? (ev.items as TodoItemInfo[]) : [];
      set({ todos: items });
      break;
    }
    case "terminal": {
      const sid = String(ev.sessionId);
      const kind = String(ev.kind ?? "").toUpperCase();
      const termMsg = typeof ev.message === "string" && ev.message.trim() ? ev.message.trim() : null;
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[sid];
        const isCurrent = s.activeSessionId === sid;
        return {
          generatingSessions: nextGen,
          liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
          ...clearSessionInteractions(s, sid),
          ...(isCurrent
            ? {
                activeRunId: null,
                liveView: null,
                liveStats: null,
                ...(kind === "FAILED" && termMsg && !s.bannerError
                  ? { bannerError: termMsg }
                  : {}),
              }
            : {}),
        };
      });
      reconcileOptimisticIfNeeded(set, get, client, sid, isStale);
      break;
    }
    case "live_state": {
      const sid = String(ev.sessionId);
      const running = Boolean(ev.running);
      const liveView = ev.live as LiveViewInfo | null | undefined;
      const goalVal = ev.goal as SessionGoalInfo | null | undefined;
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
                ...(ev.goal !== undefined ? { activeGoal: goalVal ?? null } : {}),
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

      if (scope === "all" && client) {
        pageCache.markUsageStale();
        pageCache.markSessionLogsStale(null);
        useCreationStore.getState().invalidateProfiles();
        void get().hydrateFromClient(client).catch(() => {});
        break;
      }

      const activeSid = get().activeSessionId;
      if (scope === "messages" && activeSid && (!targetId || activeSid === targetId)) {
        pageCache.markUsageStale();
        pageCache.markSessionLogsStale(activeSid);
        const committed = ev.message as ChatMessage | null | undefined;
        if (committed && committed.id && targetId === activeSid) {
          set((s) => {
            const evReplyId = ev.replyId ? String(ev.replyId) : null;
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
            return {
              messages: merged.messages,
              versions: merged.versions,
              liveReply: shouldClearLiveReplyOnCommit(
                s.liveReply,
                committed.id,
                evReplyId,
                merged.siblingIds,
              )
                ? null
                : s.liveReply,
            };
          });
          if (committed.role !== "User") {
            reconcileOptimisticIfNeeded(set, get, client, activeSid, isStale);
          }
        } else if (client) {
          client
            .getTimeline(activeSid)
            .then((tl) => {
              if (!isStale() && get().activeSessionId === activeSid) {
                set({ messages: tl.messages, versions: tl.versions });
              }
            })
            .catch(() => {});
        }
      } else if (scope === "messages") {
        pageCache.markUsageStale();
        pageCache.markSessionLogsStale(targetId);
      } else if (scope === "sessions" && client) {
        pageCache.markUsageStale();
        pageCache.markSessionLogsStale(targetId ?? activeSid);
        set((s) => ({ backgroundRevision: s.backgroundRevision + 1 }));
        client
          .listSessions()
          .then((sessions) => {
            if (!isStale()) set({ sessions });
          })
          .catch(() => {});
        void get().refreshSubagents(client);
      } else if (scope === "background_jobs" || scope === "active_automations") {
        pageCache.markSessionLogsStale(activeSid);
        set((s) => ({ backgroundRevision: s.backgroundRevision + 1 }));
      } else if (scope === "providers" && client) {
        client
          .listProviders()
          .then((providers) => {
            if (!isStale()) set({ providers });
          })
          .catch(() => {});
      } else if (scope === "assistants" && client) {
        client
          .listAssistants()
          .then((assistants) => {
            if (!isStale()) set({ assistants });
          })
          .catch(() => {});
      } else if (scope === "models" && client) {
        useCreationStore.getState().invalidateProfiles();
        client
          .listModels()
          .then((models) => {
            if (!isStale()) set({ models });
          })
          .catch(() => {});
      } else if (scope === "config" && client) {
        client
          .getGlobalConfig()
          .then((globalConfig) => {
            if (!isStale()) set({ globalConfig });
          })
          .catch(() => {});
      } else if (
        (scope === "image_gen" || scope === "video_gen" || scope === "media") &&
        client
      ) {
        if (scope === "image_gen" || scope === "video_gen") {
          useCreationStore.getState().invalidateProfiles();
          void useCreationStore.getState().hydrate(client, true);
        } else {
          void useCreationStore.getState().refreshWorks(client);
        }
      } else if (scope === "workspace" && client) {
        client
          .listWorkspaces()
          .then((workspaces) => {
            if (isStale()) return;
            const cur = get().activeWorkspaceId;
            const nextActive =
              workspaces.some((w) => w.id === cur) ? cur : (workspaces[0]?.id ?? null);
            set({ workspaces, activeWorkspaceId: nextActive });
          })
          .catch(() => {});
      }
      break;
    }
  }
}
