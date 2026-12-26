import { memo, useCallback, useMemo, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { RegexScript } from "@/api/configTypes";
import type {
  ChatMessage,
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
  copyTextToClipboard,
  MarkdownRenderer,
  NodeFilePreviewModal,
  speakMessageText,
  stopActiveSpeech,
  transformDisplayMessageParts,
} from "@/shared";
import { useListAnchor } from "./ListAnchorContext";
import { McpAppCard } from "./McpAppCard";
import {
  MessageDocumentAttachment,
  MessageImageAttachment,
} from "./MessageAttachmentView";
import { MessageStatsLine } from "./MessageStatsLine";
import {
  extractCopyableText,
  extractEditableText,
  formatDateTime,
  groupParts,
  resolveStreamingTailStatus,
} from "./messageBubbleHelpers";
import { ProcessFoldRow } from "./ProcessFoldRow";
import { UserMessageBubble } from "./UserMessageBubble";
import { WebSearchReportCard } from "./WebSearchReportCard";

interface MessageBubbleProps {
  message: ChatMessage;
  modelLabel?: string;
  modelWireId?: string;
  assistantName?: string;
  userName?: string;
  userAvatarUrl?: string | null;
  displayRegexScripts?: readonly RegexScript[];
  messageDepth?: number;
  liveUsage?: TokenUsage | null;
  liveStats?: GenerationStats | null;
  liveView?: LiveViewInfo | null;
  versions?: string[];
  isGreeting?: boolean;
  showAssistantHeader?: boolean;
  isTurnContinuation?: boolean;
  hasDownstreamMessages?: boolean;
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

export const MessageBubble = memo(function MessageBubble({
  message,
  modelLabel,
  modelWireId,
  assistantName,
  userName,
  userAvatarUrl = null,
  displayRegexScripts,
  messageDepth = 0,
  liveUsage = null,
  liveStats = null,
  liveView = null,
  versions,
  isGreeting = false,
  showAssistantHeader,
  isTurnContinuation = false,
  hasDownstreamMessages = false,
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
  const speakTokenRef = useRef(0);
  const [pendingConfirm, setPendingConfirm] = useState<"regenerate" | "reset" | "delete" | null>(
    null,
  );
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
  const copyableText = useMemo(
    () => (streaming ? "" : extractCopyableText(message.parts)),
    [streaming, message.parts],
  );
  const displayParts = useMemo(
    () =>
      displayRegexScripts && displayRegexScripts.length > 0
        ? transformDisplayMessageParts(message.role, message.parts, messageDepth, displayRegexScripts)
        : message.parts,
    [message.role, message.parts, messageDepth, displayRegexScripts],
  );
  const segments = useMemo(() => groupParts(displayParts), [displayParts]);
  const tailStatus = useMemo(
    () => (streaming ? resolveStreamingTailStatus(segments, liveView) : null),
    [streaming, segments, liveView],
  );
  const versionList = versions && versions.length > 1 ? versions : null;
  const versionIdx = versionList ? versionList.indexOf(message.id) : -1;
  const timeLabel = showDateTime ? formatDateTime(message.createdAt) : null;

  const handleCopy = useCallback(() => {
    if (!copyableText) return;
    void copyTextToClipboard(copyableText).then((ok) => {
      if (ok) {
        setCopied(true);
        window.setTimeout(() => setCopied(false), 1400);
      } else {
        showToast("当前环境不支持自动复制，请长按正文手动复制", "error");
      }
    });
  }, [copyableText]);

  const handleRequestRegenerate = useCallback(() => {
    if (!onRegenerate) return;
    if (hasDownstreamMessages) {
      setPendingConfirm("regenerate");
    } else {
      onRegenerate(message.id);
    }
  }, [hasDownstreamMessages, message.id, onRegenerate]);

  const handleRequestReset = useCallback(() => {
    setPendingConfirm("reset");
  }, []);

  const handleRequestDelete = useCallback(() => {
    setPendingConfirm("delete");
  }, []);

  async function handleToggleSpeak() {
    if (speaking) {
      speakTokenRef.current += 1;
      stopActiveSpeech();
      setSpeaking(false);
      return;
    }
    if (!copyableText || !client) return;
    const token = ++speakTokenRef.current;
    setSpeaking(true);
    try {
      await speakMessageText(client, copyableText, () => {
        if (speakTokenRef.current === token) setSpeaking(false);
      });
    } catch (err) {
      if (speakTokenRef.current === token) {
        setSpeaking(false);
        showToast(err instanceof Error ? err.message : String(err), "error");
      }
    }
  }

  // 仅在真正打开确认框时按需挂载 ConfirmDialog，避免 40-80 条气泡常驻隐藏弹窗子树
  const confirmDialogNode =
    pendingConfirm !== null ? (
      <ConfirmDialog
        open
        title={
          pendingConfirm === "regenerate"
            ? "重新生成并清空后续对话"
            : pendingConfirm === "reset"
              ? "清空后续消息"
              : "删除消息"
        }
        description={
          pendingConfirm === "regenerate"
            ? "重新生成此消息会永久删除其后的全部对话。如需保留原路线，请先在侧边栏使用「创建分支」。"
            : pendingConfirm === "reset"
              ? "确定清空此条消息之后的全部后续对话？此操作不可撤销。"
              : "确定删除这条消息？删除后将无法恢复。"
        }
        confirmLabel={
          pendingConfirm === "regenerate"
            ? "确认重新生成"
            : pendingConfirm === "reset"
              ? "确认清空"
              : "确认删除"
        }
        danger
        onConfirm={() => {
          const kind = pendingConfirm;
          setPendingConfirm(null);
          if (kind === "regenerate") onRegenerate?.(message.id);
          if (kind === "reset") onResetAfter?.(message.id);
          if (kind === "delete") onDelete?.(message.id);
        }}
        onClose={() => setPendingConfirm(null)}
      />
    ) : null;

  if (isUser) {
    const rawPlain = extractEditableText(message.parts);
    const displayPlain = displayParts === message.parts ? rawPlain : extractEditableText(displayParts);
    return (
      <UserMessageBubble
        message={message}
        plain={rawPlain}
        displayPlain={displayPlain}
        copyableText={copyableText}
        copied={copied}
        isOptimistic={isOptimistic}
        hasDownstreamMessages={hasDownstreamMessages}
        sessionBusy={sessionBusy}
        timeLabel={timeLabel}
        showUserAvatar={showUserAvatar}
        showMessageBubble={showMessageBubble}
        userName={userName}
        userAvatarUrl={userAvatarUrl}
        onCopy={handleCopy}
        onRequestRegenerate={!isSummaryMsg && onRegenerate ? handleRequestRegenerate : undefined}
        onEditMessage={onEditMessage}
        onRequestReset={onResetAfter && hasDownstreamMessages ? handleRequestReset : undefined}
        onRequestDelete={onDelete ? handleRequestDelete : undefined}
        confirmDialogNode={confirmDialogNode}
      />
    );
  }

  const renderAssistantHeader =
    showAssistantHeader !== undefined ? showAssistantHeader : assistantHeaderMode !== "hidden" && !isSummaryMsg;

  return (
    <div className={`group flex flex-col items-start gap-1.5 ${isTurnContinuation ? "pb-3 pt-1" : "py-3"}`}>
      {renderAssistantHeader && (
        <div className="flex select-none items-center gap-2 px-1 text-mio-sm text-[var(--mio-text-muted)]">
          <span
            className={`inline-flex rounded-full ${
              streaming && avatarSurge ? "mio-avatar-surge" : ""
            }`}
          >
            {assistantHeaderMode === "model" || !assistantName ? (
              <EntityIcon
                name={modelLabel || "Mio"}
                brandType="model"
                modelWireId={modelWireId}
                size={24}
                shape="circle"
                bareBrand
              />
            ) : (
              <EntityIcon name={assistantName} size={24} shape="circle" accent />
            )}
          </span>
          <span className="font-medium text-[var(--mio-text)]">
            {assistantHeaderMode === "assistant" && assistantName
              ? assistantName
              : modelLabel || "Mio"}
          </span>
          {timeLabel && <span className="font-mono text-mio-xs opacity-70">{timeLabel}</span>}
        </div>
      )}

      <div
        className={
          showMessageBubble
            ? `${surfaceSlotClass("assistantBubble")} w-full rounded-mio-xl rounded-tl-mio-xs px-5 py-4`
            : "w-full px-1 py-1"
        }
      >
        {segments.length === 0 && streaming ? (
          <div
            className={`flex select-none items-center gap-2 text-mio-base ${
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
                  slot="inset" className="my-2 rounded-mio-md border-dashed px-3.5 py-2.5 text-mio-sm text-[var(--mio-text-muted)]"
                >
                  <div className="mb-1 flex select-none items-center justify-between gap-2">
                    <span className="font-medium text-[var(--mio-text)]">上下文压缩摘要</span>
                    {onUnfoldSummary && !streaming && !sessionBusy && (
                      <button
                        type="button"
                        onClick={() => {
                          anchor.enterReading();
                          onUnfoldSummary(message.id);
                        }}
                        className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-accent-soft)]/80 px-2.5 py-0.5 text-mio-xs font-medium text-[var(--mio-accent-soft-fg)]"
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
                  className="mio-pressable my-2 flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-mio-md px-3.5 py-2.5 text-left text-mio-sm"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="truncate font-medium text-[var(--mio-text)]">
                        {part.description || "交付文件"}
                      </div>
                      <div className="truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
                        {part.path}
                      </div>
                    </div>
                  </div>
                  <span className="shrink-0 text-mio-xs font-medium text-[var(--mio-accent)]">
                    预览
                  </span>
                </Surface>
              );
            }
            if (part.type === "web_search") {
              return <WebSearchReportCard key={`ws-${idx}`} report={part.report} />;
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
          className="flex h-7 select-none items-center gap-2 px-1 text-mio-sm"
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
        <div className="flex min-h-7 select-none items-center gap-1.5 px-1 text-mio-sm text-[var(--mio-text-muted)]">
          {/* 单轨语义：仅首条用户消息前的多版本开场白显示 < 1/N > 切换器；忙碌态禁点 */}
          {!isSummaryMsg && isGreeting && versionList && versionIdx >= 0 && onSelectVersion && (
            <Surface slot="pill" className="inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5">
              <button
                type="button"
                disabled={sessionBusy || versionIdx <= 0}
                onClick={() => {
                  anchor.enterReading();
                  onSelectVersion(versionList[versionIdx - 1]);
                }}
                className="cursor-pointer p-0.5 disabled:opacity-35"
                aria-label="上一版本"
              >
                <AppIcons.ChevronLeft className="h-3.5 w-3.5" />
              </button>
              <span className="px-1 font-mono text-mio-xs">
                {versionIdx + 1}/{versionList.length}
              </span>
              <button
                type="button"
                disabled={sessionBusy || versionIdx >= versionList.length - 1}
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

          <div className="mio-hover-reveal flex items-center gap-0.5">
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
            {!isSummaryMsg && !isGreeting && onRegenerate && !sessionBusy && (
              <IconButton
                label="重新生成"
                size="sm"
                onClick={() =>
                  hasDownstreamMessages
                    ? setPendingConfirm("regenerate")
                    : onRegenerate(message.id)
                }
              >
                <AppIcons.Regenerate className="h-3.5 w-3.5" />
              </IconButton>
            )}
            {!isSummaryMsg && !isGreeting && hasDownstreamMessages && onResetAfter && !sessionBusy && (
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
