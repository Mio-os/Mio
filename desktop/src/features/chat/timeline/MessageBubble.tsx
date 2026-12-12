import { memo, useMemo, useState } from "react";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { showToast } from "@/designsystem";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { useNodeStore } from "@/store/nodeStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { A2uiCard, MarkdownRenderer } from "@/shared";
import { NodeFilePreviewModal } from "@/shared/hostfs/NodeFilePreviewModal";
import { speakMessageText, stopActiveSpeech } from "@/shared/voice/voiceRuntime";
import { McpAppCard } from "./McpAppCard";
import {
  MessageDocumentAttachment,
  MessageImageAttachment,
} from "./MessageAttachmentView";
import { ProcessFoldRow, type ProcessPart } from "./ProcessFoldRow";

interface MessageBubbleProps {
  message: ChatMessage;
  modelLabel?: string;
  modelWireId?: string;
  versions?: string[];
  streaming?: boolean;
  onRegenerate?: (messageId: string) => void;
  onEditMessage?: (messageId: string, text: string) => Promise<boolean>;
  onResetAfter?: (messageId: string) => void;
  onBranchSession?: () => void;
  onUnfoldSummary?: (summaryId: string) => void;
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
  onEditMessage,
  onResetAfter,
  onBranchSession,
  onUnfoldSummary,
  onDelete,
  onSelectVersion,
  onA2uiAction,
}: MessageBubbleProps) {
  const client = useNodeStore((s) => s.client);
  const [copied, setCopied] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const [editing, setEditing] = useState(false);
  const [editDraft, setEditDraft] = useState("");
  const [savingEdit, setSavingEdit] = useState(false);
  const [confirmReset, setConfirmReset] = useState(false);
  const [previewDeliverable, setPreviewDeliverable] = useState<{
    path: string;
    description: string;
  } | null>(null);

  const showUserAvatar = usePreferencesStore((s) => s.showUserAvatar);
  const assistantHeaderMode = usePreferencesStore((s) => s.assistantHeaderMode);
  const showMessageBubble = usePreferencesStore((s) => s.showMessageBubble);
  const showDateTime = usePreferencesStore((s) => s.showDateTime);
  const showTokenStats = usePreferencesStore((s) => s.showTokenStats);
  const avatarSurge = usePreferencesStore((s) => s.avatarSurge);

  const isUser = message.role === "User";
  const isOptimistic = message.id.startsWith("optimistic-");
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

  async function handleToggleSpeak() {
    if (speaking) {
      stopActiveSpeech();
      setSpeaking(false);
      return;
    }
    const text = extractPlainText(message.parts);
    if (!text || !client) return;
    setSpeaking(true);
    try {
      await speakMessageText(client, text, () => setSpeaking(false));
    } catch (err) {
      setSpeaking(false);
      showToast(err instanceof Error ? err.message : String(err), "error");
    }
  }

  function handleResetClick() {
    if (!onResetAfter) return;
    if (!confirmReset) {
      setConfirmReset(true);
      window.setTimeout(() => setConfirmReset(false), 3200);
      return;
    }
    setConfirmReset(false);
    onResetAfter(message.id);
  }

  async function commitEdit() {
    if (!onEditMessage || savingEdit) return;
    const cleaned = editDraft.trim();
    if (!cleaned) return;
    setSavingEdit(true);
    try {
      const ok = await onEditMessage(message.id, cleaned);
      if (ok) setEditing(false);
    } finally {
      setSavingEdit(false);
    }
  }

  if (isUser) {
    const plain = extractPlainText(message.parts);
    const attachmentParts = message.parts.filter(
      (p): p is Extract<ChatMessagePart, { type: "image" | "document" }> =>
        p.type === "image" || p.type === "document",
    );
    return (
      <div className="group flex flex-col items-end gap-1 py-2.5">
        <div className="flex max-w-[82%] items-start gap-2.5">
          <div className="flex flex-col items-end gap-1.5">
            {attachmentParts.length > 0 && (
              <div className="flex flex-wrap justify-end gap-2">
                {attachmentParts.map((part, idx) =>
                  part.type === "image" ? (
                    <MessageImageAttachment key={`uimg-${idx}`} url={part.url} />
                  ) : (
                    <MessageDocumentAttachment
                      key={`udoc-${idx}`}
                      url={part.url}
                      fileName={part.fileName}
                    />
                  ),
                )}
              </div>
            )}

            {editing ? (
              <div className="mio-slot-float flex w-[min(480px,72vw)] flex-col gap-2 rounded-[16px] p-3">
                <textarea
                  autoFocus
                  rows={3}
                  value={editDraft}
                  disabled={savingEdit}
                  onChange={(e) => setEditDraft(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Escape") setEditing(false);
                    if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) {
                      e.preventDefault();
                      void commitEdit();
                    }
                  }}
                  className="w-full resize-y rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-2 text-[13.5px] leading-relaxed text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
                />
                <div className="flex items-center justify-end gap-1.5 text-[12px]">
                  <button
                    type="button"
                    disabled={savingEdit}
                    onClick={() => setEditing(false)}
                    className="mio-tactile cursor-pointer rounded-full border border-[var(--mio-border)] px-3 py-1 text-[var(--mio-text-muted)]"
                  >
                    取消
                  </button>
                  <button
                    type="button"
                    disabled={savingEdit || !editDraft.trim()}
                    onClick={() => void commitEdit()}
                    className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-accent)] px-3 py-1 font-medium text-[var(--mio-accent-fg)] disabled:opacity-45"
                  >
                    {savingEdit ? "保存中…" : "保存修改"}
                  </button>
                </div>
              </div>
            ) : (
              plain && (
                <div
                  style={{
                    fontFamily: "var(--mio-chat-font-family)",
                    fontSize: "var(--mio-chat-font-size)",
                    fontWeight: "var(--mio-chat-font-weight)" as never,
                  }}
                  className={
                    showMessageBubble
                      ? "mio-slot-user-bubble rounded-[20px] rounded-tr-[6px] px-4 py-2.5 leading-relaxed text-[var(--mio-user-bubble-fg)]"
                      : "px-1 py-1 leading-relaxed text-[var(--mio-text)]"
                  }
                >
                  <div className="select-text whitespace-pre-wrap break-words">{plain}</div>
                </div>
              )
            )}
          </div>
          {showUserAvatar && <EntityIcon name="U" size={30} shape="circle" accent />}
        </div>

        <div className="flex select-none items-center gap-1 px-1">
          {timeLabel && (
            <span className="font-mono text-[11px] text-[var(--mio-text-muted)]/75">
              {timeLabel}
            </span>
          )}
          {!editing && (
            <div className="flex items-center gap-0.5 opacity-0 transition-opacity duration-150 group-hover:opacity-100">
              <IconButton label="复制" size="sm" onClick={handleCopy}>
                {copied ? (
                  <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" />
                ) : (
                  <AppIcons.Copy className="h-3.5 w-3.5" />
                )}
              </IconButton>
              {onEditMessage && !isOptimistic && (
                <IconButton
                  label="编辑消息"
                  size="sm"
                  onClick={() => {
                    setEditDraft(plain);
                    setEditing(true);
                  }}
                >
                  <AppIcons.Edit className="h-3.5 w-3.5" />
                </IconButton>
              )}
              {onResetAfter && !isOptimistic && (
                confirmReset ? (
                  <button
                    type="button"
                    onClick={handleResetClick}
                    className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-danger-soft)] px-2 py-0.5 text-[11px] font-medium text-[var(--mio-danger)]"
                  >
                    确认清空后续?
                  </button>
                ) : (
                  <IconButton label="清空此条之后的消息" size="sm" onClick={handleResetClick}>
                    <AppIcons.ResetAfter className="h-3.5 w-3.5" />
                  </IconButton>
                )
              )}
              {onDelete && !isOptimistic && (
                <IconButton label="删除" size="sm" danger onClick={() => onDelete(message.id)}>
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              )}
            </div>
          )}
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
      {assistantHeaderMode !== "hidden" && (
        <div className="flex select-none items-center gap-2 px-1 text-[12px] text-[var(--mio-text-muted)]">
          <span
            className={`mio-slot-pill inline-flex h-6 w-6 items-center justify-center rounded-full text-[var(--mio-accent)] ${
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

      <div
        className={
          showMessageBubble
            ? "mio-slot-assistant-bubble w-full rounded-[20px] rounded-tl-[6px] px-5 py-4"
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
            if (part.type === "image") {
              return (
                <div key={`img-${idx}`} className="my-2">
                  <MessageImageAttachment url={part.url} />
                </div>
              );
            }
            if (part.type === "document") {
              return (
                <div key={`doc-${idx}`} className="my-2">
                  <MessageDocumentAttachment url={part.url} fileName={part.fileName} />
                </div>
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
                  className="mio-slot-inset my-2 rounded-[12px] border-dashed px-3.5 py-2.5 text-[12.5px] text-[var(--mio-text-muted)]"
                >
                  <div className="mb-1 flex select-none items-center justify-between gap-2">
                    <span className="font-medium text-[var(--mio-text)]">上下文压缩摘要</span>
                    {onUnfoldSummary && !streaming && (
                      <button
                        type="button"
                        onClick={() => onUnfoldSummary(message.id)}
                        className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-accent-soft)]/80 px-2.5 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]"
                      >
                        展开原文
                      </button>
                    )}
                  </div>
                  <div className="select-text whitespace-pre-wrap">{part.content}</div>
                </div>
              );
            }
            if (part.type === "mcp_app") {
              return (
                <McpAppCard
                  key={`mcp-${idx}`}
                  serverId={part.serverId}
                  toolName={part.toolName}
                  resourceUri={part.resourceUri}
                  title={part.title}
                  resultJson={part.resultJson}
                />
              );
            }
            if (part.type === "deliverable") {
              return (
                <button
                  key={`d-${idx}`}
                  type="button"
                  onClick={() =>
                    setPreviewDeliverable({ path: part.path, description: part.description })
                  }
                  className="mio-slot-inset mio-pressable my-2 flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-[12px] px-3.5 py-2.5 text-left text-[12.5px]"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="truncate font-medium text-[var(--mio-text)]">
                        {part.description || "交付文件"}
                      </div>
                      <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                        {part.path}
                      </div>
                    </div>
                  </div>
                  <span className="shrink-0 text-[11.5px] font-medium text-[var(--mio-accent)]">
                    预览
                  </span>
                </button>
              );
            }
            return null;
          })
        )}
      </div>

      {!streaming && (
        <div className="flex select-none items-center gap-1 px-1 text-[12px] text-[var(--mio-text-muted)] opacity-0 transition-opacity duration-150 group-hover:opacity-100">
          <IconButton label="复制正文" size="sm" onClick={handleCopy}>
            {copied ? (
              <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" />
            ) : (
              <AppIcons.Copy className="h-3.5 w-3.5" />
            )}
          </IconButton>
          {client && (
            <IconButton
              label={speaking ? "停止朗读" : "朗读正文 (TTS)"}
              size="sm"
              onClick={() => void handleToggleSpeak()}
            >
              {speaking ? (
                <AppIcons.Stop className="h-3.5 w-3.5 text-[var(--mio-danger)]" />
              ) : (
                <AppIcons.Speak className="h-3.5 w-3.5" />
              )}
            </IconButton>
          )}
          {onRegenerate && (
            <IconButton label="重新生成" size="sm" onClick={() => onRegenerate(message.id)}>
              <AppIcons.Regenerate className="h-3.5 w-3.5" />
            </IconButton>
          )}
          {onBranchSession && (
            <IconButton label="创建会话分支" size="sm" onClick={onBranchSession}>
              <AppIcons.Branch className="h-3.5 w-3.5" />
            </IconButton>
          )}
          {onResetAfter && (
            confirmReset ? (
              <button
                type="button"
                onClick={handleResetClick}
                className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-danger-soft)] px-2 py-0.5 text-[11px] font-medium text-[var(--mio-danger)]"
              >
                确认清空后续?
              </button>
            ) : (
              <IconButton label="清空此条之后的消息" size="sm" onClick={handleResetClick}>
                <AppIcons.ResetAfter className="h-3.5 w-3.5" />
              </IconButton>
            )
          )}
          {onDelete && (
            <IconButton label="删除" size="sm" danger onClick={() => onDelete(message.id)}>
              <AppIcons.Delete className="h-3.5 w-3.5" />
            </IconButton>
          )}
          {versionList && versionIdx >= 0 && onSelectVersion && (
            <div className="mio-slot-pill ml-1 inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5">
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
      {previewDeliverable && (
        <NodeFilePreviewModal
          open={true}
          path={previewDeliverable.path}
          title={previewDeliverable.description}
          onClose={() => setPreviewDeliverable(null)}
        />
      )}
    </div>
  );
});
