import type { ChatMessagePart } from "@/api/types";
import { AppIcons, Button, IconButton, resolveStyleKit, Surface } from "@/designsystem";
import { useUserAvatarUrl } from "@/shared";
import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  findActiveSession,
  resolveBannerRetryMessageId,
  resolveEffectivePermission,
  resolveEffectiveSessionConfig,
  useChatStore,
} from "@/store/chatStore";
import { useNavStore, type SessionViewMode } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { ChatColumnResizeHandles } from "./ChatColumnResizeHandles";
import { ComposerBar } from "./composer/ComposerBar";
import { TurnProcessHost, type InspectorTier } from "./process/TurnProcessHost";
import { useChatProcessInspector } from "./process/useChatProcessInspector";
import { readCachedUserProfile } from "./sidebar/UserProfileModal";
import { MessageTimeline } from "./timeline/MessageTimeline";
import { useDisplayRegexScripts } from "./useDisplayRegexScripts";
import { SessionObserverView } from "./views/SessionObserverView";
import { SessionStatsView } from "./views/SessionStatsView";
import { SessionTraceView } from "./views/SessionTraceView";
import { WorkspaceHooksBanner } from "./WorkspaceHooksBanner";
import { WorkspaceProjectSkillsBanner } from "./WorkspaceProjectSkillsBanner";

interface ChatPageProps {
  connected: boolean;
  visible?: boolean;
  viewportWidth?: number;
  inspectorTier?: InspectorTier;
}

/**
 * 工作主舞台（底层画布由外壳 Layer 0 统一剪裁承载；已访问子视图采用轻量热保活，隐藏时零轮询/零动画开销）。
 */
