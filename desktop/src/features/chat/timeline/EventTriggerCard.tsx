import { AppIcons, Button, Surface } from "@/designsystem";
import { memo, useMemo, useState } from "react";
import type { ChatMessage } from "@/api/types";
import { useListAnchor } from "./ListAnchorContext";
import { formatDateTime } from "./messageBubbleHelpers";
import { normalizeMessageSource } from "./turnGrouping";

interface EventTriggerCardProps {
  message: ChatMessage;
  showDateTime: boolean;
}

export function eventTriggerTitle(message: ChatMessage): string {
  const source = normalizeMessageSource(message.source);
  switch (source) {
    case "schedule":
      return "定时唤醒";
    case "goal":
      return "目标续跑";
    case "subagent": {
      const placement = message.receiptPlacement?.toUpperCase();
      if (placement === "SAME_RUN") return "子代理报告 · 同一轮继续";
      if (placement === "NEW_RUN") return "子代理报告 · 本批另起一轮";
      return "子代理报告";
    }
    case "job":
      return "后台任务完成";
    case "external":
      return "外部请求";
    case "memory":
      return "记忆触发";
    default:
      return "事件触发";
  }
}

function EventTriggerIcon({ source }: { source: string }) {
  const cls = "h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]";
  switch (source) {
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

/** 桌面端事件触发卡（对齐 Android EventTriggerCard：非 user 来源的唤醒消息不再误画成用户气泡）。 */
export const EventTriggerCard = memo(function EventTriggerCard({
  message,
  showDateTime,
}: EventTriggerCardProps) {
  const anchor = useListAnchor();
  const [open, setOpen] = useState(false);
  const source = normalizeMessageSource(message.source);
  const title = useMemo(() => eventTriggerTitle(message), [message]);
  const body = useMemo(
    () =>
      message.parts
        .filter((p): p is Extract<ChatMessage["parts"][number], { type: "text" }> => p.type === "text")
        .map((p) => p.content)
        .join("\n"),
    [message.parts],
  );
  const timeLabel = showDateTime ? formatDateTime(message.createdAt) : null;

  const hasBody = body.trim().length > 0;
  const headerContent = (
    <>
      <EventTriggerIcon source={source} />
      <span className="min-w-0 flex-1 truncate font-medium">{title}</span>
      {timeLabel && <span className="font-mono text-mio-xs opacity-70">{timeLabel}</span>}
      {hasBody && (
        <AppIcons.ChevronRight
          className={`h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)] transition-transform duration-mio-fast ${
            open ? "rotate-90" : ""
          }`}
        />
      )}
    </>
  );

  return (
    <div className="my-1.5 w-full">
      <Surface slot="foldedBox" className="overflow-hidden rounded-mio-lg">
        {hasBody ? (
          <Button
            variant="ghost"
            onClick={() => {
              if (!open) anchor.enterReading();
              setOpen((prev) => !prev);
            }}
            aria-expanded={open}
            className="flex h-auto w-full select-none justify-start gap-2 rounded-none border-0 px-3.5 py-2 text-left text-mio-sm font-normal text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
          >
            {headerContent}
          </Button>
        ) : (
          <div className="flex w-full select-none items-center gap-2 px-3.5 py-2 text-left text-mio-sm text-[var(--mio-text-muted)]">
            {headerContent}
          </div>
        )}
        {open && hasBody && (
          <div className="max-h-[240px] overflow-y-auto border-t-mio-hairline border-[var(--mio-border)]/60 px-3.5 py-2.5 text-mio-sm leading-relaxed whitespace-pre-wrap break-words text-[var(--mio-text-muted)]">
            {body}
          </div>
        )}
      </Surface>
    </div>
  );
});
