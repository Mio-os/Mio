import { AppIcons, Button, IconButton, Surface } from "@/designsystem";
import { startTransition, useEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  resolveBannerRetryMessageId,
  resolveEffectiveSessionConfig,
  useChatStore,
} from "@/store/chatStore";
import { useNavStore, type SessionViewMode } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { ChatColumnResizeHandles } from "./ChatColumnResizeHandles";
import { ComposerBar } from "./composer/ComposerBar";
import { readCachedUserProfile } from "./sidebar/UserProfileModal";
import { MessageTimeline } from "./timeline/MessageTimeline";
import { useDisplayRegexScripts } from "./useDisplayRegexScripts";
import { SessionObserverView } from "./views/SessionObserverView";
import { SessionStatsView } from "./views/SessionStatsView";
import { SessionTraceView } from "./views/SessionTraceView";
import { WorkspaceHooksBanner } from "./WorkspaceHooksBanner";

interface ChatPageProps {
  connected: boolean;
  visible?: boolean;
}

/**
 * 工作主舞台（底层画布由外壳 Layer 0 统一剪裁承载；已访问子视图采用轻量热保活，隐藏时零轮询/零动画开销）。
 */
export function ChatPage({ connected, visible = true }: ChatPageProps) {
  const client = useNodeStore((s) => s.client);
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      activeWorkspaceId: s.activeWorkspaceId,
      sessions: s.sessions,
      models: s.models,
      selectedModelId: s.selectedModelId,
      assistants: s.assistants,
      globalConfig: s.globalConfig,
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
  const viewMode = useNavStore((s) => s.sessionViewMode);
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const [composerHeight, setComposerHeight] = useState(128);
  const [sendSignal, setSendSignal] = useState(0);
  const chatStageRef = useRef<HTMLDivElement>(null);
  const timelineScrollRef = useRef<HTMLDivElement>(null);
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

  // 空闲错峰预挂实况/轨迹/统计子视图（visible=false 时零 SSE、零轮询，首次切入 0ms 瞬开）
  useEffect(() => {
    const queue: SessionViewMode[] = ["observer", "trace", "stats"];
    let idx = 0;
    let cancelled = false;
    let timer: number | null = null;
    let idleId: number | null = null;

    const mountNext = () => {
      if (cancelled || idx >= queue.length) return;
      const target = queue[idx++];
      const run = () => {
        if (cancelled) return;
        startTransition(() => {
          setVisitedViews((prev) => {
            if (prev.has(target)) return prev;
            const next = new Set(prev);
            next.add(target);
            return next;
          });
        });
        if (idx < queue.length) {
          timer = window.setTimeout(mountNext, 340);
        }
      };
      if (typeof window.requestIdleCallback === "function") {
        idleId = window.requestIdleCallback(run, { timeout: 2200 });
      } else {
        timer = window.setTimeout(run, 180);
      }
    };

    timer = window.setTimeout(mountNext, 1600);
    return () => {
      cancelled = true;
      if (idleId !== null && typeof window.cancelIdleCallback === "function") {
        window.cancelIdleCallback(idleId);
      }
      if (timer !== null) window.clearTimeout(timer);
    };
  }, []);

  const activeModel = chat.models.find((m) => m.id === chat.selectedModelId) ?? null;
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId
      ? chat.generatingSessions[chat.activeSessionId]
      : chat.generatingSessions["__new__"],
  );
  const [userProfile, setUserProfile] = useState(() => readCachedUserProfile());
  const [userAvatarUrl, setUserAvatarUrl] = useState<string | null>(null);

  const profileRev = usePageCacheStore(
    (s) => (s.scopeRevisions.user_profile ?? 0) + (s.scopeRevisions.all ?? 0),
  );

  useEffect(() => {
    if (!client) {
      setUserProfile({ name: "Mio 用户", persona: "", hasAvatar: false, avatarVersion: "" });
      setUserAvatarUrl(null);
      return;
    }
    let cancelled = false;
    client
      .getUserProfile()
      .then((p) => {
        if (cancelled) return;
        setUserProfile({
          name: p.name?.trim() || "Mio 用户",
          persona: p.persona ?? "",
          hasAvatar: Boolean(p.hasAvatar),
          avatarVersion: p.avatarVersion ?? "",
        });
      })
      .catch(() => {
        if (!cancelled) {
          setUserProfile({ name: "Mio 用户", persona: "", hasAvatar: false, avatarVersion: "" });
        }
      });
    const onProfileUpdated = (ev: Event) => {
      const detail = (ev as CustomEvent<{ name: string; persona: string; hasAvatar?: boolean; avatarVersion?: string }>).detail;
      if (detail) setUserProfile(detail);
    };
    window.addEventListener("mio:user-profile-updated", onProfileUpdated);
    return () => {
      cancelled = true;
      window.removeEventListener("mio:user-profile-updated", onProfileUpdated);
    };
  }, [client, profileRev]);

  useEffect(() => {
    if (!client || !userProfile.hasAvatar) {
      setUserAvatarUrl(null);
      return;
    }
    let cancelled = false;
    let url: string | null = null;
    setUserAvatarUrl(null);
    client
      .fetchUserAvatarBlob()
      .then((blob) => {
        if (cancelled) return;
        url = URL.createObjectURL(blob);
        setUserAvatarUrl(url);
      })
      .catch(() => {
        if (!cancelled) setUserAvatarUrl(null);
      });
    return () => {
      cancelled = true;
      if (url) URL.revokeObjectURL(url);
    };
  }, [client, userProfile.hasAvatar, userProfile.avatarVersion]);

  const subagentTitleMap = useMemo(() => {
    const map: Record<string, string> = {};
    for (const sub of chat.activeSubagents) {
      map[sub.id] = sub.title || sub.id;
    }
    return map;
  }, [chat.activeSubagents]);

  const activeMainSession = chat.activeSessionId
    ? chat.sessions.find((s) => s.id === chat.activeSessionId) ?? null
    : null;
  const effectiveSessionConfig = useMemo(
    () =>
      resolveEffectiveSessionConfig({
        activeSessionId: chat.activeSessionId,
        activeWorkspaceId: chat.activeWorkspaceId,
        sessions: chat.sessions,
        globalConfig: chat.globalConfig,
      }),
    [chat.activeSessionId, chat.activeWorkspaceId, chat.sessions, chat.globalConfig],
  );
  const activeAssistantId =
    activeMainSession?.assistantId || chat.globalConfig?.defaultAssistantId || null;
  const displayRegexScripts = useDisplayRegexScripts({
    effectiveConfig: effectiveSessionConfig,
    assistantId: activeAssistantId,
  });
  const activeWorkspaceId =
    activeMainSession?.config?.workspaceId || chat.activeWorkspaceId || null;
  const boundAssistantName = useMemo(() => {
    if (!activeAssistantId) return undefined;
    return chat.assistants.find((a) => a.id === activeAssistantId)?.name || undefined;
  }, [activeAssistantId, chat.assistants]);
  const activeSubagentBanner =
    chat.viewedSubagent ??
    (activeMainSession && (activeMainSession.sessionType === "SUBAGENT" || activeMainSession.parentSessionId)
      ? activeMainSession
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
  const showSubagentBanner = Boolean(activeSubagentBanner && chatViewActive);
  const hasTopFlowBanner = Boolean(chat.bannerError || showSubagentBanner);

  return (
    <div className="relative z-10 flex min-w-0 flex-1 flex-col overflow-hidden">
      {hasTopFlowBanner && (
        <div className="z-20 flex shrink-0 flex-col gap-2 px-4 pb-1 pt-[calc(var(--mio-top-bar-inset,54px)+10px)] sm:px-6">
          {chat.bannerError && (
            <Surface
              slot="float"
              opaque
              role="alert"
              className="mx-auto flex w-full max-w-[var(--mio-chat-column)] items-center justify-between gap-2 rounded-[14px] border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3.5 py-2 text-[12.5px] text-[var(--mio-danger)]"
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
              className="mx-auto flex w-full max-w-[var(--mio-chat-column)] items-center justify-between gap-2 rounded-[14px] border-[var(--mio-accent)]/35 px-3.5 py-2 text-[12.5px]"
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
                  className="mio-tactile inline-flex shrink-0 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)]/85 px-2.5 py-1 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]"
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
          <WorkspaceHooksBanner
            workspaceId={activeWorkspaceId}
            topOffsetClass="top-[calc(var(--mio-top-bar-inset,54px)+10px)]"
          />
        )}

        <div
          ref={chatStageRef}
          aria-hidden={!chatViewActive}
          className={chatViewActive ? "mio-view-fade relative min-h-0 flex-1 overflow-hidden" : "hidden"}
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
          bottomInset={composerHeight + 36}
          visible={visible && chatViewActive}
          scrollElementRef={timelineScrollRef}
          onRegenerate={
            connected && client
              ? (id) => void useChatStore.getState().regenerateMessage(client, id)
              : undefined
          }
          onEditMessage={(id, text) => useChatStore.getState().editMessage(client, id, text)}
          onResetAfter={(id) => void useChatStore.getState().resetAfterMessage(client, id)}
          onUnfoldSummary={(summaryId) => void useChatStore.getState().unfoldSummary(client, summaryId)}
          onDelete={(id) => void useChatStore.getState().deleteMessage(client, id)}
          onSelectVersion={(vid) => void useChatStore.getState().selectVersion(client, vid)}
          onA2uiAction={(actionText) => {
            setSendSignal((n) => n + 1);
            void useChatStore.getState().sendMessage(client, actionText);
          }}
        />

        <ChatColumnResizeHandles
          stageRef={chatStageRef}
          scrollElementRef={timelineScrollRef}
        />

        <ComposerBar
          activeSessionId={chat.activeSessionId}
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
          onSelectModel={(id) => void useChatStore.getState().selectModel(client, id)}
          onSend={(text, extraParts) => {
            setSendSignal((n) => n + 1);
            return useChatStore.getState().sendMessage(client, text, extraParts);
          }}
          onEnqueue={(parts) => useChatStore.getState().enqueueMessage(client, parts)}
          onStopAndSendPending={(pid) => {
            setSendSignal((n) => n + 1);
            return useChatStore.getState().stopAndSendPending(client, pid);
          }}
          onPromotePending={(pid) => useChatStore.getState().promotePending(client, pid)}
          onDeletePending={(pid) => useChatStore.getState().deletePending(client, pid)}
          onStop={() => useChatStore.getState().stopCurrent(client)}
          onResolveApproval={(reqId, allow, pattern) =>
            useChatStore.getState().resolveApproval(client, reqId, allow, pattern)
          }
          onAnswerQuestion={(qId, ans) => useChatStore.getState().answerQuestion(client, qId, ans)}
        />
      </div>

      {visitedViews.has("observer") && (
        <div
          aria-hidden={!observerActive}
          className={observerActive ? "mio-view-fade flex min-h-0 flex-1 overflow-hidden" : "hidden"}
        >
          <SessionObserverView
            sessionId={chat.activeSessionId}
            messages={chat.messages}
            liveReply={chat.liveReply}
            activeModel={activeModel}
            permissionMode={chat.sessionPermission}
            visible={visible && observerActive}
            onOpenSubagent={(sid) => {
              const meta = chat.activeSubagents.find((x) => x.id === sid) ?? null;
              setViewMode("chat");
              void useChatStore.getState().selectSession(client, sid, meta);
            }}
          />
        </div>
      )}

      {visitedViews.has("trace") && (
        <div
          aria-hidden={!traceActive}
          className={traceActive ? "mio-view-fade flex min-h-0 flex-1 overflow-hidden" : "hidden"}
        >
          <SessionTraceView sessionId={chat.activeSessionId} visible={visible && traceActive} />
        </div>
      )}

      {visitedViews.has("stats") && (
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
