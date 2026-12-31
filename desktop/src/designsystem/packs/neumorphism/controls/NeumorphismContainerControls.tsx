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
import { NEUMORPHISM_ICON_PACK } from "../icons";

const NeuCheckIcon = NEUMORPHISM_ICON_PACK.Copied;

const NEU_GROUP_PAD: Record<NonNullable<CardGroupProps["padding"]>, string> = {
  none: "",
  sm: "p-mio-base",
  md: "px-mio-lg py-mio-base",
  list: "p-mio-md",
};

/**
 * 纯新拟态原生分组卡片容器：
 * - 整壳双影外凸压模卡片（或 `inset` 凹槽），`divided` 消费物理蚀刻双线分隔（`single_etched`）；
 * - 分组标题左侧配 5px 物理指示点，强化母板模块秩序感。
 */
export function NeumorphismCardGroup({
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
    <section className={`mio-group-shell flex min-w-0 flex-col gap-mio-md ${className}`.trim()}>
      {(title || titleAction) && (
        <div className="flex flex-wrap items-center justify-between gap-x-mio-md gap-y-mio-sm px-mio-sm pt-mio-2xs">
          {title ? (
            <h3 className="m-0 flex min-w-0 items-center gap-mio-sm text-mio-base font-semibold tracking-tight text-[var(--mio-text)]">
              <span
                aria-hidden="true"
                className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
              />
              <span className="truncate">{title}</span>
            </h3>
          ) : (
            <span />
          )}
          {titleAction && (
            <div className="flex max-w-full flex-wrap items-center gap-mio-sm">{titleAction}</div>
          )}
        </div>
      )}
      <Surface
        slot={variant === "inset" ? "controlInset" : "card"}
        radius={radius}
        className={`${NEU_GROUP_PAD[padding]} ${divideClass} ${bodyClassName}`.trim()}
      >
        {children}
      </Surface>
    </section>
  );
}

/** 纯新拟态原生实体卡片（常规态双影外凸、选中态反转凹陷压入母板 `cardSelected`）。 */
export function NeumorphismEntityCard({
  children,
  interactive = false,
  active = false,
  padding = "md",
  className = "",
  style,
  ...rest
}: EntityCardProps) {
  const padClass =
    padding === "none" ? "" : padding === "sm" ? "p-mio-base" : "px-mio-lg py-mio-base";

  return (
    <div
      style={style}
      className={`${surfaceSlotClass(active ? "cardSelected" : "card")} rounded-mio-lg transition-[box-shadow,border-color,opacity] duration-mio-fast ${padClass} ${
        interactive ? "mio-pressable cursor-pointer" : ""
      } ${className}`.trim()}
      {...rest}
    >
      {children}
    </div>
  );
}

/** 纯新拟态原生列表行（独立态外凸/选中内凹压模 + 物理 5px 指示灯，完整保留 `data-list-row` / `data-selected`）。 */
export function NeumorphismListRow({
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
        ? `${surfaceSlotClass("controlInset")} rounded-mio-md px-mio-base py-mio-md`
        : `${surfaceSlotClass("controlRaised")} rounded-mio-md px-mio-base py-mio-md`
      : active
        ? `${surfaceSlotClass("controlInset")} rounded-mio-md px-mio-compact py-mio-md`
        : "rounded-mio-md px-mio-compact py-mio-md";

  const interactiveCls = clickable ? "mio-pressable cursor-pointer" : "";
  const dimCls = dimmed ? "opacity-55" : "";

  const mainContent = (
    <div className="flex min-w-0 flex-1 items-center gap-mio-compact">
      {leading && <div className="shrink-0">{leading}</div>}
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-mio-sm">
          {active && (
            <span
              aria-hidden="true"
              className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
            />
          )}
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
          <div className="mt-mio-2xs truncate text-mio-xs text-[var(--mio-text-muted)]">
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
        className={`flex w-full items-center justify-between gap-mio-base text-left transition-[box-shadow,background-color] duration-mio-fast ${surfaceCls} ${interactiveCls} ${dimCls} ${className}`.trim()}
      >
        {mainContent}
        {trailing && <div className="flex shrink-0 items-center gap-mio-sm">{trailing}</div>}
      </NativeButton>
    );
  }

  if (clickable && stopTrailingPropagation) {
    return (
      <div
        data-list-row="true"
        data-selected={active ? "true" : "false"}
        className={`mio-pressable flex w-full items-center justify-between gap-mio-base text-left transition-[box-shadow,background-color] duration-mio-fast ${surfaceCls} ${dimCls} ${className}`.trim()}
      >
        <NativeButton
          onClick={onClick}
          className="flex min-w-0 flex-1 cursor-pointer items-center gap-mio-compact text-left"
        >
          {mainContent}
        </NativeButton>
        {trailing && (
          <div
            data-list-trailing="true"
            className="flex shrink-0 items-center gap-mio-sm"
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
      className={`flex w-full items-center justify-between gap-mio-base text-left ${surfaceCls} ${dimCls} ${className}`.trim()}
    >
      {mainContent}
      {trailing && <div className="flex shrink-0 items-center gap-mio-sm">{trailing}</div>}
    </div>
  );
}

/** 纯新拟态原生菜单与选项行（直用 `NativeButton` + 2.0px 浮雕对勾矢量，零高亮底色框）。 */
export function NeumorphismOptionRow({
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
  const indentCls = indented ? "pl-9 pr-mio-base" : "px-mio-base";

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
      className={`mio-option-row rounded-mio-sm ${indentCls} ${
        selected ? "mio-option-row-selected" : ""
      } ${active ? "mio-option-row-active" : ""} ${className}`.trim()}
    >
      <span className="flex min-w-0 flex-1 items-center gap-mio-compact">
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
            className={`block truncate text-mio-base leading-snug ${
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
              className={`block truncate text-mio-xs leading-snug text-[var(--mio-text-muted)] ${
                subtitleMono ? "font-mono" : ""
              }`.trim()}
            >
              {subtitle}
            </span>
          )}
        </span>
      </span>
      {(trailing || (selected && showSelectedCheck)) && (
        <span className="flex shrink-0 items-center gap-mio-sm">
          {trailing}
          {selected && showSelectedCheck && (
            <NeuCheckIcon
              aria-hidden="true"
              className="h-mio-icon-sm w-mio-icon-sm shrink-0 text-[var(--mio-accent)]"
            />
          )}
        </span>
      )}
    </NativeButton>
  );
}

/** 纯新拟态原生模态弹窗（哑光母板外凸浮岛 `dialogSurface` + 零毛玻璃遮罩 + LIFO Escape 栈）。 */
export function NeumorphismModalDialog({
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
        "my-auto flex max-h-[var(--mio-dialog-max-h)] w-full min-w-[var(--mio-dialog-min-w)] shrink-0 flex-col overflow-hidden overscroll-contain rounded-mio-xl text-[var(--mio-text)]",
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
