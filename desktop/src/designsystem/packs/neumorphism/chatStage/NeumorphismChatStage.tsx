import { NativeButton } from "../../../components/buttonBase";
import { Surface, surfaceSlotClass } from "../../../components/Surface";
import type {
  ChatComposerChromeProps,
  ChatMessageBatchPosition,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "../../../core/chatStageContracts";
import { Z_CLASS } from "../../../core/layers";
import type { StylePackChatStage } from "../../../core/stylePack";
import { NeumorphismButton } from "../NeumorphismControls";

const NEU_BATCH_RADIUS: Record<ChatMessageBatchPosition, string> = {
  solo: "rounded-mio-lg",
  first: "rounded-mio-lg rounded-b-mio-xs",
  middle: "rounded-mio-sm",
  last: "rounded-t-mio-xs rounded-b-mio-lg",
};

/**
 * 纯新拟态原生聊天消息框架：
 * - `<div>` 根严格满足 `.mio-message-row > div` 布局契约并透传 `data-prose-anchor`；
 * - 用户与助手消息均呈同色一体双影浮雕块，系统消息呈凹陷母板槽（`controlInset`）。
 */
export function NeumorphismMessageFrame({
  role,
  showBubble,
  surfaceSlot,
  batchPosition = "solo",
  proseAnchor,
  headerSlot,
  footerSlot,
  className = "",
  style,
  children,
}: ChatMessageFrameProps) {
  let frameCls: string;
  if (role === "User") {
    const slot = surfaceSlot ?? "userBubble";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} rounded-mio-lg rounded-tr-mio-xs px-mio-lg py-mio-compact leading-relaxed text-[var(--mio-user-bubble-fg)]`
      : "px-mio-xs py-mio-xs leading-relaxed text-[var(--mio-text)]";
  } else if (role === "System") {
    const slot = surfaceSlot ?? "controlInset";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} w-full rounded-mio-md px-mio-base py-mio-compact`
      : "w-full px-mio-xs py-mio-xs";
  } else {
    const slot = surfaceSlot ?? "assistantBubble";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} w-full ${NEU_BATCH_RADIUS[batchPosition]} px-mio-xl py-mio-lg`
      : "w-full px-mio-xs py-mio-xs";
  }

  return (
    <div
      data-prose-anchor={proseAnchor}
      style={style}
      className={className ? `${frameCls} ${className}` : frameCls}
    >
      {headerSlot}
      {children}
      {footerSlot}
    </div>
  );
}

/** 纯新拟态原生聊天输入舱外框（哑光母板外凸浮岛 `slot="composer"`，严格标记 `data-chat-composer="true"`）。 */
export function NeumorphismComposerChrome({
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
    ? `pointer-events-none absolute inset-x-0 bottom-0 ${Z_CLASS.floating} px-[var(--mio-page-side-inset)] pb-mio-lg pt-mio-md sm:pb-mio-xl`
    : `relative ${Z_CLASS.floating} shrink-0 px-[var(--mio-page-side-inset)] pb-mio-lg pt-mio-md sm:pb-mio-xl`;

  return (
    <div
      ref={containerRef}
      data-composer-focused={focused ? "true" : undefined}
      data-composer-dragging={draggingOver ? "true" : undefined}
      data-composer-disabled={disabled ? "true" : undefined}
      className={className ? `${outerCls} ${className}` : outerCls}
    >
      {topSlot}
      <Surface
        data-chat-composer="true"
        slot="composer"
        className="pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-mio-xl p-mio-base transition-[box-shadow] duration-mio-fast focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25"
      >
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </Surface>
      {bottomSlot}
    </div>
  );
}

/** 纯新拟态原生聊天会话侧栏外框（母板浮雕侧翼 `controlRaised` / 移动不透明浮岛 `dialogSurface`）。 */
export function NeumorphismChatSidebarFrame({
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
  const widthStyle = isOpaqueDrawer
    ? { width: "100%" }
    : widthPx !== undefined
      ? { width: `${widthPx}px` }
      : undefined;

  return (
    <Surface
      style={widthStyle}
      as="aside"
      slot={isOpaqueDrawer ? "dialogSurface" : "controlRaised"}
      opaque={isOpaqueDrawer}
      data-neu-sidebar-frame="true"
      data-sidebar-collapsed={collapsed ? "true" : undefined}
      className={`relative ${Z_CLASS.content} flex h-full shrink-0 select-none flex-col rounded-mio-lg ${className}`.trim()}
    >
      {!isOpaqueDrawer && resizeHandleSlot}
      {headerSlot}
      {searchSlot}
      {contentSlot}
      {footerSlot}
    </Surface>
  );
}

/** 纯新拟态原生思考/工具过程时间线壳体（外凸压模胶囊 + 5px 状态指示灯 / 凹槽步骤节点与蚀刻连线）。 */
export function NeumorphismTurnProcessChrome({
  variant = "pill",
  label,
  running,
  failed = false,
  accent,
  interrupted = false,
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
    const isAccent = accent ?? running;
    const iconToneCls = isAccent
      ? "text-[var(--mio-accent)]"
      : failed
        ? "text-[var(--mio-danger)]"
        : interrupted
          ? "text-[var(--mio-text-muted)]/60"
          : "text-[var(--mio-text-muted)]";
    const buttonToneCls = isAccent
      ? "text-[var(--mio-accent)]"
      : failed
        ? "text-[var(--mio-danger)]"
        : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]";

    return (
      <div
        data-process-entry="step"
        data-has-prev-step={hasPrevStep ? "true" : "false"}
        className={`flex gap-mio-compact ${className}`.trim()}
      >
        <div className="flex w-5 shrink-0 flex-col items-center">
          <div
            style={{ boxShadow: "var(--mio-neu-shadow-inset-sm)" }}
            className={`flex h-5 w-5 items-center justify-center rounded-mio-pill bg-[var(--mio-neu-base)] ${iconToneCls}`}
          >
            {leadingSlot}
          </div>
          {hasNextStep && (
            <div
              data-step-connector="true"
              className="my-mio-xs w-0.5 flex-1 rounded-mio-pill bg-[var(--mio-neu-etch-dark)]"
            />
          )}
        </div>

        <div className={`min-w-0 flex-1 ${hasNextStep ? "pb-mio-base" : "pb-mio-xs"}`}>
          <NativeButton
            data-testid={testId}
            aria-expanded={expanded}
            onClick={onToggle}
            className={`flex w-full cursor-pointer select-none items-center justify-between gap-mio-md text-left text-mio-sm font-medium transition-colors duration-mio-fast ${
              isMobile ? "mio-process-step-mobile" : "min-h-5"
            } ${buttonToneCls}`}
          >
            <span className={`truncate ${monospaceLabel ? "font-mono" : ""}`}>{label}</span>
            {trailingSlot}
          </NativeButton>
          {bodySlot}
        </div>
      </div>
    );
  }

  const toneCls = expanded
    ? "text-[var(--mio-accent)]"
    : running
      ? "text-[var(--mio-accent)]"
      : failed
        ? "text-[var(--mio-danger)]"
        : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]";

  const pillNode = (
    <NeumorphismButton
      surfaceSlot="pill"
      pill
      size="xs"
      data-testid={testId}
      aria-pressed={expanded}
      title={label}
      onClick={onToggle}
      style={expanded ? { boxShadow: "var(--mio-neu-shadow-inset-sm)" } : undefined}
      className={`mio-turn-process-pill h-auto min-w-0 px-mio-compact text-mio-xs font-medium ${toneCls} ${className}`.trim()}
    >
      {(running || expanded) && (
        <span
          aria-hidden="true"
          className={`inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill ${
            failed ? "bg-[var(--mio-danger)]" : "bg-[var(--mio-accent)]"
          }`}
        />
      )}
      {leadingSlot}
      <span className="min-w-0 truncate">{label}</span>
      {trailingSlot}
    </NeumorphismButton>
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
 * 纯新拟态（`mio_neumorphism`）4 / 4 全量原生聊天主舞台覆写表（模块级冻结稳定引用）。
 */
export const NEUMORPHISM_CHAT_STAGE: Required<StylePackChatStage> = Object.freeze({
  MessageFrame: NeumorphismMessageFrame,
  ComposerChrome: NeumorphismComposerChrome,
  ChatSidebarFrame: NeumorphismChatSidebarFrame,
  TurnProcessChrome: NeumorphismTurnProcessChrome,
});
