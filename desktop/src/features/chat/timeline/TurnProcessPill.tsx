import { memo } from "react";
import { AppIcons, Surface } from "@/designsystem";
import {
  formatTurnPillLabel,
  type AssistantProcessTimeline,
} from "./turnProcessModel";

export interface TurnProcessPillProps {
  timeline: AssistantProcessTimeline;
  turnHeadMessageId: string;
  inspected?: boolean;
  onOpenProcess: (turnHeadMessageId: string) => void;
}

function resolveLeadingIcon(timeline: AssistantProcessTimeline) {
  const act = timeline.activity;
  if (act.kind === "tooling") return AppIcons.Tool;
  if (act.kind === "hooking") return AppIcons.Heartbeat;
  if (act.kind === "thinking") return AppIcons.Thinking;
  if (timeline.toolCount > 0) return AppIcons.Tool;
  if (timeline.hookCount > 0) return AppIcons.Heartbeat;
  if (timeline.eventCount > 0 && timeline.thinkingCount === 0) return AppIcons.Heartbeat;
  return AppIcons.Thinking;
}

/**
 * 回合顶栏右侧紧凑「流程」触发胶囊：
 * 展示实时活动/汇总耗时，点击展开右侧过程检视面板，遵守 prefers-reduced-motion 降级。
 */
export const TurnProcessPill = memo(function TurnProcessPill({
  timeline,
  turnHeadMessageId,
  inspected = false,
  onOpenProcess,
}: TurnProcessPillProps) {
  const label = formatTurnPillLabel(timeline);
  const LeadingIcon = resolveLeadingIcon(timeline);
  const isRunning = timeline.hasRunningStep;
  const isFailed = !isRunning && timeline.hasFailedStep;

  const toneCls = inspected
    ? "border-[var(--mio-accent)] text-[var(--mio-accent)]"
    : isRunning
      ? "text-[var(--mio-accent)]"
      : isFailed
        ? "text-[var(--mio-danger)]"
        : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]";

  return (
    <Surface
      as="button"
      type="button"
      slot="pill"
      radius="pill"
      data-testid={`turn-process-pill:${turnHeadMessageId}`}
      aria-pressed={Boolean(inspected)}
      title={label}
      onClick={() => onOpenProcess(turnHeadMessageId)}
      className={`mio-turn-process-pill mio-tactile inline-flex min-w-0 shrink-0 cursor-pointer items-center gap-1.5 px-2.5 text-mio-xs font-medium ${toneCls}`}
    >
      <LeadingIcon
        className={`h-3.5 w-3.5 shrink-0 ${isRunning ? "mio-turn-pill-pulse" : ""}`}
      />
      {isRunning && <span aria-hidden="true" className="mio-turn-pill-dot" />}
      <span className="min-w-0 truncate">{label}</span>
      <AppIcons.ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-70" />
    </Surface>
  );
});
