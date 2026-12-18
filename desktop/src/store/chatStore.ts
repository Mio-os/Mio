import { create } from "zustand";
import type { ModelInfo } from "@/api/types";
import {
  runBatchDeleteSessions,
  runBatchPinSessions,
  runBranchSession,
  runCancelPermission,
  runDeleteSession,
  runEditMessage,
  runRefreshSubagents,
  runRenameSession,
  runResetAfterMessage,
  runSendMessage,
  runTogglePinSession,
  runUnfoldSummary,
} from "./chatMessageActions";
import {
  runDeletePending,
  runEnqueueMessage,
  runPromotePending,
  runStopAndSendPending,
} from "./chatPendingActions";
import {
  resolveBannerRetryMessageId,
  runDeleteMessage,
  runRegenerateMessage,
  runSelectVersion,
} from "./chatTimelineActions";
import {
  filterSessionsByWorkspace,
  nextThinkingSelection,
  resolveEffectiveModelId,
} from "./chatModelHelpers";
import {
  applySnapshotPatch,
  dispatchServerEvent,
  type BannerErrorRetry,
  type ChatState,
  type LiveReplyOverlay,
} from "./chatServerEvents";
import {
  bumpAllDomains,
  bumpSessionAllDomains,
  bumpSessionDomain,
  captureSessionDomainVersions,
  clearPendingSessionError,
  clearSessionStreamingPatch,
  getLifecycleTick,
  resetStreamLifecycle,
} from "./chatStreamLifecycle";
import { reconcileServerTimeline } from "./chatTimelineMerge";
import {
  bumpConfigNodeEpoch,
  pruneWorkspaceCaches,
  refreshWorkspaceConfig,
  resolveEffectiveSessionConfig,
  runAnswerQuestion,
  runCompressSession,
  runPromoteDraftToWorkspaceDefault,
  runResetDraftToWorkspaceDefault,
  runResetSessionConfig,
  runResolveApproval,
  runSetSessionAssistant,
  runUpdateSessionConfig,
} from "./chatSessionConfigActions";
import {
  readNodeLastWorkspaceId,
  registerNodeScopeReset,
  writeNodeLastWorkspaceId,
} from "./nodeScopeReset";
import { useObserverStore } from "./observerStore";

export {
  filterSessionsByWorkspace,
  resolveEffectiveModelId,
  resolveThinkingConfig,
} from "./chatModelHelpers";
export { resolveBannerRetryMessageId, resolveEffectiveSessionConfig };
export type { BannerErrorRetry, ChatState, LiveReplyOverlay };

let chatEpoch = 0;
let chatNodeScopeId = "";

const EMPTY_ACTIVE_SESSION_SLICE = {
  activeSessionId: null,
  activeRunId: null,
  viewedSubagent: null,
  activeSubagents: [],
  messages: [],
  versions: {},
  liveReply: null,
  liveView: null,
  liveStats: null,
  activeGoal: null,
  todos: [],
  pendingQueue: [],
  approvalsBySession: {},
  questionsBySession: {},
  pendingApprovals: [],
  pendingQuestions: [],
  bannerError: null,
  bannerErrorRetry: null,
  sessionPermission: "GUARDED" as const,
  permissionChallengeId: null,
};

