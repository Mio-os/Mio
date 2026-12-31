import type { MioBackendClient } from "@/api/mioClient";
import { useCreationStore } from "@/features/creation/creationStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { filterSessionsByWorkspace } from "./chatModelHelpers";
import { pruneWorkspaceCaches } from "./chatSessionConfigActions";
import { applySnapshotPatch } from "./chatSnapshotSync";
import type { ChatState } from "./chatStateTypes";
import {
  bumpSessionDomain,
  captureSessionDomainVersions,
  flattenBySession,
  getLifecycleTick,
  isRunOrReplyTerminated,
  markReplyTerminated,
} from "./chatStreamLifecycle";
import {
  bumpTimelineFetchSeq,
  getTimelineFetchSeq,
  markFullTimelineApplied,
} from "./chatSyncGuards";
import {
  mergeCommittedMessage,
  reconcileServerTimeline,
  shouldClearLiveReplyOnCommit,
} from "./chatTimelineMerge";
import { usePageCacheStore } from "./pageCacheStore";
import type {
  ChatMessage,
  PendingQuestionInfo,
  ToolApprovalInfo,
} from "@/api/types";

export type ChatSetState = (
  partial: Partial<ChatState> | ((state: ChatState) => Partial<ChatState>),
) => void;

export interface InvalidateDispatchContext {
  set: ChatSetState;
  get: () => ChatState;
  client: MioBackendClient | null;
  ev: Record<string, unknown>;
  targetId: string | null;
  activeSid: string | null;
  pageCache: ReturnType<typeof usePageCacheStore.getState>;
  isStale: () => boolean;
}

type InvalidateHandler = (ctx: InvalidateDispatchContext) => void;

interface PendingInteractionVerify {
  approvals: ToolApprovalInfo[];
  questions: PendingQuestionInfo[];
  expectedActiveSid: string;
  startTick: number;
}

const inFlightWatchResyncs = new Set<string>();
const pendingInteractionVerifies = new Map<string, PendingInteractionVerify>();
let syncedEventEpoch: number | null = null;

export function syncEventEpoch(epoch: number): void {
  if (syncedEventEpoch !== null && syncedEventEpoch !== epoch) {
    inFlightWatchResyncs.clear();
    pendingInteractionVerifies.clear();
  }
  syncedEventEpoch = epoch;
}

export function resetChatServerEventState(): void {
  inFlightWatchResyncs.clear();
  pendingInteractionVerifies.clear();
  syncedEventEpoch = null;
}

export function makeClientId(prefix: string): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

/** 严格判定交互审批/问答归属：仅放行当前活跃会话或已核验的子代理，绝不盲接未知后台/自动化会话。 */
export function isTrackedInteractionSession(state: ChatState, sid: string): boolean {
  if (!state.activeSessionId) return false;
  if (sid === state.activeSessionId) return true;
  if (state.activeSubagents.some((sub) => sub.id === sid)) return true;
  if (state.sessions.some((s) => s.id === sid && s.parentSessionId === state.activeSessionId)) {
    return true;
  }
  return false;
}

function applyTrackedInteractions(
  set: ChatSetState,
  sid: string,
  approvals: ToolApprovalInfo[],
  questions: PendingQuestionInfo[],
): void {
  bumpSessionDomain(sid, "interactions");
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
}

