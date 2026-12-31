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
import { EINK_FLAT_SURFACE_STYLE, EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

const EinkCheckIcon = EINK_ICON_PACK.Copied;

const EINK_GROUP_PAD: Record<NonNullable<CardGroupProps["padding"]>, string> = {
  none: "",
  sm: "p-3.5",
  md: "px-3.5 py-3.5 sm:px-5 sm:py-4",
  list: "p-2",
};

/** 电子墨水屏原生分组卡片容器：1px 发丝墨线边框、0 阴影、出版物衬线标题。 */
export function EinkCardGroup({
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
            <h3 className="m-0 min-w-0 text-mio-base font-semibold tracking-wide text-[var(--mio-text)]">
              {title}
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
          ...EINK_HAIRLINE_BOX_STYLE,
          backgroundColor:
            variant === "inset"
              ? "var(--mio-pack-eink-paper)"
              : "var(--mio-pack-eink-surface)",
        }}
        className={`${surfaceSlotClass(variant === "inset" ? "controlInset" : "card")} rounded-mio-sm ${EINK_GROUP_PAD[padding]} ${divideClass} ${bodyClassName}`.trim()}
      >
        {children}
      </div>
    </section>
  );
}

/** 电子墨水屏原生实体卡片：平直 1px 墨线，选中态加粗双墨线提示，0 阴影。 */
export function EinkEntityCard({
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
        ...EINK_FLAT_SURFACE_STYLE,
        borderWidth: active ? "2px" : "1px",
        ...style,
      }}
      className={`${surfaceSlotClass(active ? "cardSelected" : "card")} rounded-mio-sm ${padClass} ${
        interactive ? "cursor-pointer" : ""
      } ${className}`.trim()}
      {...rest}
    >
      {children}
    </div>
  );
}

/** 电子墨水屏原生列表行：发丝底线纸面排布，0 阴影 0 缓动。 */
export function EinkListRow({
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
      ? "rounded-mio-xs bg-[var(--mio-surface)] px-3 py-2"
      : "rounded-mio-xs px-2.5 py-2";
  const boxStyle =
    appearance === "standalone"
      ? { ...EINK_HAIRLINE_BOX_STYLE, borderWidth: active ? "2px" : "1px" }
      : active
        ? {
            borderLeftWidth: "2px",
            borderLeftStyle: "solid" as const,
            borderLeftColor: "var(--mio-pack-eink-accent)",
            backgroundColor: "var(--mio-surface-container)",
          }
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
                ? "font-semibold text-[var(--mio-text)] underline underline-offset-2"
                : "font-normal text-[var(--mio-text)]"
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

/** 电子墨水屏原生浮层选项行：极简细墨线 + 细线对勾。 */
export function EinkOptionRow({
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
      style={{ boxShadow: "none", transition: "none" }}
      className={`mio-option-row ${indentCls} ${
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
                  ? "text-[var(--mio-text)]"
                  : "text-[var(--mio-text-muted)]"
            }`}
          >
            {leading}
          </span>
        )}
        <span className="min-w-0 flex-1 text-left">
          <span
            className={`block truncate text-mio-base leading-[1.35] ${
              selected
                ? "font-semibold text-[var(--mio-text)] underline underline-offset-2"
                : "font-normal text-[var(--mio-text)]"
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
            <EinkCheckIcon
              aria-hidden="true"
              className="h-4 w-4 shrink-0 text-[var(--mio-text)]"
            />
          )}
        </span>
      )}
    </NativeButton>
  );
}

/** 电子墨水屏原生模态弹窗：平直 1px 墨线纸面、0 阴影、0 模糊、0ms 直切与 LIFO Escape 栈。 */
export function EinkModalDialog({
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
      style={EINK_FLAT_SURFACE_STYLE}
      className={[
        surfaceSlotClass("dialogSurface"),
        inline ? `relative ${Z_CLASS.content}` : "",
        "my-auto flex max-h-[var(--mio-dialog-max-h)] w-full min-w-[var(--mio-dialog-min-w)] shrink-0 flex-col overflow-hidden overscroll-contain rounded-mio-sm text-[var(--mio-text)]",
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
        backdropFilter: "none",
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
