import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type MutableRefObject,
  type WheelEvent as ReactWheelEvent,
} from "react";
import { useStickToBottom } from "use-stick-to-bottom";
import type { ChatMessage } from "@/api/types";
import {
  FollowState,
  REENGAGE_THRESHOLD_PX,
  readSavedScroll,
  writeSavedScroll,
} from "./chatScrollEngine";
import type { ListAnchorActions } from "./ListAnchorContext";
import { TOP_STAGE_MAX_PEEK_PX, TopStageAnchor } from "./topStageAnchor";

export interface TimelineRenderItem {
  key: string;
  message: ChatMessage;
  streaming: boolean;
}

export const VISIBLE_WINDOW_INITIAL = 80;
const VISIBLE_WINDOW_STEP = 40;
const TOP_PREPEND_TRIGGER_PX = 160;
const SAVED_BOTTOM_BAND_PX = 8;

function getOverhangPx(el: HTMLElement): number {
  return Math.max(0, el.scrollHeight - el.scrollTop - el.clientHeight);
}

function escapeAttrValue(val: string): string {
  if (typeof CSS !== "undefined" && typeof CSS.escape === "function") {
    return CSS.escape(val);
  }
  return val.replace(/["\\]/g, "\\$&");
}

function findMessageRow(container: HTMLElement, messageId: string): HTMLElement | null {
  return container.querySelector<HTMLElement>(`[data-message-id="${escapeAttrValue(messageId)}"]`);
}

function scrollContainerTo(el: HTMLElement, top: number, behavior: ScrollBehavior) {
  if (typeof el.scrollTo === "function") {
    el.scrollTo({ top, behavior });
  } else {
    el.scrollTop = top;
  }
}

export interface UseTimelineScrollOptions {
  sessionId: string | null;
  allItems: TimelineRenderItem[];
  loading: boolean;
  visible: boolean;
  autoFollow: boolean;
  pinUserMessage: boolean;
  sendSignal: number;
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
  sendSignal,
  bottomInset,
  scrollElementRef,
}: UseTimelineScrollOptions) {
  const followRef = useRef<FollowState>(new FollowState(autoFollow));
  const topStageRef = useRef<TopStageAnchor>(new TopStageAnchor());
  const localScrollRef = useRef<HTMLDivElement | null>(null);
  const localContentRef = useRef<HTMLDivElement | null>(null);
  const lastScrollTopRef = useRef(0);
  const lastProgrammaticWriteRef = useRef(0);
  const restoredSessionRef = useRef<string | null>(null);
  const prevSendSignalRef = useRef(sendSignal);
  const pendingSendRef = useRef(false);
  const prependAnchorRef = useRef<{ prevScrollHeight: number; prevScrollTop: number } | null>(null);

  const [visibleCount, setVisibleCount] = useState(VISIBLE_WINDOW_INITIAL);
  const [showJumpBottom, setShowJumpBottom] = useState(false);
  const [stageMinHeightPx, setStageMinHeightPx] = useState(0);

  const policyRef = useRef({ autoFollow, pinUserMessage, visible, bottomInset });
  policyRef.current = { autoFollow, pinUserMessage, visible, bottomInset };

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
      localScrollRef.current = node;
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

  const syncJumpButton = useCallback((el: HTMLElement | null) => {
    if (!el || el.clientHeight === 0) {
      setShowJumpBottom(false);
      return;
    }
    const canScrollDown = getOverhangPx(el) > REENGAGE_THRESHOLD_PX;
    setShowJumpBottom(!followRef.current.isFollowing && canScrollDown);
  }, []);

  const recordSessionScroll = useCallback(
    (el: HTMLElement) => {
      if (!sessionId || el.clientHeight === 0) return;
      if (getOverhangPx(el) <= SAVED_BOTTOM_BAND_PX) {
        writeSavedScroll(sessionId, { kind: "bottom" });
        return;
      }
      const rows = el.querySelectorAll<HTMLElement>("[data-message-id]");
      const containerTop = el.getBoundingClientRect().top;
      for (const row of rows) {
        const rect = row.getBoundingClientRect();
        if (rect.bottom > containerTop + 8) {
          const mid = row.dataset.messageId;
          if (mid) {
            writeSavedScroll(sessionId, {
              kind: "anchor",
              messageId: mid,
              offsetPx: Math.round(containerTop - rect.top),
            });
          }
          return;
        }
      }
    },
    [sessionId],
  );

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
      lastScrollTopRef.current = el.scrollTop;
    }
  }, [visibleItems.length]);

  useEffect(() => {
    topStageRef.current.clear();
    setStageMinHeightPx(0);
    setVisibleCount(VISIBLE_WINDOW_INITIAL);
    restoredSessionRef.current = null;
  }, [sessionId]);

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
        lastScrollTopRef.current = el.scrollTop;
        syncJumpButton(el);
        return;
      }
    }

    lastProgrammaticWriteRef.current = performance.now();
    if (autoFollow) {
      followRef.current.follow();
      void scrollToBottom("instant");
    } else {
      followRef.current.startDetached();
      el.scrollTop = el.scrollHeight;
      lastScrollTopRef.current = el.scrollTop;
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
    }
    if (!pendingSendRef.current || visibleItems.length === 0) return;
    const lastUser = [...visibleItems].reverse().find((it) => it.message.role === "User");
    if (!lastUser) return;
    pendingSendRef.current = false;

    const el = localScrollRef.current;
    if (!el) return;

    if (pinUserMessage) {
      const stageH = Math.max(0, el.clientHeight - bottomInset);
      stopScroll();
      topStageRef.current.beginPin(lastUser.message.id, stageH);
      setStageMinHeightPx(topStageRef.current.lastRowMinHeightPx);
      if (autoFollow) followRef.current.follow();
      else followRef.current.startDetached();

      window.requestAnimationFrame(() => {
        const container = localScrollRef.current;
        if (!container) return;
        const row = findMessageRow(container, lastUser.message.id);
        if (row) {
          const offset = topStageRef.current.computeAnchorOffset(
            row.offsetHeight,
            TOP_STAGE_MAX_PEEK_PX,
          );
          const targetTop = Math.max(0, row.offsetTop + offset - 12);
          lastProgrammaticWriteRef.current = performance.now();
          scrollContainerTo(container, targetTop, "smooth");
          lastScrollTopRef.current = targetTop;
        }
        window.setTimeout(() => {
          topStageRef.current.finishProgrammaticScroll(lastUser.message.id, false);
          syncJumpButton(localScrollRef.current);
        }, 260);
      });
      return;
    }

    topStageRef.current.clear();
    setStageMinHeightPx(0);
    lastProgrammaticWriteRef.current = performance.now();
    if (autoFollow) {
      followRef.current.follow();
      void scrollToBottom("smooth");
    } else {
      followRef.current.startDetached();
      scrollContainerTo(el, el.scrollHeight, "smooth");
      lastScrollTopRef.current = el.scrollTop;
    }
    syncJumpButton(el);
  }, [visibleItems, sendSignal, pinUserMessage, autoFollow, bottomInset, scrollToBottom, stopScroll, syncJumpButton]);

  useEffect(() => {
    const anchorId = topStageRef.current.messageId;
    if (!anchorId || !anchorId.startsWith("optimistic-")) return;
    if (visibleItems.some((it) => it.message.id === anchorId)) return;
    const latestUser = [...visibleItems].reverse().find((it) => it.message.role === "User");
    if (latestUser) topStageRef.current.adoptMessageId(latestUser.message.id);
  }, [visibleItems]);

  // 内容高度变化时同步 TopStageAnchor 溢出交棒 + 收起缩回底带静默复跟
  useEffect(() => {
    const content = localContentRef.current;
    if (!visible || !content || typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(() => {
      const el = localScrollRef.current;
      if (!el || el.clientHeight === 0) return;
      const overhang = getOverhangPx(el);

      if (topStageRef.current.isActive) {
        const anchorId = topStageRef.current.messageId;
        const lastItem = visibleItems[visibleItems.length - 1];
        const anchorEl = anchorId ? findMessageRow(el, anchorId) : null;
        const lastEl = lastItem ? findMessageRow(el, lastItem.message.id) : null;
        const lastInner = lastEl?.firstElementChild as HTMLElement | null;
        const res = topStageRef.current.onLayout({
          viewportHeightPx: el.clientHeight,
          bottomPaddingPx: bottomInset,
          anchorTopPx: anchorEl ? anchorEl.offsetTop : null,
          anchorNaturalHeightPx: anchorEl ? anchorEl.offsetHeight : 0,
          lastRowTopPx: lastEl ? lastEl.offsetTop : null,
          lastRowNaturalHeightPx: lastInner ? lastInner.offsetHeight : 0,
          lastRowIsAnchor: Boolean(anchorId && lastItem && lastItem.message.id === anchorId),
          overhangPx: overhang,
        });
        if (res.minHeightChanged) setStageMinHeightPx(topStageRef.current.lastRowMinHeightPx);
        if (res.overflowed && autoFollow && followRef.current.isFollowing) {
          void scrollToBottom({ animation: "smooth", preserveScrollPosition: false });
        }
      }

      if (autoFollow && !topStageRef.current.holdsTailInStage(overhang)) {
        if (followRef.current.onLayout(overhang)) {
          void scrollToBottom({ animation: "instant", preserveScrollPosition: false });
        }
      }
      syncJumpButton(el);
    });
    ro.observe(content);
    return () => ro.disconnect();
  }, [visible, visibleItems, bottomInset, autoFollow, scrollToBottom, syncJumpButton]);

  const handleWheel = useCallback(
    (e: ReactWheelEvent<HTMLDivElement>) => {
      const el = localScrollRef.current;
      if (!el) return;
      if (e.deltaY < 0 && el.scrollHeight > el.clientHeight + 4) {
        stopScroll();
        topStageRef.current.unpin();
        followRef.current.onUserScroll(Math.max(getOverhangPx(el), 32), true);
        syncJumpButton(el);
      }
    },
    [stopScroll, syncJumpButton],
  );

  const handleScroll = useCallback(() => {
    const el = localScrollRef.current;
    if (!el || el.clientHeight === 0) return;
    const prevTop = lastScrollTopRef.current;
    const curTop = el.scrollTop;
    lastScrollTopRef.current = curTop;

    const overhang = getOverhangPx(el);
    const inProgrammaticGrace = performance.now() - lastProgrammaticWriteRef.current < 160;
    const isLibraryWriting =
      stick.state.ignoreScrollToTop === curTop || Boolean(stick.state.animation);

    if (!inProgrammaticGrace && !isLibraryWriting) {
      const movedUp = curTop < prevTop - 1.5;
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

    if (curTop < TOP_PREPEND_TRIGGER_PX && hiddenOlderCount > 0 && !prependAnchorRef.current) {
      loadOlderWindow();
    }

    recordSessionScroll(el);
    syncJumpButton(el);
  }, [
    stick.state,
    autoFollow,
    scrollToBottom,
    stopScroll,
    hiddenOlderCount,
    loadOlderWindow,
    recordSessionScroll,
    syncJumpButton,
  ]);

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
    }
  }, [autoFollow, scrollToBottom]);

  const userMessageIds = useMemo(
    () => visibleItems.filter((it) => it.message.role === "User").map((it) => it.message.id),
    [visibleItems],
  );

  const jumpRelativeUser = useCallback(
    (delta: -1 | 1) => {
      const el = localScrollRef.current;
      if (!el || userMessageIds.length === 0) return;
      anchorActions.enterReading();
      const curTop = el.scrollTop + 24;
      const positions = userMessageIds
        .map((id) => {
          const row = findMessageRow(el, id);
          return row ? { id, top: row.offsetTop } : null;
        })
        .filter((x): x is { id: string; top: number } => x !== null);
      if (positions.length === 0) return;

      const target =
        delta < 0
          ? [...positions].reverse().find((p) => p.top < curTop - 8) ?? positions[0]
          : positions.find((p) => p.top > curTop + 8) ?? positions[positions.length - 1];

      lastProgrammaticWriteRef.current = performance.now();
      scrollContainerTo(el, Math.max(0, target.top - 12), "smooth");
    },
    [userMessageIds, anchorActions],
  );

  const lastVisibleItem = visibleItems[visibleItems.length - 1];
  const resolvedStageMinH =
    pinUserMessage && topStageRef.current.isActive
      ? Math.max(
          stageMinHeightPx,
          topStageRef.current.minHeightForLastRow(lastVisibleItem?.message.id ?? null),
        )
      : 0;

  return {
    visibleItems,
    hiddenOlderCount,
    userMessageIds,
    showJumpBottom,
    resolvedStageMinH,
    anchorActions,
    setScrollNode,
    setContentNode,
    handleScroll,
    handleWheel,
    handleJumpBottom,
    jumpRelativeUser,
    loadOlderWindow,
  };
}
