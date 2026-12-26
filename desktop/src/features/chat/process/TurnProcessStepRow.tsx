import { memo } from "react";
import type { ChatMessage, ToolCallStatus } from "@/api/types";
import { AppIcons, ContentReveal, Surface } from "@/designsystem";
import { eventTriggerTitle } from "../timeline/EventTriggerCard";
import { MessageImageAttachment } from "../timeline/MessageAttachmentView";
import {
  formatByteSize,
  resolveToolCallStatus,
  utf8ByteLength,
  type ProcessTimelineEntry,
} from "../timeline/turnProcessModel";

export const FOREGROUND_ACTIVE_TOOL_STATUSES: ReadonlySet<ToolCallStatus> = new Set([
  "STREAMING_ARGS",
  "AWAITING_APPROVAL",
  "RUNNING",
]);

export const ERROR_LIKE_TOOL_STATUSES: ReadonlySet<ToolCallStatus> = new Set([
  "FAILED",
  "TIMED_OUT",
  "DENIED",
]);

const HOOK_ERROR_RE = /(fail|error|deny|block|reject|timeout)/i;
const HOOK_RUNNING_INTERRUPTED_RE = /^(running|in_progress|interrupted|cancelled)$/i;

/** 10 态工具行尾徽章文案（与 ProcessFoldRow 共用单源，零状态分叉）。 */
export function formatToolRowBadge(
  status: ToolCallStatus,
  argsBytes: number,
  expanded: boolean,
): string {
  switch (status) {
    case "STREAMING_ARGS":
      return argsBytes > 0 ? `准备参数 · ${formatByteSize(argsBytes)}` : "正在准备参数…";
    case "AWAITING_APPROVAL":
      return "等待审批";
    case "RUNNING":
      return "执行中";
    case "BACKGROUNDED":
      return "后台运行中";
    case "FAILED":
      return "失败";
    case "TIMED_OUT":
      return "超时";
    case "DENIED":
      return "已拒绝";
    case "CANCELLED":
      return "已取消";
    case "INTERRUPTED":
      return "已中断";
    case "SUCCEEDED":
      return expanded ? "收起" : "展开";
  }
}

export interface TurnProcessStepRowProps {
  entry: ProcessTimelineEntry;
  expanded: boolean;
  onToggle: () => void;
  hasPrevStep: boolean;
  hasNextStep: boolean;
  isLiveStreaming: boolean;
  isMobile: boolean;
  onJumpToProse?: (proseAnchorKey: string) => void;
}

function EventMarkerIcon({ source }: { source: string }) {
  const cls = "h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]";
  switch (source.trim().toLowerCase()) {
    case "schedule":
      return <AppIcons.Schedule className={cls} />;
    case "goal":
      return <AppIcons.Goal className={cls} />;
    case "subagent":
      return <AppIcons.Agent className={cls} />;
    case "external":
      return <AppIcons.OpenExternal className={cls} />;
    case "memory":
      return <AppIcons.Memory className={cls} />;
    default:
      return <AppIcons.ViewTrace className={cls} />;
  }
}

function resolveEventMarkerTitle(
  entry: Extract<ProcessTimelineEntry, { kind: "event_marker" }>,
): string {
  return eventTriggerTitle({
    id: entry.key,
    role: "User",
    parts: [],
    createdAt: 0,
    slotOrder: 0,
    versionIndex: 0,
    isSelected: true,
    source: entry.source,
    receiptPlacement: (entry.receiptPlacement ?? undefined) as ChatMessage["receiptPlacement"],
  });
}

