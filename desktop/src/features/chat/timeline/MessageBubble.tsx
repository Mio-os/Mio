import { memo, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type {
  ChatMessage,
  ChatMessagePart,
  GenerationStats,
  LiveViewInfo,
  TokenUsage,
} from "@/api/types";
import {
  AppIcons,
  ConfirmDialog,
  EntityIcon,
  IconButton,
  showToast,
  Surface,
  surfaceSlotClass,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import {
  A2uiCard,
  MarkdownRenderer,
  NodeFilePreviewModal,
  speakMessageText,
  stopActiveSpeech,
} from "@/shared";
import { useListAnchor } from "./ListAnchorContext";
import { McpAppCard } from "./McpAppCard";
import {
  MessageDocumentAttachment,
  MessageImageAttachment,
} from "./MessageAttachmentView";
import { MessageStatsLine } from "./MessageStatsLine";
import { ProcessFoldRow, type ProcessPart } from "./ProcessFoldRow";
import { UserMessageBubble } from "./UserMessageBubble";

interface MessageBubbleProps {
  message: ChatMessage;
  modelLabel?: string;
  modelWireId?: string;
  assistantName?: string;
  userName?: string;
  userAvatarUrl?: string | null;
  liveUsage?: TokenUsage | null;
  liveStats?: GenerationStats | null;
  liveView?: LiveViewInfo | null;
  versions?: string[];
  streaming?: boolean;
  sessionBusy?: boolean;
  onRegenerate?: (messageId: string) => void;
  onEditMessage?: (messageId: string, text: string) => Promise<boolean>;
  onResetAfter?: (messageId: string) => void;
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

function extractCopyableText(parts: ChatMessagePart[]): string {
  const chunks: string[] = [];
  for (const p of parts) {
    if (p.type === "text" && p.content) chunks.push(p.content);
    else if (p.type === "summary" && p.content) chunks.push(p.content);
    else if (p.type === "a2ui" && p.raw) chunks.push(p.raw);
  }
  return chunks.join("\n\n");
}

function extractEditableText(parts: ChatMessagePart[]): string {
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

function resolveStreamingTailStatus(
  segments: RenderSegment[],
  liveView?: LiveViewInfo | null,
): { tone: "accent" | "muted" | "danger"; label: string } {
  if (liveView?.retry) {
    const { attempt, maxAttempts, reason } = liveView.retry;
    const head = maxAttempts > 0 ? `正在重试 ${attempt}/${maxAttempts}` : "正在重试";
    return { tone: "danger", label: reason ? `${head} · ${reason}` : head };
  }
  const phase = (liveView?.phase ?? "").toUpperCase();
  if (phase === "DOOM_LOOP_TRIPPED") {
    return { tone: "danger", label: "检测到重复无效调用，已自动熔断" };
  }
  if (phase === "COMPACTING") {
    return { tone: "muted", label: "正在压缩上下文…" };
  }
  if (liveView?.awaitingConfirmation) {
    return { tone: "accent", label: "等待审批确认…" };
  }
  const hasRunningStep = segments.some(
    (seg) =>
      seg.kind === "process" &&
      seg.parts.some(
        (p) =>
          (p.type === "tool" && p.running) ||
          (p.type === "hook" && p.running) ||
          (p.type === "thinking" && !p.finishedAt),
      ),
  );
  if (hasRunningStep) {
    return { tone: "muted", label: "正在处理…" };
  }
  const lastSeg = segments[segments.length - 1];
  if (segments.length === 0 || phase === "WAITING" || lastSeg?.kind === "process") {
    return { tone: "accent", label: "等待模型响应…" };
  }
  return { tone: "muted", label: "正在输出…" };
}

export const MessageBubble = memo(function MessageBubble({
  message,
  modelLabel,
  modelWireId,
  assistantName,
  userName,
  userAvatarUrl = null,
  liveUsage = null,
  liveStats = null,
  liveView = null,
  versions,
  streaming = false,
  sessionBusy = false,
  onRegenerate,
  onEditMessage,
  onResetAfter,
  onUnfoldSummary,
  onDelete,
  onSelectVersion,
  onA2uiAction,
}: MessageBubbleProps) {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const voiceSupported = hasNodeCapability(serverInfo, "voice");
  const anchor = useListAnchor();
  const [copied, setCopied] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const [pendingConfirm, setPendingConfirm] = useState<"reset" | "delete" | null>(null);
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
  const isSummaryMsg = message.parts.some((p) => p.type === "summary");
  const copyableText = useMemo(() => extractCopyableText(message.parts), [message.parts]);
  const segments = useMemo(() => groupParts(message.parts), [message.parts]);
  const tailStatus = useMemo(
    () => (streaming ? resolveStreamingTailStatus(segments, liveView) : null),
    [streaming, segments, liveView],
  );
  const versionList = versions && versions.length > 1 ? versions : null;
  const versionIdx = versionList ? versionList.indexOf(message.id) : -1;
  const timeLabel = showDateTime ? formatDateTime(message.createdAt) : null;

  async function handleCopy() {
    if (!copyableText) return;
    await navigator.clipboard.writeText(copyableText).catch(() => {});
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1400);
  }

  async function handleToggleSpeak() {
    if (speaking) {
      stopActiveSpeech();
      setSpeaking(false);
      return;
    }
    if (!copyableText || !client) return;
    setSpeaking(true);
    try {
      await speakMessageText(client, copyableText, () => setSpeaking(false));
    } catch (err) {
      setSpeaking(false);
      showToast(err instanceof Error ? err.message : String(err), "error");
    }
  }

  const confirmDialogNode = (
    <ConfirmDialog
      open={pendingConfirm !== null}
      title={pendingConfirm === "reset" ? "清空后续消息" : "删除消息"}
      description={
        pendingConfirm === "reset"
          ? "确定清空此条消息之后的全部后续对话？此操作不可撤销。"
          : "确定删除这条消息？删除后将无法恢复。"
      }
      confirmLabel={pendingConfirm === "reset" ? "确认清空" : "确认删除"}
      danger
      onConfirm={() => {
        const kind = pendingConfirm;
        setPendingConfirm(null);
        if (kind === "reset") onResetAfter?.(message.id);
        if (kind === "delete") onDelete?.(message.id);
      }}
      onClose={() => setPendingConfirm(null)}
    />
  );

  if (isUser) {
    return (
      <UserMessageBubble
        message={message}
        plain={extractEditableText(message.parts)}
        copyableText={copyableText}
        copied={copied}
        isOptimistic={isOptimistic}
        sessionBusy={sessionBusy}
        timeLabel={timeLabel}
        showUserAvatar={showUserAvatar}
        showMessageBubble={showMessageBubble}
        userName={userName}
        userAvatarUrl={userAvatarUrl}
        onCopy={() => void handleCopy()}
        onEditMessage={onEditMessage}
        onRequestReset={onResetAfter ? () => setPendingConfirm("reset") : undefined}
        onRequestDelete={onDelete ? () => setPendingConfirm("delete") : undefined}
        confirmDialogNode={confirmDialogNode}
      />
    );
  }

  return (
    <div className="group flex flex-col items-start gap-1.5 py-3">
      {assistantHeaderMode !== "hidden" && (
        <div className="flex select-none items-center gap-2 px-1 text-[12px] text-[var(--mio-text-muted)]">
          <span
            className={`inline-flex rounded-full ${
              streaming && avatarSurge ? "mio-avatar-surge" : ""
            }`}
          >
            {assistantHeaderMode === "model" ? (
              <EntityIcon
                name={modelLabel || "Mio"}
                brandType="model"
                modelWireId={modelWireId}
                size={24}
                shape="circle"
              />
            ) : (
              <EntityIcon name={assistantName || "默认助手"} size={24} shape="circle" accent />
            )}
          </span>
          <span className="font-medium text-[var(--mio-text)]">
            {assistantHeaderMode === "assistant"
              ? assistantName || "默认助手"
              : modelLabel || "Mio"}
          </span>
          {timeLabel && <span className="font-mono text-[11px] opacity-70">{timeLabel}</span>}
        </div>
      )}

      <div
        className={
          showMessageBubble
            ? `${surfaceSlotClass("assistantBubble")} w-full rounded-[20px] rounded-tl-[6px] px-5 py-4`
            : "w-full px-1 py-1"
        }
      >
        {segments.length === 0 && streaming ? (
          <div
            className={`flex select-none items-center gap-2 text-[13px] ${
              tailStatus?.tone === "danger"
                ? "text-[var(--mio-danger)]"
                : "text-[var(--mio-text-muted)]"
            }`}
          >
            <AppIcons.Loading className="h-4 w-4 shrink-0 animate-spin text-[var(--mio-accent)]" />
            <span className="truncate">{tailStatus?.label || "等待模型响应…"}</span>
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
                  onEnterReading={anchor.enterReading}
                />
              );
            }
            if (part.type === "summary") {
              return (
                <Surface
                  key={`s-${idx}`}
                  slot="inset" className="my-2 rounded-[12px] border-dashed px-3.5 py-2.5 text-[12.5px] text-[var(--mio-text-muted)]"
                >
                  <div className="mb-1 flex select-none items-center justify-between gap-2">
                    <span className="font-medium text-[var(--mio-text)]">上下文压缩摘要</span>
                    {onUnfoldSummary && !streaming && (
                      <button
                        type="button"
                        onClick={() => {
                          anchor.enterReading();
                          onUnfoldSummary(message.id);
                        }}
                        className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-accent-soft)]/80 px-2.5 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]"
                      >
                        展开原文
                      </button>
                    )}
                  </div>
                  <div className="select-text whitespace-pre-wrap">{part.content}</div>
                </Surface>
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
                <Surface
                  as="button"
                  key={`d-${idx}`}
                  type="button"
                  slot="inset"
                  onClick={() => {
                    anchor.enterReading();
                    setPreviewDeliverable({ path: part.path, description: part.description });
                  }}
                  className="mio-pressable my-2 flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-[12px] px-3.5 py-2.5 text-left text-[12.5px]"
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
                </Surface>
              );
            }
            if (part.type === "web_search") {
              const rep = part.report as { query?: string; sources?: { title?: string; url?: string }[] } | undefined;
              const sources = Array.isArray(rep?.sources) ? rep.sources : [];
              return (
                <Surface
                  key={`ws-${idx}`}
                  slot="inset" className="my-2 flex flex-col gap-1.5 rounded-[12px] px-3.5 py-2.5 text-[12px]"
                >
                  <div className="flex items-center gap-1.5 font-medium text-[var(--mio-text)]">
                    <AppIcons.Search className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                    <span>联网搜索{rep?.query ? ` · ${rep.query}` : ""}</span>
                  </div>
                  {sources.length > 0 && (
                    <div className="flex flex-wrap gap-1.5">
                      {sources.slice(0, 8).map((s, si) => {
                        const label = s.title || s.url || `来源 ${si + 1}`;
                        const isLink = Boolean(s.url && /^https?:\/\//i.test(s.url));
                        return isLink ? (
                          <a
                            key={si}
                            href={s.url}
                            target="_blank"
                            rel="noopener noreferrer"
                            title={s.url}
                            className="max-w-[220px] truncate rounded-full bg-[var(--mio-surface)] px-2 py-0.5 text-[11px] text-[var(--mio-accent)] underline-offset-2 hover:underline"
                          >
                            {label}
                          </a>
                        ) : (
                          <span
                            key={si}
                            className="max-w-[220px] truncate rounded-full bg-[var(--mio-surface)] px-2 py-0.5 text-[11px] text-[var(--mio-text-muted)]"
                          >
                            {label}
                          </span>
                        );
                      })}
                    </div>
                  )}
                </Surface>
              );
            }
            return null;
          })
        )}
      </div>

      {/* 1:1 对齐安卓 MessageStatsLine：每条 AI 回复底部紧凑统计行（流式实时跳动，悬停看明细） */}
      {showTokenStats && (
        <MessageStatsLine
          usage={streaming ? liveUsage : message.usage}
          stats={streaming ? liveStats : message.stats}
          streaming={streaming}
        />
      )}

      {/* 1:1 对齐安卓 TailGeneratingIndicator + §3.9 同高 28px 占位：流式期清晰展示等待/重试/压缩状态，落库同帧换装操作栏零跳动 */}
      {streaming ? (
        <div
          data-streaming-footer-placeholder="true"
          className="flex h-7 select-none items-center gap-2 px-1 text-[12px]"
        >
          {segments.length > 0 && tailStatus && (
            <span
              className={`inline-flex items-center gap-1.5 truncate ${
                tailStatus.tone === "danger"
                  ? "text-[var(--mio-danger)]"
                  : tailStatus.tone === "accent"
                    ? "font-medium text-[var(--mio-accent)]"
                    : "text-[var(--mio-text-muted)]"
              }`}
            >
              <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--mio-accent)]" />
              <span className="truncate">{tailStatus.label}</span>
            </span>
          )}
        </div>
      ) : (
        <div className="flex min-h-7 select-none items-center gap-1.5 px-1 text-[12px] text-[var(--mio-text-muted)]">
          {/* 多版本切换器常显（绝不藏在 hover 里，一眼可见当前版本；切换版本先锁阅读态防跳底） */}
          {!isSummaryMsg && versionList && versionIdx >= 0 && onSelectVersion && (
            <Surface slot="pill" className="inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5">
              <button
                type="button"
                disabled={versionIdx <= 0}
                onClick={() => {
                  anchor.enterReading();
                  onSelectVersion(versionList[versionIdx - 1]);
                }}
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
                onClick={() => {
                  anchor.enterReading();
                  onSelectVersion(versionList[versionIdx + 1]);
                }}
                className="cursor-pointer p-0.5 disabled:opacity-35"
                aria-label="下一版本"
              >
                <AppIcons.ChevronRight className="h-3.5 w-3.5" />
              </button>
            </Surface>
          )}

          <div className="flex items-center gap-0.5 opacity-0 transition-opacity duration-150 focus-within:opacity-100 group-hover:opacity-100">
            {copyableText && (
              <IconButton label={copied ? "已复制" : "复制正文"} size="sm" onClick={handleCopy}>
                {copied ? (
                  <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" />
                ) : (
                  <AppIcons.Copy className="h-3.5 w-3.5" />
                )}
              </IconButton>
            )}
            {!isSummaryMsg && client && voiceSupported && copyableText && (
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
            {!isSummaryMsg && onRegenerate && !sessionBusy && (
              <IconButton label="重新生成" size="sm" onClick={() => onRegenerate(message.id)}>
                <AppIcons.Regenerate className="h-3.5 w-3.5" />
              </IconButton>
            )}
            {!isSummaryMsg && onResetAfter && !sessionBusy && (
              <IconButton
                label="清空此条之后的消息"
                size="sm"
                onClick={() => setPendingConfirm("reset")}
              >
                <AppIcons.ResetAfter className="h-3.5 w-3.5" />
              </IconButton>
            )}
            {!isSummaryMsg && onDelete && !sessionBusy && (
              <IconButton
                label="删除"
                size="sm"
                danger
                onClick={() => setPendingConfirm("delete")}
              >
                <AppIcons.Delete className="h-3.5 w-3.5" />
              </IconButton>
            )}
          </div>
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
      {confirmDialogNode}
    </div>
  );
});
