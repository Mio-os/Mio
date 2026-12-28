import { Surface, surfaceSlotClass } from "../../../components/Surface";
import type {
  ChatComposerChromeProps,
  ChatMessageBatchPosition,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "../../chatStageContracts";
import { Z_CLASS } from "../../layers";

/**
 * 聊天主舞台 4 槽默认纯 Props 视觉实现（归属 `designsystem/theme/packs/shared/`）：
 * - 全部为模块级稳定组件引用，严禁订阅任何高频 store，零派发壳/图标/业务反向依赖；
 * - 100% 保持内置 3 套风格（Fluid / Neumorphism / Liquid Glass）原有 DOM 契约与视觉表现无回归。
 */

const BATCH_RADIUS_CLASS: Record<ChatMessageBatchPosition, string> = {
  solo: "rounded-mio-xl rounded-tl-mio-xs",
  first: "rounded-mio-xl rounded-tl-mio-xs rounded-b-mio-xs",
  middle: "rounded-mio-xs",
  last: "rounded-t-mio-xs rounded-b-mio-xl",
};

export function DefaultChatMessageFrame({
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
      ? `${surfaceSlotClass(slot)} rounded-mio-xl rounded-tr-mio-xs px-4 py-2.5 leading-relaxed text-[var(--mio-user-bubble-fg)]`
      : "px-1 py-1 leading-relaxed text-[var(--mio-text)]";
  } else if (role === "System") {
    const slot = surfaceSlot ?? "inset";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} w-full rounded-mio-md px-3.5 py-2.5`
      : "w-full px-1 py-1";
  } else {
    const slot = surfaceSlot ?? "assistantBubble";
    frameCls = showBubble
      ? `${surfaceSlotClass(slot)} w-full ${BATCH_RADIUS_CLASS[batchPosition]} px-5 py-4`
      : "w-full px-1 py-1";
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

export function DefaultChatComposerChrome({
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
    ? `pointer-events-none absolute inset-x-0 bottom-0 ${Z_CLASS.floating} px-4 pb-4 pt-2 sm:px-6 sm:pb-5`
    : `relative ${Z_CLASS.floating} shrink-0 px-4 pb-4 pt-2 sm:px-6 sm:pb-5`;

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
        slot="float"
        className="pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-mio-xl p-3.5 transition-shadow focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25"
      >
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </Surface>
      {bottomSlot}
    </div>
  );
}

export function DefaultChatSidebarFrame({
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
      slot={isOpaqueDrawer ? "float" : "panel"}
      opaque={isOpaqueDrawer}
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

export function DefaultChatTurnProcessChrome({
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
        className={`flex gap-2.5 ${className}`.trim()}
      >
        <div className="flex w-5 shrink-0 flex-col items-center">
          <div className={`flex h-5 w-5 items-center justify-center ${iconToneCls}`}>
            {leadingSlot}
          </div>
          {hasNextStep && (
            <div
              data-step-connector="true"
              className="my-1 w-0.5 flex-1 rounded-mio-pill bg-[var(--mio-border)]/75"
            />
          )}
        </div>

        <div className={`min-w-0 flex-1 ${hasNextStep ? "pb-3" : "pb-1"}`}>
          <button
            type="button"
            data-testid={testId}
            aria-expanded={expanded}
            onClick={onToggle}
            className={`flex w-full cursor-pointer select-none items-center justify-between gap-2 text-left text-mio-sm font-medium transition-colors ${
              isMobile ? "mio-process-step-mobile" : "min-h-5"
            } ${buttonToneCls}`}
          >
            <span className={`truncate ${monospaceLabel ? "font-mono" : ""}`}>{label}</span>
            {trailingSlot}
          </button>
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
    <Surface
      as="button"
      type="button"
      slot="pill"
      radius="pill"
      data-testid={testId}
      aria-pressed={expanded}
      title={label}
      onClick={onToggle}
      className={`mio-turn-process-pill mio-tactile inline-flex min-w-0 shrink-0 cursor-pointer items-center gap-1.5 px-2.5 text-mio-xs font-medium ${toneCls} ${className}`.trim()}
    >
      {leadingSlot}
      <span className="min-w-0 truncate">{label}</span>
      {trailingSlot}
    </Surface>
  );

  if (!bodySlot) return pillNode;
  return (
    <>
      {pillNode}
      {bodySlot}
    </>
  );
}