export const useChatStore = create<ChatState>((set, get) => ({
  workspaces: [],
  activeWorkspaceId: null,
  assistants: [],
  providers: [],
  models: [],
  sessions: [],
  activeSubagents: [],
  viewedSubagent: null,
  globalConfig: null,
  workspaceConfigs: {},
  draftConfigByWorkspace: {},

  activeSessionId: null,
  activeRunId: null,
  selectedModelId: "",
  sessionPermission: "GUARDED",
  permissionChallengeId: null,

  messages: [],
  versions: {},
  liveReply: null,
  liveView: null,
  liveStats: null,
  activeGoal: null,
  todos: [],
  pendingQueue: [],
  approvalsBySession: {},
  questionsBySession: {},
  pendingApprovals: [],
  pendingQuestions: [],
  generatingSessions: {},
  backgroundRevision: 0,
  loadingTimeline: false,
  bannerError: null,
  bannerErrorRetry: null,

  sidebarOpen: true,
  inspectorOpen: false,

  resetForNodeSwitch() {
    chatEpoch += 1;
    bumpConfigNodeEpoch();
    resetStreamLifecycle();
    useObserverStore.getState().resetAll();
    set({
      workspaces: [],
      activeWorkspaceId: null,
      assistants: [],
      providers: [],
      models: [],
      sessions: [],
      globalConfig: null,
      workspaceConfigs: {},
      draftConfigByWorkspace: {},
      selectedModelId: "",
      generatingSessions: {},
      backgroundRevision: 0,
      loadingTimeline: false,
      ...EMPTY_ACTIVE_SESSION_SLICE,
    });
  },

  setSidebarOpen: (open) => set({ sidebarOpen: open }),
  setInspectorOpen: (open) => set({ inspectorOpen: open }),
  clearError: () => set({ bannerError: null, bannerErrorRetry: null }),

  async hydrateFromClient(client) {
    const epoch = chatEpoch;
    const [workspaces, assistants, sessions, providers, models, selection, globalConfig, runs] =
      await Promise.all([
        client.listWorkspaces().catch(() => []),
        client.listAssistants().catch(() => []),
        client.listSessions(),
        client.listProviders().catch(() => []),
        client.listModels().catch(() => []),
        client.getSelection().catch(() => ({ modelId: "", assistantId: "", sessionId: "", restoreLastSession: true })),
        client.getGlobalConfig().catch(() => ({})),
        client.listRuns().catch(() => []),
      ]);
    if (epoch !== chatEpoch) return;

    const prevState = get();
    const savedWsId = prevState.activeWorkspaceId ?? readNodeLastWorkspaceId(chatNodeScopeId);
    const activeWorkspaceId =
      (savedWsId && workspaces.some((w) => w.id === savedWsId) ? savedWsId : null) ??
      workspaces[0]?.id ?? null;
    const scopedSessions = filterSessionsByWorkspace(sessions, workspaces, activeWorkspaceId);
    const keptSub = prevState.viewedSubagent;
    const keptMain = prevState.activeSessionId
      ? scopedSessions.find((s) => s.id === prevState.activeSessionId) ?? null
      : null;
    const preferredSession = keptMain ??
      (selection.restoreLastSession !== false && selection.sessionId
        ? scopedSessions.find((s) => s.id === selection.sessionId)
        : undefined) ?? scopedSessions[0] ?? null;
    const targetSession = keptSub ?? preferredSession;
    const activeGen: Record<string, boolean> = {};
    for (const r of runs) {
      const st = String(r.state || "").toUpperCase();
      if (st === "RUNNING" || st === "QUEUED") activeGen[r.sessionId] = true;
    }

    const effectiveModel = resolveEffectiveModelId(targetSession, globalConfig, selection.modelId, models);
    bumpAllDomains();
    set({
      workspaces, activeWorkspaceId, assistants, sessions,
      activeSubagents: keptSub ? prevState.activeSubagents : [],
      viewedSubagent: keptSub,
      providers, models, globalConfig,
      selectedModelId: effectiveModel,
      activeSessionId: targetSession?.id ?? null,
      activeRunId: null, messages: [], versions: {},
      liveReply: null, liveView: null, liveStats: null, activeGoal: null,
      todos: [], pendingQueue: [], approvalsBySession: {}, questionsBySession: {},
      pendingApprovals: [], pendingQuestions: [], generatingSessions: activeGen, bannerError: null, bannerErrorRetry: null,
    });
    if (targetSession) {
      await get().selectSession(client, targetSession.id, keptSub);
    }
    void refreshWorkspaceConfig(set, client, activeWorkspaceId);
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
      bannerErrorRetry: null,
    }));

    if (!client) return;
    try {
      await Promise.all([
        client.chooseModel(sid, assistantId, cleanId),
        client.updateSelection({ modelId: cleanId }),
      ]);
    } catch (err) {
      set({ bannerError: `切换模型失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null });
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
      set({ bannerError: `更新思考档位失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null });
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
      if (get().activeSessionId === sid) {
        bumpSessionDomain(sid, "permission");
        set({ sessionPermission: res.mode, permissionChallengeId: res.challengeId ?? null });
      }
    } catch (err) {
      set({ bannerError: `切换权限失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null });
    }
  },

  async confirmPermission(client) {
    const { activeSessionId: sid, permissionChallengeId: cid } = get();
    if (!client || !sid || !cid) return;
    try {
      const res = await client.confirmSessionPermission(sid, cid);
      if (get().activeSessionId === sid) {
        bumpSessionDomain(sid, "permission");
        set({ sessionPermission: res.mode, permissionChallengeId: res.challengeId ?? null });
      }
    } catch (err) {
      set({ bannerError: `确认权限失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null });
    }
  },

  cancelPermission: (client) => runCancelPermission(set, get, client),

  async selectWorkspace(client, workspaceId) {
    const state = get();
    if (state.activeWorkspaceId === workspaceId) return;
    writeNodeLastWorkspaceId(chatNodeScopeId, workspaceId);
    const scoped = filterSessionsByWorkspace(state.sessions, state.workspaces, workspaceId);
    const first = scoped[0] ?? null;
    set({ activeWorkspaceId: workspaceId });
    await get().selectSession(client, first?.id ?? null);
    void refreshWorkspaceConfig(set, client, workspaceId);
  },

  async createWorkspace(client, name, path) {
    const cleanName = name.trim();
    const cleanPath = path.trim();
    if (!client || !cleanName || !cleanPath) return "名称与目录不能为空";
    try {
      const created = await client.createWorkspace(cleanName, cleanPath);
      const workspaces = await client.listWorkspaces();
      writeNodeLastWorkspaceId(chatNodeScopeId, created.id);
      set((s) => {
        const nextDrafts = { ...s.draftConfigByWorkspace };
        delete nextDrafts[created.id];
        return {
          workspaces: workspaces.length > 0 ? workspaces : [created, ...s.workspaces],
          activeWorkspaceId: created.id,
          draftConfigByWorkspace: nextDrafts,
        };
      });
      await get().selectSession(client, null);
      void refreshWorkspaceConfig(set, client, created.id);
      return null;
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      set({ bannerError: msg, bannerErrorRetry: null });
      return msg;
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
      set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
    }
  },

  async updateWorkspaceAvatar(client, workspaceId, avatar) {
    if (!client) return;
    try {
      const nextAvatar = avatar ?? "";
      await client.updateWorkspaceAvatar(workspaceId, nextAvatar);
      set((s) => ({
        workspaces: s.workspaces.map((w) =>
          w.id === workspaceId ? { ...w, avatar: nextAvatar } : w,
        ),
      }));
    } catch (err) {
      set({ bannerError: `更新工作区头像失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null });
    }
  },

  async deleteWorkspace(client, workspaceId) {
    if (!client) return;
    try {
      await client.deleteWorkspace(workspaceId);
      // 同步清理该工作区的记忆空间（对齐安卓 ChatDrawerViewModel）
      await client.deleteMemoryScope({ type: "WORKSPACE", id: workspaceId }).catch(() => {});
      const wasActive = get().activeWorkspaceId === workspaceId;
      const remaining = get().workspaces.filter((w) => w.id !== workspaceId);
      const keepIds = new Set(remaining.map((w) => w.id));
      const nextWsId = wasActive ? (remaining[0]?.id ?? null) : get().activeWorkspaceId;
      if (wasActive) {
        writeNodeLastWorkspaceId(chatNodeScopeId, nextWsId);
      }
      set((s) => ({
        workspaces: remaining,
        activeWorkspaceId: nextWsId,
        ...pruneWorkspaceCaches(s, keepIds),
      }));
      if (!wasActive) return;
      const scoped = filterSessionsByWorkspace(get().sessions, remaining, nextWsId);
      await get().selectSession(client, scoped[0]?.id ?? null);
      void refreshWorkspaceConfig(set, client, nextWsId);
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
    }
  },

  async selectSession(client, sessionId, subagentMeta = null) {
    const prevId = get().activeSessionId;
    if (client && prevId && prevId !== sessionId) {
      client.unwatchSession(prevId).catch(() => {});
    }
    if (!sessionId) {
      if (prevId) bumpSessionAllDomains(prevId);
      bumpAllDomains();
      set({ ...EMPTY_ACTIVE_SESSION_SLICE });
      return;
    }
    const state = get();
    const targetMain = state.sessions.find((s) => s.id === sessionId) ?? null;
    const matchedSub =
      subagentMeta ??
      (!targetMain ? (state.activeSubagents.find((s) => s.id === sessionId) ?? null) : null);
    const targetSession = targetMain ?? matchedSub;
    const nextModelId = resolveEffectiveModelId(
      targetSession,
      state.globalConfig,
      state.selectedModelId,
      state.models,
    );
    if (prevId && prevId !== sessionId) bumpSessionAllDomains(prevId);
    bumpSessionAllDomains(sessionId);
    set({
      activeSessionId: sessionId,
      activeRunId: null,
      viewedSubagent: targetMain ? null : matchedSub,
      selectedModelId: nextModelId,
      loadingTimeline: true,
      bannerError: null,
      bannerErrorRetry: null,
      liveReply: state.liveReply?.sessionId === sessionId ? state.liveReply : null,
      liveView: null,
      liveStats: null,
      activeGoal: null,
      todos: [],
      pendingQueue: [],
      approvalsBySession: {},
      questionsBySession: {},
      pendingApprovals: [],
      pendingQuestions: [],
      permissionChallengeId: null,
    });
    if (!client) {
      set({ loadingTimeline: false });
      return;
    }
    try {
      clearPendingSessionError(sessionId);
      if (targetMain) {
        client.updateSelection({ sessionId }).catch(() => {});
      }
      const parentForSubs = matchedSub?.parentSessionId || sessionId;
      const snapStartTick = getLifecycleTick();
      const domainVersions = captureSessionDomainVersions(sessionId);
      const [snap, timeline, subs] = await Promise.all([
        client.watchSession(sessionId).catch(() => null),
        client.getTimeline(sessionId),
        client.listSubagentSessions(parentForSubs).catch(() => []),
      ]);
      if (get().activeSessionId !== sessionId) return;
      set((s) => ({
        messages: timeline.messages,
        versions: timeline.versions,
        activeSubagents: subs,
        loadingTimeline: false,
        ...(snap
          ? applySnapshotPatch(s, sessionId, snap, {
              startedAtTick: snapStartTick,
              domainVersions,
            })
          : {}),
      }));
    } catch (err) {
      if (get().activeSessionId !== sessionId) return;
      set({
        loadingTimeline: false,
        bannerError: err instanceof Error ? err.message : String(err),
        bannerErrorRetry: null,
      });
    }
  },

  refreshSubagents: (client, parentSessionId) =>
    runRefreshSubagents(set, get, client, parentSessionId),

  startNewChat() {
    bumpAllDomains();
    const wsKey = get().activeWorkspaceId?.trim() || "default";
    set((s) => {
      const nextDrafts = { ...s.draftConfigByWorkspace };
      delete nextDrafts[wsKey];
      return {
        ...EMPTY_ACTIVE_SESSION_SLICE,
        draftConfigByWorkspace: nextDrafts,
      };
    });
  },

  sendMessage: (client, rawText, extraParts) =>
    runSendMessage(set, get, client, rawText, extraParts),

  enqueueMessage: (client, parts) => runEnqueueMessage(set, get, client, parts),
  stopAndSendPending: (client, pendingId) => runStopAndSendPending(set, get, client, pendingId),
  promotePending: (client, pendingId) => runPromotePending(set, get, client, pendingId),
  deletePending: (client, pendingId) => runDeletePending(set, get, client, pendingId),

  async stopCurrent(client) {
    const sid = get().activeSessionId;
    if (!client || !sid) return;
    const epoch = chatEpoch;
    try {
      const stopped = await client.stopSession(sid);
      if (epoch !== chatEpoch) return;
      if (!stopped) {
        bumpSessionDomain(sid, "liveState");
        bumpSessionDomain(sid, "interactions");
        set((s) => ({
          ...clearSessionStreamingPatch(s, sid),
          ...(s.activeSessionId === sid ? { activeGoal: null } : {}),
        }));
        if (typeof client.getTimeline === "function") {
          const tl = await client.getTimeline(sid).catch(() => null);
          if (tl && epoch === chatEpoch && get().activeSessionId === sid) {
            set((s) => {
              const rec = reconcileServerTimeline(s.messages, s.versions, tl.messages, tl.versions);
              return rec.reconciled ? { messages: rec.messages, versions: rec.versions } : {};
            });
          }
        }
      }
    } catch (err) {
      set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
    }
  },

  branchSession: (client, sessionId) => runBranchSession(set, get, client, sessionId),
  editMessage: (client, messageId, text) => runEditMessage(set, get, client, messageId, text),
  resetAfterMessage: (client, messageId) => runResetAfterMessage(set, get, client, messageId),
  unfoldSummary: (client, summaryId) => runUnfoldSummary(set, get, client, summaryId),

  regenerateMessage: (client, messageId) => runRegenerateMessage(set, get, client, messageId),
  deleteMessage: (client, messageId) => runDeleteMessage(set, get, client, messageId),

  selectVersion: (client, versionId) => runSelectVersion(set, get, client, versionId),

  resolveApproval: (client, requestId, allow, rememberPattern) =>
    runResolveApproval(set, get, client, requestId, allow, rememberPattern),
  answerQuestion: (client, questionId, answer) =>
    runAnswerQuestion(set, get, client, questionId, answer),

  renameSession: (client, sessionId, title) => runRenameSession(set, client, sessionId, title),
  togglePinSession: (client, sessionId, pinned) =>
    runTogglePinSession(set, client, sessionId, pinned),
  deleteSession: (client, sessionId) => runDeleteSession(set, get, client, sessionId),
  batchPinSessions: (client, ids, pinned) => runBatchPinSessions(set, client, ids, pinned),
  batchDeleteSessions: (client, ids) => runBatchDeleteSessions(set, get, client, ids),

  updateSessionConfig: (client, patch) => runUpdateSessionConfig(set, get, client, patch),
  resetSessionConfig: (client) => runResetSessionConfig(set, get, client),
  promoteDraftToWorkspaceDefault: (client) => runPromoteDraftToWorkspaceDefault(set, get, client),
  resetDraftToWorkspaceDefault: () => runResetDraftToWorkspaceDefault(set, get),
  setSessionAssistant: (client, assistantId) =>
    runSetSessionAssistant(set, get, client, assistantId),
  compressSession: (client) => runCompressSession(set, get, client),

  handleServerEvent(client, env, onHeartbeat) {
    dispatchServerEvent(set, get, client, env, onHeartbeat, () => chatEpoch);
  },
}));

registerNodeScopeReset((nextNodeId) => {
  chatNodeScopeId = nextNodeId;
  useChatStore.getState().resetForNodeSwitch();
});
