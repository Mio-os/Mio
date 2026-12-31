import type { CSSProperties } from "react";
import type {
  ChatComposerChromeProps,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "../../../../core/chatStageContracts";
import { Z_CLASS } from "../../../../core/layers";
import type { StylePackChatStage } from "../../../../core/stylePack";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_BOX_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BrutalistButton } from "../controls/BrutalistActionControls";

/** 粗野主义原生聊天消息框架（`<div>` 根 + `data-prose-anchor` + `dev-brutalist-message-frame`）。 */
export function BrutalistMessageFrame({
  role,
  messageId,
  showBubble,
  streaming = false,
  proseAnchor,
  headerSlot,
  footerSlot,
  className = "",
  style,
  children,
}: ChatMessageFrameProps) {
  const roleTag = role === "User" ? "USER" : role === "System" ? "SYS" : "ASSISTANT";
  const frameStyle: CSSProperties = {
    ...BRUTALIST_HARD_BORDER_STYLE,
    borderLeftWidth: "calc(var(--mio-pack-brutalist-border-w) * 2)",
    boxShadow: showBubble
      ? "var(--mio-pack-brutalist-shadow)"
      : "var(--mio-pack-brutalist-shadow-sm)",
    backgroundColor:
      role === "User"
        ? "var(--mio-pack-brutalist-paper)"
        : "var(--mio-pack-brutalist-surface)",
    ...style,
  };

  return (
    <div
      data-testid="dev-brutalist-message-frame"
      data-frame-role={role}
      data-frame-message-id={messageId}
      data-frame-streaming={streaming ? "true" : "false"}
      data-prose-anchor={proseAnchor}
      style={frameStyle}
      className={`w-full rounded-none px-4 py-3 text-[var(--mio-text)] ${className}`.trim()}
    >
      <div className="mb-1.5 flex items-center justify-between gap-2 text-mio-2xs font-extrabold uppercase tracking-widest text-[var(--mio-text-muted)]">
        <span>[{roleTag}]</span>
        {streaming && <span>LIVE</span>}
      </div>
      {headerSlot}
      {children}
      {footerSlot}
    </div>
  );
}

/** 粗野主义原生聊天输入舱外框（`data-testid="dev-brutalist-composer-chrome"` + `data-chat-composer="true"`）。 */
export function BrutalistComposerChrome({
  bleedsLiveContent,
  focused = false,
  draggingOver = false,
  disabled = false,
  containerRef,
  topSlot,
  attachmentsSlot,
  inputSlot,
  actionsSlot,
  bottomSlot,
  className = "",
}: ChatComposerChromeProps) {
  const outerCls = bleedsLiveContent
    ? `pointer-events-none absolute inset-x-0 bottom-0 ${Z_CLASS.floating} px-[var(--mio-page-side-inset)] pb-4 pt-2 sm:pb-5`
    : `relative ${Z_CLASS.floating} shrink-0 px-[var(--mio-page-side-inset)] pb-4 pt-2 sm:pb-5`;

  return (
    <div
      ref={containerRef}
      data-testid="dev-brutalist-composer-chrome"
      data-composer-focused={focused ? "true" : undefined}
      data-composer-dragging={draggingOver ? "true" : undefined}
      data-composer-disabled={disabled ? "true" : undefined}
      className={className ? `${outerCls} ${className}` : outerCls}
    >
      {topSlot}
      <div
        data-chat-composer="true"
        style={{
          ...BRUTALIST_HARD_SHADOW_BOX_STYLE,
          backgroundColor: "var(--mio-pack-brutalist-surface)",
        }}
        className="mio-slot-composer pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-none p-3"
      >
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </div>
      {bottomSlot}
    </div>
  );
}

/** 粗野主义原生聊天会话侧栏外框（`data-testid="dev-brutalist-sidebar-frame"`）。 */
export function BrutalistChatSidebarFrame({
  collapsed = false,
  mobile = false,
  floating = false,
  widthPx,
  resizeHandleSlot,
  headerSlot,
  searchSlot,
  contentSlot,
  footerSlot,
  className = "",
}: ChatSidebarFrameProps) {
  const isOpaqueDrawer = mobile || floating;
  const widthStyle: CSSProperties = isOpaqueDrawer
    ? { width: "100%" }
    : widthPx !== undefined
      ? { width: `${widthPx}px` }
      : {};

  return (
    <aside
      data-testid="dev-brutalist-sidebar-frame"
      data-sidebar-collapsed={collapsed ? "true" : undefined}
      style={{
        ...widthStyle,
        ...BRUTALIST_HARD_SHADOW_SM_STYLE,
        backgroundColor: "var(--mio-pack-brutalist-surface)",
      }}
      className={`relative ${Z_CLASS.content} flex h-full shrink-0 select-none flex-col rounded-none ${className}`.trim()}
    >
      {!isOpaqueDrawer && resizeHandleSlot}
      {headerSlot}
      {searchSlot}
      {contentSlot}
      {footerSlot}
    </aside>
  );
}

/** 粗野主义原生思考/工具过程壳体（使用自有 `BrutalistButton`，保留 `data-dev-brutalist-process`）。 */
export function BrutalistTurnProcessChrome({
  variant = "pill",
  label,
  running,
  expanded,
  onToggle,
  testId,
  leadingSlot,
  trailingSlot,
  bodySlot,
  className = "",
}: ChatTurnProcessChromeProps) {
  return (
    <div
      data-dev-brutalist-process={variant}
      data-process-entry={variant === "step" ? "step" : undefined}
      data-running={running ? "true" : "false"}
      data-expanded={expanded ? "true" : "false"}
      style={BRUTALIST_HARD_BORDER_STYLE}
      className={`rounded-none bg-[var(--mio-surface)] ${className}`.trim()}
    >
      <BrutalistButton
        variant="ghost"
        size="xs"
        pressFeedback="none"
        data-testid={testId}
        aria-pressed={variant === "pill" ? expanded : undefined}
        aria-expanded={variant === "step" ? expanded : undefined}
        onClick={onToggle}
        className={`${variant === "pill" ? "mio-turn-process-pill " : ""}h-auto w-full justify-between gap-2 rounded-none px-2.5 py-1 text-left text-mio-xs font-bold uppercase text-[var(--mio-text)]`}
      >
        <span className="flex min-w-0 items-center gap-1.5">
          {leadingSlot}
          <span className="truncate">{label}</span>
        </span>
        {trailingSlot}
      </BrutalistButton>
      {bodySlot &&
        (variant === "step" ? <div className="px-2.5 pb-2 pt-1">{bodySlot}</div> : bodySlot)}
    </div>
  );
}

/**
 * 粗野主义（`dev_brutalist`）4 / 4 全量原生聊天主舞台覆写表（模块级冻结稳定引用）。
 */
export const BRUTALIST_CHAT_STAGE: Required<StylePackChatStage> = Object.freeze({
  MessageFrame: BrutalistMessageFrame,
  ComposerChrome: BrutalistComposerChrome,
  ChatSidebarFrame: BrutalistChatSidebarFrame,
  TurnProcessChrome: BrutalistTurnProcessChrome,
});
