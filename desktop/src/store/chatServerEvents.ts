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
  ModelInfo,
  PendingQuestionInfo,
  Provider,
  ServerEventEnvelope,
  SessionConfig,
  SessionPermission,
  SessionPermissionState,
  SessionSnapshot,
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
  globalConfig: SessionConfig | null;

  activeSessionId: string | null;
  selectedModelId: string;
  sessionPermission: SessionPermission;
  permissionChallengeId: string | null;

  messages: ChatMessage[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  pendingApprovals: ToolApprovalInfo[];
  pendingQuestions: PendingQuestionInfo[];
  generatingSessions: Record<string, boolean>;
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
  updateSessionConfig: (
    client: MioBackendClient | null,
    patch: Partial<SessionConfig>,
  ) => Promise<SessionConfig | null>;
  resetSessionConfig: (client: MioBackendClient | null) => Promise<SessionConfig | null>;
  setSessionAssistant: (client: MioBackendClient | null, assistantId: string) => Promise<void>;
  compressSession: (client: MioBackendClient | null) => Promise<CompressResponse | null>;
  selectWorkspace: (client: MioBackendClient | null, workspaceId: string) => Promise<void>;
  createWorkspace: (client: MioBackendClient | null, name: string, path: string) => Promise<void>;
  renameWorkspace: (
    client: MioBackendClient | null,
    workspaceId: string,
    name: string,
  ) => Promise<void>;
  deleteWorkspace: (client: MioBackendClient | null, workspaceId: string) => Promise<void>;
  selectSession: (client: MioBackendClient | null, sessionId: string | null) => Promise<void>;
  startNewChat: () => void;
  sendMessage: (client: MioBackendClient | null, text: string) => Promise<void>;
  stopCurrent: (client: MioBackendClient | null) => Promise<void>;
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

  return {
    generatingSessions: nextGen,
    liveReply: nextLive,
    ...(isCurrent
      ? {
          pendingApprovals: Array.isArray(snap.approvals) ? snap.approvals : [],
          pendingQuestions: Array.isArray(snap.questions) ? snap.questions : [],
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

/** 统一 SSE 事件投影器：将服务端推送的运行态、流式分片、权限与失效信号投影回聊天 Store。 */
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
    case "display_ended": {
      const sid = String(ev.sessionId);
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[sid];
        const isCurrent = s.activeSessionId === sid;
        return {
          generatingSessions: nextGen,
          liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
          ...(isCurrent ? { pendingApprovals: [], pendingQuestions: [] } : {}),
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
          ...(isCurrent ? { pendingApprovals: [], pendingQuestions: [] } : {}),
          bannerError: isCurrent ? String(ev.message || "生成失败") : s.bannerError,
        };
      });
      break;
    }
    case "interactions": {
      const sid = String(ev.sessionId);
      if (get().activeSessionId !== sid) break;
      const approvals = Array.isArray(ev.approvals) ? (ev.approvals as ToolApprovalInfo[]) : [];
      const questions = Array.isArray(ev.questions) ? (ev.questions as PendingQuestionInfo[]) : [];
      set({
        pendingApprovals: approvals,
        pendingQuestions: questions,
      });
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
          ...(isCurrent ? { pendingApprovals: [], pendingQuestions: [] } : {}),
        };
      });
      break;
    }
    case "live_state": {
      const sid = String(ev.sessionId);
      const running = Boolean(ev.running);
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        if (running) nextGen[sid] = true;
        else delete nextGen[sid];
        return {
          generatingSessions: nextGen,
          liveReply: !running && s.liveReply?.sessionId === sid ? null : s.liveReply,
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
        // 服务端重启或 SSE 积压触发全量失效时，自动重拉全局状态自愈
        void get().hydrateFromClient(client);
        break;
      }

      if (scope === "messages" && targetId && get().activeSessionId === targetId) {
        const committed = ev.message as ChatMessage | null | undefined;
        if (committed && committed.id) {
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
            .getTimeline(targetId)
            .then((tl) => {
              if (get().activeSessionId === targetId) {
                set({ messages: tl.messages, versions: tl.versions });
              }
            })
            .catch(() => {});
        }
      } else if (scope === "sessions" && client) {
        client
          .listSessions()
          .then((sessions) => set({ sessions }))
          .catch(() => {});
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
        void useCreationStore.getState().refreshWorks(client);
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
