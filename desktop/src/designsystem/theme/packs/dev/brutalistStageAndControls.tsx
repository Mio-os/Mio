import { useEffect, useRef, useState, type CSSProperties } from "react";
import { createPortal } from "react-dom";
import type { BadgeProps } from "../../../components/Badge";
import {
  DefaultButton,
  DefaultButtonLabel,
  type ButtonLabelProps,
  type ButtonProps,
} from "../../../components/buttonBase";
import { pushEscapeHandler } from "../../../components/escapeStack";
import type { ModalDialogProps } from "../../../components/ModalDialog";
import type { AppIconSlotProps } from "../../../icons/AppIcons";
import type {
  ChatComposerChromeProps,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "../../chatStageContracts";
import { Z_CLASS } from "../../layers";
import type {
  StylePackChatStage,
  StylePackControls,
  StylePackIconPack,
} from "../../stylePack";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_BOX_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "./brutalistChrome";

/**
 * 粗野主义（`dev_brutalist`）纯 Props 图标 / 控件覆写与聊天主舞台 4 槽实现（纯 TS/TSX 零静态 CSS）：
 * - 全部组件为模块级稳定引用，严格保留 `.mio-message-row > div`、`data-message-id`、
 *   `data-prose-anchor` 与 `data-chat-composer="true"` 四条滚动/输入舱 DOM 契约。
 */

/** 粗野主义自定义 `Send` 图标：棱角方块箭头，验证 `AppIcons.Send` 引用恒等热切并完整透传 SVG 属性。 */
export function BrutalistSendIcon({
  size,
  width,
  height,
  className,
  strokeWidth = 2.4,
  absoluteStrokeWidth: _absoluteStrokeWidth,
  ...rest
}: AppIconSlotProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      width={width ?? size}
      height={height ?? size}
      strokeWidth={strokeWidth}
      strokeLinecap="square"
      strokeLinejoin="miter"
      aria-hidden="true"
      data-dev-brutalist-icon="Send"
      className={className}
      {...rest}
    >
      <path d="M3 4h18v16H3z" />
      <path d="M7 12h10" />
      <path d="M13 8l4 4-4 4" />
    </svg>
  );
}

export const BRUTALIST_ICON_PACK: StylePackIconPack = Object.freeze({
  Send: BrutalistSendIcon,
});

