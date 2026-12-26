import { create } from "zustand";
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
  runDeleteTurnMessages,
  runRegenerateMessage,
  runSelectVersion,
} from "./chatTimelineActions";
import {
  dispatchServerEvent,
  resetChatServerEventState,
  type BannerErrorRetry,
  type ChatState,
  type LiveReplyOverlay,
} from "./chatServerEvents";
import {
  EMPTY_ACTIVE_SESSION_SLICE,
  runConfirmPermission,
  runHydrateFromClient,
  runSelectModel,
  runSelectPermission,
  runSelectSession,
  runSelectThinkingLevel,
  runStopCurrent,
  runStopSession,
} from "./chatSessionActions";
import {
  bumpConfigNodeEpoch,
  findActiveSession,
  resolveEffectivePermission,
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
import { bumpAllDomains, resetStreamLifecycle } from "./chatStreamLifecycle";
import {
  bumpSelectSessionSeq,
  bumpTimelineFetchSeq,
  resetChatSyncGuards,
} from "./chatSyncGuards";
import {
  runCreateWorkspace,
  runDeleteWorkspace,
  runRenameWorkspace,
  runSelectWorkspace,
  runUpdateWorkspaceAvatar,
} from "./chatWorkspaceActions";
import { registerNodeScopeReset } from "./nodeScopeReset";
import { useObserverStore } from "./observerStore";

export {
  filterSessionsByWorkspace,
  resolveEffectiveModelId,
  resolveThinkingConfig,
} from "./chatModelHelpers";
export {
  findActiveSession,
  resolveBannerRetryMessageId,
  resolveEffectivePermission,
  resolveEffectiveSessionConfig,
};
export type { BannerErrorRetry, ChatState, LiveReplyOverlay };

let chatEpoch = 0;
let chatNodeScopeId = "";

export const useChatStore = create<ChatState>((set, get) => {
  const actionCtx = {
    set,
    get,
    getEpoch: () => chatEpoch,
    getNodeScopeId: () => chatNodeScopeId,
  };

  return {
    workspaces: [],
    activeWorkspaceId: null,
    assistants: [],
    presets: [],
    providers: [],
    models: [],
    sessions: [],
    activeSubagents: [],
    viewedSubagent: null,
    globalConfig: null,
    workspaceConfigs: {},
    draftConfigByWorkspace: {},
    draftPermissionByWorkspace: {},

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
      resetChatSyncGuards();
      resetChatServerEventState();
      resetStreamLifecycle();
      useObserverStore.getState().resetAll();
      set({
        workspaces: [],
        activeWorkspaceId: null,
        assistants: [],
        presets: [],
        providers: [],
        models: [],
        sessions: [],
        globalConfig: null,
        workspaceConfigs: {},
        draftConfigByWorkspace: {},
        draftPermissionByWorkspace: {},
        selectedModelId: "",
        generatingSessions: {},
        backgroundRevision: 0,
        ...EMPTY_ACTIVE_SESSION_SLICE,
      });
    },

    setSidebarOpen: (open) => set({ sidebarOpen: open }),
    setInspectorOpen: (open) => set({ inspectorOpen: open }),
    clearError: () => set({ bannerError: null, bannerErrorRetry: null }),

    hydrateFromClient: (client) => runHydrateFromClient(actionCtx, client),
    selectModel: (client, modelId) => runSelectModel(actionCtx, client, modelId),
    selectThinkingLevel: (client, index) => runSelectThinkingLevel(actionCtx, client, index),
    selectPermission: (client, mode) => runSelectPermission(actionCtx, client, mode),
    confirmPermission: (client) => runConfirmPermission(actionCtx, client),
    cancelPermission: (client) => runCancelPermission(set, get, client),

    selectWorkspace: (client, workspaceId) => runSelectWorkspace(actionCtx, client, workspaceId),
    createWorkspace: (client, name, path) => runCreateWorkspace(actionCtx, client, name, path),
    renameWorkspace: (client, workspaceId, name) =>
      runRenameWorkspace(actionCtx, client, workspaceId, name),
    updateWorkspaceAvatar: (client, workspaceId, avatar) =>
      runUpdateWorkspaceAvatar(actionCtx, client, workspaceId, avatar),
    deleteWorkspace: (client, workspaceId) => runDeleteWorkspace(actionCtx, client, workspaceId),

    selectSession: (client, sessionId, subagentMeta = null) =>
      runSelectSession(actionCtx, client, sessionId, subagentMeta),

    refreshSubagents: (client, parentSessionId) =>
      runRefreshSubagents(set, get, client, parentSessionId),

    startNewChat() {
      bumpSelectSessionSeq();
      bumpTimelineFetchSeq();
      bumpAllDomains();
      const wsKey = get().activeWorkspaceId?.trim() || "default";
      set((s) => {
        const nextDrafts = { ...s.draftConfigByWorkspace };
        delete nextDrafts[wsKey];
        const nextDraftPerms = { ...s.draftPermissionByWorkspace };
        delete nextDraftPerms[wsKey];
        return {
          ...EMPTY_ACTIVE_SESSION_SLICE,
          draftConfigByWorkspace: nextDrafts,
          draftPermissionByWorkspace: nextDraftPerms,
        };
      });
    },

    sendMessage: (client, rawText, extraParts) =>
      runSendMessage(set, get, client, rawText, extraParts),

    enqueueMessage: (client, parts) => runEnqueueMessage(set, get, client, parts),
    stopAndSendPending: (client, pendingId) => runStopAndSendPending(set, get, client, pendingId),
    promotePending: (client, pendingId) => runPromotePending(set, get, client, pendingId),
    deletePending: (client, pendingId) => runDeletePending(set, get, client, pendingId),

    stopCurrent: (client) => runStopCurrent(actionCtx, client),
    stopSession: (client, sessionId) => runStopSession(actionCtx, client, sessionId),

    branchSession: (client, sessionId) => runBranchSession(set, get, client, sessionId),
    editMessage: (client, messageId, text) => runEditMessage(set, get, client, messageId, text),
    resetAfterMessage: (client, messageId) => runResetAfterMessage(set, get, client, messageId),
    unfoldSummary: (client, summaryId) => runUnfoldSummary(set, get, client, summaryId),

    regenerateMessage: (client, messageId) => runRegenerateMessage(set, get, client, messageId),
    deleteMessage: (client, messageId) => runDeleteMessage(set, get, client, messageId),
    deleteTurnMessages: (client, messageIds) =>
      runDeleteTurnMessages(set, get, client, messageIds),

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
  };
});

registerNodeScopeReset((nextNodeId) => {
  chatNodeScopeId = nextNodeId;
  useChatStore.getState().resetForNodeSwitch();
});
