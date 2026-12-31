import { useEffect, useRef } from "react";
import { createPortal } from "react-dom";
import { NativeButton } from "../../../components/buttonBase";
import type { CardGroupProps } from "../../../components/CardGroup";
import type { EntityCardProps } from "../../../components/EntityCard";
import { pushEscapeHandler } from "../../../components/escapeStack";
import type { ListRowProps } from "../../../components/ListRow";
import type { ModalDialogProps } from "../../../components/ModalDialog";
import type { OptionRowProps } from "../../../components/OptionRow";
import { Surface, surfaceSlotClass } from "../../../components/Surface";
import { Z_CLASS } from "../../../core/layers";
import { FLUID_ICON_PACK } from "../icons";

const FluidCheckIcon = FLUID_ICON_PACK.Copied;

const FLUID_GROUP_PAD: Record<NonNullable<CardGroupProps["padding"]>, string> = {
  none: "",
  sm: "p-3.5",
  md: "px-3.5 py-3.5 sm:px-5 sm:py-4",
  list: "p-2",
};

/** Mio 流体画框原生分组卡片容器（悬浮毛玻璃卡片槽 + 主题色分组标题 + 发丝分隔线）。 */
export function FluidCardGroup({
  title,
  titleAction,
  variant = "card",
  padding = "md",
  divided = false,
  className = "",
  bodyClassName = "",
  children,
}: CardGroupProps) {
  const radius = variant === "inset" ? "md" : "lg";
  const divideClass = divided
    ? "mio-group-divided divide-y-mio-hairline divide-[var(--mio-hairline)]"
    : "";

  return (
    <section className={`mio-group-shell flex min-w-0 flex-col gap-2 ${className}`.trim()}>
      {(title || titleAction) && (
        <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1.5 px-3 pt-0.5">
          {title ? (
            <h3 className="m-0 min-w-0 text-mio-base font-semibold tracking-[0.01em] text-[var(--mio-accent)]">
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
      <Surface
        slot={variant === "inset" ? "controlInset" : "card"}
        radius={radius}
        className={`${FLUID_GROUP_PAD[padding]} ${divideClass} ${bodyClassName}`.trim()}
      >
        {children}
      </Surface>
    </section>
  );
}

/** Mio 流体画框原生实体卡片（常态 `.mio-slot-card` / 选中态 `.mio-slot-card-selected`，零内联 borderColor 污染）。 */
export function FluidEntityCard({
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
      style={style}
      className={`${surfaceSlotClass(active ? "cardSelected" : "card")} rounded-[var(--mio-radius-lg)] ${padClass} ${
        interactive ? "mio-pressable cursor-pointer" : ""
      } ${className}`.trim()}
      {...rest}
    >
      {children}
    </div>
  );
}

/** Mio 流体画框原生列表行（柔和流体圆角 + `data-list-row` / `data-selected` / `stopTrailingPropagation` 完整契约）。 */
export function FluidListRow({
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
      ? active
        ? "rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-accent)]/60 bg-[var(--mio-field-bg)] px-3 py-2"
        : "rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2"
      : "rounded-[var(--mio-radius-sm)] px-2.5 py-2";

  const interactiveCls = clickable ? "mio-pressable cursor-pointer" : "";
  const dimCls = dimmed ? "opacity-55" : "";

  const mainContent = (
    <div className="flex min-w-0 flex-1 items-center gap-2.5">
      {leading && <div className="shrink-0">{leading}</div>}
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2">
          <span
            className={`truncate text-mio-base ${
              active
                ? "font-semibold text-[var(--mio-accent)]"
                : "font-medium text-[var(--mio-text)]"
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
        className={`mio-pressable flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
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
      className={`flex w-full items-center justify-between gap-3 text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
    >
      {mainContent}
      {trailing && <div className="flex shrink-0 items-center gap-1.5">{trailing}</div>}
    </div>
  );
}

/** Mio 流体画框原生浮层选项行（高亮文字 + 行尾流体柔线对勾，不叠外层浓色底框）。 */
export function FluidOptionRow({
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
                ? "font-medium text-[var(--mio-danger)]"
                : selected
                  ? "font-semibold text-[var(--mio-accent)]"
                  : "font-medium text-[var(--mio-text)]"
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
            <FluidCheckIcon
              aria-hidden="true"
              className="h-4 w-4 shrink-0 text-[var(--mio-accent)]"
            />
          )}
        </span>
      )}
    </NativeButton>
  );
}

/** Mio 流体画框原生模态弹窗（认领 `.mio-slot-dialog-surface` + `min-w-[var(--mio-dialog-min-w)]` + LIFO Escape 栈）。 */
export function FluidModalDialog({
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
      className={[
        surfaceSlotClass("dialogSurface"),
        "mio-pop-in",
        inline ? `relative ${Z_CLASS.content}` : "",
        "my-auto flex max-h-[var(--mio-dialog-max-h)] w-full min-w-[var(--mio-dialog-min-w)] shrink-0 flex-col overflow-hidden overscroll-contain rounded-[var(--mio-radius-xl)] text-[var(--mio-text)]",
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
      }}
      className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal} flex flex-col items-center overflow-y-auto overscroll-contain`}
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
