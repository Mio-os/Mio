import type { MioBackendClient } from "@/api/mioClient";
import { applyPartPatches } from "@/api/partPatch";
import { useCreationStore } from "@/features/creation/creationStore";
import { useObserverStore } from "./observerStore";
import type {
  Assistant,
  ChatMessage,
  ChatMessagePart,
  ChatSession,
  CompressResponse,
  GenerationStats,
  LiveDisplayStats,
  LiveViewInfo,
  ModelInfo,
  PendingMessageItem,
  PendingQuestionInfo,
  Provider,
  ServerEventEnvelope,
  SessionConfig,
  SessionGoalInfo,
  SessionPermission,
  SessionPermissionState,
  SessionSnapshot,
  TodoItemInfo,
  TokenUsage,
  ToolApprovalInfo,
  Workspace,
} from "@/api/types";

export interface LiveReplyOverlay {
  sessionId: string;
  replyId: string;
  parts: ChatMessagePart[];
  rev: number;
  startedAt: number;
}

export interface ChatState {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  assistants: Assistant[];
  providers: Provider[];
  models: ModelInfo[];
  sessions: ChatSession[];
  activeSubagents: ChatSession[];
  viewedSubagent: ChatSession | null;
  globalConfig: SessionConfig | null;

  activeSessionId: string | null;
  activeRunId: string | null;
  selectedModelId: string;
  sessionPermission: SessionPermission;
  permissionChallengeId: string | null;

  messages: ChatMessage[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  liveView: LiveViewInfo | null;
  liveStats: LiveDisplayStats | null;
  activeGoal: SessionGoalInfo | null;
  todos: TodoItemInfo[];
  pendingQueue: PendingMessageItem[];
  approvalsBySession: Record<string, ToolApprovalInfo[]>;
  questionsBySession: Record<string, PendingQuestionInfo[]>;
  pendingApprovals: ToolApprovalInfo[];
  pendingQuestions: PendingQuestionInfo[];
  generatingSessions: Record<string, boolean>;
  backgroundRevision: number;
  loadingTimeline: boolean;
  bannerError: string | null;

  sidebarOpen: boolean;
  inspectorOpen: boolean;

  resetForNodeSwitch: () => void;
  setSidebarOpen: (open: boolean) => void;
  setInspectorOpen: (open: boolean) => void;
  clearError: () => void;

  hydrateFromClient: (client: MioBackendClient) => Promise<void>;
  selectModel: (client: MioBackendClient | null, modelId: string) => Promise<void>;
  selectThinkingLevel: (client: MioBackendClient | null, index: number) => Promise<void>;
  selectPermission: (client: MioBackendClient | null, mode: SessionPermission) => Promise<void>;
  confirmPermission: (client: MioBackendClient | null) => Promise<void>;
  cancelPermission: (client: MioBackendClient | null) => Promise<void>;
  updateSessionConfig: (
    client: MioBackendClient | null,
    patch: Partial<SessionConfig>,
  ) => Promise<SessionConfig | null>;
  resetSessionConfig: (client: MioBackendClient | null) => Promise<SessionConfig | null>;
  setSessionAssistant: (client: MioBackendClient | null, assistantId: string) => Promise<void>;
  compressSession: (client: MioBackendClient | null) => Promise<CompressResponse | null>;
  selectWorkspace: (client: MioBackendClient | null, workspaceId: string) => Promise<void>;
  createWorkspace: (client: MioBackendClient | null, name: string, path: string) => Promise<string | null>;
  renameWorkspace: (
    client: MioBackendClient | null,
    workspaceId: string,
    name: string,
  ) => Promise<void>;
  updateWorkspaceAvatar: (
    client: MioBackendClient | null,
    workspaceId: string,
    avatar: string | null,
  ) => Promise<void>;
  deleteWorkspace: (client: MioBackendClient | null, workspaceId: string) => Promise<void>;
  selectSession: (
    client: MioBackendClient | null,
    sessionId: string | null,
    subagentMeta?: ChatSession | null,
  ) => Promise<void>;
  refreshSubagents: (
    client: MioBackendClient | null,
    parentSessionId?: string | null,
  ) => Promise<void>;
  startNewChat: () => void;
  sendMessage: (
    client: MioBackendClient | null,
    text: string,
    extraParts?: ChatMessagePart[],
  ) => Promise<void>;
  enqueueMessage: (
    client: MioBackendClient | null,
    parts: ChatMessagePart[],
  ) => Promise<boolean>;
  stopAndSendPending: (client: MioBackendClient | null, pendingId: string) => Promise<void>;
  promotePending: (client: MioBackendClient | null, pendingId: string) => Promise<void>;
  deletePending: (client: MioBackendClient | null, pendingId: string) => Promise<void>;
  stopCurrent: (client: MioBackendClient | null) => Promise<void>;
  branchSession: (
    client: MioBackendClient | null,
    sessionId?: string | null,
  ) => Promise<string | null>;
  editMessage: (
    client: MioBackendClient | null,
    messageId: string,
    text: string,
  ) => Promise<boolean>;
  resetAfterMessage: (client: MioBackendClient | null, messageId: string) => Promise<void>;
  unfoldSummary: (client: MioBackendClient | null, summaryId: string) => Promise<void>;
  regenerateMessage: (client: MioBackendClient | null, messageId: string) => Promise<void>;
  deleteMessage: (client: MioBackendClient | null, messageId: string) => Promise<void>;
  selectVersion: (client: MioBackendClient | null, versionId: string) => Promise<void>;
  resolveApproval: (
    client: MioBackendClient | null,
    requestId: string,
    allow: boolean,
    rememberPattern?: string | null,
  ) => Promise<void>;
  answerQuestion: (
    client: MioBackendClient | null,
    questionId: string,
    answer: string,
  ) => Promise<void>;
  renameSession: (client: MioBackendClient | null, sessionId: string, title: string) => Promise<void>;
  togglePinSession: (client: MioBackendClient | null, sessionId: string, pinned: boolean) => Promise<void>;
  deleteSession: (client: MioBackendClient | null, sessionId: string) => Promise<void>;
  batchPinSessions: (client: MioBackendClient | null, ids: string[], pinned: boolean) => Promise<void>;
  batchDeleteSessions: (client: MioBackendClient | null, ids: string[]) => Promise<void>;
  handleServerEvent: (
    client: MioBackendClient | null,
    env: ServerEventEnvelope,
    onHeartbeat: (ms: number) => void,
  ) => void;
}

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
      nextLive = {
        sessionId: sid,
        replyId: snap.liveReplyId,
        parts: snap.liveReplyParts ?? prev.liveReply?.parts ?? [],
        rev: snap.liveReplyRev ?? prev.liveReply?.rev ?? 0,
        startedAt: prev.liveReply?.startedAt ?? Date.now(),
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

/** 统一 SSE 事件投影器：将服务端推送的运行态、流式分片、子代理审批、待办队列与失效信号投影回聊天 Store。 */
export function dispatchServerEvent(
  set: SetState,
  get: () => ChatState,
  client: MioBackendClient | null,
  env: ServerEventEnvelope,
  onHeartbeat: (ms: number) => void,
) {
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
      set((s) => ({
        generatingSessions: { ...s.generatingSessions, [sid]: true },
        liveReply:
          s.activeSessionId === sid
            ? { sessionId: sid, replyId, parts: [], rev: 0, startedAt: Date.now() }
            : s.liveReply,
        ...(s.activeSessionId === sid ? { liveStats: null } : {}),
      }));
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
      set((s) => {
        const prevParts =
          s.liveReply && s.liveReply.sessionId === sid && s.liveReply.replyId === replyId
            ? s.liveReply.parts
            : [];
        return {
          generatingSessions: { ...s.generatingSessions, [sid]: true },
          liveReply: {
            sessionId: sid,
            replyId,
            parts: applyPartPatches(prevParts, ops),
            rev,
            startedAt: s.liveReply?.startedAt ?? Date.now(),
          },
        };
      });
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
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[sid];
        const isCurrent = s.activeSessionId === sid;
        return {
          generatingSessions: nextGen,
          liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
          ...clearSessionInteractions(s, sid),
          ...(isCurrent ? { activeRunId: null, liveView: null, liveStats: null } : {}),
        };
      });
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

