import {
  AppIcons,
  Button,
  EntityIcon,
  IconButton,
  ImageWithFallback,
  Surface,
  TextArea,
  useStylePackChatStage,
} from "@/designsystem";
import { memo, useMemo, useState, type CSSProperties } from "react";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { useListAnchor } from "./ListAnchorContext";
import {
  MessageDocumentAttachment,
  MessageImageAttachment,
} from "./MessageAttachmentView";

interface UserMessageBubbleProps {
  message: ChatMessage;
  plain: string;
  /** 纯显示正则换肤后的展示文本（仅用于渲染，绝不覆盖编辑草稿与落库原文）。 */
  displayPlain?: string;
  copyableText: string;
  copied: boolean;
  isOptimistic: boolean;
  hasDownstreamMessages?: boolean;
  sessionBusy: boolean;
  timeLabel: string | null;
  showUserAvatar: boolean;
  showMessageBubble: boolean;
  userName?: string;
  userAvatarUrl?: string | null;
  onCopy: () => void;
  onRequestRegenerate?: () => void;
  onEditMessage?: (messageId: string, text: string) => Promise<boolean>;
  onRequestReset?: () => void;
  onRequestDelete?: () => void;
  confirmDialogNode: React.ReactNode;
}

const USER_BUBBLE_FONT_STYLE: CSSProperties = {
  fontFamily: "var(--mio-chat-font-family)",
  fontSize: "var(--mio-chat-font-size)",
  fontWeight: "var(--mio-chat-font-weight)" as CSSProperties["fontWeight"],
};

/** 用户消息气泡（右对齐 + 真实用户头像 + 行内编辑 + 防误触操作栏）。 */
export const UserMessageBubble = memo(function UserMessageBubble({
  message,
  plain,
  displayPlain,
  copyableText,
  copied,
  isOptimistic,
  hasDownstreamMessages = false,
  sessionBusy,
  timeLabel,
  showUserAvatar,
  showMessageBubble,
  userName,
  userAvatarUrl = null,
  onCopy,
  onRequestRegenerate,
  onEditMessage,
  onRequestReset,
  onRequestDelete,
  confirmDialogNode,
}: UserMessageBubbleProps) {
  const anchor = useListAnchor();
  const MessageFrame = useStylePackChatStage("MessageFrame");
  const [editing, setEditing] = useState(false);
  const [editDraft, setEditDraft] = useState("");
  const [savingEdit, setSavingEdit] = useState(false);

  const attachmentParts = useMemo(
    () =>
      message.parts.filter(
        (p): p is Extract<ChatMessagePart, { type: "image" | "document" }> =>
          p.type === "image" || p.type === "document",
      ),
    [message.parts],
  );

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

  const alwaysShowActions = Boolean(
    !hasDownstreamMessages && !isOptimistic && !sessionBusy && onRequestRegenerate,
  );

  return (
    <div className="group flex flex-col items-end gap-1 py-2.5">
      <div className="flex max-w-[82%] items-start gap-2.5">
        <div className="flex min-w-0 max-w-full flex-col items-end gap-1.5">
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
            <Surface slot="dialogSurface" className="flex w-[min(480px,72vw)] max-w-full flex-col gap-2 rounded-mio-lg p-3">
              <TextArea
                autoFocus
                rows={3}
                value={editDraft}
                disabled={savingEdit}
                onChange={(e) => setEditDraft(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Escape") {
                    e.preventDefault();
                    setEditing(false);
                  }
                  if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) {
                    e.preventDefault();
                    void commitEdit();
                  }
                }}
                className="resize-y text-mio-base leading-relaxed"
              />
              <div className="flex items-center justify-end gap-1.5">
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={savingEdit}
                  onClick={() => setEditing(false)}
                >
                  取消
                </Button>
                <Button
                  size="sm"
                  variant="primary"
                  disabled={savingEdit || !editDraft.trim()}
                  onClick={() => void commitEdit()}
                >
                  {savingEdit ? "保存中…" : "保存修改"}
                </Button>
              </div>
            </Surface>
          ) : (
            (displayPlain ?? plain) && (
              <MessageFrame
                role="User"
                messageId={message.id}
                showBubble={showMessageBubble}
                streaming={false}
                surfaceSlot="userBubble"
                style={USER_BUBBLE_FONT_STYLE}
              >
                <div className="select-text whitespace-pre-wrap break-words">
                  {displayPlain ?? plain}
                </div>
              </MessageFrame>
            )
          )}
        </div>
        {showUserAvatar && (
          <ImageWithFallback
            src={userAvatarUrl}
            alt={userName || "用户"}
            className="h-[var(--mio-chat-avatar-size)] w-[var(--mio-chat-avatar-size)] shrink-0 rounded-mio-pill object-cover"
            fallback={
              <EntityIcon name={userName || "我"} size="chat" shape="circle" accent />
            }
          />
        )}
      </div>

      <div className="flex select-none items-center gap-1 px-1">
        {timeLabel && (
          <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]/75">
            {timeLabel}
          </span>
        )}
        {!editing && (
          <div
            className={`flex items-center gap-0.5 ${
              alwaysShowActions ? "opacity-100" : "mio-hover-reveal"
            }`}
          >
            {copyableText && (
              <IconButton label="复制" size="sm" onClick={onCopy}>
                {copied ? (
                  <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-success)]" />
                ) : (
                  <AppIcons.Copy className="h-3.5 w-3.5" />
                )}
              </IconButton>
            )}
            {onRequestRegenerate && !isOptimistic && !sessionBusy && (
              <IconButton label="重新生成" size="sm" onClick={onRequestRegenerate}>
                <AppIcons.Regenerate className="h-3.5 w-3.5" />
              </IconButton>
            )}
            {onEditMessage && !isOptimistic && !sessionBusy && plain && (
              <IconButton
                label="编辑消息"
                size="sm"
                onClick={() => {
                  anchor.enterReading();
                  setEditDraft(plain);
                  setEditing(true);
                }}
              >
                <AppIcons.Edit className="h-3.5 w-3.5" />
              </IconButton>
            )}
            {onRequestReset && !isOptimistic && !sessionBusy && (
              <IconButton label="清空此条之后的消息" size="sm" onClick={onRequestReset}>
                <AppIcons.ResetAfter className="h-3.5 w-3.5" />
              </IconButton>
            )}
            {onRequestDelete && !isOptimistic && !sessionBusy && (
              <IconButton label="删除" size="sm" danger onClick={onRequestDelete}>
                <AppIcons.Delete className="h-3.5 w-3.5" />
              </IconButton>
            )}
          </div>
        )}
      </div>
      {confirmDialogNode}
    </div>
  );
});
