import { memo, useCallback, useMemo, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { RegexScript } from "@/api/configTypes";
import type { ChatMessage, ChatMessagePart, GenerationStats, LiveViewInfo, TokenUsage } from "@/api/types";
import {
  AppIcons,
  ConfirmDialog,
  DefaultChatMessageFrame,
  EntityIcon,
  IconButton,
  showToast,
  Surface,
  useActiveStylePack,
} from "@/designsystem";
import {
  copyTextToClipboard,
  NodeFilePreviewModal,
  speakMessageText,
  stopActiveSpeech,
  transformDisplayMessageParts,
} from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useEffectiveMessageVisualPrefs, usePreferencesStore } from "@/store/preferencesStore";
import { AssistantBatchCards, AssistantDeliverableCards } from "./AssistantBatchCards";
import { useListAnchor } from "./ListAnchorContext";
import { MessageStatsLine } from "./MessageStatsLine";
import {
  extractCopyableText,
  extractEditableText,
  formatDateTime,
  isCriticalLiveViewStatus,
  resolveTurnStreamingTailStatus,
} from "./messageBubbleHelpers";
import type { DesktopTurnPresentationRow } from "./turnGrouping";
import {
  EMPTY_PROCESS_TIMELINE,
  extractAssistantContentBatches,
  extractTurnProcessTimeline,
  type BubbleGroupPosition,
} from "./turnProcessModel";
import { TurnProcessPill } from "./TurnProcessPill";
import { UserMessageBubble } from "./UserMessageBubble";

type DeliverablePart = Extract<ChatMessagePart, { type: "deliverable" }>;

export interface MessageBubbleProps {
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
  turnPresentation?: DesktopTurnPresentationRow;
  inspected?: boolean;
  onOpenProcess?: (turnHeadMessageId: string) => void;
  onDeleteTurn?: (messageIds: string[]) => void;
  onRegenerate?: (messageId: string) => void;
  onEditMessage?: (messageId: string, text: string) => Promise<boolean>;
  onResetAfter?: (messageId: string) => void;
  onUnfoldSummary?: (summaryId: string) => void;
  onDelete?: (messageId: string) => void;
  onSelectVersion?: (versionId: string) => void;
  onA2uiAction?: (actionText: string) => void;
}

function localBatchPositions(count: number): BubbleGroupPosition[] {
  if (count <= 0) return [];
  if (count === 1) return ["solo"];
  return Array.from({ length: count }, (_, idx) =>
    idx === 0 ? "first" : idx === count - 1 ? "last" : "middle",
  );
}

export const MessageBubble = memo(function MessageBubble(props: MessageBubbleProps) {
  if (props.turnPresentation && !props.turnPresentation.renderRow) return null;
  return <MessageBubbleContent {...props} />;
});