      if (scope === "all" && client) {
        void get().hydrateFromClient(client);
        break;
      }

      const activeSid = get().activeSessionId;
      if (scope === "messages" && activeSid && (!targetId || activeSid === targetId)) {
        const committed = ev.message as ChatMessage | null | undefined;
        if (committed && committed.id && targetId === activeSid) {
          set((s) => {
            const filtered = s.messages.filter(
              (m) =>
                m.id !== committed.id &&
                m.id !== ev.replyId &&
                !(committed.role === "User" && m.id.startsWith("optimistic-")),
            );
            const nextVersions = { ...s.versions };
            if (Array.isArray(ev.versions)) {
              for (const vid of ev.versions as string[]) {
                nextVersions[vid] = ev.versions as string[];
              }
            }
            return {
              messages: [...filtered, committed],
              versions: nextVersions,
              liveReply:
                s.liveReply &&
                (s.liveReply.replyId === ev.replyId || s.liveReply.replyId === committed.id)
                  ? null
                  : s.liveReply,
            };
          });
        } else if (client) {
          client
            .getTimeline(activeSid)
            .then((tl) => {
              if (get().activeSessionId === activeSid) {
                set({ messages: tl.messages, versions: tl.versions });
              }
            })
            .catch(() => {});
        }
      } else if (scope === "sessions" && client) {
        set((s) => ({ backgroundRevision: s.backgroundRevision + 1 }));
        client
          .listSessions()
          .then((sessions) => set({ sessions }))
          .catch(() => {});
        void get().refreshSubagents(client);
      } else if (scope === "background_jobs") {
        set((s) => ({ backgroundRevision: s.backgroundRevision + 1 }));
      } else if (scope === "models" && client) {
        client
          .listModels()
          .then((models) => set({ models }))
          .catch(() => {});
      } else if (scope === "config" && client) {
        client
          .getGlobalConfig()
          .then((globalConfig) => set({ globalConfig }))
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
