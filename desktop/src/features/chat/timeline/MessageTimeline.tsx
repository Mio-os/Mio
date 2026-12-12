import { useCallback, useEffect, useMemo, useRef, useState, type MutableRefObject } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import type { ChatMessage, ModelInfo } from "@/api/types";
import type { LiveReplyOverlay } from "@/store/chatStore";
import { useLayoutStore } from "@/store/layoutStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { MessageBubble } from "./MessageBubble";

interface MessageTimelineProps {
  messages: ChatMessage[];
  models: ModelInfo[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  loading: boolean;
  autoFollow: boolean;
  bottomInset?: number;
  visible?: boolean;
  scrollElementRef?: MutableRefObject<HTMLDivElement | null>;
  onRegenerate: (messageId: string) => void;
  onEditMessage: (messageId: string, text: string) => Promise<boolean>;
  onResetAfter: (messageId: string) => void;
  onBranchSession: () => void;
  onUnfoldSummary: (summaryId: string) => void;
  onDelete: (messageId: string) => void;
  onSelectVersion: (versionId: string) => void;
  onA2uiAction: (actionText: string) => void;
}

interface RenderItem {
  key: string;
  message: ChatMessage;
  streaming: boolean;
}

const BOTTOM_THRESHOLD_PX = 84;

function extractSnippet(msg: ChatMessage): string {
  const txt = msg.parts
    .filter((p): p is Extract<ChatMessage["parts"][number], { type: "text" }> => p.type === "text")
    .map((p) => p.content)
    .join(" ")
    .replace(/\s+/g, " ")
    .trim();
  return txt || "(消息)";
}

export function MessageTimeline({
  messages,
  models,
  versions,
  liveReply,
  loading,
  autoFollow,
  bottomInset = 152,
  visible = true,
  scrollElementRef,
  onRegenerate,
  onEditMessage,
  onResetAfter,
  onBranchSession,
  onUnfoldSummary,
  onDelete,
  onSelectVersion,
  onA2uiAction,
}: MessageTimelineProps) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const stickRef = useRef(true);
  const [showJumpBottom, setShowJumpBottom] = useState(false);
  const [topIndex, setTopIndex] = useState(0);

  const pinUserMessage = usePreferencesStore((s) => s.pinUserMessage);
  const showMessageNav = usePreferencesStore((s) => s.showMessageNav);
  const chatColumnWidth = useLayoutStore((s) => s.chatColumnWidth);

  const setScrollNode = useCallback(
    (node: HTMLDivElement | null) => {
      scrollRef.current = node;
      if (scrollElementRef) {
        scrollElementRef.current = node;
      }
    },
    [scrollElementRef],
  );

  const modelMap = useMemo(() => {
    const map = new Map<string, ModelInfo>();
    for (const m of models) {
      map.set(m.id, m);
    }
    return map;
  }, [models]);

  const items = useMemo<RenderItem[]>(() => {
    const out: RenderItem[] = messages.map((m) => ({
      key: m.id,
      message: m,
      streaming: false,
    }));
    if (liveReply) {
      const existingIdx = out.findIndex((i) => i.key === liveReply.replyId);
      const liveMsg: ChatMessage = {
        id: liveReply.replyId,
        role: "Assistant",
        parts: liveReply.parts,
        createdAt: liveReply.startedAt,
      };
      if (existingIdx >= 0) {
        out[existingIdx] = { key: liveReply.replyId, message: liveMsg, streaming: true };
      } else {
        out.push({ key: liveReply.replyId, message: liveMsg, streaming: true });
      }
    }
    return out;
  }, [messages, liveReply]);

  const userIndices = useMemo(
    () =>
      items
        .map((it, idx) => (it.message.role === "User" ? idx : -1))
        .filter((idx) => idx >= 0),
    [items],
  );

  const virtualizer = useVirtualizer({
    count: items.length,
    getScrollElement: () => scrollRef.current,
    estimateSize: () => 160,
    getItemKey: (idx) => items[idx]?.key ?? idx,
    overscan: 6,
  });

