import { memo, useMemo, useState } from "react";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { usePreferencesStore } from "@/store/preferencesStore";
import { A2uiCard } from "./A2uiCard";
import { MarkdownRenderer } from "./MarkdownRenderer";
import { ProcessFoldRow, type ProcessPart } from "./ProcessFoldRow";

interface MessageBubbleProps {
  message: ChatMessage;
  modelLabel?: string;
  modelWireId?: string;
  versions?: string[];
  streaming?: boolean;
  onRegenerate?: (messageId: string) => void;
  onDelete?: (messageId: string) => void;
  onSelectVersion?: (versionId: string) => void;
  onA2uiAction?: (actionText: string) => void;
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

function formatDateTime(ts?: number): string | null {
  if (!ts) return null;
  const d = new Date(ts);
  const mm = String(d.getMonth() + 1).padStart(2, "0");
  const dd = String(d.getDate()).padStart(2, "0");
  const hh = String(d.getHours()).padStart(2, "0");
  const mi = String(d.getMinutes()).padStart(2, "0");
  return `${mm}/${dd} ${hh}:${mi}`;
}

export const MessageBubble = memo(function MessageBubble({
  message,
  modelLabel,
  modelWireId,
  versions,
  streaming = false,
  onRegenerate,
  onDelete,
  onSelectVersion,
  onA2uiAction,
}: MessageBubbleProps) {
  const [copied, setCopied] = useState(false);
  const showUserAvatar = usePreferencesStore((s) => s.showUserAvatar);
  const assistantHeaderMode = usePreferencesStore((s) => s.assistantHeaderMode);
  const showMessageBubble = usePreferencesStore((s) => s.showMessageBubble);
  const showDateTime = usePreferencesStore((s) => s.showDateTime);
  const showTokenStats = usePreferencesStore((s) => s.showTokenStats);
  const avatarSurge = usePreferencesStore((s) => s.avatarSurge);

  const isUser = message.role === "User";
  const segments = useMemo(() => groupParts(message.parts), [message.parts]);
  const versionList = versions && versions.length > 1 ? versions : null;
  const versionIdx = versionList ? versionList.indexOf(message.id) : -1;
  const timeLabel = showDateTime ? formatDateTime(message.createdAt) : null;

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
      <div className="group flex flex-col items-end gap-1 py-2.5">
        <div className="flex max-w-[80%] items-start gap-2.5">
          <div
            style={{
              fontFamily: "var(--mio-chat-font-family)",
              fontSize: "var(--mio-chat-font-size)",
              fontWeight: "var(--mio-chat-font-weight)" as never,
              boxShadow: showMessageBubble
                ? "var(--mio-highlight-top), 0 2px 8px -2px rgba(20, 18, 15, 0.08)"
                : undefined,
            }}
            className={
              showMessageBubble
                ? "rounded-[20px] rounded-tr-[6px] border border-[var(--mio-accent)]/15 bg-[var(--mio-user-bubble)] px-4 py-2.5 leading-relaxed text-[var(--mio-user-bubble-fg)]"
                : "px-1 py-1 leading-relaxed text-[var(--mio-text)]"
            }
          >
            <div className="whitespace-pre-wrap break-words">{plain}</div>
          </div>
          {showUserAvatar && <EntityIcon name="U" size={30} shape="circle" accent />}
        </div>

        <div className="flex select-none items-center gap-1 px-1">
          {timeLabel && (
            <span className="font-mono text-[11px] text-[var(--mio-text-muted)]/75">
              {timeLabel}
            </span>
          )}
          <div className="flex items-center gap-0.5 opacity-0 transition-opacity duration-150 group-hover:opacity-100">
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
      </div>
    );
  }

  const durationSec =
    showTokenStats &&
    message.finishedAt &&
    message.createdAt &&
    message.finishedAt > message.createdAt
      ? ((message.finishedAt - message.createdAt) / 1000).toFixed(1)
      : null;

  return (
    <div className="group flex flex-col items-start gap-1.5 py-3">
      {/* 助手消息头（支持模型图标 / 助手图标 / 隐藏 + 生成时头像涌动） */}
      {assistantHeaderMode !== "hidden" && (
        <div className="flex select-none items-center gap-2 px-1 text-[12px] text-[var(--mio-text-muted)]">
          <span
            className={`inline-flex h-6 w-6 items-center justify-center rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface)] text-[var(--mio-accent)] shadow-[var(--mio-highlight-top),0_1px_3px_rgba(0,0,0,0.06)] ${
              streaming && avatarSurge ? "mio-avatar-surge" : ""
            }`}
          >
            {assistantHeaderMode === "model" ? (
              <ModelBrandIcon
                wireId={modelWireId}
                name={modelLabel}
                className="h-3.5 w-3.5"
              />
            ) : (
              <AppIcons.Assistant className="h-3.5 w-3.5" />
            )}
          </span>
          <span className="font-medium text-[var(--mio-text)]">
            {modelLabel || "Mio"}
          </span>
          {durationSec && <span className="font-mono text-[11px] opacity-75">{durationSec}s</span>}
          {timeLabel && <span className="font-mono text-[11px] opacity-70">{timeLabel}</span>}
        </div>
      )}

      {/* 完整助手气泡卡片（支持气泡 / 无气泡纯排切换） */}
      <div
        className={
          showMessageBubble
            ? "mio-card w-full rounded-[20px] rounded-tl-[6px] px-5 py-4"
            : "w-full px-1 py-1"
        }
      >
        {segments.length === 0 && streaming ? (
          <div className="flex select-none items-center gap-2 text-[13px] text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-accent)]" />
            <span>正在生成…</span>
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
            if (part.type === "a2ui") {
              return (
                <A2uiCard
                  key={`a2-${idx}`}
                  raw={part.raw}
                  streaming={streaming}
                  onAction={onA2uiAction}
                />
              );
            }
            if (part.type === "summary") {
              return (
                <div
                  key={`s-${idx}`}
                  className="my-2 rounded-[12px] border border-dashed border-[var(--mio-border)] bg-[var(--mio-surface-low)] px-3.5 py-2.5 text-[12.5px] text-[var(--mio-text-muted)]"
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
                  className="my-2 flex items-center gap-2.5 rounded-[12px] border border-[var(--mio-border)] bg-[var(--mio-surface-low)] px-3.5 py-2.5 text-[12.5px]"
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

      {/* 底部操作条 */}
      {!streaming && (
        <div className="flex select-none items-center gap-1 px-1 text-[12px] text-[var(--mio-text-muted)] opacity-0 transition-opacity duration-150 group-hover:opacity-100">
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
            <div className="ml-1 inline-flex items-center gap-0.5 rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface)] px-1.5 py-0.5 shadow-[0_1px_2px_rgba(0,0,0,0.04)]">
              <button
                type="button"
                disabled={versionIdx <= 0}
                onClick={() => onSelectVersion(versionList[versionIdx - 1])}
                className="cursor-pointer p-0.5 disabled:opacity-35"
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
                className="cursor-pointer p-0.5 disabled:opacity-35"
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
