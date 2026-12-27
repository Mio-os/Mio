import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type MutableRefObject,
  type TouchEvent as ReactTouchEvent,
  type WheelEvent as ReactWheelEvent,
} from "react";
import { useStickToBottom } from "use-stick-to-bottom";
import type { ChatMessage } from "@/api/types";
import {
  FollowState,
  REENGAGE_THRESHOLD_PX,
  SETTLE_OVERHANG_PX,
  ScrollAnchorTracker,
  findMessageRow,
  getOverhangPx,
  readSavedScroll,
  scrollContainerTo,
} from "./chatScrollEngine";
import type { ListAnchorActions } from "./ListAnchorContext";
import { TOP_STAGE_MAX_PEEK_PX, TopStageAnchor } from "./topStageAnchor";
import { isDesktopEventTrigger } from "./turnGrouping";

export interface TimelineRenderItem {
  key: string;
  message: ChatMessage;
  streaming: boolean;
}

export const VISIBLE_WINDOW_INITIAL = 80;
const VISIBLE_WINDOW_STEP = 40;
const TOP_PREPEND_TRIGGER_PX = 160;

export interface UseTimelineScrollOptions {
  sessionId: string | null;
  allItems: TimelineRenderItem[];
  loading: boolean;
  visible: boolean;
  autoFollow: boolean;
  pinUserMessage: boolean;
  sendSignal: number; topInset?: number;
  bottomInset: number;
  scrollElementRef?: MutableRefObject<HTMLDivElement | null>;
}

/**
 * 桌面端主聊天统一滚动控制器（Vercel `use-stick-to-bottom` 速度弹簧 + 安卓 `FollowState` / `TopStageAnchor` / `SavedScroll` / 窗口分页）。
 */