/** 粗野主义按钮覆写：硬框 + 0 模糊硬阴影 + 按压位移随 `shadow_offset_px` 联动（禁用 `.mio-tactile` 叠加）。 */
export function BrutalistButton({
  variant = "secondary",
  size = "md",
  pill: _pill,
  pressFeedback = "none",
  className = "",
  style,
  onPointerDown,
  onPointerUp,
  onPointerLeave,
  onPointerCancel,
  onBlur,
  children,
  ...rest
}: ButtonProps) {
  const [pressed, setPressed] = useState(false);
  const isGhost = variant === "ghost";
  const isPressed = pressed && !rest.disabled;
  const mergedStyle: CSSProperties = isGhost
    ? { borderRadius: "0px", ...style }
    : {
        ...BRUTALIST_HARD_SHADOW_SM_STYLE,
        transform: isPressed
          ? "translate(var(--mio-pack-brutalist-press-offset, 2px), var(--mio-pack-brutalist-press-offset, 2px))"
          : "none",
        boxShadow: isPressed
          ? "none"
          : variant === "primary"
            ? "var(--mio-pack-brutalist-shadow, 4px 4px 0 0 var(--mio-border))"
            : "var(--mio-pack-brutalist-shadow-sm, 2px 2px 0 0 var(--mio-border))",
        ...style,
      };

  return (
    <DefaultButton
      variant={variant}
      size={size}
      pill={false}
      pressFeedback={isGhost ? pressFeedback : "none"}
      data-brutalist-control="Button"
      data-brutalist-pressed={isPressed ? "true" : "false"}
      style={mergedStyle}
      className={`rounded-none font-bold uppercase tracking-wider ${className}`.trim()}
      onPointerDown={(e) => {
        if (!rest.disabled) setPressed(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setPressed(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setPressed(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setPressed(false);
        onPointerCancel?.(e);
      }}
      onBlur={(e) => {
        setPressed(false);
        onBlur?.(e);
      }}
      {...rest}
    >
      {children}
    </DefaultButton>
  );
}

/** 粗野主义 `<label>` 按钮覆写：严格保留 `<label>` 语义以包裹隐藏文件输入，硬边框与偏移按压反馈与 `BrutalistButton` 同源。 */
export function BrutalistButtonLabel({
  variant = "secondary",
  size = "md",
  pill: _pill,
  pressFeedback = "none",
  className = "",
  style,
  onPointerDown,
  onPointerUp,
  onPointerLeave,
  onPointerCancel,
  children,
  ...rest
}: ButtonLabelProps) {
  const [pressed, setPressed] = useState(false);
  const isGhost = variant === "ghost";
  const mergedStyle: CSSProperties = isGhost
    ? { borderRadius: "0px", ...style }
    : {
        ...BRUTALIST_HARD_SHADOW_SM_STYLE,
        transform: pressed
          ? "translate(var(--mio-pack-brutalist-press-offset, 2px), var(--mio-pack-brutalist-press-offset, 2px))"
          : "none",
        boxShadow: pressed
          ? "none"
          : variant === "primary"
            ? "var(--mio-pack-brutalist-shadow, 4px 4px 0 0 var(--mio-border))"
            : "var(--mio-pack-brutalist-shadow-sm, 2px 2px 0 0 var(--mio-border))",
        ...style,
      };

  return (
    <DefaultButtonLabel
      variant={variant}
      size={size}
      pill={false}
      pressFeedback={isGhost ? pressFeedback : "none"}
      data-brutalist-control="ButtonLabel"
      data-brutalist-pressed={pressed ? "true" : "false"}
      style={mergedStyle}
      className={`rounded-none font-bold uppercase tracking-wider ${className}`.trim()}
      onPointerDown={(e) => {
        setPressed(true);
        onPointerDown?.(e);
      }}
      onPointerUp={(e) => {
        setPressed(false);
        onPointerUp?.(e);
      }}
      onPointerLeave={(e) => {
        setPressed(false);
        onPointerLeave?.(e);
      }}
      onPointerCancel={(e) => {
        setPressed(false);
        onPointerCancel?.(e);
      }}
      {...rest}
    >
      {children}
    </DefaultButtonLabel>
  );
}

/** 粗野主义徽标覆写：0px 硬框直角标签（显式消费 `pill`/`mono` 与全 6 档 `tone`，零非法 DOM 属性透传）。 */
export function BrutalistBadge({
  tone = "neutral",
  size = "xs",
  pill: _pill,
  mono = false,
  className = "",
  style,
  children,
  ...rest
}: BadgeProps) {
  const toneCls =
    tone === "accent"
      ? "mio-badge-tone-accent"
      : tone === "danger"
        ? "mio-badge-tone-danger"
        : tone === "success"
          ? "mio-badge-tone-success"
          : tone === "warning"
            ? "mio-badge-tone-warning"
            : tone === "outline"
              ? "mio-badge-tone-outline"
              : "mio-badge-neutral mio-badge-tone-neutral";

  return (
    <span
      data-brutalist-control="Badge"
      style={{ ...BRUTALIST_HARD_BORDER_STYLE, ...style }}
      className={[
        "mio-badge rounded-none font-bold uppercase tracking-wide",
        size === "sm" ? "mio-badge-sm" : "mio-badge-xs",
        toneCls,
        mono ? "font-mono" : "",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    >
      {children}
    </span>
  );
}

/** 粗野主义弹窗覆写：0px 全直角、粗黑硬框与硬偏移阴影，支持 inline/dismissible/panelClassName 与单层 role="dialog"。 */
export function BrutalistModalDialog({
  open,
  onClose,
  maxWidthClass = "max-w-[var(--mio-dialog-w-md)]",
  inline = false,
  dismissible = true,
  panelClassName = "",
  dialogTestId,
  ariaLabelledBy,
  children,
}: ModalDialogProps) {
  const backdropPressedRef = useRef<boolean | null>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    backdropPressedRef.current = null;
    if (!open || !dismissible) return;
    return pushEscapeHandler(() => onCloseRef.current());
  }, [open, dismissible]);

  if (!open) return null;

  const panel = (
    <div
      data-no-drag={inline ? "" : undefined}
      data-mio-modal={inline ? "true" : undefined}
      data-mio-modal-inline={inline ? "true" : undefined}
      data-brutalist-control="ModalDialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby={ariaLabelledBy}
      data-testid={dialogTestId}
      onPointerDown={
        inline
          ? undefined
          : (e) => {
              backdropPressedRef.current = false;
              e.stopPropagation();
            }
      }
      onMouseDown={
        inline
          ? undefined
          : (e) => {
              backdropPressedRef.current = false;
              e.stopPropagation();
            }
      }
      onClick={
        inline
          ? undefined
          : (e) => {
              backdropPressedRef.current = null;
              e.stopPropagation();
            }
      }
      style={{
        ...BRUTALIST_HARD_SHADOW_BOX_STYLE,
        backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
      }}
      className={[
        inline ? `relative ${Z_CLASS.content}` : "",
        "my-auto flex max-h-[var(--mio-dialog-max-h)] w-full shrink-0 flex-col overflow-hidden overscroll-contain rounded-none text-[var(--mio-text)]",
        maxWidthClass,
        panelClassName,
      ]
        .filter(Boolean)
        .join(" ")}
    >
      {children}
    </div>
  );

  if (inline) return panel;
  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      data-mio-modal="true"
      style={{
        paddingTop: "var(--mio-safe-top)",
        paddingBottom: "var(--mio-safe-bottom)",
        paddingLeft: "var(--mio-safe-left)",
        paddingRight: "var(--mio-safe-right)",
        backgroundColor: "var(--mio-scrim)",
      }}
      className={`fixed inset-0 ${Z_CLASS.modal} flex flex-col items-center overflow-y-auto overscroll-contain`}
      onPointerDown={(e) => {
        e.stopPropagation();
        backdropPressedRef.current = e.target === e.currentTarget;
      }}
      onMouseDown={(e) => {
        e.stopPropagation();
        backdropPressedRef.current = e.target === e.currentTarget;
      }}
      onClick={(e) => {
        const startedInside = backdropPressedRef.current === false;
        backdropPressedRef.current = null;
        if (dismissible && e.target === e.currentTarget && !startedInside) {
          onClose();
        }
      }}
    >
      {panel}
    </div>,
    document.body,
  );
}

export const BRUTALIST_CONTROLS: StylePackControls = Object.freeze({
  Button: BrutalistButton,
  ButtonLabel: BrutalistButtonLabel,
  Badge: BrutalistBadge,
  ModalDialog: BrutalistModalDialog,
});

/** 粗野主义文档流消息框：0px 硬框、左侧粗印记，严格保留 `data-prose-anchor` 与直接 `<div>` 契约。 */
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
    borderLeftWidth: "calc(var(--mio-pack-brutalist-border-w, 2px) * 2)",
    boxShadow: showBubble
      ? "var(--mio-pack-brutalist-shadow, 4px 4px 0 0 var(--mio-border))"
      : "var(--mio-pack-brutalist-shadow-sm, 2px 2px 0 0 var(--mio-border))",
    backgroundColor:
      role === "User"
        ? "var(--mio-pack-brutalist-paper, var(--mio-surface-low))"
        : "var(--mio-pack-brutalist-surface, var(--mio-surface))",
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

/** 粗野主义聊天输入舱：0px 粗黑硬框并严格包裹 `data-chat-composer="true"`。 */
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
    ? `pointer-events-none absolute inset-x-0 bottom-0 ${Z_CLASS.floating} px-4 pb-4 pt-2 sm:px-6 sm:pb-5`
    : `relative ${Z_CLASS.floating} shrink-0 px-4 pb-4 pt-2 sm:px-6 sm:pb-5`;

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
          backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
        }}
        className="pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-none p-3"
      >
        {attachmentsSlot}
        {inputSlot}
        {actionsSlot}
      </div>
      {bottomSlot}
    </div>
  );
}

