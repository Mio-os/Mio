import { create } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import { applyPartPatches } from "@/api/partPatch";
import type {
  Assistant,
  ChatMessage,
  ChatMessagePart,
  ChatSession,
  ModelInfo,
  Provider,
  ServerEventEnvelope,
  Workspace,
} from "@/api/types";

export interface LiveReplyOverlay {
  sessionId: string;
  replyId: string;
  parts: ChatMessagePart[];
  rev: number;
  startedAt: number;
}

/**
 * 与安卓 `ChatDrawerViewModel.filterSessionsForWorkspace` 保持一致的归属判定：
 * 会话有有效 workspaceId 时归属对应工作区；否则归属首个工作区。
 */
export function filterSessionsByWorkspace(
  sessions: ChatSession[],
  workspaces: Workspace[],
  activeWorkspaceId: string | null,
): ChatSession[] {
  if (workspaces.length === 0) return sessions;
  const validIds = new Set(workspaces.map((w) => w.id));
  const defaultId = workspaces[0].id;
  const effectiveId =
    activeWorkspaceId && validIds.has(activeWorkspaceId) ? activeWorkspaceId : defaultId;
  return sessions.filter((s) => {
    const wsId = s.config?.workspaceId;
    const owner = wsId && validIds.has(wsId) ? wsId : defaultId;
    return owner === effectiveId;
  });
}

interface ChatState {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  assistants: Assistant[];
  providers: Provider[];
  models: ModelInfo[];
  sessions: ChatSession[];

  activeSessionId: string | null;
  selectedModelId: string;

