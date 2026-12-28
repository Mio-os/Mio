import { AppIcons, IconButton, Surface, useActiveStylePack, Z_CLASS } from "@/designsystem";
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type MutableRefObject } from "react";
import type { RegexScript } from "@/api/configTypes";
import type { ChatMessage, LiveDisplayStats, LiveViewInfo, ModelInfo } from "@/api/types";
import type { LiveReplyOverlay } from "@/store/chatStore";
import { useEffectiveBackground, usePreferencesStore } from "@/store/preferencesStore";
import { ListAnchorProvider } from "./ListAnchorContext";
import { EventTriggerCard } from "./EventTriggerCard";
import { MessageBubble } from "./MessageBubble";
import { isCriticalLiveViewStatus, resolveTurnStreamingTailStatus } from "./messageBubbleHelpers";
import {
  DesktopTurnPresentationCache,
  type ProcessTurnSummary,
} from "./turnGrouping";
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
  inspectedTurnHeadId?: string | null;
  onOpenProcess?: (turnHeadMessageId: string) => void;
  onProcessTurnsChange?: (turns: ProcessTurnSummary[]) => void;
  onDeleteTurn?: (messageIds: string[]) => void;
  jumpToProseRef?: MutableRefObject<((proseAnchorKey: string) => void) | null>;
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
 * - 正向列表 + 单消息单列表项（按 Turn 聚合单头像、流程胶囊与纯正文批次气泡，历史前缀零重读）；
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
  inspectedTurnHeadId = null,
  onOpenProcess,
  onProcessTurnsChange,
  onDeleteTurn,
  jumpToProseRef,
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
  const activeStylePack = useActiveStylePack();
  const isLiveContentChrome = activeStylePack.chromeMeta.bleedsLiveContent;
  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const readTopInset = useCallback(() => {
    if (!isLiveContentChrome) return 0;
    if (typeof window !== "undefined" && typeof getComputedStyle === "function") {
      const target = scrollContainerRef.current ?? document.documentElement;
      const parsed = Number.parseFloat(getComputedStyle(target).getPropertyValue("--mio-top-bar-inset"));
      if (Number.isFinite(parsed)) return parsed;
      for (let cur: HTMLElement | null = scrollContainerRef.current; cur; cur = cur.parentElement) {
        const inlineVal = Number.parseFloat(cur.style.getPropertyValue("--mio-top-bar-inset"));
        if (Number.isFinite(inlineVal)) return inlineVal;
      }
      const rootVal = Number.parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--mio-top-bar-inset"));
      if (Number.isFinite(rootVal)) return rootVal;
    }
    return activeStylePack.chromeMeta.topBarHeightPx;
  }, [isLiveContentChrome, activeStylePack.chromeMeta.topBarHeightPx]);
  const [topInset, setTopInset] = useState(readTopInset);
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
    topInset,
    bottomInset,
    scrollElementRef,
  });

  // 60Hz 流式前缀缓存：仅在最后一个硬边界后的活跃回合内重算呈现计划，历史前缀 .parts 零重读
  const turnPresentationCacheRef = useRef<DesktopTurnPresentationCache | null>(null);
  if (!turnPresentationCacheRef.current) {
    turnPresentationCacheRef.current = new DesktopTurnPresentationCache();
  }
  const turnPresentationResult = useMemo(
    () =>
      turnPresentationCacheRef.current!.resolve(
        scroll.visibleItems,
        assistantHeaderMode,
        selectedModelId,
        sessionBusy,
      ),
    [scroll.visibleItems, assistantHeaderMode, selectedModelId, sessionBusy],
  );

  const lastProcessEmitRef = useRef<{ cb: ((turns: ProcessTurnSummary[]) => void) | null; sig: string }>({
    cb: null,
    sig: "",
  });
  const processTurns = turnPresentationResult.processTurns;
  useEffect(() => {
    if (!onProcessTurnsChange) return;
    const sig = processTurns
      .map((t) => {
        const act = t.timeline.activity;
        const actKey =
          act.kind === "tooling"
            ? `${act.kind}:${act.name}:${act.status}:${act.argsBytes}`
            : act.kind === "hooking"
              ? `${act.kind}:${act.title}`
              : act.kind;
        const entriesKey = t.timeline.entries
          .map((e) => {
            if (e.kind === "step") {
              const p = e.part;
              if (p.type === "thinking") return `${e.key}:${p.content.length}:${p.finishedAt ?? 0}`;
              if (p.type === "tool") {
                return `${e.key}:${p.status ?? ""}:${p.running ? 1 : 0}:${p.jobId ?? ""}:${p.arguments.length}:${p.content.length}:${e.pairedImages.length}`;
              }
              return `${e.key}:${p.running ? 1 : 0}:${p.status ?? ""}:${p.detail?.length ?? 0}`;
            }
            if (e.kind === "prose_marker") return `${e.key}:${e.preview}`;
            return `${e.key}:${e.body.length}`;
          })
          .join(",");
        return `${t.turnHeadMessageId}:${t.isLiveStreaming ? 1 : 0}:${t.timeline.hasRunningStep ? 1 : 0}:${t.timeline.hasFailedStep ? 1 : 0}:${Math.round(t.timeline.thinkingSeconds * 10)}:${actKey}:${entriesKey}`;
      })
      .join("|");
    if (lastProcessEmitRef.current.cb === onProcessTurnsChange && lastProcessEmitRef.current.sig === sig) {
      return;
    }
    lastProcessEmitRef.current = { cb: onProcessTurnsChange, sig };
    onProcessTurnsChange(processTurns);
  }, [onProcessTurnsChange, processTurns]);

  const flashTimerRef = useRef<number | null>(null);
  const flashedNodeRef = useRef<HTMLElement | null>(null);
  const hasScrollHost = !loading && allItems.length > 0;
  useLayoutEffect(() => {
    const sync = () => setTopInset(readTopInset());
    sync();
    window.addEventListener("resize", sync);
    return () => window.removeEventListener("resize", sync);
  }, [readTopInset, hasScrollHost]);
  const setScrollNode = useCallback(
    (node: HTMLDivElement | null) => {
      scrollContainerRef.current = node;
      scroll.setScrollNode(node);
    },
    [scroll.setScrollNode],
  );

  useEffect(() => {
    if (!jumpToProseRef) return;
    jumpToProseRef.current = (proseAnchorKey: string) => {
      const container = scrollContainerRef.current;
      if (!container) return;
      const nodes = container.querySelectorAll<HTMLElement>("[data-prose-anchor]");
      let target: HTMLElement | null = null;
      for (const el of nodes) {
        if (el.getAttribute("data-prose-anchor") === proseAnchorKey) {
          target = el;
          break;
        }
      }
      if (!target) return;
      scroll.anchorActions.enterReading();
      const reduceMotion =
        typeof window !== "undefined" &&
        typeof window.matchMedia === "function" &&
        window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      if (typeof target.scrollIntoView === "function") {
        target.scrollIntoView({
          behavior: reduceMotion ? "auto" : "smooth",
          block: "center",
        });
      }
      if (flashedNodeRef.current) {
        flashedNodeRef.current.classList.remove("mio-prose-anchor-flash");
      }
      if (flashTimerRef.current !== null) {
        window.clearTimeout(flashTimerRef.current);
      }
      target.classList.remove("mio-prose-anchor-flash");
      void target.offsetWidth;
      target.classList.add("mio-prose-anchor-flash");
      flashedNodeRef.current = target;
      flashTimerRef.current = window.setTimeout(() => {
        target.classList.remove("mio-prose-anchor-flash");
        if (flashedNodeRef.current === target) flashedNodeRef.current = null;
        flashTimerRef.current = null;
      }, 1100);
    };
    return () => {
      jumpToProseRef.current = null;
      if (flashTimerRef.current !== null) {
        window.clearTimeout(flashTimerRef.current);
        flashTimerRef.current = null;
      }
      if (flashedNodeRef.current) {
        flashedNodeRef.current.classList.remove("mio-prose-anchor-flash");
        flashedNodeRef.current = null;
      }
    };
  }, [jumpToProseRef, scroll.anchorActions]);

  if (loading) {
    return (
      <div
        className={
          isLiveContentChrome
            ? "flex h-full w-full items-center justify-center"
            : "flex min-h-0 w-full flex-1 items-center justify-center"
        }
      >
        <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
      </div>
    );
  }

  if (allItems.length === 0) {
    return <div className={isLiveContentChrome ? "h-full w-full" : "min-h-0 w-full flex-1"} />;
  }

  const lastProcessTurn = processTurns[processTurns.length - 1];
  const tailTurnHasRunningStep = Boolean(
    lastProcessTurn?.isLiveStreaming && lastProcessTurn.timeline.hasRunningStep,
  );
  const liveReplyRendered = Boolean(
    liveReply &&
      turnPresentationResult.rows.some((r, i) => scroll.visibleItems[i]?.streaming && r.renderRow),
  );
  const showBottomLiveStatus =
    sessionBusy &&
    (!liveReply || !liveReplyRendered) &&
    (!tailTurnHasRunningStep || isCriticalLiveViewStatus(liveView));
  const bottomLiveStatus = showBottomLiveStatus
    ? resolveTurnStreamingTailStatus(false, false, liveView)
    : null;
  let lastRenderedIdx = -1;
  for (let i = turnPresentationResult.rows.length - 1; i >= 0; i--) {
    if (turnPresentationResult.rows[i]?.renderRow !== false) {
      lastRenderedIdx = i;
      break;
    }
  }

  const showNavPill = showMessageNav && scroll.userMessageIds.length > 0;
  const showTopFadeOverlay = !isLiveContentChrome && (bgMode === "default" || bgMode === "solid");
  const topFadeStyle =
    bgMode === "solid" && bgSolidColor
      ? ({ "--mio-top-fade-color": bgSolidColor } as CSSProperties)
      : undefined;

  return (
    <ListAnchorProvider value={scroll.anchorActions}>
      <div
        className={
          isLiveContentChrome
            ? "relative flex h-full w-full flex-col"
            : "relative flex min-h-0 w-full flex-1 flex-col pt-[var(--mio-top-bar-inset)]"
        }
      >
        {showTopFadeOverlay && (
          <div
            aria-hidden="true"
            style={topFadeStyle}
            className={`mio-scroll-top-fade-overlay pointer-events-none absolute left-0 ${Z_CLASS.content}`}
          />
        )}
        <div
          ref={setScrollNode}
          onScroll={scroll.handleScroll}
          onWheel={scroll.handleWheel}
          onTouchStart={scroll.handleTouchStart}
          onTouchMove={scroll.handleTouchMove}
          onTouchEnd={scroll.handleTouchEnd}
          onTouchCancel={scroll.handleTouchEnd}
          style={
            isLiveContentChrome
              ? {
                  paddingTop: "calc(var(--mio-top-bar-inset) + var(--mio-space-lg))",
                  paddingBottom: `${bottomInset}px`,
                }
              : { paddingBottom: "var(--mio-space-xl)" }
          }
          className={`mio-scroll-reserved min-h-0 flex-1 pl-4 pr-mio-compact sm:pl-6 sm:pr-mio-xl ${isLiveContentChrome ? "" : "pt-4"}`.trim()}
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
                  className="mio-tactile cursor-pointer rounded-mio-pill px-3.5 py-1 text-mio-sm text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                >
                  加载更早消息（剩余 {scroll.hiddenOlderCount} 条）
                </Surface>
              </div>
            )}

            {scroll.visibleItems.map((item, idx) => {
              const row = turnPresentationResult.rows[idx];
              if (row && !row.renderRow) return null;
              const modelInfo = item.message.modelId
                ? modelMap.get(item.message.modelId)
                : undefined;
              const isLastRendered = idx === lastRenderedIdx;
              const messageDepth = hasDepthDependentRegex ? scroll.visibleItems.length - 1 - idx : 0;
              const isGreeting = !hasUserMessage && item.message.role === "Assistant";
              const hasDownstreamMessages = row
                ? row.turnEndIndex < scroll.visibleItems.length - 1
                : idx < scroll.visibleItems.length - 1;
              return (
                <div
                  key={item.key}
                  data-message-id={item.message.id}
                  className="mio-message-row"
                  style={
                    isLastRendered && scroll.resolvedStageMinH > 0
                      ? { minHeight: `${scroll.resolvedStageMinH}px` }
                      : undefined
                  }
                >
                  <div>
                    {row?.isEventTrigger ? (
                      row.suppressStandaloneEventCard ? null : (
                        <EventTriggerCard message={item.message} showDateTime={showDateTime} />
                      )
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
                        showAssistantHeader={row?.showAssistantHeader}
                        isTurnContinuation={row?.isTurnContinuation}
                        hasDownstreamMessages={hasDownstreamMessages}
                        streaming={item.streaming}
                        sessionBusy={sessionBusy}
                        turnPresentation={row}
                        inspected={Boolean(
                          inspectedTurnHeadId &&
                            row?.turnHeadMessageId === inspectedTurnHeadId &&
                            row.turnTimeline.hasProcess,
                        )}
                        onOpenProcess={onOpenProcess}
                        onDeleteTurn={onDeleteTurn}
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

            {bottomLiveStatus && (
              <div
                className={`flex select-none items-center gap-2 px-1 py-2.5 text-mio-sm font-medium ${
                  bottomLiveStatus.tone === "danger"
                    ? "text-[var(--mio-danger)]"
                    : bottomLiveStatus.tone === "muted"
                      ? "text-[var(--mio-text-muted)]"
                      : "text-[var(--mio-accent)]"
                }`}
              >
                <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--mio-accent)]" />
                <span className="truncate">{bottomLiveStatus.label}</span>
              </div>
            )}
          </div>
        </div>

        <div
          style={{ bottom: isLiveContentChrome ? `${bottomInset}px` : "var(--mio-space-lg)" }}
          className={`pointer-events-none absolute right-4 ${Z_CLASS.floating} flex flex-col items-center gap-2 sm:right-7`}
        >
          {showNavPill && (
            <Surface slot="pill" className="pointer-events-auto flex flex-col items-center gap-0.5 rounded-mio-pill p-1">
              <IconButton
                label="上一条提问"
                shape="circle"
                onClick={() => scroll.jumpRelativeUser(-1)}
                className="h-8 w-8 text-[var(--mio-text)]"
              >
                <AppIcons.ChevronLeft className="h-4 w-4 rotate-90" />
              </IconButton>
              <IconButton
                label="下一条提问"
                shape="circle"
                onClick={() => scroll.jumpRelativeUser(1)}
                className="h-8 w-8 text-[var(--mio-text)]"
              >
                <AppIcons.ChevronRight className="h-4 w-4 rotate-90" />
              </IconButton>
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
            className={`mio-tactile inline-flex h-10 w-10 select-none items-center justify-center rounded-mio-pill text-[var(--mio-text)] transition-[opacity,transform] duration-mio-fast ${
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