function MessageBubbleContent({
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
  turnPresentation,
  inspected = false,
  onOpenProcess,
  onDeleteTurn,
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
  const [pendingConfirm, setPendingConfirm] = useState<"regenerate" | "reset" | "delete" | null>(null);
  const [previewDeliverable, setPreviewDeliverable] = useState<{ path: string; description: string } | null>(null);

  const showUserAvatar = usePreferencesStore((s) => s.showUserAvatar);
  const assistantHeaderMode = usePreferencesStore((s) => s.assistantHeaderMode);
  const showDateTime = usePreferencesStore((s) => s.showDateTime);
  const showTokenStats = usePreferencesStore((s) => s.showTokenStats);
  const { showMessageBubble, avatarSurge } = useEffectiveMessageVisualPrefs();
  const MessageFrame =
    useActiveStylePack().chatStage?.MessageFrame ?? DefaultChatMessageFrame;

  const isUser = message.role === "User";
  const isOptimistic = message.id.startsWith("optimistic-");
  const isSummaryMsg = turnPresentation
    ? turnPresentation.isSummaryMessage
    : message.parts.some((p) => p.type === "summary");

  const displayParts = useMemo(
    () =>
      displayRegexScripts && displayRegexScripts.length > 0
        ? transformDisplayMessageParts(message.role, message.parts, messageDepth, displayRegexScripts)
        : message.parts,
    [message.role, message.parts, messageDepth, displayRegexScripts],
  );
  const hasRegexTransform = displayParts !== message.parts;

  const contentBatches = useMemo(() => {
    if (isUser) return [];
    if (turnPresentation && !hasRegexTransform) return turnPresentation.contentBatches;
    return extractAssistantContentBatches(message.id, displayParts);
  }, [isUser, turnPresentation, hasRegexTransform, message.id, displayParts]);

  const batchPositions = useMemo(() => {
    if (turnPresentation && !hasRegexTransform) return turnPresentation.batchPositions;
    if (turnPresentation && contentBatches.length === turnPresentation.batchPositions.length) {
      return turnPresentation.batchPositions;
    }
    return localBatchPositions(contentBatches.length);
  }, [turnPresentation, hasRegexTransform, contentBatches.length]);

  const standaloneTimeline = useMemo(
    () =>
      isUser || turnPresentation
        ? null
        : extractTurnProcessTimeline([{ kind: "assistant", messageId: message.id, parts: displayParts }], streaming),
    [isUser, turnPresentation, message.id, displayParts, streaming],
  );
  const standaloneDeliverables = useMemo(
    () =>
      isUser || turnPresentation
        ? []
        : displayParts.filter((p): p is DeliverablePart => p.type === "deliverable"),
    [isUser, turnPresentation, displayParts],
  );

  const turnTimeline = turnPresentation
    ? turnPresentation.turnTimeline
    : (standaloneTimeline ?? EMPTY_PROCESS_TIMELINE);
  const hasVisibleBody = !isUser && contentBatches.length > 0;
  const turnHeadMessageId = turnPresentation?.turnHeadMessageId ?? message.id;
  const turnEndMessageId = turnPresentation?.turnEndMessageId ?? message.id;
  const turnMessageIds = turnPresentation?.turnMessageIds ?? [message.id];
  const showBottomActions = turnPresentation ? turnPresentation.showBottomActions : true;
  const turnDeliverables = turnPresentation ? turnPresentation.turnDeliverables : standaloneDeliverables;
  const showDeliverables = turnPresentation ? turnPresentation.showDeliverables : turnDeliverables.length > 0;
  const turnStats = turnPresentation ? turnPresentation.turnStats : null;
  const isMultiMessageTurnDelete = !isUser && turnMessageIds.length > 1 && Boolean(onDeleteTurn);

  const copyableText = useMemo(() => {
    if (streaming) return "";
    if (!isUser && turnPresentation) return turnPresentation.turnCopyableText ?? "";
    return extractCopyableText(message.parts);
  }, [streaming, isUser, turnPresentation, message.parts]);

  const tailStatus = useMemo(
    () =>
      streaming ? resolveTurnStreamingTailStatus(hasVisibleBody, turnTimeline.hasRunningStep, liveView) : null,
    [streaming, hasVisibleBody, turnTimeline.hasRunningStep, liveView],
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
    if (hasDownstreamMessages) setPendingConfirm("regenerate");
    else onRegenerate(isUser ? message.id : turnHeadMessageId);
  }, [hasDownstreamMessages, isUser, message.id, turnHeadMessageId, onRegenerate]);

  const handleRequestReset = useCallback(() => setPendingConfirm("reset"), []);
  const handleRequestDelete = useCallback(() => setPendingConfirm("delete"), []);
  const handlePreviewDeliverable = useCallback(
    (item: { path: string; description: string }) => {
      anchor.enterReading();
      setPreviewDeliverable(item);
    },
    [anchor],
  );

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

  const confirmDialogNode =
    pendingConfirm !== null ? (
      <ConfirmDialog
        open
        title={
          pendingConfirm === "regenerate"
            ? "重新生成并清空后续对话"
            : pendingConfirm === "reset"
              ? "清空后续消息"
              : isMultiMessageTurnDelete
                ? "删除整个助手回合"
                : "删除消息"
        }
        description={
          pendingConfirm === "regenerate"
            ? "重新生成此消息会永久删除其后的全部对话。如需保留原路线，请先在侧边栏使用「创建分支」。"
            : pendingConfirm === "reset"
              ? "确定清空此条消息之后的全部后续对话？此操作不可撤销。"
              : isMultiMessageTurnDelete
                ? `确定删除这一整个助手回合（共 ${turnMessageIds.length} 条内部记录）？删除后将无法恢复。`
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
          if (kind === "regenerate") onRegenerate?.(isUser ? message.id : turnHeadMessageId);
          if (kind === "reset") onResetAfter?.(isUser ? message.id : turnEndMessageId);
          if (kind === "delete") {
            if (isMultiMessageTurnDelete) onDeleteTurn?.(turnMessageIds);
            else onDelete?.(message.id);
          }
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

  const effectiveShowAssistantHeader =
    showAssistantHeader !== undefined
      ? showAssistantHeader
      : turnPresentation
        ? turnPresentation.showAssistantHeader
        : assistantHeaderMode !== "hidden" && !isSummaryMsg;
  const effectiveIsTurnContinuation = turnPresentation
    ? turnPresentation.isTurnContinuation
    : isTurnContinuation;
  const showProcessPill = Boolean(
    turnTimeline.hasProcess && onOpenProcess && !isSummaryMsg && !effectiveIsTurnContinuation,
  );
  const renderHeaderRow = effectiveShowAssistantHeader || showProcessPill;
  const showWaitingBubble = !hasVisibleBody && streaming && !turnTimeline.hasProcess;
  const showStreamingFooterStatus =
    Boolean(tailStatus) &&
    !showWaitingBubble &&
    (isCriticalLiveViewStatus(liveView) || !turnTimeline.hasRunningStep);

  return (
    <div className={`group flex flex-col items-start gap-1.5 ${effectiveIsTurnContinuation ? "pb-3 pt-1" : "py-3"}`}>
      {renderHeaderRow && (
        <div className="flex w-full select-none items-center justify-between gap-2 px-1 text-mio-sm text-[var(--mio-text-muted)]">
          {effectiveShowAssistantHeader ? (
            <div className="flex min-w-0 items-center gap-2">
              <span className={`inline-flex shrink-0 rounded-full ${streaming && avatarSurge ? "mio-avatar-surge" : ""}`}>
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
              <span className="truncate font-medium text-[var(--mio-text)]">
                {assistantHeaderMode === "assistant" && assistantName ? assistantName : modelLabel || "Mio"}
              </span>
              {timeLabel && <span className="shrink-0 font-mono text-mio-xs opacity-70">{timeLabel}</span>}
            </div>
          ) : (
            <span aria-hidden="true" />
          )}
          {showProcessPill && onOpenProcess && (
            <TurnProcessPill
              timeline={turnTimeline}
              turnHeadMessageId={turnHeadMessageId}
              inspected={inspected}
              onOpenProcess={onOpenProcess}
            />
          )}
        </div>
      )}

      {hasVisibleBody ? (
        <AssistantBatchCards
          messageId={message.id}
          batches={contentBatches}
          batchPositions={batchPositions}
          showMessageBubble={showMessageBubble}
          streaming={streaming}
          sessionBusy={sessionBusy}
          onUnfoldSummary={onUnfoldSummary}
          onA2uiAction={onA2uiAction}
          onEnterReading={anchor.enterReading}
        />
      ) : showWaitingBubble ? (
        <MessageFrame
          role="Assistant"
          messageId={message.id}
          showBubble={showMessageBubble}
          streaming={true}
          surfaceSlot="assistantBubble"
          batchPosition="solo"
        >
          <div
            className={`flex select-none items-center gap-2 text-mio-base ${
              tailStatus?.tone === "danger" ? "text-[var(--mio-danger)]" : "text-[var(--mio-text-muted)]"
            }`}
          >
            <AppIcons.Loading className="h-4 w-4 shrink-0 animate-spin text-[var(--mio-accent)]" />
            <span className="truncate">{tailStatus?.label || "等待模型响应…"}</span>
          </div>
        </MessageFrame>
      ) : null}

      {showDeliverables && turnDeliverables.length > 0 && (
        <AssistantDeliverableCards
          deliverables={turnDeliverables}
          onPreview={handlePreviewDeliverable}
        />
      )}

      {showTokenStats && showBottomActions && (
        <MessageStatsLine
          usage={streaming ? liveUsage : (turnStats?.usage ?? message.usage)}
          stats={streaming ? liveStats : (turnStats?.stats ?? message.stats)}
          streaming={streaming}
        />
      )}

      {showBottomActions &&
        (streaming ? (
          <div data-streaming-footer-placeholder="true" className="flex h-7 select-none items-center gap-2 px-1 text-mio-sm">
            {showStreamingFooterStatus && tailStatus && (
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
            {!isSummaryMsg && isGreeting && versionList && versionIdx >= 0 && onSelectVersion && (
              <Surface slot="pill" className="inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5">
                <button
                  type="button"
                  disabled={sessionBusy || versionIdx <= 0}
                  onClick={() => { anchor.enterReading(); onSelectVersion(versionList[versionIdx - 1]); }}
                  className="cursor-pointer p-0.5 disabled:opacity-35"
                  aria-label="上一版本"
                >
                  <AppIcons.ChevronLeft className="h-3.5 w-3.5" />
                </button>
                <span className="px-1 font-mono text-mio-xs">{versionIdx + 1}/{versionList.length}</span>
                <button
                  type="button"
                  disabled={sessionBusy || versionIdx >= versionList.length - 1}
                  onClick={() => { anchor.enterReading(); onSelectVersion(versionList[versionIdx + 1]); }}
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
                  {copied ? <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" /> : <AppIcons.Copy className="h-3.5 w-3.5" />}
                </IconButton>
              )}
              {!isSummaryMsg && client && voiceSupported && copyableText && (
                <IconButton label={speaking ? "停止朗读" : "朗读正文 (TTS)"} size="sm" onClick={() => void handleToggleSpeak()}>
                  {speaking ? <AppIcons.Stop className="h-3.5 w-3.5 text-[var(--mio-danger)]" /> : <AppIcons.Speak className="h-3.5 w-3.5" />}
                </IconButton>
              )}
              {!isSummaryMsg && !isGreeting && onRegenerate && !sessionBusy && (
                <IconButton label="重新生成" size="sm" onClick={handleRequestRegenerate}>
                  <AppIcons.Regenerate className="h-3.5 w-3.5" />
                </IconButton>
              )}
              {!isSummaryMsg && !isGreeting && hasDownstreamMessages && onResetAfter && !sessionBusy && (
                <IconButton label="清空此条之后的消息" size="sm" onClick={handleRequestReset}>
                  <AppIcons.ResetAfter className="h-3.5 w-3.5" />
                </IconButton>
              )}
              {!isSummaryMsg && (onDelete || isMultiMessageTurnDelete) && !sessionBusy && (
                <IconButton label="删除" size="sm" danger onClick={handleRequestDelete}>
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              )}
            </div>
          </div>
        ))}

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
}