/** 粗野主义聊天侧边栏：0px 粗黑硬框面板。 */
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
        backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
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

/** 粗野主义回合过程外壳（支持 `pill` 与 `step` 双态）。 */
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
      data-running={running ? "true" : "false"}
      data-expanded={expanded ? "true" : "false"}
      style={BRUTALIST_HARD_BORDER_STYLE}
      className={`rounded-none bg-[var(--mio-surface)] ${className}`.trim()}
    >
      <DefaultButton
        variant="ghost"
        size="xs"
        pressFeedback="none"
        data-testid={testId}
        aria-pressed={variant === "pill" ? expanded : undefined}
        aria-expanded={variant === "step" ? expanded : undefined}
        onClick={onToggle}
        className="h-auto w-full justify-between gap-2 rounded-none px-2.5 py-1 text-left text-mio-xs font-bold uppercase text-[var(--mio-text)]"
      >
        <span className="flex min-w-0 items-center gap-1.5">
          {leadingSlot}
          <span className="truncate">{label}</span>
        </span>
        {trailingSlot}
      </DefaultButton>
      {bodySlot &&
        (variant === "step" ? <div className="px-2.5 pb-2 pt-1">{bodySlot}</div> : bodySlot)}
    </div>
  );
}

export const BRUTALIST_CHAT_STAGE: StylePackChatStage = Object.freeze({
  MessageFrame: BrutalistMessageFrame,
  ComposerChrome: BrutalistComposerChrome,
  ChatSidebarFrame: BrutalistChatSidebarFrame,
  TurnProcessChrome: BrutalistTurnProcessChrome,
});
