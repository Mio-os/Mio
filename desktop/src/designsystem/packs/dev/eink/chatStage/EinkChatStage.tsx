import type { CSSProperties } from "react";
import { NativeButton } from "../../../../components/buttonBase";
import { surfaceSlotClass } from "../../../../components/Surface";
import type {
  ChatComposerChromeProps,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "../../../../core/chatStageContracts";
import { Z_CLASS } from "../../../../core/layers";
import type { StylePackChatStage } from "../../../../core/stylePack";
import { EinkButton } from "../controls/EinkActionControls";
import { EINK_FLAT_SURFACE_STYLE, EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";

/**
 * 电子墨水屏原生聊天消息框架（`<div>` 根 + `data-prose-anchor`）：
 * 当 `showBubble === false` 时严格输出纯文档流（严禁挂载 `.mio-slot-assistant-bubble`）。
 */
export function EinkMessageFrame({
  role,
  messageId,
  showBubble,
  surfaceSlot,
  streaming = false,
  proseAnchor,
  headerSlot,
  footerSlot,
  className = "",
  style,
  children,
}: ChatMessageFrameProps) {
  let frameCls: string;
  let frameStyle: CSSProperties;

  if (!showBubble) {
    frameCls =
      role === "User"
        ? "w-full px-1 py-1.5 leading-relaxed text-[var(--mio-text)]"
        : "w-full px-1 py-1.5 leading-relaxed text-[var(--mio-text)]";
    frameStyle = {
      borderBottomWidth: "1px",
      borderBottomStyle: "solid",
      borderBottomColor: "var(--mio-pack-eink-border)",
      boxShadow: "none",
      ...style,
    };
  } else if (role === "User") {
    const slot = surfaceSlot ?? "userBubble";
    frameCls = `${surfaceSlotClass(slot)} rounded-mio-sm px-4 py-2.5 leading-relaxed text-[var(--mio-user-bubble-fg)]`;
    frameStyle = { ...EINK_HAIRLINE_BOX_STYLE, ...style };
  } else if (role === "System") {
    const slot = surfaceSlot ?? "controlInset";
    frameCls = `${surfaceSlotClass(slot)} w-full rounded-mio-xs px-3.5 py-2.5`;
    frameStyle = { ...EINK_HAIRLINE_BOX_STYLE, ...style };
  } else {
    const slot = surfaceSlot ?? "assistantBubble";
    frameCls = `${surfaceSlotClass(slot)} w-full rounded-mio-sm px-5 py-4`;
    frameStyle = { ...EINK_HAIRLINE_BOX_STYLE, ...style };
  }

  return (
    <div
      data-frame-role={role}
      data-frame-message-id={messageId}
      data-frame-streaming={streaming ? "true" : "false"}
      data-prose-anchor={proseAnchor}
      style={frameStyle}
      className={className ? `${frameCls} ${className}` : frameCls}
    >
      {headerSlot}
      {children}
      {footerSlot}
    </div>
  );
}

/** 电子墨水屏原生聊天输入舱外框：平直 1px 墨线，0 阴影，保留 `data-chat-composer="true"`。 */
export function EinkComposerChrome({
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
      data-composer-focused={focused ? "true" : undefined}
      data-composer-dragging={draggingOver ? "true" : undefined}
      data-composer-disabled={disabled ? "true" : undefined}
      className={className ? `${outerCls} ${className}` : outerCls}
    >
      {topSlot}
      <div
        data-chat-composer="true"
        style={{
          ...EINK_FLAT_SURFACE_STYLE,
          borderWidth: focused ? "2px" : "1px",
        }}
        className="mio-slot-composer pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-mio-sm p-3"
      >
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </div>
      {bottomSlot}
    </div>
  );
}

/** 电子墨水屏原生聊天会话侧栏外框：平直 1px 墨线纯灰阶纸面。 */
export function EinkChatSidebarFrame({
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
      data-sidebar-collapsed={collapsed ? "true" : undefined}
      style={{
        ...widthStyle,
        ...EINK_FLAT_SURFACE_STYLE,
      }}
      className={`relative ${Z_CLASS.content} flex h-full shrink-0 select-none flex-col rounded-mio-sm ${className}`.trim()}
    >
      {!isOpaqueDrawer && resizeHandleSlot}
      {headerSlot}
      {searchSlot}
      {contentSlot}
      {footerSlot}
    </aside>
  );
}

/** 电子墨水屏原生思考/工具过程壳体：1px 墨线文档流，0 阴影，0ms 直切。 */
export function EinkTurnProcessChrome({
  variant = "pill",
  label,
  running,
  failed = false,
  monospaceLabel = false,
  expanded,
  onToggle,
  testId,
  hasPrevStep = false,
  hasNextStep = false,
  isMobile = false,
  leadingSlot,
  trailingSlot,
  bodySlot,
  className = "",
}: ChatTurnProcessChromeProps) {
  if (variant === "step") {
    return (
      <div
        data-process-entry="step"
        data-has-prev-step={hasPrevStep ? "true" : "false"}
        className={`flex gap-2.5 ${className}`.trim()}
      >
        <div className="flex w-5 shrink-0 flex-col items-center">
          <div className="flex h-5 w-5 items-center justify-center text-[var(--mio-text)]">
            {leadingSlot}
          </div>
          {hasNextStep && (
            <div
              data-step-connector="true"
              style={{ backgroundColor: "var(--mio-pack-eink-border)" }}
              className="my-1 w-px flex-1"
            />
          )}
        </div>

        <div className={`min-w-0 flex-1 ${hasNextStep ? "pb-3" : "pb-1"}`}>
          <NativeButton
            data-testid={testId}
            aria-expanded={expanded}
            onClick={onToggle}
            style={{ transition: "none" }}
            className={`flex w-full cursor-pointer select-none items-center justify-between gap-2 text-left text-mio-sm font-medium ${
              isMobile ? "mio-process-step-mobile" : "min-h-5"
            } ${failed ? "text-[var(--mio-danger)]" : "text-[var(--mio-text)]"}`}
          >
            <span className={`truncate ${monospaceLabel ? "font-mono" : ""}`}>{label}</span>
            {trailingSlot}
          </NativeButton>
          {bodySlot}
        </div>
      </div>
    );
  }

  const pillNode = (
    <EinkButton
      variant="secondary"
      size="xs"
      data-testid={testId}
      aria-pressed={expanded}
      title={label}
      onClick={onToggle}
      style={EINK_FLAT_SURFACE_STYLE}
      className={`mio-turn-process-pill h-auto min-w-0 px-2.5 text-mio-xs font-medium text-[var(--mio-text)] ${
        running ? "underline underline-offset-2" : ""
      } ${className}`.trim()}
    >
      {leadingSlot}
      <span className="min-w-0 truncate">{label}</span>
      {trailingSlot}
    </EinkButton>
  );

  if (!bodySlot) return pillNode;
  return (
    <>
      {pillNode}
      {bodySlot}
    </>
  );
}

/**
 * 电子墨水屏（`dev_eink`）4 / 4 全量原生聊天主舞台覆写表（模块级冻结稳定引用）。
 */
export const EINK_CHAT_STAGE: Required<StylePackChatStage> = Object.freeze({
  MessageFrame: EinkMessageFrame,
  ComposerChrome: EinkComposerChrome,
  ChatSidebarFrame: EinkChatSidebarFrame,
  TurnProcessChrome: EinkTurnProcessChrome,
});