  messages: ChatMessage[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  generatingSessions: Record<string, boolean>;
  loadingTimeline: boolean;
  bannerError: string | null;

  sidebarOpen: boolean;
  inspectorOpen: boolean;

  resetForNodeSwitch: () => void;
  setSidebarOpen: (open: boolean) => void;
  setInspectorOpen: (open: boolean) => void;
  setSelectedModelId: (modelId: string) => void;
  clearError: () => void;

  hydrateFromClient: (client: MioBackendClient) => Promise<void>;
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
  renameSession: (client: MioBackendClient | null, sessionId: string, title: string) => Promise<void>;
  togglePinSession: (client: MioBackendClient | null, sessionId: string, pinned: boolean) => Promise<void>;
  deleteSession: (client: MioBackendClient | null, sessionId: string) => Promise<void>;
  handleServerEvent: (
    client: MioBackendClient | null,
    env: ServerEventEnvelope,
    onHeartbeat: (ms: number) => void,
  ) => void;
}

function makeClientId(prefix: string): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

export const useChatStore = create<ChatState>((set, get) => ({
  workspaces: [],
  activeWorkspaceId: null,
  assistants: [],
  providers: [],
  models: [],
  sessions: [],

  activeSessionId: null,
  selectedModelId: "",

  messages: [],
  versions: {},
  liveReply: null,
  generatingSessions: {},
  loadingTimeline: false,
  bannerError: null,

  sidebarOpen: true,
  inspectorOpen: false,

  resetForNodeSwitch() {
    set({
      workspaces: [],
      activeWorkspaceId: null,
      assistants: [],
      providers: [],
      models: [],
      sessions: [],
      activeSessionId: null,
      selectedModelId: "",
      messages: [],
      versions: {},
      liveReply: null,
      generatingSessions: {},
      loadingTimeline: false,
      bannerError: null,
    });
  },

  setSidebarOpen: (open) => set({ sidebarOpen: open }),
  setInspectorOpen: (open) => set({ inspectorOpen: open }),
  setSelectedModelId: (modelId) => set({ selectedModelId: modelId }),
  clearError: () => set({ bannerError: null }),

  async hydrateFromClient(client) {
    const [workspaces, assistants, sessions, providers, models] = await Promise.all([
      client.listWorkspaces(),
      client.listAssistants(),
      client.listSessions(),
      client.listProviders(),
      client.listModels(),
    ]);
    const chatModels = models.filter((m) => m.type === "CHAT");
    const defaultModel = chatModels[0]?.id ?? models[0]?.id ?? "";
    const activeWorkspaceId = workspaces[0]?.id ?? null;
    const scopedSessions = filterSessionsByWorkspace(sessions, workspaces, activeWorkspaceId);
    const firstSession = scopedSessions[0] ?? null;

    set({
      workspaces,
      activeWorkspaceId,
      assistants,
      sessions,
      providers,
      models,
      selectedModelId: defaultModel,
      activeSessionId: firstSession?.id ?? null,
      messages: [],
      versions: {},
      liveReply: null,
      bannerError: null,
    });

    if (firstSession) {
      await get().selectSession(client, firstSession.id);
    }
  },

  async selectWorkspace(client, workspaceId) {
    const state = get();
    if (state.activeWorkspaceId === workspaceId) return;
    const scoped = filterSessionsByWorkspace(state.sessions, state.workspaces, workspaceId);
    const first = scoped[0] ?? null;
    set({ activeWorkspaceId: workspaceId });
    await get().selectSession(client, first?.id ?? null);
  },

  async createWorkspace(client, name, path) {
    const cleanName = name.trim();
    const cleanPath = path.trim();
    if (!client || !cleanName || !cleanPath) return;
    try {
      const created = await client.createWorkspace(cleanName, cleanPath);
      const workspaces = await client.listWorkspaces();
      set({
        workspaces: workspaces.length > 0 ? workspaces : [created, ...get().workspaces],
        activeWorkspaceId: created.id,
        activeSessionId: null,
        messages: [],
        versions: {},
        liveReply: null,
      });
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async renameWorkspace(client, workspaceId, name) {
    const clean = name.trim();
    if (!client || !clean) return;
    try {
      await client.renameWorkspace(workspaceId, clean);
      set((s) => ({
        workspaces: s.workspaces.map((w) => (w.id === workspaceId ? { ...w, name: clean } : w)),
      }));
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async deleteWorkspace(client, workspaceId) {
    if (!client) return;
    try {
      await client.deleteWorkspace(workspaceId);
      const remaining = get().workspaces.filter((w) => w.id !== workspaceId);
      const nextWsId =
        get().activeWorkspaceId === workspaceId
          ? (remaining[0]?.id ?? null)
          : get().activeWorkspaceId;
      set({ workspaces: remaining, activeWorkspaceId: nextWsId });
      if (get().activeWorkspaceId !== workspaceId) return;
      const scoped = filterSessionsByWorkspace(get().sessions, remaining, nextWsId);
      await get().selectSession(client, scoped[0]?.id ?? null);
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async selectSession(client, sessionId) {
    const prevId = get().activeSessionId;
    if (client && prevId && prevId !== sessionId) {
      client.unwatchSession(prevId).catch(() => {});
    }
    if (!sessionId) {
      set({ activeSessionId: null, messages: [], versions: {}, liveReply: null });
      return;
    }
    set({ activeSessionId: sessionId, loadingTimeline: true, bannerError: null });
    if (!client) {
      set({ loadingTimeline: false });
      return;
    }
    try {
      client.watchSession(sessionId).catch(() => {});
      const timeline = await client.getTimeline(sessionId);
      if (get().activeSessionId !== sessionId) return;
      set({
        messages: timeline.messages,
        versions: timeline.versions,
        loadingTimeline: false,
      });
    } catch (err) {
      set({
        loadingTimeline: false,
        bannerError: err instanceof Error ? err.message : String(err),
      });
    }
  },

  startNewChat() {
    set({
      activeSessionId: null,
      messages: [],
      versions: {},
      liveReply: null,
      bannerError: null,
    });
  },

  async sendMessage(client, rawText) {
    const text = rawText.trim();
    if (!text) return;
    if (!client) {
      set({ bannerError: "请先在节点设置中连接服务器，或开启「离线预览」体验界面。" });
      return;
    }

    const state = get();
    const requestId = makeClientId("req");
    const optimisticUser: ChatMessage = {
      id: makeClientId("optimistic"),
      role: "User",
      parts: [{ type: "text", content: text }],
      createdAt: Date.now(),
    };

    set({
      messages: [...state.messages, optimisticUser],
      bannerError: null,
    });

    try {
      const resp = await client.sendMessage({
        sessionId: state.activeSessionId,
        workspaceId: state.activeWorkspaceId ?? undefined,
        modelId: state.selectedModelId,
        text,
        requestId,
      });
      if (!resp.accepted) {
        set({
          messages: state.messages,
          bannerError: resp.message || "发送被服务端拒绝",
        });
        return;
      }

      const targetSid = resp.sessionId || state.activeSessionId;
      if (targetSid) {
        set((s) => ({
          activeSessionId: targetSid,
          generatingSessions: { ...s.generatingSessions, [targetSid]: true },
        }));
        client.watchSession(targetSid).catch(() => {});
        const sessions = await client.listSessions();
        set({ sessions });
      }
    } catch (err) {
      set({
        messages: state.messages,
        bannerError: err instanceof Error ? err.message : String(err),
      });
    }
  },

  async stopCurrent(client) {
    const sid = get().activeSessionId;
    if (!client || !sid) return;
    try {
      await client.stopSession(sid);
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async regenerateMessage(client, messageId) {
    const sid = get().activeSessionId;
    if (!client || !sid) return;
    try {
      const replyId = makeClientId("reply");
      set((s) => ({
        generatingSessions: { ...s.generatingSessions, [sid]: true },
      }));
      await client.regenerateMessage(sid, messageId, replyId);
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async deleteMessage(client, messageId) {
    const sid = get().activeSessionId;
    if (!client || !sid) return;
    try {
      await client.deleteMessage(sid, messageId);
      const tl = await client.getTimeline(sid);
      if (get().activeSessionId === sid) {
        set({ messages: tl.messages, versions: tl.versions });
      }
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async selectVersion(client, versionId) {
    const sid = get().activeSessionId;
    if (!client || !sid) return;
    try {
      await client.selectVersion(sid, versionId);
      const tl = await client.getTimeline(sid);
      if (get().activeSessionId === sid) {
        set({ messages: tl.messages, versions: tl.versions });
      }
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async renameSession(client, sessionId, title) {
    if (!client || !title.trim()) return;
    try {
      await client.renameSession(sessionId, title.trim());
      set((s) => ({
        sessions: s.sessions.map((x) =>
          x.id === sessionId ? { ...x, title: title.trim() } : x,
        ),
      }));
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async togglePinSession(client, sessionId, pinned) {
    if (!client) return;
    try {
      await client.setPinned(sessionId, pinned);
      const sessions = await client.listSessions();
      set({ sessions });
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  async deleteSession(client, sessionId) {
    if (!client) return;
    try {
      await client.deleteSession(sessionId);
      const remaining = get().sessions.filter((s) => s.id !== sessionId);
      const wasActive = get().activeSessionId === sessionId;
      set({
        sessions: remaining,
        ...(wasActive
          ? { activeSessionId: null, messages: [], versions: {}, liveReply: null }
          : {}),
      });
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  handleServerEvent(client, env, onHeartbeat) {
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
          return {
            generatingSessions: nextGen,
            liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
          };
        });
        break;
      }
      case "display_failed": {
        const sid = String(ev.sessionId);
        set((s) => {
          const nextGen = { ...s.generatingSessions };
          delete nextGen[sid];
          return {
            generatingSessions: nextGen,
            liveReply: s.liveReply?.sessionId === sid ? null : s.liveReply,
            bannerError: s.activeSessionId === sid ? String(ev.message || "生成失败") : s.bannerError,
          };
        });
        break;
      }
      case "live_state": {
        const sid = String(ev.sessionId);
        const running = Boolean(ev.running);
        set((s) => ({
          generatingSessions: { ...s.generatingSessions, [sid]: running },
        }));
        break;
      }
      case "invalidate": {
        const scope = String(ev.scope || "");
        const targetId = ev.id ? String(ev.id) : null;

        if (scope === "messages" && targetId && get().activeSessionId === targetId) {
          const committed = ev.message as ChatMessage | null | undefined;
          if (committed && committed.id) {
            set((s) => {
              const filtered = s.messages.filter(
                (m) => m.id !== committed.id && m.id !== ev.replyId,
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
  },
}));
