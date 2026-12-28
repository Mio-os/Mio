import { memo, useMemo, useState } from "react";
import type { ToolCallStatus } from "@/api/types";
import { AppIcons, Button, ContentReveal, Surface } from "@/designsystem";
import {
  ERROR_LIKE_TOOL_STATUSES,
  FOREGROUND_ACTIVE_TOOL_STATUSES,
  formatToolRowBadge,
} from "../process/TurnProcessStepRow";
import { useListAnchor } from "./ListAnchorContext";
import {
  formatByteSize,
  resolveToolCallStatus,
  utf8ByteLength,
  type ProcessPart,
} from "./turnProcessModel";

export { resolveToolCallStatus, type ProcessPart };

interface ProcessFoldRowProps {
  parts: ProcessPart[];
  streaming?: boolean;
}

type SegmentActivity =
  | { kind: "thinking" }
  | { kind: "tooling"; name: string; status: ToolCallStatus; argsBytes: number }
  | { kind: "hooking"; title: string }
  | { kind: "done"; seconds: number; thinkingCount: number; tools: number; hooks: number; backgroundTools: number };

/** 1:1 对齐安卓 `AssistantProcessModel.kt#segmentActivityOf`：末个前台活跃工具/钩子优先，其次未完思考，否则按思考时长与工具/钩子数定格。 */
function resolveSegmentActivity(parts: ProcessPart[], streaming: boolean): SegmentActivity {
  let firstThinkStart = 0;
  let lastThinkEnd = 0;
  let thinkingCount = 0;
  let hasActiveThinking = false;
  let toolCount = 0;
  let backgroundTools = 0;
  let hookCount = 0;

  for (let i = parts.length - 1; i >= 0; i--) {
    const p = parts[i];
    if (p.type === "tool") {
      const st = resolveToolCallStatus(p, streaming);
      if (streaming && FOREGROUND_ACTIVE_TOOL_STATUSES.has(st)) {
        return {
          kind: "tooling",
          name: p.name,
          status: st,
          argsBytes: st === "STREAMING_ARGS" ? utf8ByteLength(p.arguments) : 0,
        };
      }
      if (st === "BACKGROUNDED") backgroundTools += 1;
      toolCount += 1;
    } else if (p.type === "hook") {
      if (streaming && p.running) return { kind: "hooking", title: p.title || p.hookId };
      hookCount += 1;
    } else if (p.type === "thinking") {
      thinkingCount += 1;
      if (p.createdAt && p.createdAt > 0) {
        firstThinkStart = firstThinkStart === 0 ? p.createdAt : Math.min(firstThinkStart, p.createdAt);
      }
      const end = p.finishedAt ?? p.createdAt ?? 0;
      if (end > lastThinkEnd) lastThinkEnd = end;
      if (streaming && !p.finishedAt) hasActiveThinking = true;
    }
  }

  if (hasActiveThinking) return { kind: "thinking" };
  const seconds =
    firstThinkStart > 0 && lastThinkEnd >= firstThinkStart
      ? Math.max(0, (lastThinkEnd - firstThinkStart) / 1000)
      : 0;
  return { kind: "done", seconds, thinkingCount, tools: toolCount, hooks: hookCount, backgroundTools };
}

function formatActivityLabel(activity: SegmentActivity, totalCount: number): string {
  if (activity.kind === "thinking") return "正在思考…";
  if (activity.kind === "tooling") {
    if (activity.status === "STREAMING_ARGS") {
      return activity.argsBytes > 0
        ? `正在准备 ${activity.name} 参数 · ${formatByteSize(activity.argsBytes)}`
        : `正在准备 ${activity.name} 参数…`;
    }
    if (activity.status === "AWAITING_APPROVAL") {
      return `等待确认 ${activity.name}…`;
    }
    return `正在调用 ${activity.name}…`;
  }
  if (activity.kind === "hooking") return `正在执行 ${activity.title}…`;

  const secLabel = activity.seconds >= 0.1 ? `${activity.seconds.toFixed(1)} 秒` : "";
  const bits: string[] = [];
  if (activity.thinkingCount > 0) {
    bits.push(secLabel ? `已思考 ${secLabel}` : "思考过程");
  }
  if (activity.tools > 0) bits.push(`${activity.tools} 次工具`);
  if (activity.backgroundTools > 0) bits.push(`${activity.backgroundTools} 项后台运行中`);
  if (activity.hooks > 0) bits.push(`${activity.hooks} 个钩子`);
  return bits.join(" · ") || `${totalCount} 步过程`;
}