export function ChatPage({
  connected,
  visible = true,
  viewportWidth = 1280,
  inspectorTier = "docked",
}: ChatPageProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      activeWorkspaceId: s.activeWorkspaceId,
      sessions: s.sessions,
      models: s.models,
      selectedModelId: s.selectedModelId,
      assistants: s.assistants,
      globalConfig: s.globalConfig,
      workspaceConfigs: s.workspaceConfigs,
      draftConfigByWorkspace: s.draftConfigByWorkspace,
      draftPermissionByWorkspace: s.draftPermissionByWorkspace,
      generatingSessions: s.generatingSessions,
      activeSubagents: s.activeSubagents,
      viewedSubagent: s.viewedSubagent,
      bannerError: s.bannerError,
      bannerErrorRetry: s.bannerErrorRetry,
      clearError: s.clearError,
      messages: s.messages,
      versions: s.versions,
      liveReply: s.liveReply,
      liveStats: s.liveStats,
      liveView: s.liveView,
      loadingTimeline: s.loadingTimeline,
      pendingApprovals: s.pendingApprovals,
      pendingQuestions: s.pendingQuestions,
      activeGoal: s.activeGoal,
      todos: s.todos,
      pendingQueue: s.pendingQueue,
      sessionPermission: s.sessionPermission,
    })),
  );
  const autoScroll = usePreferencesStore((s) => s.autoScroll);
  const styleKitId = useThemeStore((s) => s.styleKitId);
  const isLiveContentChrome = resolveStyleKit(styleKitId).chromeBlurTarget === "live_content";
  const viewMode = useNavStore((s) => s.sessionViewMode);
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const [composerHeight, setComposerHeight] = useState(128);
  const [sendSignal, setSendSignal] = useState(0);
  const chatStageRef = useRef<HTMLDivElement>(null);
  const timelineScrollRef = useRef<HTMLDivElement>(null);
  const jumpToProseRef = useRef<((proseAnchorKey: string) => void) | null>(null);
  const [visitedViews, setVisitedViews] = useState<ReadonlySet<SessionViewMode>>(
    () => new Set<SessionViewMode>(["chat", viewMode]),
  );

  useEffect(() => {
    setVisitedViews((prev) => {
      if (prev.has(viewMode)) return prev;
      const next = new Set(prev);
      next.add(viewMode);
      return next;
    });
  }, [viewMode]);

  const clientRef = useRef(client);
  clientRef.current = client;

  const handleRegenerateMessage = useCallback((id: string) => {
    void useChatStore.getState().regenerateMessage(clientRef.current, id);
  }, []);
  const handleEditMessage = useCallback(
    (id: string, text: string) => useChatStore.getState().editMessage(clientRef.current, id, text),
    [],
  );
  const handleResetAfterMessage = useCallback((id: string) => {
    void useChatStore.getState().resetAfterMessage(clientRef.current, id);
  }, []);
  const handleUnfoldSummary = useCallback((summaryId: string) => {
    void useChatStore.getState().unfoldSummary(clientRef.current, summaryId);
  }, []);
  const handleDeleteMessage = useCallback((id: string) => {
    void useChatStore.getState().deleteMessage(clientRef.current, id);
  }, []);
  const handleDeleteTurn = useCallback((ids: string[]) => {
    void useChatStore.getState().deleteTurnMessages(clientRef.current, ids);
  }, []);
  const handleJumpToProse = useCallback((proseAnchorKey: string) => {
    jumpToProseRef.current?.(proseAnchorKey);
  }, []);
  const handleSelectVersion = useCallback((vid: string) => {
    void useChatStore.getState().selectVersion(clientRef.current, vid);
  }, []);
  const handleA2uiAction = useCallback((actionText: string) => {
    setSendSignal((n) => n + 1);
    void useChatStore.getState().sendMessage(clientRef.current, actionText);
  }, []);
  const handleSelectModel = useCallback((id: string) => {
    void useChatStore.getState().selectModel(clientRef.current, id);
  }, []);
  const handleSendMessage = useCallback((text: string, extraParts?: ChatMessagePart[]) => {
    setSendSignal((n) => n + 1);
    return useChatStore.getState().sendMessage(clientRef.current, text, extraParts);
  }, []);
  const handleEnqueueMessage = useCallback(
    (parts: ChatMessagePart[]) => useChatStore.getState().enqueueMessage(clientRef.current, parts),
    [],
  );
  const handleStopAndSendPending = useCallback((pid: string) => {
    setSendSignal((n) => n + 1);
    return useChatStore.getState().stopAndSendPending(clientRef.current, pid);
  }, []);
  const handlePromotePending = useCallback(
    (pid: string) => useChatStore.getState().promotePending(clientRef.current, pid),
    [],
  );
  const handleDeletePending = useCallback(
    (pid: string) => useChatStore.getState().deletePending(clientRef.current, pid),
    [],
  );
  const handleStopCurrent = useCallback(
    () => useChatStore.getState().stopCurrent(clientRef.current),
    [],
  );
  const handleResolveApproval = useCallback(
    (reqId: string, allow: boolean, pattern?: string | null) =>
      useChatStore.getState().resolveApproval(clientRef.current, reqId, allow, pattern),
    [],
  );
  const handleAnswerQuestion = useCallback(
    (qId: string, ans: string) =>
      useChatStore.getState().answerQuestion(clientRef.current, qId, ans),
    [],
  );

  const handleOpenSubagent = useCallback(
    (sid: string) => {
      const meta = useChatStore.getState().activeSubagents.find((x) => x.id === sid) ?? null;
      setViewMode("chat");
      void useChatStore.getState().selectSession(clientRef.current, sid, meta);
    },
    [setViewMode],
  );

  const activeModel = chat.models.find((m) => m.id === chat.selectedModelId) ?? null;
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId
      ? chat.generatingSessions[chat.activeSessionId]
      : chat.generatingSessions["__new__"],
  );
  const [userProfile, setUserProfile] = useState(() => readCachedUserProfile(activeNodeId));
  const userAvatarUrl = useUserAvatarUrl(
    client,
    activeNodeId,
    Boolean(userProfile.hasAvatar),
    userProfile.avatarVersion ?? "",
  );

  const profileRev = usePageCacheStore(
    (s) => (s.scopeRevisions.user_profile ?? 0) + (s.scopeRevisions.all ?? 0),
  );

  useEffect(() => {
    setUserProfile(readCachedUserProfile(activeNodeId));
    const onProfileUpdated = (ev: Event) => {
      const detail = (
        ev as CustomEvent<{
          name: string;
          persona: string;
          hasAvatar?: boolean;
          avatarVersion?: string;
        }>
      ).detail;
      if (detail) setUserProfile(detail);
    };
    window.addEventListener("mio:user-profile-updated", onProfileUpdated);
    if (!client) {
      return () => {
        window.removeEventListener("mio:user-profile-updated", onProfileUpdated);
      };
    }
    const capturedNodeId = activeNodeId;
    let cancelled = false;
    client
      .getUserProfile()
      .then((p) => {
        if (cancelled || useNodeStore.getState().activeNodeId !== capturedNodeId) return;
        setUserProfile({
          name: p.name?.trim() || "Mio 用户",
          persona: p.persona ?? "",
          hasAvatar: Boolean(p.hasAvatar),
          avatarVersion: p.avatarVersion ?? "",
        });
      })
      .catch(() => {
        if (!cancelled && useNodeStore.getState().activeNodeId === capturedNodeId) {
          setUserProfile(readCachedUserProfile(capturedNodeId));
        }
      });
    return () => {
      cancelled = true;
      window.removeEventListener("mio:user-profile-updated", onProfileUpdated);
    };
  }, [client, activeNodeId, profileRev]);

  const subagentTitleMap = useMemo(() => {
    const map: Record<string, string> = {};
    for (const sub of chat.activeSubagents) {
      map[sub.id] = sub.title || sub.id;
    }
    return map;
  }, [chat.activeSubagents]);

  const activeSession = findActiveSession(chat);
  const effectiveSessionConfig = useMemo(
    () =>
      resolveEffectiveSessionConfig({
        activeSessionId: chat.activeSessionId,
        activeWorkspaceId: chat.activeWorkspaceId,
        sessions: chat.sessions,
        activeSubagents: chat.activeSubagents,
        viewedSubagent: chat.viewedSubagent,
        globalConfig: chat.globalConfig,
        workspaceConfigs: chat.workspaceConfigs,
        draftConfigByWorkspace: chat.draftConfigByWorkspace,
      }),
    [
      chat.activeSessionId,
      chat.activeWorkspaceId,
      chat.sessions,
      chat.activeSubagents,
      chat.viewedSubagent,
      chat.globalConfig,
      chat.workspaceConfigs,
      chat.draftConfigByWorkspace,
    ],
  );
  const activeAssistantId = activeSession
    ? (activeSession.assistantId || null)
    : (effectiveSessionConfig.defaultAssistantId || null);
  const displayRegexScripts = useDisplayRegexScripts({
    effectiveConfig: effectiveSessionConfig,
    assistantId: activeAssistantId,
  });
  const activeWorkspaceId =
    activeSession?.config?.workspaceId || effectiveSessionConfig.workspaceId || chat.activeWorkspaceId || null;
  const boundAssistantName = useMemo(() => {
    if (!activeAssistantId) return undefined;
    return chat.assistants.find((a) => a.id === activeAssistantId)?.name || undefined;
  }, [activeAssistantId, chat.assistants]);
  const activeSubagentBanner =
    chat.viewedSubagent ??
    (activeSession && (activeSession.sessionType === "SUBAGENT" || activeSession.parentSessionId)
      ? activeSession
      : null);

  const bannerRetryTargetId = useMemo(
    () =>
      resolveBannerRetryMessageId({
        connected,
        hasClient: Boolean(client),
        activeSessionId: chat.activeSessionId,
        bannerError: chat.bannerError,
        bannerErrorRetry: chat.bannerErrorRetry,
        isGenerating: isGeneratingCurrent,
        messages: chat.messages,
      }),
    [
      connected,
      client,
      chat.activeSessionId,
      chat.bannerError,
      chat.bannerErrorRetry,
      isGeneratingCurrent,
      chat.messages,
    ],
  );

  const chatViewActive = viewMode === "chat";
  const observerActive = viewMode === "observer";
  const traceActive = viewMode === "trace";
  const statsActive = viewMode === "stats";
  const inspector = useChatProcessInspector({
    activeNodeId,
    activeSessionId: chat.activeSessionId,
    visible,
    chatViewActive,
  });
  const showSubagentBanner = Boolean(activeSubagentBanner && chatViewActive);
  const hasTopFlowBanner = Boolean(chat.bannerError || showSubagentBanner);

  return (
    <div className="relative z-10 flex min-w-0 flex-1 flex-col overflow-hidden">
      {hasTopFlowBanner && (
        <div className="z-20 flex shrink-0 flex-col gap-2 px-4 pb-1 pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-compact))] sm:px-6">
          {chat.bannerError && (
            <Surface
              slot="float"
              opaque
              role="alert"
              className="mx-auto flex w-full max-w-[var(--mio-chat-column)] items-center justify-between gap-2 rounded-mio-lg border-[var(--mio-danger)]/40 px-3.5 py-2 text-mio-sm text-[var(--mio-danger)]"
            >
              <span className="min-w-0 flex-1 truncate" title={chat.bannerError}>
                {chat.bannerError}
              </span>
              <div className="flex shrink-0 items-center gap-1.5">
                {bannerRetryTargetId && (
                  <Button
                    variant="danger"
                    size="xs"
                    pill
                    onClick={() =>
                      void useChatStore.getState().regenerateMessage(client, bannerRetryTargetId)
                    }
                  >
                    <AppIcons.Regenerate className="h-3 w-3 shrink-0" />
                    <span>重试</span>
                  </Button>
                )}
                <IconButton label="关闭提示" size="sm" onClick={chat.clearError}>
                  <AppIcons.Close className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            </Surface>
          )}

          {showSubagentBanner && activeSubagentBanner && (
            <Surface
              slot="float"
              opaque
              className="mx-auto flex w-full max-w-[var(--mio-chat-column)] items-center justify-between gap-2 rounded-mio-lg border-[var(--mio-accent)]/35 px-3.5 py-2 text-mio-sm"
            >
              <div className="flex min-w-0 items-center gap-2">
                <AppIcons.Agent className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                <span className="truncate font-medium text-[var(--mio-text)]">
                  子代理会话 · {activeSubagentBanner.title || activeSubagentBanner.id}
                </span>
              </div>
              {activeSubagentBanner.parentSessionId && (
                <button
                  type="button"
                  onClick={() =>
                    void useChatStore
                      .getState()
                      .selectSession(client, activeSubagentBanner.parentSessionId ?? null)
                  }
                  className="mio-tactile inline-flex shrink-0 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)]/85 px-2.5 py-1 text-mio-xs font-medium text-[var(--mio-accent-soft-fg)]"
                >
                  <AppIcons.Back className="h-3.5 w-3.5" />
                  <span>返回父会话</span>
                </button>
              )}
            </Surface>
          )}
        </div>
      )}

      <div
        style={hasTopFlowBanner ? ({ "--mio-top-bar-inset": "0px" } as CSSProperties) : undefined}
        className="relative flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden"
      >
        {chatViewActive && (
          <div className="pointer-events-none absolute left-1/2 top-[calc(var(--mio-top-bar-inset)+var(--mio-space-compact))] z-20 flex w-[calc(100%-32px)] max-w-[var(--mio-chat-column)] -translate-x-1/2 flex-col gap-2">
            <WorkspaceHooksBanner workspaceId={activeWorkspaceId} inline />
            <WorkspaceProjectSkillsBanner workspaceId={activeWorkspaceId} inline />
          </div>
        )}

        <div
          aria-hidden={!chatViewActive}
          className={
            chatViewActive
              ? "mio-view-fade relative flex min-h-0 min-w-0 flex-1 overflow-hidden"
              : "hidden"
          }
        >
          <div
            ref={chatStageRef}
            className={
              isLiveContentChrome
                ? "relative min-h-0 min-w-0 flex-1 overflow-hidden"
                : "relative flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden"
            }
          >
            <MessageTimeline
              sessionId={chat.activeSessionId}
              messages={chat.messages}
              models={chat.models}
              selectedModelId={chat.selectedModelId}
              assistantName={boundAssistantName}
              userName={userProfile.name}
              userAvatarUrl={userAvatarUrl}
              displayRegexScripts={displayRegexScripts}
              versions={chat.versions}
              liveReply={chat.liveReply}
              liveStats={chat.liveStats}
              liveView={chat.liveView}
              sessionBusy={isGeneratingCurrent}
              loading={chat.loadingTimeline}
              autoFollow={autoScroll}
              sendSignal={sendSignal}
              bottomInset={isLiveContentChrome ? composerHeight + 36 : 20}
              visible={visible && chatViewActive}
              scrollElementRef={timelineScrollRef}
              inspectedTurnHeadId={inspector.inspectorOpen ? inspector.inspectedTurnHeadId : null}
              onOpenProcess={inspector.handleOpenProcess}
              onProcessTurnsChange={inspector.handleProcessTurnsChange}
              onDeleteTurn={handleDeleteTurn}
              jumpToProseRef={jumpToProseRef}
              onRegenerate={connected && client ? handleRegenerateMessage : undefined}
              onEditMessage={handleEditMessage}
              onResetAfter={handleResetAfterMessage}
              onUnfoldSummary={handleUnfoldSummary}
              onDelete={handleDeleteMessage}
              onSelectVersion={handleSelectVersion}
              onA2uiAction={handleA2uiAction}
            />

            <ChatColumnResizeHandles
              stageRef={chatStageRef}
              scrollElementRef={timelineScrollRef}
            />

            <ComposerBar
              activeSessionId={chat.activeSessionId}
              visible={visible && chatViewActive}
              subagentTitleMap={subagentTitleMap}
              models={chat.models}
              selectedModelId={chat.selectedModelId}
              generating={isGeneratingCurrent}
              hasLiveParts={Boolean(chat.liveReply && chat.liveReply.parts.length > 0)}
              liveView={chat.liveView}
              disabled={!connected}
              approvals={chat.pendingApprovals}
              questions={chat.pendingQuestions}
              activeGoal={chat.activeGoal}
              todos={chat.todos}
              pendingQueue={chat.pendingQueue}
              onHeightChange={setComposerHeight}
              onSelectModel={handleSelectModel}
              onSend={handleSendMessage}
              onEnqueue={handleEnqueueMessage}
              onStopAndSendPending={handleStopAndSendPending}
              onPromotePending={handlePromotePending}
              onDeletePending={handleDeletePending}
              onStop={handleStopCurrent}
              onResolveApproval={handleResolveApproval}
              onAnswerQuestion={handleAnswerQuestion}
            />
          </div>

          <TurnProcessHost
            open={inspector.inspectorOpen}
            visible={visible && chatViewActive}
            tier={inspectorTier}
            viewportWidth={viewportWidth}
            turn={inspector.activeTurn}
            turnIndex={inspector.activeTurnIndex}
            turnCount={inspector.turnCount}
            followLive={inspector.followLive}
            onToggleFollowLive={inspector.handleToggleFollowLive}
            onSelectRelativeTurn={inspector.handleSelectRelativeTurn}
            onJumpToProse={handleJumpToProse}
            onClose={inspector.handleClose}
          />
        </div>

      {(observerActive || visitedViews.has("observer")) && (
        <div
          aria-hidden={!observerActive}
          className={observerActive ? "mio-view-fade flex min-h-0 flex-1 overflow-hidden" : "hidden"}
        >
          <SessionObserverView
            sessionId={chat.activeSessionId}
            messages={chat.messages}
            liveReply={observerActive ? chat.liveReply : null}
            activeModel={activeModel}
            permissionMode={resolveEffectivePermission(chat)}
            visible={visible && observerActive}
            onOpenSubagent={handleOpenSubagent}
          />
        </div>
      )}

      {(traceActive || visitedViews.has("trace")) && (
        <div
          aria-hidden={!traceActive}
          className={traceActive ? "mio-view-fade flex min-h-0 flex-1 overflow-hidden" : "hidden"}
        >
          <SessionTraceView sessionId={chat.activeSessionId} visible={visible && traceActive} />
        </div>
      )}

      {(statsActive || visitedViews.has("stats")) && (
        <div
          aria-hidden={!statsActive}
          className={statsActive ? "mio-view-fade flex min-h-0 flex-1 overflow-hidden" : "hidden"}
        >
          <SessionStatsView
            sessionId={chat.activeSessionId}
            messages={chat.messages}
            activeModel={activeModel}
            visible={visible && statsActive}
          />
        </div>
      )}
      </div>
    </div>
  );
}
