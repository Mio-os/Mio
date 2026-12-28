import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { AppIcons, Button, EmptyState, IconButton } from "@/designsystem";
import type { ProcessTurnSummary } from "../timeline/turnGrouping";
import {
  formatTurnSummaryLabel,
  resolveToolCallStatus,
  type ProcessTimelineEntry,
} from "../timeline/turnProcessModel";
import {
  FOREGROUND_ACTIVE_TOOL_STATUSES,
  TurnProcessStepRow,
} from "./TurnProcessStepRow";

export interface TurnProcessContentProps {
  turn: ProcessTurnSummary;
  turnIndex: number;
  turnCount: number;
  isMobile: boolean;
  followLive: boolean;
  onToggleFollowLive: () => void;
  onSelectRelativeTurn: (delta: -1 | 1) => void;
  onJumpToProse?: (proseAnchorKey: string) => void;
  onClose: () => void;
  headerExtra?: ReactNode;
}

const SCROLL_BOTTOM_EPSILON_PX = 12;

function isEntryRunning(entry: ProcessTimelineEntry, isLiveStreaming: boolean): boolean {
  if (!isLiveStreaming || entry.kind !== "step") return false;
  if (entry.part.type === "thinking") return !entry.part.finishedAt;
  if (entry.part.type === "hook") return entry.part.running;
  const st = resolveToolCallStatus(entry.part, isLiveStreaming);
  return FOREGROUND_ACTIVE_TOOL_STATUSES.has(st);
}

function defaultExpandedForEntry(
  entry: ProcessTimelineEntry,
  entriesCount: number,
  isLiveStreaming: boolean,
): boolean {
  if (entry.kind === "step" && entriesCount === 1 && entry.part.type === "thinking") {
    return true;
  }
  return isEntryRunning(entry, isLiveStreaming);
}

/**
 * 执行过程共享内容主体（钉住双行顶栏 + 自滚动步骤时间线）。
 * 供桌面停靠栏、平板浮动抽屉、移动端底板 1:1 复用。
 */