/** 按步骤类型与出现序生成稳定 key（对齐安卓 `ProcessSteps`），流式追加新步骤绝不重置前面步骤的展开态。 */
function buildStableStepEntries(parts: ProcessPart[]): Array<{ key: string; part: ProcessPart }> {
  let thinkOrd = 0;
  const toolOrd = new Map<string, number>();
  const hookOrd = new Map<string, number>();
  return parts.map((part) => {
    if (part.type === "thinking") {
      return { key: `think:${thinkOrd++}`, part };
    }
    if (part.type === "tool") {
      const ord = toolOrd.get(part.name) ?? 0;
      toolOrd.set(part.name, ord + 1);
      return { key: `tool:${part.name}:${ord}`, part };
    }
    const id = `${part.hookId}:${part.stage ?? ""}`;
    const ord = hookOrd.get(id) ?? 0;
    hookOrd.set(id, ord + 1);
    return { key: `hook:${id}:${ord}`, part };
  });
}

function areProcessFoldRowPropsEqual(
  prev: ProcessFoldRowProps,
  next: ProcessFoldRowProps,
): boolean {
  if (prev.streaming !== next.streaming) return false;
  if (prev.parts.length !== next.parts.length) return false;
  for (let i = 0; i < prev.parts.length; i++) {
    if (prev.parts[i] !== next.parts[i]) return false;
  }
  return true;
}

/**
 * 遗留内联过程折叠时间线（保留供滚动引擎与性能基线测试验证；状态与字节计算单源委托 `./turnProcessModel`）。
 */
export const ProcessFoldRow = memo(function ProcessFoldRow({
  parts,
  streaming = false,
}: ProcessFoldRowProps) {
  const [expanded, setExpanded] = useState(false);
  const anchor = useListAnchor();

  const activity = useMemo(() => resolveSegmentActivity(parts, streaming), [parts, streaming]);
  const stepEntries = useMemo(() => buildStableStepEntries(parts), [parts]);
  const isRunning = activity.kind !== "done";
  const summaryLabel = formatActivityLabel(activity, parts.length);

  function handleToggleOuter() {
    const next = !expanded;
    if (next) {
      anchor.onManualExpand();
    } else {
      anchor.onManualCollapse();
    }
    setExpanded(next);
  }

  return (
    <div className="mb-2">
      <Button
        variant="ghost"
        aria-expanded={expanded}
        onClick={handleToggleOuter}
        className={`flex h-auto w-full select-none justify-between gap-2 rounded-mio-sm border-0 px-0 py-1.5 text-left text-mio-sm font-normal transition-colors ${
          isRunning
            ? "text-[var(--mio-accent)]"
            : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
        }`}
      >
        <span className={`flex items-center gap-2 truncate ${isRunning ? "animate-pulse" : ""}`}>
          {isRunning ? (
            <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--mio-accent)]" />
          ) : activity.kind === "done" && activity.thinkingCount === 0 && activity.tools > 0 ? (
            <AppIcons.Tool className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
          ) : (
            <AppIcons.Thinking className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
          )}
          <span className="truncate font-medium">{summaryLabel}</span>
        </span>
        <AppIcons.ChevronRight
          className={`h-3.5 w-3.5 shrink-0 opacity-70 transition-transform duration-mio-normal ${
            expanded ? "rotate-90" : "rotate-0"
          }`}
        />
      </Button>

      <ContentReveal visible={expanded} releaseWhenClosed>
        <div className="flex flex-col pb-1.5 pt-1">
          {stepEntries.map(({ key, part }, idx) => (
            <TimelineStepRow
              key={key}
              part={part}
              hasNext={idx < stepEntries.length - 1}
              streaming={streaming}
            />
          ))}
        </div>
      </ContentReveal>
    </div>
  );
}, areProcessFoldRowPropsEqual);