function ProseMarkerRow({
  entry,
  isMobile,
  onJumpToProse,
}: {
  entry: Extract<ProcessTimelineEntry, { kind: "prose_marker" }>;
  isMobile: boolean;
  onJumpToProse?: (proseAnchorKey: string) => void;
}) {
  const canJump = !isMobile && Boolean(onJumpToProse);
  const label = `正文 · ${entry.preview}`;

  const content = (
    <>
      <span aria-hidden="true" className="h-px min-w-3 flex-1 bg-[var(--mio-border)]/70" />
      <span className="inline-flex min-w-0 max-w-full items-center gap-1.5">
        <AppIcons.Chat className="h-3.5 w-3.5 shrink-0 opacity-75" />
        <span className="min-w-0 truncate">{label}</span>
        {canJump && <span className="shrink-0 font-medium text-[var(--mio-accent)]">定位</span>}
      </span>
      <span aria-hidden="true" className="h-px min-w-3 flex-1 bg-[var(--mio-border)]/70" />
    </>
  );

  if (!canJump || !onJumpToProse) {
    return (
      <div
        data-process-entry="prose_marker"
        className="flex w-full select-none items-center gap-2 py-2 text-mio-xs text-[var(--mio-text-muted)]"
      >
        {content}
      </div>
    );
  }

  return (
    <button
      type="button"
      data-process-entry="prose_marker"
      onClick={() => onJumpToProse(entry.proseAnchorKey)}
      className="mio-pressable flex w-full cursor-pointer items-center gap-2 rounded-mio-sm px-1 py-2 text-left text-mio-xs text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
    >
      {content}
    </button>
  );
}

function EventMarkerRow({
  entry,
  expanded,
  onToggle,
  isMobile,
}: {
  entry: Extract<ProcessTimelineEntry, { kind: "event_marker" }>;
  expanded: boolean;
  onToggle: () => void;
  isMobile: boolean;
}) {
  const title = resolveEventMarkerTitle(entry);
  const hasBody = entry.body.trim().length > 0;
  const heightCls = isMobile ? "mio-process-step-mobile" : "min-h-mio-control-lg";

  const headerInner = (
    <>
      <EventMarkerIcon source={entry.source} />
      <span className="shrink-0 font-medium text-[var(--mio-text)]">{title}</span>
      {!expanded && entry.preview ? (
        <span className="min-w-0 flex-1 truncate text-mio-xs text-[var(--mio-text-muted)]">
          {entry.preview}
        </span>
      ) : (
        <span className="flex-1" />
      )}
      {hasBody && (
        <AppIcons.ChevronRight
          className={`h-3.5 w-3.5 shrink-0 opacity-70 transition-transform duration-150 ${
            expanded ? "rotate-90" : "rotate-0"
          }`}
        />
      )}
    </>
  );

  return (
    <div data-process-entry="event_marker" className="py-1.5">
      <Surface slot="inset" className="overflow-hidden rounded-mio-md">
        {hasBody ? (
          <button
            type="button"
            aria-expanded={expanded}
            onClick={onToggle}
            className={`mio-pressable flex w-full cursor-pointer select-none items-center gap-2 px-3 py-2 text-left text-mio-sm text-[var(--mio-text-muted)] hover:text-[var(--mio-text)] ${heightCls}`}
          >
            {headerInner}
          </button>
        ) : (
          <div
            className={`flex w-full select-none items-center gap-2 px-3 py-2 text-left text-mio-sm text-[var(--mio-text-muted)] ${heightCls}`}
          >
            {headerInner}
          </div>
        )}
        {hasBody && (
          <ContentReveal visible={expanded} releaseWhenClosed>
            <div className="select-text whitespace-pre-wrap break-words border-t border-[var(--mio-border)]/60 px-3 py-2 text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
              {entry.body}
            </div>
          </ContentReveal>
        )}
      </Surface>
    </div>
  );
}

/**
 * 共享执行过程时间线单行组件（供桌面停靠栏、平板抽屉与移动端底板统一复用）。
 * - 左侧细竖线连接器仅在相邻 `step` 行间出现，自然在 `prose_marker` / `event_marker` 处断开；
 * - 非实时回合（`isLiveStreaming === false`）绝不渲染旋转或脉冲运行态。
 */
