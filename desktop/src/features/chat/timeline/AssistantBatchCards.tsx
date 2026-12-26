import { memo } from "react";
import type { ChatMessagePart } from "@/api/types";
import { AppIcons, Surface, surfaceSlotClass } from "@/designsystem";
import { A2uiCard, MarkdownRenderer } from "@/shared";
import { McpAppCard } from "./McpAppCard";
import {
  MessageDocumentAttachment,
  MessageImageAttachment,
} from "./MessageAttachmentView";
import type {
  AssistantContentBatch,
  BubbleGroupPosition,
} from "./turnProcessModel";
import { WebSearchReportCard } from "./WebSearchReportCard";

export interface AssistantBatchCardsProps {
  messageId: string;
  batches: readonly AssistantContentBatch[];
  batchPositions: readonly BubbleGroupPosition[];
  showMessageBubble: boolean;
  streaming: boolean;
  sessionBusy: boolean;
  onUnfoldSummary?: (summaryId: string) => void;
  onA2uiAction?: (actionText: string) => void;
  onEnterReading: () => void;
}

const BATCH_RADIUS_CLASS: Record<BubbleGroupPosition, string> = {
  solo: "rounded-mio-xl rounded-tl-mio-xs",
  first: "rounded-mio-xl rounded-tl-mio-xs rounded-b-mio-xs",
  middle: "rounded-mio-xs",
  last: "rounded-t-mio-xs rounded-b-mio-xl",
};

/**
 * 纯助手正文批次气泡组：
 * 仅渲染非过程类可见内容（Markdown/图片/文档/A2UI/摘要/MCP App/搜索报告），
 * 通过 data-prose-anchor 支持过程时间线精准跳转与高亮闪回。
 */
export const AssistantBatchCards = memo(function AssistantBatchCards({
  messageId,
  batches,
  batchPositions,
  showMessageBubble,
  streaming,
  sessionBusy,
  onUnfoldSummary,
  onA2uiAction,
  onEnterReading,
}: AssistantBatchCardsProps) {
  if (batches.length === 0) return null;

  return (
    <div className="flex w-full flex-col gap-1">
      {batches.map((batch, batchIdx) => {
        const position = batchPositions[batchIdx] ?? "solo";
        const isLastBatch = batchIdx === batches.length - 1;
        const cardClass = showMessageBubble
          ? `${surfaceSlotClass("assistantBubble")} w-full ${BATCH_RADIUS_CLASS[position]} px-5 py-4`
          : "w-full px-1 py-1";

        return (
          <div
            key={batch.proseAnchorKey}
            data-prose-anchor={batch.proseAnchorKey}
            className={cardClass}
          >
            {batch.parts.map((part, partIdx) => {
              if (part.type === "text") {
                const isTail = isLastBatch && partIdx === batch.parts.length - 1;
                return (
                  <MarkdownRenderer
                    key={`t-${partIdx}`}
                    content={part.content}
                    streaming={streaming && isTail}
                  />
                );
              }
              if (part.type === "image") {
                return (
                  <div key={`img-${partIdx}`} className="my-2">
                    <MessageImageAttachment url={part.url} />
                  </div>
                );
              }
              if (part.type === "document") {
                return (
                  <div key={`doc-${partIdx}`} className="my-2">
                    <MessageDocumentAttachment url={part.url} fileName={part.fileName} />
                  </div>
                );
              }
              if (part.type === "a2ui") {
                return (
                  <A2uiCard
                    key={`a2-${partIdx}`}
                    raw={part.raw}
                    streaming={streaming}
                    onAction={onA2uiAction}
                    onEnterReading={onEnterReading}
                  />
                );
              }
              if (part.type === "summary") {
                return (
                  <Surface
                    key={`s-${partIdx}`}
                    slot="inset"
                    className="my-2 rounded-mio-md border-dashed px-3.5 py-2.5 text-mio-sm text-[var(--mio-text-muted)]"
                  >
                    <div className="mb-1 flex select-none items-center justify-between gap-2">
                      <span className="font-medium text-[var(--mio-text)]">上下文压缩摘要</span>
                      {onUnfoldSummary && !streaming && !sessionBusy && (
                        <button
                          type="button"
                          onClick={() => {
                            onEnterReading();
                            onUnfoldSummary(messageId);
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
                    key={`mcp-${partIdx}`}
                    serverId={part.serverId}
                    toolName={part.toolName}
                    resourceUri={part.resourceUri}
                    title={part.title}
                    resultJson={part.resultJson}
                  />
                );
              }
              if (part.type === "web_search") {
                return <WebSearchReportCard key={`ws-${partIdx}`} report={part.report} />;
              }
              return null;
            })}
          </div>
        );
      })}
    </div>
  );
});

export interface AssistantDeliverableCardsProps {
  deliverables: readonly Extract<ChatMessagePart, { type: "deliverable" }>[];
  onPreview: (item: { path: string; description: string }) => void;
}

export const AssistantDeliverableCards = memo(function AssistantDeliverableCards({
  deliverables,
  onPreview,
}: AssistantDeliverableCardsProps) {
  if (deliverables.length === 0) return null;
  return (
    <div className="flex w-full flex-col gap-1.5">
      {deliverables.map((part, idx) => (
        <Surface
          as="button"
          key={`d-${part.path}-${idx}`}
          type="button"
          slot="inset"
          onClick={() => onPreview({ path: part.path, description: part.description })}
          className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-mio-md px-3.5 py-2.5 text-left text-mio-sm"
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
          <span className="shrink-0 text-mio-xs font-medium text-[var(--mio-accent)]">预览</span>
        </Surface>
      ))}
    </div>
  );
});