function TimelineStepRow({
  part,
  hasNext,
  streaming,
}: {
  part: ProcessPart;
  hasNext: boolean;
  streaming: boolean;
}) {
  const [detailOpen, setDetailOpen] = useState(part.type === "thinking");
  const anchor = useListAnchor();

  const toolStatus: ToolCallStatus | null =
    part.type === "tool" ? resolveToolCallStatus(part, streaming) : null;
  const toolArgsBytes =
    part.type === "tool" && toolStatus === "STREAMING_ARGS" ? utf8ByteLength(part.arguments) : 0;
  const rawIncomplete =
    (part.type === "thinking" && !part.finishedAt) ||
    (part.type === "hook" && part.running);
  const isToolActive =
    toolStatus !== null &&
    (FOREGROUND_ACTIVE_TOOL_STATUSES.has(toolStatus) || toolStatus === "BACKGROUNDED");
  const isToolError = toolStatus !== null && ERROR_LIKE_TOOL_STATUSES.has(toolStatus);
  const isToolInterrupted = toolStatus === "INTERRUPTED" || toolStatus === "CANCELLED";

  const isRunning = part.type === "tool" ? isToolActive : streaming && rawIncomplete;
  const isInterrupted = part.type === "tool" ? isToolInterrupted : !streaming && rawIncomplete;
  const hookStatus = part.type === "hook" ? String(part.status ?? "").toLowerCase() : "";
  const isHookError =
    part.type === "hook" &&
    !isRunning &&
    /(fail|error|deny|block|reject|timeout)/.test(hookStatus);
  const isErrorLike = isToolError || isHookError;
  const hookDurationLabel =
    part.type === "hook" && typeof part.durationMs === "number" && part.durationMs >= 0
      ? part.durationMs < 1000
        ? `${Math.round(part.durationMs)}ms`
        : `${(part.durationMs / 1000).toFixed(1)}s`
      : null;

  const title =
    part.type === "thinking"
      ? "思考"
      : part.type === "tool"
        ? part.name
        : part.title || part.hookId;

  function handleToggleStep() {
    const next = !detailOpen;
    if (next) {
      anchor.onManualExpand();
    } else {
      anchor.onManualCollapse();
    }
    setDetailOpen(next);
  }

  function handleThinkingBodyClick() {
    // PC 鼠标划词复制思考内容时不误触折叠
    const sel = window.getSelection?.()?.toString().trim();
    if (sel) return;
    anchor.onManualCollapse();
    setDetailOpen(false);
  }

  return (
    <div className="flex gap-2.5">
      {/* 左侧纯透明图标槽 + 极细竖线（与安卓 ThinkingStepRow 1:1，零圆底盒、不穿过图标） */}
      <div className="flex w-5 shrink-0 flex-col items-center">
        <div
          className={`flex h-5 w-5 items-center justify-center ${
            isRunning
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
        {hasNext && (
          <div className="my-1 w-0.5 flex-1 rounded-mio-pill bg-[var(--mio-border)]/75" />
        )}
      </div>

      {/* 右侧步骤内容（透明融入大气泡，无多余嵌套色块） */}
      <div className={`min-w-0 flex-1 ${hasNext ? "pb-2.5" : ""}`}>
        <Button
          variant="ghost"
          aria-expanded={detailOpen}
          onClick={handleToggleStep}
          className={`flex h-5 w-full select-none justify-between gap-2 border-0 px-0 py-0 text-left text-mio-sm font-medium transition-colors ${
            isRunning
              ? "text-[var(--mio-accent)]"
              : isErrorLike
                ? "text-[var(--mio-danger)]"
                : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
          }`}
        >
          <span className="truncate font-mono">{title}</span>
          <span
            className={`shrink-0 text-mio-xs font-normal ${
              isRunning
                ? "text-[var(--mio-accent)]"
                : isErrorLike
                  ? "text-[var(--mio-danger)]"
                  : "text-[var(--mio-text-muted)]"
            }`}
          >
            {part.type === "tool" && toolStatus
              ? formatToolRowBadge(toolStatus, toolArgsBytes, detailOpen)
              : isRunning
                ? "进行中"
                : isHookError
                  ? `${hookDurationLabel ? `${hookDurationLabel} · ` : ""}失败/拦截`
                  : isInterrupted
                    ? "已中断"
                    : `${hookDurationLabel ? `${hookDurationLabel} · ` : ""}${detailOpen ? "收起" : "展开"}`}
          </span>
        </Button>

        <ContentReveal visible={detailOpen} releaseWhenClosed={part.type !== "thinking"}>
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
                  <Surface as="pre" slot="codeBlock" className="m-0 select-text overflow-x-auto rounded-mio-sm px-3 py-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                    {part.arguments}
                  </Surface>
                )}
                {part.content && (
                  <Surface as="pre" slot="codeBlock" className="m-0 max-h-56 select-text overflow-auto rounded-mio-sm px-3 py-2 font-mono text-mio-xs text-[var(--mio-text)]">
                    {part.content}
                  </Surface>
                )}
              </>
            )}
            {part.type === "hook" && part.detail && (
              <div className="select-text py-0.5 text-mio-sm text-[var(--mio-text-muted)]">
                {part.detail}
              </div>
            )}
          </div>
        </ContentReveal>
      </div>
    </div>
  );
}
