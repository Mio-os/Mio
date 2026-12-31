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
import { LiquidGlassButton } from "../controls/LiquidGlassActionControls";

const LG_BATCH_RADIUS: Record<ChatMessageBatchPosition, string> = {
  solo: "rounded-mio-xl rounded-tl-mio-xs",
  first: "rounded-mio-xl rounded-tl-mio-xs rounded-b-mio-xs",
  middle: "rounded-mio-xs",
  last: "rounded-t-mio-xs rounded-b-mio-xl",
};

/** 液态玻璃原生聊天消息框架（`<div>` 根 + `data-prose-anchor` + 零模糊高可读内容气泡）。 */
export function LiquidGlassMessageFrame({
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
      ? `${surfaceSlotClass(slot)} rounded-mio-xl rounded-tr-mio-xs px-mio-lg py-mio-compact leading-relaxed text-[var(--mio-user-bubble-fg)]`
      : "px-mio-xs py-mio-xs leading-relaxed text-[var(--mio-text)]";
  } else if (role === "System") {
    const slot = surfaceSlot ?? "controlInset";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} w-full rounded-mio-md px-mio-base py-mio-compact`
      : "w-full px-mio-xs py-mio-xs";
  } else {
    const slot = surfaceSlot ?? "assistantBubble";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} w-full ${LG_BATCH_RADIUS[batchPosition]} px-mio-xl py-mio-lg`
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

/** 液态玻璃原生悬浮输入岛外框（`bleedsLiveContent === true` 时外层绝对定位 `absolute bottom-0`，严格包裹 `data-chat-composer="true"`）。 */
export function LiquidGlassComposerChrome({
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
        className="pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-mio-xl p-mio-base transition-shadow focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25"
      >
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </Surface>
      {bottomSlot}
    </div>
  );
}

/** 液态玻璃原生会话侧栏悬浮晶岛外框（`controlRaised` 折射岛 / 移动端 `dialogSurface` 不透明抽屉）。 */
export function LiquidGlassChatSidebarFrame({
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
      data-liquid-glass-sidebar-frame="true"
      data-sidebar-collapsed={collapsed ? "true" : undefined}
      className={`relative ${Z_CLASS.content} flex h-full shrink-0 select-none flex-col rounded-mio-xl ${className}`.trim()}
    >
      {!isOpaqueDrawer && resizeHandleSlot}
      {headerSlot}
      {searchSlot}
      {contentSlot}
      {footerSlot}
    </Surface>
  );
}

/** 液态玻璃原生思考/工具过程时间线壳体（胶囊态 `.mio-turn-process-pill` + 步骤态 `[data-process-entry="step"]`）。 */
export function LiquidGlassTurnProcessChrome({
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
          <div className={`flex h-5 w-5 items-center justify-center ${iconToneCls}`}>
            {leadingSlot}
          </div>
          {hasNextStep && (
            <div
              data-step-connector="true"
              className="my-mio-xs w-px flex-1 rounded-mio-pill bg-[var(--mio-lg-sep)]"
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
    ? "border-[var(--mio-accent)] text-[var(--mio-accent)]"
    : running
      ? "text-[var(--mio-accent)]"
      : failed
        ? "text-[var(--mio-danger)]"
        : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]";

  const pillNode = (
    <LiquidGlassButton
      surfaceSlot="pill"
      pill
      size="xs"
      data-testid={testId}
      aria-pressed={expanded}
      title={label}
      onClick={onToggle}
      className={`mio-turn-process-pill h-auto min-w-0 px-mio-compact text-mio-xs font-medium ${toneCls} ${className}`.trim()}
    >
      {leadingSlot}
      <span className="min-w-0 truncate">{label}</span>
      {trailingSlot}
    </LiquidGlassButton>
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
 * 液态玻璃（`mio_liquid_glass`）4 / 4 全量原生聊天主舞台覆写表（模块级冻结稳定引用）。
 */
export const LIQUID_GLASS_CHAT_STAGE: Required<StylePackChatStage> = Object.freeze({
  MessageFrame: LiquidGlassMessageFrame,
  ComposerChrome: LiquidGlassComposerChrome,
  ChatSidebarFrame: LiquidGlassChatSidebarFrame,
  TurnProcessChrome: LiquidGlassTurnProcessChrome,
});
