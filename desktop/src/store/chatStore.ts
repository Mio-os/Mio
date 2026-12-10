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
} from "@/api/types";

export interface LiveReplyOverlay {
  sessionId: string;
  replyId: string;
  parts: ChatMessagePart[];
  rev: number;
  startedAt: number;
}

interface ChatState {
  assistants: Assistant[];
  providers: Provider[];
  models: ModelInfo[];
  sessions: ChatSession[];

  selectedAssistantId: string | null;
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
  searchQuery: string;

  resetForNodeSwitch: () => void;
  setSidebarOpen: (open: boolean) => void;
  setInspectorOpen: (open: boolean) => void;
  setSearchQuery: (q: string) => void;
  setSelectedModelId: (modelId: string) => void;
  clearError: () => void;

  hydrateFromClient: (client: MioBackendClient) => Promise<void>;
  selectAssistant: (client: MioBackendClient | null, assistantId: string | null) => Promise<void>;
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
  assistants: [],
  providers: [],
  models: [],
  sessions: [],

  selectedAssistantId: null,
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
  searchQuery: "",

  resetForNodeSwitch() {
    set({
      assistants: [],
      providers: [],
      models: [],
      sessions: [],
      selectedAssistantId: null,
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
  setSearchQuery: (q) => set({ searchQuery: q }),
  setSelectedModelId: (modelId) => set({ selectedModelId: modelId }),
  clearError: () => set({ bannerError: null }),

  async hydrateFromClient(client) {
    const [assistants, sessions, providers, models] = await Promise.all([
      client.listAssistants(),
      client.listSessions(),
      client.listProviders(),
      client.listModels(),
    ]);
    const chatModels = models.filter((m) => m.type === "CHAT");
    const defaultModel = chatModels[0]?.id ?? models[0]?.id ?? "";
    const firstSession = sessions[0] ?? null;

    set({
      assistants,
      sessions,
      providers,
      models,
      selectedAssistantId: null,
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

  async selectAssistant(client, assistantId) {
    set({ selectedAssistantId: assistantId });
    if (!client) return;
    try {
      const sessions = await client.listSessions(assistantId ?? undefined);
      set({ sessions });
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
      set({ bannerError: "请先在右侧节点面板连接服务器，或切换「离线预览」体验界面。" });
      return;
    }

    const state = get();
    const assistantId =
      state.selectedAssistantId ?? state.assistants[0]?.id ?? "a1";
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
        assistantId,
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
        const sessions = await client.listSessions(get().selectedAssistantId ?? undefined);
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
      const sessions = await client.listSessions(get().selectedAssistantId ?? undefined);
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
        const replyId = ev.replyId ? String(ev.replyId) : get().liveReply?.replyId ?? makeClientId("live");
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
        const replyId = ev.replyId ? String(ev.replyId) : get().liveReply?.replyId ?? makeClientId("live");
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

        // 0ms 原位升格：终态回复直接原位替换，免 HTTP 重拉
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
            .listSessions(get().selectedAssistantId ?? undefined)
            .then((sessions) => set({ sessions }))
            .catch(() => {});
        }
        break;
      }
    }
  },
}));