  const scrollToBottom = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    stickRef.current = true;
    setShowJumpBottom(false);
    el.scrollTo({ top: el.scrollHeight, behavior: "smooth" });
  }, []);

  const handleScroll = useCallback(() => {
    const el = scrollRef.current;
    if (!el || el.clientHeight === 0) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    const nearBottom = distance <= BOTTOM_THRESHOLD_PX;
    stickRef.current = nearBottom;
    setShowJumpBottom(!nearBottom && items.length > 0);

    const vItems = virtualizer.getVirtualItems();
    const firstVisible = vItems.find((v) => v.end > el.scrollTop + 114);
    if (firstVisible) {
      setTopIndex(firstVisible.index);
    }
  }, [items.length, virtualizer]);

  useEffect(() => {
    if (!visible) return;
    const id = window.requestAnimationFrame(() => {
      virtualizer.measure();
      const el = scrollRef.current;
      if (el && stickRef.current) {
        el.scrollTop = el.scrollHeight;
      }
    });
    return () => window.cancelAnimationFrame(id);
  }, [visible, virtualizer, chatColumnWidth]);

  useEffect(() => {
    if (!visible || !autoFollow || !stickRef.current) return;
    const id = window.requestAnimationFrame(() => {
      const el = scrollRef.current;
      if (el && stickRef.current) {
        el.scrollTop = el.scrollHeight;
      }
    });
    return () => window.cancelAnimationFrame(id);
  }, [visible, autoFollow, items.length, liveReply?.rev]);

  const pinnedUser = useMemo(() => {
    if (!pinUserMessage || items.length === 0) return null;
    for (let i = Math.min(topIndex, items.length - 1); i >= 0; i--) {
      if (items[i].message.role === "User") {
        // 仅当该用户消息已滚出顶部时才展示置顶条
        if (i < topIndex) return { index: i, text: extractSnippet(items[i].message) };
        return null;
      }
    }
    return null;
  }, [pinUserMessage, items, topIndex]);

  function jumpRelativeUser(delta: -1 | 1) {
    if (userIndices.length === 0) return;
    if (delta < 0) {
      const prev = [...userIndices].reverse().find((idx) => idx < topIndex);
      virtualizer.scrollToIndex(prev ?? userIndices[0], { align: "start", behavior: "smooth" });
    } else {
      const next = userIndices.find((idx) => idx > topIndex);
      virtualizer.scrollToIndex(next ?? userIndices[userIndices.length - 1], {
        align: "start",
        behavior: "smooth",
      });
    }
  }

  if (loading) {
    return (
      <div className="flex h-full w-full items-center justify-center">
        <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
      </div>
    );
  }

  if (items.length === 0) {
    return <div className="h-full w-full" />;
  }

  return (
    <div className="relative h-full w-full">
      {pinnedUser && (
        <button
          type="button"
          onClick={() =>
            virtualizer.scrollToIndex(pinnedUser.index, { align: "start", behavior: "smooth" })
          }
          className="mio-slot-pill mio-tactile absolute left-1/2 top-[calc(var(--mio-top-bar-inset,54px)+10px)] z-20 flex max-w-[min(560px,calc(100%-64px))] -translate-x-1/2 cursor-pointer items-center gap-2 rounded-full px-3.5 py-1.5 text-[12px] text-[var(--mio-text)]"
        >
          <AppIcons.Pin className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
          <span className="truncate">{pinnedUser.text}</span>
        </button>
      )}

      <div
        ref={setScrollNode}
        onScroll={handleScroll}
        style={{ paddingBottom: `${bottomInset}px` }}
        className="mio-scroll-reserved h-full pl-4 pr-[10px] pt-[calc(var(--mio-top-bar-inset,54px)+18px)] sm:pl-6 sm:pr-[18px]"
      >
        <div
          className="relative mx-auto w-full max-w-[var(--mio-chat-column)]"
          style={{ height: `${virtualizer.getTotalSize()}px` }}
        >
          {virtualizer.getVirtualItems().map((row) => {
            const item = items[row.index];
            if (!item) return null;
            const modelInfo = item.message.modelId ? modelMap.get(item.message.modelId) : undefined;
            return (
              <div
                key={row.key}
                data-index={row.index}
                ref={virtualizer.measureElement}
                className="absolute left-0 top-0 w-full"
                style={{ transform: `translateY(${row.start}px)` }}
              >
                <MessageBubble
                  message={item.message}
                  modelLabel={modelInfo ? modelInfo.name || modelInfo.wireId : undefined}
                  modelWireId={modelInfo?.wireId}
                  versions={versions[item.message.id]}
                  streaming={item.streaming}
                  onRegenerate={onRegenerate}
                  onEditMessage={onEditMessage}
                  onResetAfter={onResetAfter}
                  onBranchSession={onBranchSession}
                  onUnfoldSummary={onUnfoldSummary}
                  onDelete={onDelete}
                  onSelectVersion={onSelectVersion}
                  onA2uiAction={onA2uiAction}
                />
              </div>
            );
          })}
        </div>
      </div>

      <div
        style={{ bottom: `${bottomInset}px` }}
        className="pointer-events-auto absolute right-4 z-20 flex flex-col items-center gap-2 sm:right-7"
      >
        {showMessageNav && userIndices.length > 0 && (
          <div className="mio-slot-pill flex flex-col items-center gap-0.5 rounded-full p-1">
            <button
              type="button"
              onClick={() => jumpRelativeUser(-1)}
              aria-label="上一条提问"
              title="上一条提问"
              className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text)]"
            >
              <AppIcons.ChevronLeft className="h-4 w-4 rotate-90" />
            </button>
            <button
              type="button"
              onClick={() => jumpRelativeUser(1)}
              aria-label="下一条提问"
              title="下一条提问"
              className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text)]"
            >
              <AppIcons.ChevronRight className="h-4 w-4 rotate-90" />
            </button>
          </div>
        )}

        {showJumpBottom && (
          <button
            type="button"
            onClick={scrollToBottom}
            aria-label="回到底部"
            className="mio-slot-pill mio-tactile inline-flex h-10 w-10 cursor-pointer select-none items-center justify-center rounded-full text-[var(--mio-text)]"
          >
            <AppIcons.JumpToBottom className="h-5 w-5" />
          </button>
        )}
      </div>
    </div>
  );
}
