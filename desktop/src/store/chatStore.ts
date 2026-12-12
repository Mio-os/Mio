import { create } from "zustand";
import type { ChatMessage, ModelInfo } from "@/api/types";
import {
  filterSessionsByWorkspace,
  nextThinkingSelection,
  resolveEffectiveModelId,
} from "./chatModelHelpers";
import {
  applySnapshotPatch,
  dispatchServerEvent,
  makeClientId,
  type ChatState,
  type LiveReplyOverlay,
} from "./chatServerEvents";
import {
  resolveEffectiveSessionConfig,
  runAnswerQuestion,
  runCompressSession,
  runResetSessionConfig,
  runResolveApproval,
  runSetSessionAssistant,
  runUpdateSessionConfig,
} from "./chatSessionConfigActions";
import { useObserverStore } from "./observerStore";

export { filterSessionsByWorkspace, resolveEffectiveModelId, resolveThinkingConfig } from "./chatModelHelpers";
export { resolveEffectiveSessionConfig };
export type { ChatState, LiveReplyOverlay };

export const useChatStore = create<ChatState>((set, get) => ({
  workspaces: [],
  activeWorkspaceId: null,
  assistants: [],
  providers: [],
  models: [],
  sessions: [],
  globalConfig: null,

  activeSessionId: null,
  selectedModelId: "",
  sessionPermission: "GUARDED",
  permissionChallengeId: null,

  messages: [],
  versions: {},
  liveReply: null,
  pendingApprovals: [],
  pendingQuestions: [],
  generatingSessions: {},
  loadingTimeline: false,
  bannerError: null,

  sidebarOpen: true,
  inspectorOpen: false,

  resetForNodeSwitch() {
    useObserverStore.getState().resetAll();
    set({
      workspaces: [],
      activeWorkspaceId: null,
      assistants: [],
      providers: [],
      models: [],
      sessions: [],
      globalConfig: null,
      activeSessionId: null,
      selectedModelId: "",
      sessionPermission: "GUARDED",
      permissionChallengeId: null,
      messages: [],
      versions: {},
      liveReply: null,
      pendingApprovals: [],
      pendingQuestions: [],
      generatingSessions: {},
      loadingTimeline: false,
      bannerError: null,
    });
  },

  setSidebarOpen: (open) => set({ sidebarOpen: open }),
  setInspectorOpen: (open) => set({ inspectorOpen: open }),
  clearError: () => set({ bannerError: null }),

  async hydrateFromClient(client) {
    const [workspaces, assistants, sessions, providers, models, selection, globalConfig] =
      await Promise.all([
        client.listWorkspaces(),
        client.listAssistants(),
        client.listSessions(),
        client.listProviders(),
        client.listModels(),
        client.getSelection(),
        client.getGlobalConfig(),
      ]);

    const activeWorkspaceId = workspaces[0]?.id ?? null;
    const scopedSessions = filterSessionsByWorkspace(sessions, workspaces, activeWorkspaceId);
    const preferredSession =
      (selection.restoreLastSession !== false && selection.sessionId
        ? scopedSessions.find((s) => s.id === selection.sessionId)
        : undefined) ?? scopedSessions[0] ?? null;

    const effectiveModel = resolveEffectiveModelId(
      preferredSession,
      globalConfig,
      selection.modelId,
      models,
    );

    set({
      workspaces,
      activeWorkspaceId,
      assistants,
      sessions,
      providers,
      models,
      globalConfig,
      selectedModelId: effectiveModel,
      activeSessionId: preferredSession?.id ?? null,
      messages: [],
      versions: {},
      liveReply: null,
      pendingApprovals: [],
      pendingQuestions: [],
      bannerError: null,
    });

    if (preferredSession) {
      await get().selectSession(client, preferredSession.id);
    }
  },

  async selectModel(client, modelId) {
    const cleanId = modelId.trim();
    if (!cleanId) return;
    const state = get();
    const sid = state.activeSessionId;
    const curSession = sid ? state.sessions.find((s) => s.id === sid) : null;
    const assistantId = curSession?.assistantId ?? "";

    set((s) => ({
      selectedModelId: cleanId,
      sessions: sid
        ? s.sessions.map((item) => (item.id === sid ? { ...item, modelId: cleanId } : item))
        : s.sessions,
      globalConfig:
        !sid && s.globalConfig ? { ...s.globalConfig, chatModelId: cleanId } : s.globalConfig,
      bannerError: null,
    }));

    if (!client) return;
    try {
      await Promise.all([
        client.chooseModel(sid, assistantId, cleanId),
        client.updateSelection({ modelId: cleanId }),
      ]);
    } catch (err) {
      set({ bannerError: `切换模型失败：${err instanceof Error ? err.message : String(err)}` });
    }
  },

  async selectThinkingLevel(client, index) {
    if (!client) return;
    const state = get();
    const model = state.models.find((m) => m.id === state.selectedModelId);
    if (!model) return;
    const nextThinking = nextThinkingSelection(model, state.providers, index);
    const updated: ModelInfo = { ...model, thinking: nextThinking };
    set((s) => ({
      models: s.models.map((m) => (m.id === updated.id ? updated : m)),
    }));
    try {
      const saved = await client.upsertModel(updated);
      set((s) => ({
        models: s.models.map((m) => (m.id === saved.id ? saved : m)),
      }));
    } catch (err) {
      set({ bannerError: `更新思考档位失败：${err instanceof Error ? err.message : String(err)}` });
    }
  },

  async selectPermission(client, mode) {
    const sid = get().activeSessionId;
    if (!client || !sid) {
      set({ sessionPermission: mode, permissionChallengeId: null });
      return;
    }
    try {
      const res = await client.requestSessionPermission(sid, mode);
      set({
        sessionPermission: res.mode,
        permissionChallengeId: res.challengeId ?? null,
      });
    } catch (err) {
      set({ bannerError: `切换权限失败：${err instanceof Error ? err.message : String(err)}` });
    }
  },

  async confirmPermission(client) {
    const { activeSessionId: sid, permissionChallengeId: cid } = get();
    if (!client || !sid || !cid) return;
    try {
      const res = await client.confirmSessionPermission(sid, cid);
      set({
        sessionPermission: res.mode,
        permissionChallengeId: res.challengeId ?? null,
      });
    } catch (err) {
      set({ bannerError: `确认权限失败：${err instanceof Error ? err.message : String(err)}` });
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
      set({
        activeSessionId: null,
        messages: [],
        versions: {},
        liveReply: null,
        pendingApprovals: [],
        pendingQuestions: [],
        sessionPermission: "GUARDED",
        permissionChallengeId: null,
      });
      return;
    }
    const state = get();
    const targetSession = state.sessions.find((s) => s.id === sessionId);
    const nextModelId = resolveEffectiveModelId(
      targetSession,
      state.globalConfig,
      state.selectedModelId,
      state.models,
    );
    set({
      activeSessionId: sessionId,
      selectedModelId: nextModelId,
      loadingTimeline: true,
      bannerError: null,
      pendingApprovals: [],
      pendingQuestions: [],
      permissionChallengeId: null,
    });
    if (!client) {
      set({ loadingTimeline: false });
      return;
    }
    try {
      client.updateSelection({ sessionId }).catch(() => {});
      const [snap, timeline] = await Promise.all([
        client.watchSession(sessionId).catch(() => null),
        client.getTimeline(sessionId),
      ]);
      if (get().activeSessionId !== sessionId) return;
      set((s) => ({
        messages: timeline.messages,
        versions: timeline.versions,
        loadingTimeline: false,
        ...(snap ? applySnapshotPatch(s, sessionId, snap) : {}),
      }));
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
      pendingApprovals: [],
      pendingQuestions: [],
      bannerError: null,
      sessionPermission: "GUARDED",
      permissionChallengeId: null,
    });
  },

  async sendMessage(client, rawText) {
    const text = rawText.trim();
    if (!text) return;
    if (!client) {
      set({ bannerError: "请先在「设置 → 服务器节点」中连接真实服务器。" });
      return;
    }

    const state = get();
    const validIds = new Set(state.models.map((m) => m.id));
    const effectiveModelId =
      state.selectedModelId && validIds.has(state.selectedModelId)
        ? state.selectedModelId
        : resolveEffectiveModelId(null, state.globalConfig, "", state.models);

    if (!effectiveModelId) {
      set({ bannerError: "尚未选择模型，请先在「设置 → 提供商 → 通用模型」中添加并选择模型。" });
      return;
    }

    const activeSid = state.activeSessionId;
    const curSession = activeSid ? state.sessions.find((s) => s.id === activeSid) : null;

    if (activeSid && curSession?.modelId !== effectiveModelId) {
      try {
        await Promise.all([
          client.chooseModel(activeSid, curSession?.assistantId ?? "", effectiveModelId),
          client.updateSelection({ modelId: effectiveModelId }),
        ]);
        set((s) => ({
          selectedModelId: effectiveModelId,
          sessions: s.sessions.map((item) =>
            item.id === activeSid ? { ...item, modelId: effectiveModelId } : item,
          ),
        }));
      } catch (err) {
        set({
          bannerError: `同步模型到服务端失败：${err instanceof Error ? err.message : String(err)}`,
        });
        return;
      }
    } else if (state.selectedModelId !== effectiveModelId) {
      set({ selectedModelId: effectiveModelId });
      client.updateSelection({ modelId: effectiveModelId }).catch(() => {});
    }

    const requestId = makeClientId("req");
    const optimisticUser: ChatMessage = {
      id: makeClientId("optimistic"),
      role: "User",
      parts: [{ type: "text", content: text }],
      createdAt: Date.now(),
    };
    const prevMessages = get().messages;

    set((s) => ({
      messages: [...prevMessages, optimisticUser],
      bannerError: null,
      ...(activeSid ? { generatingSessions: { ...s.generatingSessions, [activeSid]: true } } : {}),
    }));

    try {
      const resp = await client.sendMessage({
        sessionId: activeSid,
        workspaceId: state.activeWorkspaceId ?? undefined,
        assistantId: curSession?.assistantId ?? "",
        modelId: effectiveModelId,
        text,
        requestId,
      });
      if (!resp.accepted) {
        set((s) => {
          const nextGen = { ...s.generatingSessions };
          if (activeSid) delete nextGen[activeSid];
          return {
            messages: prevMessages,
            generatingSessions: nextGen,
            bannerError: resp.message || "发送被服务端拒绝",
          };
        });
        return;
      }

      const targetSid = resp.sessionId || activeSid;
      if (targetSid) {
        set({ activeSessionId: targetSid });
        const [snap, sessions] = await Promise.all([
          client.watchSession(targetSid).catch(() => null),
          client.listSessions().catch(() => null),
        ]);
        set((s) => ({
          ...(sessions ? { sessions } : {}),
          ...(snap ? applySnapshotPatch(s, targetSid, snap) : {}),
        }));
        if (snap && !snap.running && get().activeSessionId === targetSid) {
          const tl = await client.getTimeline(targetSid).catch(() => null);
          if (tl && get().activeSessionId === targetSid) {
            set({ messages: tl.messages, versions: tl.versions });
          }
        }
      }
    } catch (err) {
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        if (activeSid) delete nextGen[activeSid];
        return {
          messages: prevMessages,
          generatingSessions: nextGen,
          bannerError: err instanceof Error ? err.message : String(err),
        };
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
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[sid];
        return {
          generatingSessions: nextGen,
          bannerError: err instanceof Error ? err.message : String(err),
        };
      });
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

  resolveApproval: (client, requestId, allow, rememberPattern) =>
    runResolveApproval(set, get, client, requestId, allow, rememberPattern),
  answerQuestion: (client, questionId, answer) =>
    runAnswerQuestion(set, get, client, questionId, answer),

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
          ? {
              activeSessionId: null,
              messages: [],
              versions: {},
              liveReply: null,
              pendingApprovals: [],
              pendingQuestions: [],
            }
          : {}),
      });
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err) });
    }
  },

  updateSessionConfig: (client, patch) => runUpdateSessionConfig(set, get, client, patch),
  resetSessionConfig: (client) => runResetSessionConfig(set, get, client),
  setSessionAssistant: (client, assistantId) => runSetSessionAssistant(set, get, client, assistantId),
  compressSession: (client) => runCompressSession(set, get, client),

  handleServerEvent(client, env, onHeartbeat) {
    dispatchServerEvent(set, get, client, env, onHeartbeat);
  },
}));