export function handleInteractionsEvent(
  set: ChatSetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  sid: string,
  ev: Record<string, unknown>,
  isStale: () => boolean,
): void {
  const state = get();
  const approvals = (Array.isArray(ev.approvals) ? (ev.approvals as ToolApprovalInfo[]) : []).map(
    (a) => ({ ...a, sessionId: a.sessionId || sid }),
  );
  const questions = (
    Array.isArray(ev.questions) ? (ev.questions as PendingQuestionInfo[]) : []
  ).map((q) => ({ ...q, sessionId: q.sessionId || sid }));

  if (isTrackedInteractionSession(state, sid)) {
    pendingInteractionVerifies.delete(sid);
    applyTrackedInteractions(set, sid, approvals, questions);
    if (
      sid !== state.activeSessionId &&
      client &&
      !state.activeSubagents.some((x) => x.id === sid) &&
      typeof state.refreshSubagents === "function"
    ) {
      void state.refreshSubagents(client);
    }
    return;
  }

  const activeSid = state.activeSessionId;
  if (!activeSid || !client) return;
  const isOtherMain = state.sessions.some((s) => s.id === sid && s.id !== activeSid);
  if (isOtherMain || !state.generatingSessions[activeSid]) return;

  const existingPending = pendingInteractionVerifies.get(sid);
  if (!existingPending && approvals.length === 0 && questions.length === 0) return;

  pendingInteractionVerifies.set(sid, {
    approvals,
    questions,
    expectedActiveSid: activeSid,
    startTick: getLifecycleTick(),
  });
  if (existingPending) return;

  const parentSid = state.viewedSubagent?.parentSessionId ?? activeSid;
  const verifyPromise =
    typeof state.refreshSubagents === "function"
      ? state.refreshSubagents(client, parentSid)
      : typeof client.listSubagentSessions === "function"
        ? client.listSubagentSessions(parentSid).then((subs) => {
            if (isStale()) return;
            const cur = get();
            if ((cur.viewedSubagent?.parentSessionId ?? cur.activeSessionId) === parentSid) {
              set({ activeSubagents: subs });
            }
          })
        : null;

  if (!verifyPromise) {
    pendingInteractionVerifies.delete(sid);
    return;
  }

  verifyPromise
    .then(() => {
      if (isStale()) return;
      const latest = pendingInteractionVerifies.get(sid);
      pendingInteractionVerifies.delete(sid);
      if (!latest) return;
      const cur = get();
      if (cur.activeSessionId !== latest.expectedActiveSid) return;
      if (!isTrackedInteractionSession(cur, sid)) return;
      if (isRunOrReplyTerminated(sid, null, null, latest.startTick)) return;
      applyTrackedInteractions(set, sid, latest.approvals, latest.questions);
    })
    .catch((err) => {
      if (!isStale()) {
        pendingInteractionVerifies.delete(sid);
        console.warn(`[chatServerEvents] verify subagent interactions failed (${sid}):`, err);
      }
    });
}

/** 按会话去重在途 `watchSession` 快照自愈请求，杜绝 baseRev 断档引发 20-60 req/s HTTP 风暴。 */
export function triggerWatchResync(
  set: ChatSetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  sid: string,
  isStale: () => boolean,
): void {
  if (!client || inFlightWatchResyncs.has(sid)) return;
  inFlightWatchResyncs.add(sid);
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
    .catch((err) => {
      if (!isStale()) {
        console.warn(`[chatServerEvents] watchSession resync failed (${sid}):`, err);
      }
    })
    .finally(() => {
      if (!isStale()) {
        inFlightWatchResyncs.delete(sid);
      }
    });
}

export function reconcileOptimisticIfNeeded(
  set: ChatSetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  sid: string,
  isStale: () => boolean,
): void {
  if (!client || get().activeSessionId !== sid) return;
  if (!get().messages.some((m) => m.id.startsWith("optimistic-"))) return;
  const fetchSeq = bumpTimelineFetchSeq();
  client
    .getTimeline(sid)
    .then((tl) => {
      if (isStale() || get().activeSessionId !== sid || getTimelineFetchSeq() !== fetchSeq) return;
      let didReconcile = false;
      set((s) => {
        if (!s.messages.some((m) => m.id.startsWith("optimistic-"))) return {};
        const rec = reconcileServerTimeline(s.messages, s.versions, tl.messages, tl.versions);
        if (!rec.reconciled) return {};
        didReconcile = true;
        return { messages: rec.messages, versions: rec.versions };
      });
      if (didReconcile) {
        markFullTimelineApplied(fetchSeq);
      }
    })
    .catch((err) => {
      if (!isStale()) {
        console.warn(`[chatServerEvents] reconcileOptimistic failed (${sid}):`, err);
      }
    });
}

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
    .catch((err) => {
      if (!ctx.isStale()) {
        console.warn(`[chatServerEvents] refresh ${String(field)} failed:`, err);
      }
    });
}

