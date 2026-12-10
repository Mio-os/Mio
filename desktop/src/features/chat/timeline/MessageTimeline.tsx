import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import type { ChatMessage, ModelInfo } from "@/api/types";
import type { LiveReplyOverlay } from "@/store/chatStore";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { MessageBubble } from "./MessageBubble";

interface MessageTimelineProps {
  messages: ChatMessage[];
  models: ModelInfo[];
  versions: Record<string, string[]>;
  liveReply: LiveReplyOverlay | null;
  loading: boolean;
  autoFollow: boolean;
  onRegenerate: (messageId: string) => void;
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

export function MessageTimeline({
  messages,
  models,
  versions,
  liveReply,
  loading,
  autoFollow,
  onRegenerate,
  onDelete,
  onSelectVersion,
  onA2uiAction,
}: MessageTimelineProps) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const stickRef = useRef(true);
  const [showJumpBottom, setShowJumpBottom] = useState(false);

  const modelNameMap = useMemo(() => {
    const map = new Map<string, string>();
    for (const m of models) {
      map.set(m.id, m.name || m.wireId);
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
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    const nearBottom = distance <= BOTTOM_THRESHOLD_PX;
    stickRef.current = nearBottom;
    setShowJumpBottom(!nearBottom && items.length > 0);
  }, [items.length]);

  useEffect(() => {
    if (!autoFollow || !stickRef.current) return;
    const id = window.requestAnimationFrame(() => {
      const el = scrollRef.current;
      if (el && stickRef.current) {
        el.scrollTop = el.scrollHeight;
      }
    });
    return () => window.cancelAnimationFrame(id);
  }, [autoFollow, items.length, liveReply?.rev]);

  if (loading) {
    return (
      <div className="flex flex-1 items-center justify-center">
        <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
      </div>
    );
  }

  if (items.length === 0) {
    return (
      <div className="flex flex-1 flex-col items-center justify-center gap-3 pb-16">
        <div
          style={{
            boxShadow:
              "var(--mio-highlight-top), 0 10px 28px -8px color-mix(in srgb, var(--mio-accent) 30%, transparent)",
          }}
          className="flex h-14 w-14 select-none items-center justify-center rounded-[20px] border border-[var(--mio-border)] bg-[var(--mio-surface)] text-[22px] font-bold text-[var(--mio-accent)]"
        >
          M
        </div>
        <EmptyState />
      </div>
    );
  }

  return (
    <div className="relative min-h-0 flex-1">
      <div
        ref={scrollRef}
        onScroll={handleScroll}
        className="h-full overflow-y-auto px-6 pb-8 pt-16"
      >
        <div
          className="relative mx-auto w-full max-w-[820px]"
          style={{ height: `${virtualizer.getTotalSize()}px` }}
        >
          {virtualizer.getVirtualItems().map((row) => {
            const item = items[row.index];
            if (!item) return null;
            const modelLabel = item.message.modelId
              ? modelNameMap.get(item.message.modelId)
              : undefined;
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
                  modelLabel={modelLabel}
                  versions={versions[item.message.id]}
                  streaming={item.streaming}
                  onRegenerate={onRegenerate}
                  onDelete={onDelete}
                  onSelectVersion={onSelectVersion}
                  onA2uiAction={onA2uiAction}
                />
              </div>
            );
          })}
        </div>
      </div>

      {showJumpBottom && (
        <button
          type="button"
          onClick={scrollToBottom}
          aria-label="回到底部"
          className="mio-pill-surface mio-tactile absolute bottom-4 right-7 inline-flex h-9 w-9 cursor-pointer select-none items-center justify-center rounded-full text-[var(--mio-text)]"
        >
          <AppIcons.JumpToBottom className="h-4 w-4" />
        </button>
      )}
    </div>
  );
}
