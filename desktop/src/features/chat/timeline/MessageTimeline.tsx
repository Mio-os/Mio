import { AppIcons, Surface } from "@/designsystem";
import { useMemo, useRef, type CSSProperties, type MutableRefObject } from "react";
import type { RegexScript } from "@/api/configTypes";
import type { ChatMessage, LiveDisplayStats, LiveViewInfo, ModelInfo } from "@/api/types";
import type { LiveReplyOverlay } from "@/store/chatStore";
import { useEffectiveBackground, usePreferencesStore } from "@/store/preferencesStore";
import { ListAnchorProvider } from "./ListAnchorContext";
import { EventTriggerCard } from "./EventTriggerCard";
import { MessageBubble } from "./MessageBubble";
import { computeDesktopTurnStep, scanDesktopTurnMeta, type DesktopTurnRowMeta } from "./turnGrouping";
import { useTimelineScroll, type TimelineRenderItem } from "./useTimelineScroll";

interface MessageTimelineProps {
  sessionId?: string | null;
  messages: ChatMessage[];
  models: ModelInfo[];
  selectedModelId?: string;
  assistantName?: string;
  userName?: string;
  userAvatarUrl?: string | null;
  displayRegexScripts?: readonly RegexScript[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  liveStats?: LiveDisplayStats | null;
  liveView?: LiveViewInfo | null;
  sessionBusy?: boolean;
  loading: boolean;
  autoFollow: boolean;
  sendSignal?: number;
  bottomInset?: number;
  visible?: boolean;
  scrollElementRef?: MutableRefObject<HTMLDivElement | null>;
  onRegenerate?: (messageId: string) => void;
  onEditMessage: (messageId: string, text: string) => Promise<boolean>;
  onResetAfter: (messageId: string) => void;
  onUnfoldSummary: (summaryId: string) => void;
  onDelete: (messageId: string) => void;
  onSelectVersion: (versionId: string) => void;
  onA2uiAction: (actionText: string) => void;
}

/**
 * 桌面端主聊天单轨时间线视图壳：
 * - 正向列表 + 单消息单列表项（按 Turn 聚合单头像、分流 EventTriggerCard，历史切片 Turn 元信息零重读）；
 * - 滚动物理引擎与防跳约束收口至 `useTimelineScroll`（Vercel `use-stick-to-bottom` + 安卓 `FollowState`/`TopStageAnchor`/`SavedScroll`）。
 */
export function MessageTimeline({
  sessionId = null,
  messages,
  models,
  selectedModelId,
  assistantName,
  userName,
  userAvatarUrl = null,
  displayRegexScripts,
  versions,
  liveReply,
  liveStats = null,
  liveView = null,
  sessionBusy = false,
  loading,
  autoFollow,
  sendSignal = 0,
  bottomInset = 152,
  visible = true,
  scrollElementRef,
  onRegenerate,
  onEditMessage,
  onResetAfter,
  onUnfoldSummary,
  onDelete,
  onSelectVersion,
  onA2uiAction,
}: MessageTimelineProps) {
  const pinUserMessage = usePreferencesStore((s) => s.pinUserMessage);
  const showMessageNav = usePreferencesStore((s) => s.showMessageNav);
  const assistantHeaderMode = usePreferencesStore((s) => s.assistantHeaderMode);
  const showDateTime = usePreferencesStore((s) => s.showDateTime);
  const { bgMode, bgSolidColor } = useEffectiveBackground();

  const modelMap = useMemo(() => {
    const map = new Map<string, ModelInfo>();
    for (const m of models) map.set(m.id, m);
    return map;
  }, [models]);

  const hasUserMessage = useMemo(
    () => messages.some((m) => m.role === "User"),
    [messages],
  );

  // 仅当存在带深度窗口（minDepth/maxDepth）的显示正则脚本时，历史消息才依赖动态 messageDepth；否则恒传 0 保活 React.memo
  const hasDepthDependentRegex = useMemo(
    () =>
      Boolean(
        displayRegexScripts?.some(
          (s) =>
            !s.disabled &&
            ((s.minDepth != null && s.minDepth >= 0) || (s.maxDepth != null && s.maxDepth >= 0)),
        ),
      ),
    [displayRegexScripts],
  );

  // 乐观用户消息（optimistic-*）对账升格为服务端真 ID（user_<reqId>）时复用原 React key，
  // 杜绝用户气泡 DOM 销毁重建导致选中态、复制态与过渡动画瞬断。
  const keyScopeRef = useRef<{
    sessionId: string | null;
    prevIds: Set<string>;
    prevOptimisticUserKeys: string[];
    adoptedKeys: Map<string, string>;
  }>({
    sessionId,
    prevIds: new Set(),
    prevOptimisticUserKeys: [],
    adoptedKeys: new Map(),
  });

  // 历史消息列表与实时尾回复解耦：流式每 token 仅更新 liveReply，绝不对全量历史 messages 重复执行 4 遍 O(M) 扫描。
  const persistedItems = useMemo<TimelineRenderItem[]>(() => {
    const scope = keyScopeRef.current;
    const isCrossSessionSwitch =
      (scope.sessionId !== null && scope.sessionId !== sessionId) ||
      (sessionId === null && messages.length === 0);
    if (isCrossSessionSwitch) {
      scope.adoptedKeys.clear();
      scope.prevIds = new Set();
      scope.prevOptimisticUserKeys = [];
    }
    scope.sessionId = sessionId;

    const currentIds = new Set(messages.map((m) => m.id));
    if (scope.prevOptimisticUserKeys.length > 0) {
      const vanishedOptKeys = scope.prevOptimisticUserKeys.filter((id) => !currentIds.has(id));
      if (vanishedOptKeys.length > 0) {
        const newlyAddedRealUsers = messages.filter(
          (m) =>
            m.role === "User" &&
            !m.id.startsWith("optimistic-") &&
            !scope.prevIds.has(m.id) &&
            !scope.adoptedKeys.has(m.id),
        );
        const pairCount = Math.min(vanishedOptKeys.length, newlyAddedRealUsers.length);
        for (let i = 0; i < pairCount; i++) {
          scope.adoptedKeys.set(newlyAddedRealUsers[i].id, vanishedOptKeys[i]);
        }
      }
    }
    scope.prevIds = currentIds;
    scope.prevOptimisticUserKeys = messages
      .filter((m) => m.role === "User" && m.id.startsWith("optimistic-"))
      .map((m) => m.id);

    return messages.map((m) => ({
      key: scope.adoptedKeys.get(m.id) ?? m.id,
      message: m,
      streaming: false,
    }));
  }, [sessionId, messages]);

  const allItems = useMemo<TimelineRenderItem[]>(() => {
    if (!liveReply) return persistedItems;
    const liveMsg: ChatMessage = {
      id: liveReply.replyId,
      role: "Assistant",
      parts: liveReply.parts,
      slotOrder: 0,
      versionIndex: 0,
      isSelected: true,
      source: "user",
      modelId: selectedModelId || undefined,
      createdAt: liveReply.startedAt,
    };
    const replacingId = liveReply.replacingMessageId;
    let existingIdx = -1;
    for (let i = persistedItems.length - 1; i >= 0; i--) {
      const id = persistedItems[i].message.id;
      if (id === liveReply.replyId || (replacingId && id === replacingId)) {
        existingIdx = i;
        break;
      }
    }
    if (existingIdx >= 0) {
      const out = replacingId ? persistedItems.slice(0, existingIdx + 1) : persistedItems.slice();
      out[existingIdx] = { key: liveReply.replyId, message: liveMsg, streaming: true };
      return out;
    }
    return [...persistedItems, { key: liveReply.replyId, message: liveMsg, streaming: true }];
  }, [persistedItems, liveReply, selectedModelId]);

  const scroll = useTimelineScroll({
    sessionId,
    allItems,
    loading,
    visible,
    autoFollow,
    pinUserMessage,
    sendSignal,
    bottomInset,
    scrollElementRef,
  });

  // 仅对落库可见历史切片扫描 Turn 元信息（流式增量只追加/更新末尾 liveReply 时零重读历史消息 parts，保活 React.memo）
  const liveReplyId = liveReply?.replyId ?? null;
  const replacingMessageId = liveReply?.replacingMessageId ?? null;
  const persistedTurnScan = useMemo(() => {
    const startIdx = Math.min(scroll.hiddenOlderCount, messages.length);
    let endIdx = messages.length;
    if (liveReplyId) {
      const existingIdx = messages.findIndex(
        (m) => m.id === liveReplyId || (Boolean(replacingMessageId) && m.id === replacingMessageId),
      );
      if (existingIdx >= 0 && existingIdx >= startIdx) {
        endIdx = existingIdx;
      }
    }
    const persistedSlice: Array<{ message: ChatMessage; streaming: boolean }> = [];
    for (let i = startIdx; i < endIdx; i++) {
      persistedSlice.push({ message: messages[i], streaming: false });
    }
    return scanDesktopTurnMeta(persistedSlice, assistantHeaderMode, selectedModelId);
  }, [messages, scroll.hiddenOlderCount, liveReplyId, replacingMessageId, assistantHeaderMode, selectedModelId]);

  const turnMeta = useMemo<DesktopTurnRowMeta[]>(() => {
    if (persistedTurnScan.meta.length === scroll.visibleItems.length) {
      return persistedTurnScan.meta;
    }
    const out = persistedTurnScan.meta.slice();
    let state = persistedTurnScan.endState;
    for (let i = persistedTurnScan.meta.length; i < scroll.visibleItems.length; i++) {
      const step = computeDesktopTurnStep(
        scroll.visibleItems[i].message,
        assistantHeaderMode,
        selectedModelId,
        state,
      );
      out.push(step.row);
      state = step.nextState;
    }
    return out;
  }, [persistedTurnScan, scroll.visibleItems, assistantHeaderMode, selectedModelId]);

  if (loading) {
    return (
      <div className="flex h-full w-full items-center justify-center">
        <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
      </div>
    );
  }

  if (allItems.length === 0) {
    return <div className="h-full w-full" />;
  }

  const showNavPill = showMessageNav && scroll.userMessageIds.length > 0;
  const showTopFadeOverlay = bgMode === "default" || bgMode === "solid";
  const topFadeStyle =
    bgMode === "solid" && bgSolidColor
      ? ({ "--mio-top-fade-color": bgSolidColor } as CSSProperties)
      : undefined;

  return (
    <ListAnchorProvider value={scroll.anchorActions}>
      <div className="relative flex h-full w-full flex-col pt-[var(--mio-top-bar-inset)]">
        {showTopFadeOverlay && (
          <div
            aria-hidden="true"
            style={topFadeStyle}
            className="mio-scroll-top-fade-overlay pointer-events-none absolute left-0 z-10"
          />
        )}
        <div
          ref={scroll.setScrollNode}
          onScroll={scroll.handleScroll}
          onWheel={scroll.handleWheel}
          onTouchStart={scroll.handleTouchStart}
          onTouchMove={scroll.handleTouchMove}
          onTouchEnd={scroll.handleTouchEnd}
          onTouchCancel={scroll.handleTouchEnd}
          style={{ paddingBottom: `${bottomInset}px` }}
          className="mio-scroll-reserved min-h-0 flex-1 pl-4 pr-mio-compact pt-4 sm:pl-6 sm:pr-mio-xl"
        >
          <div
            ref={scroll.setContentNode}
            className="mx-auto flex w-full max-w-[var(--mio-chat-column)] flex-col"
          >
            {scroll.hiddenOlderCount > 0 && (
              <div className="mb-3 flex justify-center">
                <Surface
                  as="button"
                  type="button"
                  slot="pill"
                  onClick={scroll.loadOlderWindow}
                  className="mio-tactile cursor-pointer rounded-full px-3.5 py-1 text-mio-sm text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                >
                  加载更早消息（剩余 {scroll.hiddenOlderCount} 条）
                </Surface>
              </div>
            )}

            {scroll.visibleItems.map((item, idx) => {
              const rowMeta = turnMeta[idx];
              const modelInfo = item.message.modelId
                ? modelMap.get(item.message.modelId)
                : undefined;
              const isLast = idx === scroll.visibleItems.length - 1;
              const messageDepth = hasDepthDependentRegex ? scroll.visibleItems.length - 1 - idx : 0;
              const isGreeting = !hasUserMessage && item.message.role === "Assistant";
              const hasDownstreamMessages = !isLast;
              return (
                <div
                  key={item.key}
                  data-message-id={item.message.id}
                  className="mio-message-row"
                  style={
                    isLast && scroll.resolvedStageMinH > 0
                      ? { minHeight: `${scroll.resolvedStageMinH}px` }
                      : undefined
                  }
                >
                  <div>
                    {rowMeta?.isEventTrigger ? (
                      <EventTriggerCard message={item.message} showDateTime={showDateTime} />
                    ) : (
                      <MessageBubble
                        message={item.message}
                        modelLabel={modelInfo ? modelInfo.name || modelInfo.wireId : undefined}
                        modelWireId={modelInfo?.wireId}
                        assistantName={assistantName}
                        userName={userName}
                        userAvatarUrl={userAvatarUrl}
                        displayRegexScripts={displayRegexScripts}
                        messageDepth={messageDepth}
                        liveUsage={item.streaming ? liveStats?.usage : undefined}
                        liveStats={item.streaming ? liveStats?.stats : undefined}
                        liveView={item.streaming ? liveView : undefined}
                        versions={isGreeting ? versions[item.message.id] : undefined}
                        isGreeting={isGreeting}
                        showAssistantHeader={rowMeta?.showAssistantHeader}
                        isTurnContinuation={rowMeta?.isTurnContinuation}
                        hasDownstreamMessages={hasDownstreamMessages}
                        streaming={item.streaming}
                        sessionBusy={sessionBusy}
                        onRegenerate={onRegenerate}
                        onEditMessage={onEditMessage}
                        onResetAfter={onResetAfter}
                        onUnfoldSummary={onUnfoldSummary}
                        onDelete={onDelete}
                        onSelectVersion={onSelectVersion}
                        onA2uiAction={onA2uiAction}
                      />
                    )}
                  </div>
                </div>
              );
            })}

            {sessionBusy && !liveReply && (
              <div className="flex select-none items-center gap-2 px-1 py-2.5 text-mio-sm font-medium text-[var(--mio-accent)]">
                <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin" />
                <span className="truncate">
                  {liveView?.retry
                    ? `正在重试 ${liveView.retry.attempt}/${liveView.retry.maxAttempts}${liveView.retry.reason ? ` · ${liveView.retry.reason}` : ""}`
                    : (liveView?.phase ?? "").toUpperCase() === "COMPACTING"
                      ? "正在压缩上下文…"
                      : "等待模型响应…"}
                </span>
              </div>
            )}
          </div>
        </div>

        <div
          style={{ bottom: `${bottomInset}px` }}
          className="pointer-events-none absolute right-4 z-20 flex flex-col items-center gap-2 sm:right-7"
        >
          {showNavPill && (
            <Surface slot="pill" className="pointer-events-auto flex flex-col items-center gap-0.5 rounded-full p-1">
              <button
                type="button"
                onClick={() => scroll.jumpRelativeUser(-1)}
                aria-label="上一条提问"
                title="上一条提问"
                className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text)]"
              >
                <AppIcons.ChevronLeft className="h-4 w-4 rotate-90" />
              </button>
              <button
                type="button"
                onClick={() => scroll.jumpRelativeUser(1)}
                aria-label="下一条提问"
                title="下一条提问"
                className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text)]"
              >
                <AppIcons.ChevronRight className="h-4 w-4 rotate-90" />
              </button>
            </Surface>
          )}

          {/* 常驻上树预热毛玻璃图层：仅切 opacity/transform/pointer-events，消除首滚离底中途冷挂载掉帧 */}
          <Surface
            as="button"
            type="button"
            slot="pill"
            aria-label="回到底部"
            aria-hidden={!scroll.showJumpBottom}
            tabIndex={scroll.showJumpBottom ? 0 : -1}
            disabled={!scroll.showJumpBottom}
            onClick={scroll.handleJumpBottom}
            className={`mio-tactile inline-flex h-10 w-10 select-none items-center justify-center rounded-full text-[var(--mio-text)] transition-[opacity,transform] duration-150 ${
              scroll.showJumpBottom
                ? "pointer-events-auto translate-y-0 cursor-pointer opacity-100"
                : "pointer-events-none translate-y-1.5 opacity-0"
            }`}
          >
            <AppIcons.JumpToBottom className="h-5 w-5" />
          </Surface>
        </div>
      </div>
    </ListAnchorProvider>
  );
}