export const INVALIDATE_DISPATCH: Record<string, InvalidateHandler> = {
  all: ({ get, client, pageCache, isStale }) => {
    if (!client) return;
    pageCache.markUsageStale();
    pageCache.markSessionLogsStale(null);
    useCreationStore.getState().invalidateProfiles();
    void usePreferencesStore.getState().syncNodeBackground(client, undefined, { fromSse: true });
    void get()
      .hydrateFromClient(client)
      .catch((err) => {
        if (!isStale()) console.warn("[chatServerEvents] hydrateFromClient on invalidate(all) failed:", err);
      });
  },
  messages: ({ set, get, client, ev, targetId, activeSid, pageCache, isStale }) => {
    pageCache.markUsageStale();
    if (!activeSid || (targetId && activeSid !== targetId)) {
      pageCache.markSessionLogsStale(targetId);
      return;
    }
    pageCache.markSessionLogsStale(activeSid);
    const committed = ev.message as ChatMessage | null | undefined;
    const isSummaryCommit = Boolean(
      committed && Array.isArray(committed.parts) && committed.parts.some((p) => p.type === "summary"),
    );
    if (committed && committed.id && targetId === activeSid && (!isSummaryCommit || !client)) {
      bumpTimelineFetchSeq();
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
          committed.finishedAt,
          committed.role,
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
      const fetchSeq = bumpTimelineFetchSeq();
      client
        .getTimeline(activeSid)
        .then((tl) => {
          if (!isStale() && get().activeSessionId === activeSid && getTimelineFetchSeq() === fetchSeq) {
            let didReconcile = false;
            set((s) => {
              const rec = reconcileServerTimeline(s.messages, s.versions, tl.messages, tl.versions);
              if (!rec.reconciled) return {};
              didReconcile = true;
              return { messages: rec.messages, versions: rec.versions };
            });
            if (didReconcile) {
              markFullTimelineApplied(fetchSeq);
            }
          }
        })
        .catch((err) => {
          if (!isStale()) {
            console.warn(`[chatServerEvents] getTimeline failed (${activeSid}):`, err);
          }
        });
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
  presets: (ctx) =>
    refreshClientField(
      ctx,
      (c) => (typeof c.listPresets === "function" ? c.listPresets() : Promise.resolve([])),
      "presets",
    ),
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
          if (ctx.isStale()) return;
          ctx.set((s) =>
            s.workspaces.length === 0 || s.workspaces.some((w) => w.id === wsId)
              ? { workspaceConfigs: { ...s.workspaceConfigs, [wsId]: cfg } }
              : {},
          );
        })
        .catch((err) => {
          if (!ctx.isStale()) {
            console.warn(`[chatServerEvents] getWorkspaceConfig failed (${wsId}):`, err);
          }
        });
    }
  },
  image_gen: handleCreationProfileInvalidate,
  video_gen: handleCreationProfileInvalidate,
  media: ({ client }) => {
    if (client) void useCreationStore.getState().refreshWorks(client);
  },
  node_background: ({ client }) => {
    if (client) void usePreferencesStore.getState().syncNodeBackground(client, undefined, { fromSse: true });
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
              if (isStale()) return;
              set((s) =>
                s.workspaces.some((w) => w.id === wsToRefresh)
                  ? { workspaceConfigs: { ...s.workspaceConfigs, [wsToRefresh]: cfg } }
                  : {},
              );
            })
            .catch((err) => {
              if (!isStale()) {
                console.warn(`[chatServerEvents] getWorkspaceConfig failed (${wsToRefresh}):`, err);
              }
            });
        }
      })
      .catch((err) => {
        if (!isStale()) {
          console.warn("[chatServerEvents] listWorkspaces failed:", err);
        }
      });
  },
};
