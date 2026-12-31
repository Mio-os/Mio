import { useEffect, useRef } from "react";
import { createPortal } from "react-dom";
import { NativeButton } from "../../../../components/buttonBase";
import type { CardGroupProps } from "../../../../components/CardGroup";
import type { EntityCardProps } from "../../../../components/EntityCard";
import { pushEscapeHandler } from "../../../../components/escapeStack";
import type { ListRowProps } from "../../../../components/ListRow";
import type { ModalDialogProps } from "../../../../components/ModalDialog";
import type { OptionRowProps } from "../../../../components/OptionRow";
import { surfaceSlotClass } from "../../../../components/Surface";
import { Z_CLASS } from "../../../../core/layers";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_BOX_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BRUTALIST_ICON_PACK } from "../icons";

const BrutalistCheckIcon = BRUTALIST_ICON_PACK.Copied;

const BRUTALIST_GROUP_PAD: Record<NonNullable<CardGroupProps["padding"]>, string> = {
  none: "",
  sm: "p-3.5",
  md: "px-3.5 py-3.5 sm:px-5 sm:py-4",
  list: "p-2",
};

/** 粗野主义原生分组卡片容器：0px 直角粗黑硬边框 + 工业等宽大写分组标题。 */
export function BrutalistCardGroup({
  title,
  titleAction,
  variant = "card",
  padding = "md",
  divided = false,
  className = "",
  bodyClassName = "",
  children,
}: CardGroupProps) {
  const divideClass = divided
    ? "mio-group-divided divide-y-mio-hairline divide-[var(--mio-border)]"
    : "";

  return (
    <section className={`mio-group-shell flex min-w-0 flex-col gap-2 ${className}`.trim()}>
      {(title || titleAction) && (
        <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1.5 px-1 pt-0.5">
          {title ? (
            <h3 className="m-0 min-w-0 text-mio-base font-extrabold uppercase tracking-wider text-[var(--mio-text)]">
              [{title}]
            </h3>
          ) : (
            <span />
          )}
          {titleAction && (
            <div className="flex max-w-full flex-wrap items-center gap-1.5">{titleAction}</div>
          )}
        </div>
      )}
      <div
        style={{
          ...(variant === "inset" ? BRUTALIST_HARD_BORDER_STYLE : BRUTALIST_HARD_SHADOW_BOX_STYLE),
          backgroundColor:
            variant === "inset"
              ? "var(--mio-pack-brutalist-paper)"
              : "var(--mio-pack-brutalist-surface)",
        }}
        className={`${surfaceSlotClass(variant === "inset" ? "controlInset" : "card")} rounded-none ${BRUTALIST_GROUP_PAD[padding]} ${divideClass} ${bodyClassName}`.trim()}
      >
        {children}
      </div>
    </section>
  );
}

/** 粗野主义原生实体卡片：0px 硬框、选中态切换硬阴影高对比。 */
export function BrutalistEntityCard({
  children,
  interactive = false,
  active = false,
  padding = "md",
  className = "",
  style,
  ...rest
}: EntityCardProps) {
  const padClass = padding === "none" ? "" : padding === "sm" ? "p-3" : "px-4 py-3.5";

  return (
    <div
      style={{
        ...(active ? BRUTALIST_HARD_SHADOW_BOX_STYLE : BRUTALIST_HARD_SHADOW_SM_STYLE),
        ...style,
      }}
      className={`${surfaceSlotClass(active ? "cardSelected" : "card")} rounded-none ${padClass} ${
        interactive ? "cursor-pointer" : ""
      } ${className}`.trim()}
      {...rest}
    >
      {children}
    </div>
  );
}