export const TurnProcessStepRow = memo(function TurnProcessStepRow({
  entry,
  expanded,
  onToggle,
  hasPrevStep,
  hasNextStep,
  isLiveStreaming,
  isMobile,
  onJumpToProse,
}: TurnProcessStepRowProps) {
  if (entry.kind === "prose_marker") {
    return (
      <ProseMarkerRow entry={entry} isMobile={isMobile} onJumpToProse={onJumpToProse} />
    );
  }
  if (entry.kind === "event_marker") {
    return (
      <EventMarkerRow
        entry={entry}
        expanded={expanded}
        onToggle={onToggle}
        isMobile={isMobile}
      />
    );
  }

  const { part, pairedImages } = entry;
  const toolStatus: ToolCallStatus | null =
    part.type === "tool" ? resolveToolCallStatus(part, isLiveStreaming) : null;
  const toolArgsBytes =
    part.type === "tool" && toolStatus === "STREAMING_ARGS"
      ? utf8ByteLength(part.arguments)
      : 0;
  const isToolForegroundRunning =
    isLiveStreaming &&
    toolStatus !== null &&
    FOREGROUND_ACTIVE_TOOL_STATUSES.has(toolStatus);
  const isToolBackgrounded = toolStatus === "BACKGROUNDED";
  const isToolError = toolStatus !== null && ERROR_LIKE_TOOL_STATUSES.has(toolStatus);
  const isToolInterrupted = toolStatus === "INTERRUPTED" || toolStatus === "CANCELLED";

  const rawIncomplete =
    (part.type === "thinking" && !part.finishedAt) ||
    (part.type === "hook" && part.running);
  const isRunning =
    part.type === "tool" ? isToolForegroundRunning : isLiveStreaming && rawIncomplete;
  const hookStatus = part.type === "hook" ? String(part.status ?? "").trim().toLowerCase() : "";
  const isInterrupted =
    part.type === "tool"
      ? isToolInterrupted
      : part.type === "hook"
        ? !isLiveStreaming && (part.running || HOOK_RUNNING_INTERRUPTED_RE.test(hookStatus))
        : !isLiveStreaming && rawIncomplete;
  const isHookError = part.type === "hook" && !isRunning && HOOK_ERROR_RE.test(hookStatus);
  const isErrorLike = isToolError || isHookError;

  const thinkingSeconds =
    part.type === "thinking" &&
    part.createdAt > 0 &&
    part.finishedAt != null &&
    part.finishedAt >= part.createdAt
      ? (part.finishedAt - part.createdAt) / 1000
      : 0;

  const hookDurationLabel =
    part.type === "hook" && typeof part.durationMs === "number" && part.durationMs >= 0
      ? part.durationMs < 1000
        ? `${Math.round(part.durationMs)}ms`
        : `${(part.durationMs / 1000).toFixed(1)}s`
      : null;

  const title =
    part.type === "thinking"
      ? thinkingSeconds >= 0.1
        ? `思考 · ${thinkingSeconds.toFixed(1)}s`
        : "思考"
      : part.type === "tool"
        ? part.name
        : part.title || part.hookId;

  const badgeText =
    part.type === "tool" && toolStatus
      ? formatToolRowBadge(toolStatus, toolArgsBytes, expanded)
      : isRunning
        ? part.type === "thinking"
          ? "思考中"
          : "进行中"
        : isHookError
          ? `${hookDurationLabel ? `${hookDurationLabel} · ` : ""}失败/拦截`
          : isInterrupted
            ? "已中断"
            : `${hookDurationLabel ? `${hookDurationLabel} · ` : ""}${expanded ? "收起" : "展开"}`;

  const accentTone = isRunning || isToolBackgrounded;

  function handleThinkingBodyClick() {
    const sel = window.getSelection?.()?.toString().trim();
    if (sel) return;
    if (expanded) onToggle();
  }

  return (
    <div
      data-process-entry="step"
      data-has-prev-step={hasPrevStep ? "true" : "false"}
      className="flex gap-2.5"
    >
      {/* 左侧图标槽 + 仅在相邻 step 间连接的细竖线（不穿过图标，遇正文/事件标记自然断开） */}
      <div className="flex w-5 shrink-0 flex-col items-center">
        <div
          className={`flex h-5 w-5 items-center justify-center ${
            accentTone
              ? "text-[var(--mio-accent)]"
              : isErrorLike
                ? "text-[var(--mio-danger)]"
                : isInterrupted
                  ? "text-[var(--mio-text-muted)]/60"
                  : "text-[var(--mio-text-muted)]"
          }`}
        >
          {isRunning ? (
            <AppIcons.Loading className="h-3.5 w-3.5 animate-spin" />
          ) : part.type === "thinking" ? (
            <AppIcons.Thinking className="h-3.5 w-3.5" />
          ) : part.type === "tool" ? (
            <AppIcons.Tool className="h-3.5 w-3.5" />
          ) : (
            <AppIcons.Heartbeat className="h-3.5 w-3.5" />
          )}
        </div>
        {hasNextStep && (
          <div
            data-step-connector="true"
            className="my-1 w-0.5 flex-1 rounded-full bg-[var(--mio-border)]/75"
          />
        )}
      </div>

      {/* 右侧标题行与展开详情 */}
      <div className={`min-w-0 flex-1 ${hasNextStep ? "pb-3" : "pb-1"}`}>
        <button
          type="button"
          aria-expanded={expanded}
          onClick={onToggle}
          className={`flex w-full cursor-pointer select-none items-center justify-between gap-2 text-left text-mio-sm font-medium transition-colors ${
            isMobile ? "mio-process-step-mobile" : "min-h-5"
          } ${
            accentTone
              ? "text-[var(--mio-accent)]"
              : isErrorLike
                ? "text-[var(--mio-danger)]"
                : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
          }`}
        >
          <span className={`truncate ${part.type === "tool" ? "font-mono" : ""}`}>
            {title}
          </span>
          <span
            className={`shrink-0 text-mio-xs font-normal ${
              accentTone
                ? "text-[var(--mio-accent)]"
                : isErrorLike
                  ? "text-[var(--mio-danger)]"
                  : "text-[var(--mio-text-muted)]"
            }`}
          >
            {badgeText}
          </span>
        </button>

        <ContentReveal visible={expanded} releaseWhenClosed={part.type !== "thinking"}>
          <div className="mt-1 flex flex-col gap-1.5">
            {part.type === "thinking" && (
              <div
                role="button"
                tabIndex={0}
                onClick={handleThinkingBodyClick}
                onKeyDown={(e) => {
                  if (e.key === "Enter" || e.key === " ") {
                    e.preventDefault();
                    handleThinkingBodyClick();
                  }
                }}
                className="mio-ink-thinking cursor-pointer select-text whitespace-pre-wrap py-0.5 text-mio-sm leading-relaxed"
              >
                {part.content || "…"}
              </div>
            )}
            {part.type === "tool" && (
              <>
                {toolStatus === "INTERRUPTED" && !part.content && (
                  <div className="py-0.5 text-mio-xs text-[var(--mio-text-muted)]">
                    参数生成中途中断，该工具未执行（已保留已生成入参供排查）。
                  </div>
                )}
                {toolStatus === "BACKGROUNDED" && part.jobId && (
                  <div className="py-0.5 text-mio-xs text-[var(--mio-accent)]">
                    后台作业 {part.jobId} · 完成后自动回传结果
                  </div>
                )}
                {part.arguments && (
                  <Surface
                    as="pre"
                    slot="codeBlock"
                    className="m-0 select-text overflow-x-auto rounded-mio-sm px-3 py-2 font-mono text-mio-xs text-[var(--mio-text-muted)]"
                  >
                    {part.arguments}
                  </Surface>
                )}
                {part.content && (
                  <Surface
                    as="pre"
                    slot="codeBlock"
                    className="m-0 max-h-56 select-text overflow-auto rounded-mio-sm px-3 py-2 font-mono text-mio-xs text-[var(--mio-text)]"
                  >
                    {part.content}
                  </Surface>
                )}
                {pairedImages.length > 0 && (
                  <div className="flex flex-wrap gap-2 pt-0.5">
                    {pairedImages.map((img, idx) => (
                      <MessageImageAttachment
                        key={`${img.url}:${idx}`}
                        url={img.url}
                      />
                    ))}
                  </div>
                )}
              </>
            )}
            {part.type === "hook" && part.detail && (
              <div className="select-text whitespace-pre-wrap py-0.5 text-mio-sm text-[var(--mio-text-muted)]">
                {part.detail}
              </div>
            )}
          </div>
        </ContentReveal>
      </div>
    </div>
  );
});
