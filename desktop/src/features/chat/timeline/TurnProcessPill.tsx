import { memo, useCallback } from "react";
import {
  AppIcons,
  DefaultChatTurnProcessChrome,
  useActiveStylePack,
} from "@/designsystem";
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
 * 展示实时活动/汇总耗时，点击展开右侧过程检视面板，视觉外壳委托 `StylePack.chatStage.TurnProcessChrome`。
 */
export const TurnProcessPill = memo(function TurnProcessPill({
  timeline,
  turnHeadMessageId,
  inspected = false,
  onOpenProcess,
}: TurnProcessPillProps) {
  const TurnProcessChrome =
    useActiveStylePack().chatStage?.TurnProcessChrome ?? DefaultChatTurnProcessChrome;
  const label = formatTurnPillLabel(timeline);
  const LeadingIcon = resolveLeadingIcon(timeline);
  const isRunning = timeline.hasRunningStep;
  const isFailed = !isRunning && timeline.hasFailedStep;
  const handleToggle = useCallback(
    () => onOpenProcess(turnHeadMessageId),
    [onOpenProcess, turnHeadMessageId],
  );

  return (
    <TurnProcessChrome
      variant="pill"
      label={label}
      running={isRunning}
      failed={isFailed}
      expanded={Boolean(inspected)}
      onToggle={handleToggle}
      testId={`turn-process-pill:${turnHeadMessageId}`}
      leadingSlot={
        <>
          <LeadingIcon
            className={`h-3.5 w-3.5 shrink-0 ${isRunning ? "mio-turn-pill-pulse" : ""}`}
          />
          {isRunning && <span aria-hidden="true" className="mio-turn-pill-dot" />}
        </>
      }
      trailingSlot={<AppIcons.ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-70" />}
    />
  );
});