/** 粗野主义原生列表行：0px 直角与硬边分隔。 */
export function BrutalistListRow({
  leading,
  title,
  badge,
  subtitle,
  trailing,
  onClick,
  active = false,
  dimmed = false,
  appearance = "grouped",
  stopTrailingPropagation = false,
  className = "",
}: ListRowProps) {
  const clickable = Boolean(onClick);
  const surfaceCls =
    appearance === "standalone"
      ? "rounded-none bg-[var(--mio-surface)] px-3 py-2"
      : "rounded-none px-2.5 py-2";
  const boxStyle =
    appearance === "standalone"
      ? active
        ? BRUTALIST_HARD_SHADOW_SM_STYLE
        : BRUTALIST_HARD_BORDER_STYLE
      : active
        ? { ...BRUTALIST_HARD_BORDER_STYLE, backgroundColor: "var(--mio-accent-soft)" }
        : undefined;

  const interactiveCls = clickable ? "cursor-pointer" : "";
  const dimCls = dimmed ? "opacity-55" : "";

  const mainContent = (
    <div className="flex min-w-0 flex-1 items-center gap-2.5">
      {leading && <div className="shrink-0">{leading}</div>}
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2">
          <span
            className={`truncate text-mio-base ${
              active
                ? "font-extrabold text-[var(--mio-text)]"
                : "font-bold text-[var(--mio-text)]"
            }`}
          >
            {title}
          </span>
          {badge && <span className="shrink-0">{badge}</span>}
        </div>
        {subtitle && (
          <div className="mt-0.5 truncate text-mio-xs text-[var(--mio-text-muted)]">
            {subtitle}
          </div>
        )}
      </div>
    </div>
  );

  if (clickable && !stopTrailingPropagation) {
    return (
      <NativeButton
        data-list-row="true"
        data-selected={active ? "true" : "false"}
        onClick={onClick}
        style={boxStyle}
        className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${interactiveCls} ${dimCls} ${className}`.trim()}
      >
        {mainContent}
        {trailing && <div className="flex shrink-0 items-center gap-1.5">{trailing}</div>}
      </NativeButton>
    );
  }

  if (clickable && stopTrailingPropagation) {
    return (
      <div
        data-list-row="true"
        data-selected={active ? "true" : "false"}
        style={boxStyle}
        className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
      >
        <NativeButton
          onClick={onClick}
          className="flex min-w-0 flex-1 cursor-pointer items-center gap-2.5 text-left"
        >
          {mainContent}
        </NativeButton>
        {trailing && (
          <div
            data-list-trailing="true"
            className="flex shrink-0 items-center gap-1.5"
            onClick={(e) => e.stopPropagation()}
          >
            {trailing}
          </div>
        )}
      </div>
    );
  }

  return (
    <div
      data-selected={active ? "true" : "false"}
      style={boxStyle}
      className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
    >
      {mainContent}
      {trailing && <div className="flex shrink-0 items-center gap-1.5">{trailing}</div>}
    </div>
  );
}

/** 粗野主义原生浮层选项行：0px 直角与工业加粗勾选。 */
export function BrutalistOptionRow({
  leading,
  title,
  subtitle,
  subtitleMono = false,
  trailing,
  selected = false,
  showSelectedCheck = true,
  active = false,
  indented = false,
  disabled = false,
  danger = false,
  role,
  dataValue,
  titleAttr,
  onClick,
  onMouseEnter,
  className = "",
}: OptionRowProps) {
  const indentCls = indented ? "pl-9 pr-3" : "px-3";

  return (
    <NativeButton
      role={role}
      disabled={disabled}
      title={titleAttr}
      aria-selected={role === "option" ? selected : undefined}
      aria-checked={role === "menuitemradio" ? selected : undefined}
      data-selected={selected ? "true" : "false"}
      data-value={dataValue}
      onClick={onClick}
      onMouseEnter={onMouseEnter}
      style={selected ? BRUTALIST_HARD_BORDER_STYLE : { borderRadius: "0px" }}
      className={`mio-option-row rounded-none ${indentCls} ${
        selected ? "mio-option-row-selected" : ""
      } ${active ? "mio-option-row-active" : ""} ${className}`.trim()}
    >
      <span className="flex min-w-0 flex-1 items-center gap-2.5">
        {leading && (
          <span
            className={`inline-flex shrink-0 items-center justify-center ${
              danger
                ? "text-[var(--mio-danger)]"
                : selected
                  ? "text-[var(--mio-accent)]"
                  : "text-[var(--mio-text-muted)]"
            }`}
          >
            {leading}
          </span>
        )}
        <span className="min-w-0 flex-1 text-left">
          <span
            className={`block truncate text-mio-base leading-[1.35] ${
              danger
                ? "font-bold text-[var(--mio-danger)]"
                : selected
                  ? "font-extrabold text-[var(--mio-accent)]"
                  : "font-bold text-[var(--mio-text)]"
            }`}
          >
            {title}
          </span>
          {subtitle && (
            <span
              className={`block truncate text-mio-xs leading-[1.3] text-[var(--mio-text-muted)] ${
                subtitleMono ? "font-mono" : ""
              }`.trim()}
            >
              {subtitle}
            </span>
          )}
        </span>
      </span>
      {(trailing || (selected && showSelectedCheck)) && (
        <span className="flex shrink-0 items-center gap-1.5">
          {trailing}
          {selected && showSelectedCheck && (
            <BrutalistCheckIcon
              aria-hidden="true"
              className="h-4 w-4 shrink-0 text-[var(--mio-accent)]"
            />
          )}
        </span>
      )}
    </NativeButton>
  );
}

/** 粗野主义原生模态弹窗：0px 硬框与硬偏移阴影，保留 `data-brutalist-control="ModalDialog"` 与 LIFO Escape 栈。 */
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
        backgroundColor: "var(--mio-pack-brutalist-surface)",
      }}
      className={[
        inline ? `relative ${Z_CLASS.content}` : "",
        "my-auto flex max-h-[var(--mio-dialog-max-h)] w-full min-w-[var(--mio-dialog-min-w)] shrink-0 flex-col overflow-hidden overscroll-contain rounded-none text-[var(--mio-text)]",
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