export function useTimelineScroll({
  sessionId,
  allItems,
  loading,
  visible,
  autoFollow,
  pinUserMessage,
  sendSignal, topInset = 0,
  bottomInset,
  scrollElementRef,
}: UseTimelineScrollOptions) {
  const followRef = useRef<FollowState>(new FollowState(autoFollow));
  const topStageRef = useRef<TopStageAnchor>(new TopStageAnchor());
  const localScrollRef = useRef<HTMLDivElement | null>(null);
  const localContentRef = useRef<HTMLDivElement | null>(null);
  const lastScrollTopRef = useRef(0);
  const prevRawScrollTopRef = useRef(0);
  const syncScrollTop = (top: number) => { lastScrollTopRef.current = top; prevRawScrollTopRef.current = top; };
  const lastProgrammaticWriteRef = useRef(0);
  const restoredSessionRef = useRef<string | null>(null);
  const prevSessionIdRef = useRef<string | null>(sessionId);
  const draftHasSentRef = useRef(false);
  const pinTokenRef = useRef(0);
  const loadingRef = useRef(loading);
  loadingRef.current = loading;
  const sendSignalRef = useRef(sendSignal);
  sendSignalRef.current = sendSignal;
  const prevSendSignalRef = useRef(sendSignal);
  const pendingSendRef = useRef(false);
  const prependAnchorRef = useRef<{ prevScrollHeight: number; prevScrollTop: number } | null>(null);
  const anchorTrackerRef = useRef<ScrollAnchorTracker>(new ScrollAnchorTracker(sessionId));
  const prevVisibleRef = useRef(visible);
  if (prevVisibleRef.current && !visible) {
    // 切页渲染期、父容器尚未提交 display:none 前抓拍最后阅读锚点（幂等、无 setState/DOM 变更）
    anchorTrackerRef.current.flush();
  }
  prevVisibleRef.current = visible;

  const [visibleCount, setVisibleCount] = useState(VISIBLE_WINDOW_INITIAL);
  const [showJumpBottom, setShowJumpBottom] = useState(false);
  const [stageMinHeightPx, setStageMinHeightPx] = useState(0);

  const policyRef = useRef({ autoFollow, pinUserMessage, visible, topInset, bottomInset });
  policyRef.current = { autoFollow, pinUserMessage, visible, topInset, bottomInset };

  const stick = useStickToBottom({
    initial: false,
    resize: "smooth",
    damping: 0.7,
    stiffness: 0.05,
    mass: 1.25,
    targetScrollTop: (target, { scrollElement }) => {
      const { autoFollow: allowAuto, visible: isVis } = policyRef.current;
      if (!isVis || !allowAuto || !followRef.current.isFollowing) {
        return scrollElement.scrollTop;
      }
      if (topStageRef.current.holdsTailInStage(getOverhangPx(scrollElement))) {
        return scrollElement.scrollTop;
      }
      return target;
    },
  });

  const { scrollRef: stickScrollRef, contentRef: stickContentRef, scrollToBottom, stopScroll } = stick;

  const setScrollNode = useCallback(
    (node: HTMLDivElement | null) => {
      anchorTrackerRef.current.attachElement(node);
      localScrollRef.current = node;
      syncScrollTop(node?.scrollTop ?? 0);
      stickScrollRef(node);
      if (scrollElementRef) scrollElementRef.current = node;
    },
    [stickScrollRef, scrollElementRef],
  );

  const setContentNode = useCallback(
    (node: HTMLDivElement | null) => {
      localContentRef.current = node;
      stickContentRef(node);
    },
    [stickContentRef],
  );

  const hiddenOlderCount = Math.max(0, allItems.length - visibleCount);
  const visibleItems = useMemo(
    () => (hiddenOlderCount > 0 ? allItems.slice(hiddenOlderCount) : allItems),
    [allItems, hiddenOlderCount],
  );
  const visibleItemsRef = useRef(visibleItems);
  visibleItemsRef.current = visibleItems;
  const hasTimelineContent = !loading && visibleItems.length > 0;

  const syncJumpButton = useCallback((el: HTMLElement | null) => {
    if (!el || el.clientHeight === 0) {
      setShowJumpBottom(false);
      return;
    }
    const canScrollDown = getOverhangPx(el) > REENGAGE_THRESHOLD_PX;
    setShowJumpBottom(!followRef.current.isFollowing && canScrollDown);
  }, []);

  const loadOlderWindow = useCallback(() => {
    if (hiddenOlderCount <= 0) return;
    const el = localScrollRef.current;
    if (el) {
      prependAnchorRef.current = {
        prevScrollHeight: el.scrollHeight,
        prevScrollTop: el.scrollTop,
      };
    }
    setVisibleCount((n) => n + VISIBLE_WINDOW_STEP);
  }, [hiddenOlderCount]);

  // 头部前插更早历史后同帧补偿 scrollTop，确保当前视口内容 0px 纹丝不动
  useLayoutEffect(() => {
    const pending = prependAnchorRef.current;
    const el = localScrollRef.current;
    if (!pending || !el) return;
    prependAnchorRef.current = null;
    const delta = el.scrollHeight - pending.prevScrollHeight;
    if (delta > 0) {
      lastProgrammaticWriteRef.current = performance.now();
      el.scrollTop = pending.prevScrollTop + delta;
      syncScrollTop(el.scrollTop);
    }
  }, [visibleItems.length]);

  useLayoutEffect(() => {
    const prevSessionId = prevSessionIdRef.current;
    prevSessionIdRef.current = sessionId;
    const cleanupSession = anchorTrackerRef.current.beginSession(sessionId);

    const isDraftAdoption =
      prevSessionId === null &&
      sessionId !== null &&
      !loadingRef.current &&
      visibleItemsRef.current.length > 0 &&
      (draftHasSentRef.current ||
        pendingSendRef.current ||
        sendSignalRef.current > prevSendSignalRef.current ||
        topStageRef.current.isActive ||
        visibleItemsRef.current.some((it) => it.message.id.startsWith("optimistic-")));

    if (sessionId === null) {
      draftHasSentRef.current = false;
    }

    if (isDraftAdoption) {
      // 懒建草稿首发转正（null -> realId）：沿用当前舞台、滚动位与窗口，严禁误作跨会话清场。
      draftHasSentRef.current = false;
      restoredSessionRef.current = sessionId;
      return cleanupSession;
    }

    pinTokenRef.current += 1;
    topStageRef.current.clear();
    setStageMinHeightPx(0);
    setVisibleCount(VISIBLE_WINDOW_INITIAL);
    restoredSessionRef.current = null;
    return cleanupSession;
  }, [sessionId]);

  useLayoutEffect(() => {
    anchorTrackerRef.current.syncOwnedMessages(
      sessionId,
      loading,
      visibleItems.map((it) => it.message.id),
    );
  }, [sessionId, loading, visibleItems]);

  useLayoutEffect(() => {
    if (!visible) return;
    return () => {
      anchorTrackerRef.current.flush();
    };
  }, [visible]);

  useEffect(() => () => anchorTrackerRef.current.dispose(), []);

  useEffect(() => {
    if (!pinUserMessage && topStageRef.current.isActive) {
      topStageRef.current.clear();
      setStageMinHeightPx(0);
    }
  }, [pinUserMessage]);

  useEffect(() => {
    if (!autoFollow) {
      stopScroll();
      followRef.current.startDetached();
      syncJumpButton(localScrollRef.current);
    }
  }, [autoFollow, stopScroll, syncJumpButton]);

  // 首帧按 SavedScroll 精准复原阅读位或直落最新底
  useLayoutEffect(() => {
    if (loading || !visible || visibleItems.length === 0) return;
    const restoreKey = sessionId ?? "__default__";
    if (restoredSessionRef.current === restoreKey) return;
    const el = localScrollRef.current;
    if (!el) return;
    restoredSessionRef.current = restoreKey;

    const saved = readSavedScroll(sessionId);
    if (saved && saved.kind === "anchor") {
      const targetRow = findMessageRow(el, saved.messageId);
      if (targetRow) {
        stopScroll();
        followRef.current.startDetached();
        lastProgrammaticWriteRef.current = performance.now();
        el.scrollTop = Math.max(0, targetRow.offsetTop + saved.offsetPx);
        syncScrollTop(el.scrollTop);
        syncJumpButton(el);
        return;
      }
    }

    lastProgrammaticWriteRef.current = performance.now();
    if (autoFollow) {
      followRef.current.follow();
      void scrollToBottom("instant");
      syncScrollTop(el.scrollTop);
    } else {
      followRef.current.startDetached();
      el.scrollTop = el.scrollHeight;
      syncScrollTop(el.scrollTop);
    }
    syncJumpButton(el);
  }, [loading, visible, sessionId, visibleItems.length, autoFollow, scrollToBottom, stopScroll, syncJumpButton]);

  const anchorActions = useMemo<ListAnchorActions>(
    () => ({
      onManualExpand: () => {
        stopScroll();
        topStageRef.current.unpin();
        followRef.current.pauseForExpansion();
        syncJumpButton(localScrollRef.current);
      },
      onManualCollapse: () => {
        const el = localScrollRef.current;
        if (!el || !policyRef.current.autoFollow) return;
        if (followRef.current.onManualCollapse(getOverhangPx(el))) {
          void scrollToBottom({ animation: "instant", preserveScrollPosition: false });
        }
        syncJumpButton(el);
      },
      enterReading: () => {
        stopScroll();
        topStageRef.current.unpin();
        followRef.current.holdRead();
        syncJumpButton(localScrollRef.current);
      },
    }),
    [stopScroll, scrollToBottom, syncJumpButton],
  );

  // 鼠标在气泡内划词选中正文时立即锁入阅读态
  useEffect(() => {
    if (!visible) return;
    const onSelectionChange = () => {
      const el = localScrollRef.current;
      if (!el) return;
      const sel = window.getSelection?.();
      if (!sel || sel.isCollapsed || !sel.rangeCount) return;
      const node = sel.getRangeAt(0).commonAncestorContainer;
      if (el.contains(node)) anchorActions.enterReading();
    };
    document.addEventListener("selectionchange", onSelectionChange);
    return () => document.removeEventListener("selectionchange", onSelectionChange);
  }, [visible, anchorActions]);

  // 发送后同帧同步捕获 sendSignal 并执行安卓 2×2 行为矩阵（autoScroll × pinUserMessage）
  useLayoutEffect(() => {
    if (sendSignal > prevSendSignalRef.current) {
      prevSendSignalRef.current = sendSignal;
      pendingSendRef.current = true;
      if (sessionId === null) {
        draftHasSentRef.current = true;
      }
    }
    if (!pendingSendRef.current || visibleItems.length === 0) return;
    const lastUser = [...visibleItems]
      .reverse()
      .find((it) => it.message.role === "User" && !isDesktopEventTrigger(it.message));
    if (!lastUser) return;
    pendingSendRef.current = false;

    const el = localScrollRef.current;
    if (!el) return;

    if (pinUserMessage) {
      const pinToken = ++pinTokenRef.current;
      const stageH = Math.max(0, el.clientHeight - topInset - bottomInset);
      stopScroll();
      topStageRef.current.beginPin(lastUser.message.id, stageH);
      setStageMinHeightPx(topStageRef.current.lastRowMinHeightPx);
      if (autoFollow) followRef.current.follow();
      else followRef.current.startDetached();

      window.requestAnimationFrame(() => {
        if (pinTokenRef.current !== pinToken) return;
        const container = localScrollRef.current;
        if (!container) return;
        // 乐观用户消息可能已在 rAF 前升格为真实 user_<reqId>，优先读取最新接管的锚点 ID
        const activeAnchorId = topStageRef.current.messageId ?? lastUser.message.id;
        const row = findMessageRow(container, activeAnchorId);
        if (row) {
          const offset = topStageRef.current.computeAnchorOffset(
            row.offsetHeight,
            TOP_STAGE_MAX_PEEK_PX,
          );
          const targetTop = Math.max(0, row.offsetTop + offset - topInset - 12);
          lastProgrammaticWriteRef.current = performance.now();
          scrollContainerTo(container, targetTop, "smooth");
          syncScrollTop(container.scrollTop);
        }
        window.setTimeout(() => {
          if (pinTokenRef.current !== pinToken) return;
          const settledAnchorId = topStageRef.current.messageId ?? activeAnchorId;
          topStageRef.current.finishProgrammaticScroll(settledAnchorId, false);
          syncJumpButton(localScrollRef.current);
        }, 260);
      });
      return;
    }

    pinTokenRef.current += 1;
    topStageRef.current.clear();
    setStageMinHeightPx(0);
    lastProgrammaticWriteRef.current = performance.now();
    if (autoFollow) {
      followRef.current.follow();
      void scrollToBottom("smooth");
    } else {
      followRef.current.startDetached();
      scrollContainerTo(el, el.scrollHeight, "smooth");
      syncScrollTop(el.scrollTop);
    }
    syncJumpButton(el);
  }, [sessionId, visibleItems, sendSignal, pinUserMessage, autoFollow, topInset, bottomInset, scrollToBottom, stopScroll, syncJumpButton]);

  useLayoutEffect(() => {
    const anchorId = topStageRef.current.messageId;
    if (!anchorId || !anchorId.startsWith("optimistic-")) return;
    if (visibleItems.some((it) => it.message.id === anchorId)) return;
    const latestUser = [...visibleItems]
      .reverse()
      .find((it) => it.message.role === "User" && !isDesktopEventTrigger(it.message));
    if (latestUser) topStageRef.current.adoptMessageId(latestUser.message.id);
  }, [visibleItems]);

  // 内容高度变化时同步 TopStageAnchor 溢出交棒 + 收起缩回底带静默复跟（固定监听，不随流式分片反复拆建）
  useEffect(() => {
    const content = localContentRef.current;
    if (!visible || !hasTimelineContent || !content || typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(() => {
      const el = localScrollRef.current;
      if (!el) return;
      const clientHeight = el.clientHeight;
      if (clientHeight === 0) return;
      const overhang = Math.max(0, el.scrollHeight - el.scrollTop - clientHeight);
      const { autoFollow: allowAuto, bottomInset: curBottomInset } = policyRef.current;

      if (topStageRef.current.isActive) {
        const curItems = visibleItemsRef.current;
        const anchorId = topStageRef.current.messageId;
        const lastItem = curItems[curItems.length - 1];
        const anchorEl = anchorId ? findMessageRow(el, anchorId) : null;
        const lastEl = lastItem ? findMessageRow(el, lastItem.message.id) : null;
        const lastInner = lastEl?.firstElementChild as HTMLElement | null;
        const res = topStageRef.current.onLayout({
          viewportHeightPx: clientHeight,
          bottomPaddingPx: curBottomInset,
          anchorTopPx: anchorEl ? anchorEl.offsetTop : null,
          anchorNaturalHeightPx: anchorEl ? anchorEl.offsetHeight : 0,
          lastRowTopPx: lastEl ? lastEl.offsetTop : null,
          lastRowNaturalHeightPx: lastInner ? lastInner.offsetHeight : 0,
          lastRowIsAnchor: Boolean(anchorId && lastItem && lastItem.message.id === anchorId),
          overhangPx: overhang,
        });
        if (res.minHeightChanged) setStageMinHeightPx(topStageRef.current.lastRowMinHeightPx);
        if (res.overflowed && allowAuto && followRef.current.isFollowing) {
          void scrollToBottom({ animation: "smooth", preserveScrollPosition: false });
        }
      }

      if (allowAuto && !topStageRef.current.holdsTailInStage(overhang)) {
        if (followRef.current.onLayout(overhang)) {
          void scrollToBottom({ animation: "instant", preserveScrollPosition: false });
        }
      }
      setShowJumpBottom(!followRef.current.isFollowing && overhang > REENGAGE_THRESHOLD_PX);
    });
    ro.observe(content);
    return () => ro.disconnect();
  }, [visible, hasTimelineContent, scrollToBottom]);

  const touchStartRef = useRef<{ x: number; y: number } | null>(null);
  const detachForUpwardUserGesture = useCallback(() => {
    if (!followRef.current.isFollowing && !topStageRef.current.isActive) return;
    const el = localScrollRef.current;
    if (!el || el.scrollHeight <= el.clientHeight + 4) return;
    const overhang = Math.max(0, el.scrollHeight - el.scrollTop - el.clientHeight);
    stopScroll();
    topStageRef.current.unpin();
    followRef.current.onUserScroll(Math.max(overhang, 32), true);
    setShowJumpBottom(overhang > REENGAGE_THRESHOLD_PX);
  }, [stopScroll]);

  const handleWheel = useCallback(
    (e: ReactWheelEvent<HTMLDivElement>) => {
      if (e.deltaY < 0) detachForUpwardUserGesture();
    },
    [detachForUpwardUserGesture],
  );

  const handleTouchStart = useCallback((e: ReactTouchEvent<HTMLDivElement>) => {
    const t = e.touches.length === 1 ? e.touches[0] : null;
    touchStartRef.current = t ? { x: t.clientX, y: t.clientY } : null;
  }, []);

  const handleTouchMove = useCallback(
    (e: ReactTouchEvent<HTMLDivElement>) => {
      const start = touchStartRef.current;
      const t = e.touches.length === 1 ? e.touches[0] : null;
      if (!start || !t) { touchStartRef.current = null; return; }
      const dy = t.clientY - start.y;
      if (dy < 0) {
        touchStartRef.current = { x: t.clientX, y: t.clientY };
        return;
      }
      if (dy > 8 && dy > Math.abs(t.clientX - start.x)) {
        touchStartRef.current = { x: t.clientX, y: t.clientY };
        detachForUpwardUserGesture();
      }
    },
    [detachForUpwardUserGesture],
  );

  const handleTouchEnd = useCallback(() => { touchStartRef.current = null; }, []);

  const handleScroll = useCallback(() => {
    const el = localScrollRef.current;
    if (!el) return;
    const clientHeight = el.clientHeight;
    if (clientHeight === 0) return;
    const curTop = el.scrollTop;
    const overhang = Math.max(0, el.scrollHeight - curTop - clientHeight);
    const inProgrammaticGrace = performance.now() - lastProgrammaticWriteRef.current < 160;
    const isLibraryWriting =
      stick.state.ignoreScrollToTop === curTop || Boolean(stick.state.animation);

    if (!inProgrammaticGrace && !isLibraryWriting) {
      const prevRaw = prevRawScrollTopRef.current;
      const rawDelta = curTop - prevRaw;
      prevRawScrollTopRef.current = curTop;
      if ((rawDelta > 0 && lastScrollTopRef.current > prevRaw) || (rawDelta < 0 && lastScrollTopRef.current < prevRaw)) {
        lastScrollTopRef.current = prevRaw;
      }
      const delta = curTop - lastScrollTopRef.current;
      const movedUp = delta < -1.5;
      const movedDown = delta > 1.5 || (delta > 0 && overhang <= SETTLE_OVERHANG_PX);
      if (movedUp || movedDown) {
        lastScrollTopRef.current = curTop;
        if (movedUp) topStageRef.current.unpin();
        const changed = followRef.current.onUserScroll(overhang, movedUp);
        if (changed) {
          if (followRef.current.isFollowing && autoFollow) {
            void scrollToBottom({ animation: "smooth", preserveScrollPosition: false });
          } else if (!followRef.current.isFollowing) {
            stopScroll();
          }
        }
      }
    } else {
      syncScrollTop(curTop);
    }

    if (curTop < TOP_PREPEND_TRIGGER_PX && hiddenOlderCount > 0 && !prependAnchorRef.current) {
      loadOlderWindow();
    }

    // 滚动热路径零 querySelectorAll / getBoundingClientRect：原生 scrollend + 220ms 安全网混合落盘
    anchorTrackerRef.current.markDirty();
    setShowJumpBottom(!followRef.current.isFollowing && overhang > REENGAGE_THRESHOLD_PX);
  }, [stick.state, autoFollow, scrollToBottom, stopScroll, hiddenOlderCount, loadOlderWindow]);

  const handleJumpBottom = useCallback(() => {
    const el = localScrollRef.current;
    if (!el) return;
    topStageRef.current.unpin();
    setShowJumpBottom(false);
    lastProgrammaticWriteRef.current = performance.now();
    if (autoFollow) {
      followRef.current.follow();
      void scrollToBottom("smooth");
    } else {
      followRef.current.startDetached();
      scrollContainerTo(el, el.scrollHeight, "smooth");
      syncScrollTop(el.scrollTop);
    }
  }, [autoFollow, scrollToBottom]);

  const userMessageIds = useMemo(
    () =>
      visibleItems
        .filter((it) => it.message.role === "User" && !isDesktopEventTrigger(it.message))
        .map((it) => it.message.id),
    [visibleItems],
  );

  const jumpRelativeUser = useCallback(
    (delta: -1 | 1) => {
      const el = localScrollRef.current;
      if (!el || userMessageIds.length === 0) return;
      anchorActions.enterReading();
      const curTop = el.scrollTop + topInset + 12;
      const positions = userMessageIds
        .map((id) => { const row = findMessageRow(el, id); return row ? { id, top: row.offsetTop } : null; })
        .filter((x): x is { id: string; top: number } => x !== null);
      if (positions.length === 0) return;
      const target =
        delta < 0
          ? [...positions].reverse().find((p) => p.top < curTop - 8) ?? positions[0]
          : positions.find((p) => p.top > curTop + 8) ?? positions[positions.length - 1];
      lastProgrammaticWriteRef.current = performance.now();
      scrollContainerTo(el, Math.max(0, target.top - topInset - 12), "smooth");
      syncScrollTop(el.scrollTop);
    },
    [userMessageIds, topInset, anchorActions],
  );

  const lastVisibleItem = visibleItems[visibleItems.length - 1];
  const resolvedStageMinH =
    pinUserMessage && topStageRef.current.isActive
      ? Math.max(stageMinHeightPx, topStageRef.current.minHeightForLastRow(lastVisibleItem?.message.id ?? null))
      : 0;

  return {
    visibleItems, hiddenOlderCount, userMessageIds, showJumpBottom, resolvedStageMinH,
    anchorActions, setScrollNode, setContentNode, handleScroll, handleWheel,
    handleTouchStart, handleTouchMove, handleTouchEnd, handleJumpBottom, jumpRelativeUser, loadOlderWindow,
  };
}
