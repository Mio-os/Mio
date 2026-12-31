import type { StatusDotProps, StatusDotTone } from "../../../components/Badge";
import { NativeButton } from "../../../components/buttonBase";
import type {
  FieldLabelProps,
  SettingRowProps,
  StatusBannerProps,
  SwitchRowProps,
} from "../../../components/FormComposites";
import type {
  MenuDividerProps,
  MenuSubHeaderProps,
  OptionSectionHeaderProps,
} from "../../../components/OptionRow";
import { FluidIconButton } from "../controls/FluidActionControls";
import { FluidTactileSwitch } from "../controls/FluidSelectionControls";
import { FLUID_ICON_PACK } from "../icons";

const FluidCloseIcon = FLUID_ICON_PACK.Close;
const FluidChevronLeftIcon = FLUID_ICON_PACK.ChevronLeft;

const FLUID_DOT_TONE_CLS: Record<StatusDotTone, string> = {
  success: "bg-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger)]",
  accent: "bg-[var(--mio-accent)]",
  warning: "bg-[var(--mio-flow-wait)]",
  muted: "bg-[var(--mio-outline)]",
};

/** Mio 流体画框原生表单字段标签容器。 */
export function FluidFieldLabel({
  label,
  htmlFor,
  labelId,
  hint,
  error,
  children,
}: FieldLabelProps) {
  const footer = error ? (
    <span className="font-normal text-mio-xs text-[var(--mio-danger)]">{error}</span>
  ) : hint ? (
    <span className="font-normal text-mio-xs text-[var(--mio-text-muted)]">{hint}</span>
  ) : null;

  if (labelId) {
    return (
      <div className="flex flex-col gap-1.5 text-mio-sm font-medium text-[var(--mio-text)]/80">
        <span id={labelId}>{label}</span>
        {children}
        {footer}
      </div>
    );
  }

  if (htmlFor) {
    return (
      <div className="flex flex-col gap-1.5 text-mio-sm font-medium text-[var(--mio-text)]/80">
        <label htmlFor={htmlFor}>{label}</label>
        {children}
        {footer}
      </div>
    );
  }

  return (
    <label className="flex flex-col gap-1.5 text-mio-sm font-medium text-[var(--mio-text)]/80">
      <span>{label}</span>
      {children}
      {footer}
    </label>
  );
}

/** Mio 流体画框原生横向设置行（保留 `.mio-setting-row` 与底部发丝分隔线）。 */
export function FluidSettingRow({
  label,
  description,
  badge,
  children,
  className = "",
}: SettingRowProps) {
  return (
    <div
      className={`mio-setting-row flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-b-mio-hairline border-[var(--mio-hairline)] py-3 first:pt-0.5 last:border-b-0 last:pb-0.5 ${className}`.trim()}
    >
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2">
          <span className="text-[length:var(--mio-text-base)] font-medium text-[var(--mio-text)]">
            {label}
          </span>
          {badge}
        </div>
        {description && (
          <div className="mt-0.5 text-[length:var(--mio-text-xs)] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <div className="flex min-w-0 max-w-full shrink-0 items-center justify-end">{children}</div>
    </div>
  );
}

/** Mio 流体画框原生开关行（保留 `.mio-switch-row` 零外层 `py-1.5`/`gap-4` 级联契约，直连 `FluidTactileSwitch`）。 */
export function FluidSwitchRow({
  label,
  description,
  checked,
  onChange,
  disabled = false,
  className = "",
}: SwitchRowProps) {
  return (
    <div
      onClick={disabled ? undefined : () => onChange(!checked)}
      className={[
        "mio-switch-row flex items-center justify-between",
        disabled ? "" : "cursor-pointer",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
    >
      <div className="min-w-0">
        <div className="text-[length:var(--mio-text-base)] font-medium text-[var(--mio-text)]">
          {label}
        </div>
        {description && (
          <div className="mt-0.5 text-[length:var(--mio-text-xs)] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <div className="shrink-0" onClick={(e) => e.stopPropagation()}>
        <FluidTactileSwitch
          checked={checked}
          onChange={onChange}
          label={label}
          disabled={disabled}
        />
      </div>
    </div>
  );
}

/** Mio 流体画框原生页内状态提示横幅（透亮柔光语义底色 + 自有关闭图标按钮）。 */
export function FluidStatusBanner({
  error,
  notice,
  noticeTone = "info",
  onDismiss,
}: StatusBannerProps) {
  if (!error && !notice) return null;
  const status = error ? "error" : noticeTone === "success" ? "success" : "info";
  const toneCls =
    status === "error"
      ? "border-mio-hairline border-[var(--mio-danger)]/28 bg-[var(--mio-danger-soft)]/85 text-[var(--mio-danger)]"
      : status === "success"
        ? "border-mio-hairline border-[var(--mio-success)]/30 bg-[var(--mio-success)]/12 text-[var(--mio-success)]"
        : "border-mio-hairline border-[var(--mio-accent)]/25 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]";

  return (
    <div
      role="status"
      aria-live="polite"
      data-status={status}
      className={`flex items-start justify-between gap-2.5 rounded-[var(--mio-radius-sm)] px-3.5 py-2 text-[length:var(--mio-text-sm)] ${toneCls}`}
    >
      <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      {onDismiss && (
        <FluidIconButton
          label="关闭提示"
          size="sm"
          shape="circle"
          onClick={onDismiss}
          className="-mr-1 -mt-0.5 h-7 w-7 text-current opacity-75 hover:opacity-100"
        >
          <FluidCloseIcon className="h-3.5 w-3.5" />
        </FluidIconButton>
      )}
    </div>
  );
}

/** Mio 流体画框原生状态指示圆点。 */
export function FluidStatusDot({
  tone = "muted",
  size = "sm",
  pulse = false,
  label,
  className = "",
}: StatusDotProps) {
  const dim = size === "md" ? "h-2.5 w-2.5" : "h-1.5 w-1.5";
  return (
    <span
      aria-label={label}
      aria-hidden={label ? undefined : true}
      className={`inline-block shrink-0 rounded-mio-pill ${dim} ${FLUID_DOT_TONE_CLS[tone]} ${
        pulse ? "animate-pulse" : ""
      } ${className}`.trim()}
    />
  );
}

/** Mio 流体画框原生菜单分组段头。 */
export function FluidOptionSectionHeader({
  icon,
  label,
  first = false,
  className = "",
}: OptionSectionHeaderProps) {
  return (
    <div
      className={`flex items-center gap-2 px-3 pb-1 ${
        first ? "pt-1.5" : "pt-3"
      } text-mio-xs font-semibold tracking-wide text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon && <span className="inline-flex shrink-0 items-center justify-center">{icon}</span>}
      <span className="truncate">{label}</span>
    </div>
  );
}

/** Mio 流体画框原生弹出菜单极细分隔线。 */
export function FluidMenuDivider({ className = "" }: MenuDividerProps) {
  return <div className={`my-1 h-px bg-[var(--mio-hairline)] ${className}`.trim()} />;
}

/** Mio 流体画框原生浮层二级子页返回顶栏（直用 `NativeButton` + 流体左箭头）。 */
export function FluidMenuSubHeader({ title, onBack, className = "" }: MenuSubHeaderProps) {
  return (
    <NativeButton
      onClick={onBack}
      className={`mio-option-row mb-0.5 px-2 py-1.5 text-mio-sm font-semibold text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      <FluidChevronLeftIcon className="h-4 w-4 shrink-0" />
      <span className="truncate">{title}</span>
    </NativeButton>
  );
}
