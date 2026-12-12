import { useState } from "react";
import type { ChatMessagePart } from "@/api/types";
import { AppIcons } from "@/designsystem/icons/AppIcons";

export type ProcessPart = Extract<
  ChatMessagePart,
  { type: "thinking" | "tool" | "hook" }
>;

interface ProcessFoldRowProps {
  parts: ProcessPart[];
  streaming?: boolean;
}

/**
 * 1:1 还原安卓 Mio 过程折叠时间线：
 * 折叠为单行柔和胶囊；展开后相邻步骤在左侧图标槽中心以竖线两两连接，止于图标外框加呼吸间隙、绝不穿过图标。
 */
export function ProcessFoldRow({ parts, streaming = false }: ProcessFoldRowProps) {
  const [expanded, setExpanded] = useState(false);

  const hasRunning =
    streaming &&
    parts.some(
      (p) =>
        (p.type === "thinking" && !p.finishedAt) ||
        (p.type === "tool" && p.running) ||
        (p.type === "hook" && p.running),
    );

  const thinkingCount = parts.filter((p) => p.type === "thinking").length;
  const toolCount = parts.filter((p) => p.type === "tool").length;
  const hookCount = parts.filter((p) => p.type === "hook").length;

  const summaryBits: string[] = [];
  if (thinkingCount > 0) summaryBits.push("思考过程");
  if (toolCount > 0) summaryBits.push(`${toolCount} 次工具`);
  if (hookCount > 0) summaryBits.push(`${hookCount} 个钩子`);
  const summaryLabel = hasRunning
    ? `正在思考与调用 · ${summaryBits.join(" / ") || "处理中"}`
    : summaryBits.join(" · ") || `${parts.length} 步过程`;

  return (
    <div className="mio-slot-thinking mb-3 overflow-hidden rounded-[14px]">
      <button
        type="button"
        onClick={() => setExpanded((v) => !v)}
        className="flex w-full cursor-pointer select-none items-center justify-between gap-2 px-3.5 py-2 text-left text-[12.5px] text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
      >
        <span className="flex items-center gap-2 truncate">
          {hasRunning ? (
            <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--mio-accent)]" />
          ) : (
            <AppIcons.Thinking className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
          )}
          <span className="truncate font-medium">{summaryLabel}</span>
        </span>
        {expanded ? (
          <AppIcons.ChevronDown className="h-3.5 w-3.5 shrink-0 opacity-75" />
        ) : (
          <AppIcons.ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-75" />
        )}
      </button>

      {expanded && (
        <div className="flex flex-col border-t border-[var(--mio-border)]/70 px-3.5 py-3">
          {parts.map((part, idx) => (
            <TimelineStepRow
              key={idx}
              part={part}
              hasNext={idx < parts.length - 1}
              streaming={streaming}
            />
          ))}
        </div>
      )}
    </div>
  );
}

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

  const rawIncomplete =
    (part.type === "thinking" && !part.finishedAt) ||
    (part.type === "tool" && part.running) ||
    (part.type === "hook" && part.running);
  const isRunning = streaming && rawIncomplete;
  const isInterrupted = !streaming && rawIncomplete;

  const title =
    part.type === "thinking"
      ? "思考"
      : part.type === "tool"
        ? part.name
        : part.title || part.hookId;

  return (
    <div className="flex gap-3">
      {/* 左侧图标槽 + 居中竖线（止于图标外框加 4px 呼吸间隙，绝不穿过图标） */}
      <div className="flex w-6 shrink-0 flex-col items-center">
        <div
          className={`mio-slot-inset flex h-6 w-6 items-center justify-center rounded-full ${
            isInterrupted ? "text-[var(--mio-text-muted)]" : "text-[var(--mio-accent)]"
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
          <div className="my-1 w-[1.5px] flex-1 rounded-full bg-[var(--mio-border)]" />
        )}
      </div>

      {/* 右侧步骤内容 */}
      <div className={`min-w-0 flex-1 ${hasNext ? "pb-3" : ""}`}>
        <button
          type="button"
          onClick={() => setDetailOpen((v) => !v)}
          className="flex h-6 w-full cursor-pointer select-none items-center justify-between gap-2 text-left text-[12.5px] font-medium text-[var(--mio-text)] hover:text-[var(--mio-accent)]"
        >
          <span className="truncate font-mono">{title}</span>
          <span className="shrink-0 text-[11px] font-normal text-[var(--mio-text-muted)]">
            {isRunning ? "进行中" : isInterrupted ? "已中断" : detailOpen ? "收起" : "展开"}
          </span>
        </button>

        {detailOpen && (
          <div className="mt-1.5 flex flex-col gap-1.5">
            {part.type === "thinking" && (
              <div className="mio-slot-inset mio-ink-thinking select-text whitespace-pre-wrap rounded-[10px] px-3 py-2 text-[12.5px] leading-relaxed">
                {part.content || "…"}
              </div>
            )}
            {part.type === "tool" && (
              <>
                {part.arguments && (
                  <pre className="mio-slot-code-block m-0 select-text overflow-x-auto rounded-[10px] px-3 py-2 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                    {part.arguments}
                  </pre>
                )}
                {part.content && (
                  <pre className="mio-slot-code-block m-0 max-h-48 select-text overflow-auto rounded-[10px] px-3 py-2 font-mono text-[11.5px] text-[var(--mio-text)]">
                    {part.content}
                  </pre>
                )}
              </>
            )}
            {part.type === "hook" && part.detail && (
              <div className="mio-slot-inset select-text rounded-[10px] px-3 py-2 text-[12px] text-[var(--mio-text-muted)]">
                {part.detail}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
