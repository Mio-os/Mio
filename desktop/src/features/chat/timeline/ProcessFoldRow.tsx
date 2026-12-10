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
  if (thinkingCount > 0) summaryBits.push("思考");
  if (toolCount > 0) summaryBits.push(`${toolCount} 次工具`);
  if (hookCount > 0) summaryBits.push(`${hookCount} 个钩子`);
  const summaryLabel = hasRunning
    ? `正在执行 · ${summaryBits.join(" / ") || "思考"}`
    : `过程 · ${summaryBits.join(" / ") || `${parts.length} 步`}`;

  return (
    <div className="mb-2.5 rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface-elevated)]/70">
      <button
        type="button"
        onClick={() => setExpanded((v) => !v)}
        className="flex w-full cursor-pointer select-none items-center justify-between gap-2 px-3 py-1.5 text-left text-[12px] text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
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
          <AppIcons.ChevronDown className="h-3.5 w-3.5 shrink-0" />
        ) : (
          <AppIcons.ChevronRight className="h-3.5 w-3.5 shrink-0" />
        )}
      </button>

      {expanded && (
        <div className="flex flex-col gap-2 border-t border-[var(--mio-border)] px-3 py-2.5 text-[12.5px]">
          {parts.map((part, idx) => (
            <ProcessStepItem key={idx} part={part} />
          ))}
        </div>
      )}
    </div>
  );
}

function ProcessStepItem({ part }: { part: ProcessPart }) {
  if (part.type === "thinking") {
    return (
      <div className="flex flex-col gap-1">
        <div className="flex select-none items-center gap-1.5 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
          <AppIcons.Thinking className="h-3.5 w-3.5" />
          <span>思考</span>
        </div>
        <div className="whitespace-pre-wrap rounded-[6px] bg-[var(--mio-surface)] px-2.5 py-2 font-mono text-[12px] leading-relaxed text-[var(--mio-text-muted)]">
          {part.content || "…"}
        </div>
      </div>
    );
  }

  if (part.type === "tool") {
    return (
      <div className="flex flex-col gap-1 rounded-[6px] border border-[var(--mio-border)] bg-[var(--mio-surface)] p-2.5">
        <div className="flex select-none items-center justify-between gap-2 text-[12px]">
          <span className="flex items-center gap-1.5 font-medium text-[var(--mio-text)]">
            {part.running ? (
              <AppIcons.Loading className="h-3.5 w-3.5 animate-spin text-[var(--mio-accent)]" />
            ) : (
              <AppIcons.Tool className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
            )}
            <span className="font-mono">{part.name}</span>
          </span>
          <span className="text-[11px] text-[var(--mio-text-muted)]">
            {part.running ? "运行中" : "已完成"}
          </span>
        </div>
        {part.arguments && (
          <pre className="m-0 overflow-x-auto rounded bg-[var(--mio-surface-elevated)] px-2 py-1.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
            {part.arguments}
          </pre>
        )}
        {part.content && (
          <pre className="m-0 max-h-48 overflow-auto rounded bg-[var(--mio-surface-elevated)] px-2 py-1.5 font-mono text-[11.5px] text-[var(--mio-text)]">
            {part.content}
          </pre>
        )}
      </div>
    );
  }

  return (
    <div className="flex items-center justify-between gap-2 rounded-[6px] bg-[var(--mio-surface)] px-2.5 py-1.5 text-[12px]">
      <span className="flex items-center gap-1.5">
        <AppIcons.Heartbeat className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
        <span>{part.title || part.hookId}</span>
      </span>
      <span className="text-[11px] text-[var(--mio-text-muted)]">
        {part.running ? "运行中" : part.status || "已完成"}
      </span>
    </div>
  );
}