export function TurnProcessContent({
  turn,
  turnIndex,
  turnCount,
  isMobile,
  followLive,
  onToggleFollowLive,
  onSelectRelativeTurn,
  onJumpToProse,
  onClose,
  headerExtra,
}: TurnProcessContentProps) {
  const { entries } = turn.timeline;
  const [expandedOverrides, setExpandedOverrides] = useState<Record<string, boolean>>({});
  const [autoFollowScroll, setAutoFollowScroll] = useState(true);
  const listRef = useRef<HTMLDivElement | null>(null);
  const lastScrollTopRef = useRef(0);

  useEffect(() => {
    setAutoFollowScroll(true);
    lastScrollTopRef.current = 0;
  }, [turn.turnHeadMessageId]);

  useEffect(() => {
    if (!turn.isLiveStreaming || !autoFollowScroll) return;
    const el = listRef.current;
    if (!el) return;
    el.scrollTop = el.scrollHeight;
    lastScrollTopRef.current = el.scrollTop;
  }, [turn.turnHeadMessageId, turn.isLiveStreaming, autoFollowScroll, entries]);

  const handleWheel = useCallback((deltaY: number) => {
    if (deltaY < 0) {
      setAutoFollowScroll(false);
    }
  }, []);

  const handleScroll = useCallback(() => {
    const el = listRef.current;
    if (!el) return;
    const distFromBottom = el.scrollHeight - el.clientHeight - el.scrollTop;
    if (el.scrollTop < lastScrollTopRef.current && distFromBottom > SCROLL_BOTTOM_EPSILON_PX) {
      setAutoFollowScroll(false);
    } else if (distFromBottom <= SCROLL_BOTTOM_EPSILON_PX) {
      setAutoFollowScroll(true);
    }
    lastScrollTopRef.current = el.scrollTop;
  }, []);

  const toggleEntry = useCallback((overrideKey: string, currentExpanded: boolean) => {
    setExpandedOverrides((prev) => ({
      ...prev,
      [overrideKey]: !currentExpanded,
    }));
  }, []);

  const isHeaderRunning = turn.isLiveStreaming && turn.timeline.hasRunningStep;
  const dotCls = isHeaderRunning
    ? "bg-[var(--mio-accent)] animate-pulse"
    : turn.timeline.hasFailedStep
      ? "bg-[var(--mio-danger)]"
      : "bg-[var(--mio-success)]";
  const summaryLabel = formatTurnSummaryLabel(turn.timeline);
  const turnControls = (
    <div className="flex shrink-0 items-center gap-1">
      <IconButton
        label="上一回合"
        size="sm"
        disabled={turnIndex <= 0}
        onClick={() => onSelectRelativeTurn(-1)}
      >
        <AppIcons.ChevronLeft className="h-3.5 w-3.5" />
      </IconButton>
      <span className="select-none px-1 font-mono text-mio-xs text-[var(--mio-text-muted)] tabular-nums">
        {turnCount > 0 ? `${turnIndex + 1}/${turnCount}` : "0/0"}
      </span>
      <IconButton
        label="下一回合"
        size="sm"
        disabled={turnIndex >= turnCount - 1}
        onClick={() => onSelectRelativeTurn(1)}
      >
        <AppIcons.ChevronRight className="h-3.5 w-3.5" />
      </IconButton>

      <Button
        variant="ghost"
        size="xs"
        pressFeedback="pressable"
        aria-pressed={followLive}
        onClick={onToggleFollowLive}
        className={`rounded-mio-sm border-mio-hairline text-mio-xs font-medium ${
          isMobile ? "h-auto min-h-mio-control-sm px-2.5" : "h-mio-control-xs px-2"
        } ${
          followLive
            ? "border-[var(--mio-accent)]/40 text-[var(--mio-accent)]"
            : "border-[var(--mio-border)]/70 text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
        }`}
      >
        {followLive ? "跟随中" : "已暂停跟随"}
      </Button>
    </div>
  );

  return (
    <div className="flex h-full min-h-0 flex-col">
      {/* 钉住双行顶栏 */}
      <div className="shrink-0 border-b-mio-hairline border-[var(--mio-border)]/70 px-3.5 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          <span aria-hidden="true" className={`h-2 w-2 shrink-0 rounded-mio-pill ${dotCls}`} />
          <span className="truncate text-mio-base font-semibold text-[var(--mio-text)]">
            执行过程
          </span>

          <div className="ml-auto flex shrink-0 items-center gap-1">
            {!isMobile && turnControls}
            {headerExtra}
            <IconButton label="关闭执行过程" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
        </div>

        <div
          className={`mt-1 flex min-w-0 items-center gap-x-2 gap-y-1.5 ${
            isMobile ? "flex-wrap justify-between" : ""
          }`}
        >
          <span className="min-w-0 truncate text-mio-xs text-[var(--mio-text-muted)]">
            {summaryLabel}
          </span>
          {isMobile && <div className="ml-auto shrink-0">{turnControls}</div>}
        </div>
      </div>

      {/* 可滚动过程时间线 */}
      <div
        ref={listRef}
        onWheel={(e) => handleWheel(e.deltaY)}
        onScroll={handleScroll}
        className="min-h-0 flex-1 overflow-y-auto px-3.5 py-3"
      >
        {entries.length === 0 ? (
          <EmptyState label="暂无执行过程" icon="Thinking" size="compact" className="py-10" />
        ) : (
          <div className="flex flex-col">
            {entries.map((entry, idx) => {
              const overrideKey = `${turn.turnHeadMessageId}:${entry.key}`;
              const expanded =
                overrideKey in expandedOverrides
                  ? expandedOverrides[overrideKey]
                  : defaultExpandedForEntry(entry, entries.length, turn.isLiveStreaming);
              const hasPrevStep = idx > 0 && entries[idx - 1].kind === "step";
              const hasNextStep =
                idx < entries.length - 1 && entries[idx + 1].kind === "step";
              return (
                <TurnProcessStepRow
                  key={overrideKey}
                  entry={entry}
                  expanded={expanded}
                  onToggle={() => toggleEntry(overrideKey, expanded)}
                  hasPrevStep={hasPrevStep}
                  hasNextStep={hasNextStep}
                  isLiveStreaming={turn.isLiveStreaming}
                  isMobile={isMobile}
                  onJumpToProse={onJumpToProse}
                />
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
