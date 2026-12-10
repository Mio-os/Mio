import { memo, useMemo, useState } from "react";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { MarkdownRenderer } from "./MarkdownRenderer";
import { ProcessFoldRow, type ProcessPart } from "./ProcessFoldRow";

interface MessageBubbleProps {
  message: ChatMessage;
  versions?: string[];
  streaming?: boolean;
  onRegenerate?: (messageId: string) => void;
  onDelete?: (messageId: string) => void;
  onSelectVersion?: (versionId: string) => void;
}

type RenderSegment =
  | { kind: "process"; parts: ProcessPart[] }
  | { kind: "body"; part: ChatMessagePart };

function groupParts(parts: ChatMessagePart[]): RenderSegment[] {
  const segments: RenderSegment[] = [];
  for (const part of parts) {
    if (part.type === "thinking" || part.type === "tool" || part.type === "hook") {
      const prev = segments[segments.length - 1];
      if (prev && prev.kind === "process") {
        prev.parts.push(part);
      } else {
        segments.push({ kind: "process", parts: [part] });
      }
    } else {
      segments.push({ kind: "body", part });
    }
  }
  return segments;
}

function extractPlainText(parts: ChatMessagePart[]): string {
  return parts
    .filter((p): p is Extract<ChatMessagePart, { type: "text" }> => p.type === "text")
    .map((p) => p.content)
    .join("\n\n");
}

/**
 * 单条消息 = 单个完整气泡（对齐 Mio 主聊天一体气泡观感与跨段选字）。
 */
export const MessageBubble = memo(function MessageBubble({
  message,
  versions,
  streaming = false,
  onRegenerate,
  onDelete,
  onSelectVersion,
}: MessageBubbleProps) {
  const [copied, setCopied] = useState(false);
  const isUser = message.role === "User";
  const segments = useMemo(() => groupParts(message.parts), [message.parts]);

  const versionList = versions && versions.length > 1 ? versions : null;
  const versionIdx = versionList ? versionList.indexOf(message.id) : -1;

  async function handleCopy() {
    const text = extractPlainText(message.parts);
    if (!text) return;
    await navigator.clipboard.writeText(text).catch(() => {});
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1400);
  }

  if (isUser) {
    const plain = extractPlainText(message.parts);
    return (
      <div className="group flex flex-col items-end gap-1 py-2">
        <div className="max-w-[78%] rounded-[var(--mio-radius-lg)] rounded-tr-[6px] bg-[var(--mio-user-bubble)] px-4 py-2.5 text-[14px] leading-relaxed text-[var(--mio-user-bubble-fg)]">
          <div className="whitespace-pre-wrap break-words">{plain}</div>
        </div>
        <div className="flex select-none items-center gap-0.5 opacity-0 transition-opacity group-hover:opacity-100">
          <IconButton label="复制" size="sm" onClick={handleCopy}>
            {copied ? (
              <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" />
            ) : (
              <AppIcons.Copy className="h-3.5 w-3.5" />
            )}
          </IconButton>
          {onDelete && !message.id.startsWith("optimistic-") && (
            <IconButton label="删除" size="sm" danger onClick={() => onDelete(message.id)}>
              <AppIcons.Delete className="h-3.5 w-3.5" />
            </IconButton>
          )}
        </div>
      </div>
    );
  }

  return (
    <div className="group flex flex-col items-start gap-1.5 py-2.5">
      <div className="w-full rounded-[var(--mio-radius-lg)] border border-[var(--mio-border)] bg-[var(--mio-assistant-bubble)] px-5 py-4 shadow-[0_1px_2px_rgba(0,0,0,0.03)]">
        {segments.length === 0 && streaming ? (
          <div className="flex select-none items-center gap-2 text-[13px] text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-accent)]" />
            <span>等待首字…</span>
          </div>
        ) : (
          segments.map((seg, idx) => {
            if (seg.kind === "process") {
              return <ProcessFoldRow key={`p-${idx}`} parts={seg.parts} streaming={streaming} />;
            }
            const part = seg.part;
            if (part.type === "text") {
              const isTail = idx === segments.length - 1;
              return (
                <MarkdownRenderer
                  key={`t-${idx}`}
                  content={part.content}
                  streaming={streaming && isTail}
                />
              );
            }
            if (part.type === "summary") {
              return (
                <div
                  key={`s-${idx}`}
                  className="my-2 rounded-[var(--mio-radius-sm)] border border-dashed border-[var(--mio-border)] bg-[var(--mio-surface-elevated)] px-3 py-2 text-[12.5px] text-[var(--mio-text-muted)]"
                >
                  <div className="mb-1 select-none font-medium text-[var(--mio-text)]">
                    上下文压缩摘要
                  </div>
                  <div className="whitespace-pre-wrap">{part.content}</div>
                </div>
              );
            }
            if (part.type === "deliverable") {
              return (
                <div
                  key={`d-${idx}`}
                  className="my-2 flex items-center gap-2 rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface-elevated)] px-3 py-2 text-[12.5px]"
                >
                  <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                  <div className="min-w-0">
                    <div className="truncate font-medium">{part.description}</div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {part.path}
                    </div>
                  </div>
                </div>
              );
            }
            return null;
          })
        )}
      </div>

      {!streaming && (
        <div className="flex select-none items-center gap-1 px-1 text-[12px] text-[var(--mio-text-muted)] opacity-0 transition-opacity group-hover:opacity-100">
          <IconButton label="复制正文" size="sm" onClick={handleCopy}>
            {copied ? (
              <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" />
            ) : (
              <AppIcons.Copy className="h-3.5 w-3.5" />
            )}
          </IconButton>
          {onRegenerate && (
            <IconButton label="重新生成" size="sm" onClick={() => onRegenerate(message.id)}>
              <AppIcons.Regenerate className="h-3.5 w-3.5" />
            </IconButton>
          )}
          {onDelete && (
            <IconButton label="删除" size="sm" danger onClick={() => onDelete(message.id)}>
              <AppIcons.Delete className="h-3.5 w-3.5" />
            </IconButton>
          )}
          {versionList && versionIdx >= 0 && onSelectVersion && (
            <div className="ml-1 inline-flex items-center gap-0.5 rounded-[6px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-1 py-0.5">
              <button
                type="button"
                disabled={versionIdx <= 0}
                onClick={() => onSelectVersion(versionList[versionIdx - 1])}
                className="cursor-pointer p-0.5 hover:text-[var(--mio-text)] disabled:opacity-35"
                aria-label="上一版本"
              >
                <AppIcons.ChevronLeft className="h-3.5 w-3.5" />
              </button>
              <span className="px-1 font-mono text-[11px]">
                {versionIdx + 1}/{versionList.length}
              </span>
              <button
                type="button"
                disabled={versionIdx >= versionList.length - 1}
                onClick={() => onSelectVersion(versionList[versionIdx + 1])}
                className="cursor-pointer p-0.5 hover:text-[var(--mio-text)] disabled:opacity-35"
                aria-label="下一版本"
              >
                <AppIcons.ChevronRight className="h-3.5 w-3.5" />
              </button>
            </div>
          )}
        </div>
      )}
    </div>
  );
});
