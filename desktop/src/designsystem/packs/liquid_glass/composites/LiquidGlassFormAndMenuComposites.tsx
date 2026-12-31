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
import { LiquidGlassIconButton } from "../controls/LiquidGlassActionControls";
import { LiquidGlassTactileSwitch } from "../controls/LiquidGlassSelectionControls";
import { LIQUID_GLASS_ICON_PACK } from "../icons";

const LgCloseIcon = LIQUID_GLASS_ICON_PACK.Close;
const LgChevronLeftIcon = LIQUID_GLASS_ICON_PACK.ChevronLeft;

const LG_DOT_TONE_CLS: Record<StatusDotTone, string> = {
  success: "bg-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger)]",
  accent: "bg-[var(--mio-accent)]",
  warning: "bg-[var(--mio-flow-wait)]",
  muted: "bg-[var(--mio-outline)]",
};

/** 液态玻璃原生表单字段标签容器。 */
export function LiquidGlassFieldLabel({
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
      <div className="flex flex-col gap-mio-sm text-mio-sm font-medium text-[var(--mio-text)]/85">
        <span id={labelId}>{label}</span>
        {children}
        {footer}
      </div>
    );
  }

  if (htmlFor) {
    return (
      <div className="flex flex-col gap-mio-sm text-mio-sm font-medium text-[var(--mio-text)]/85">
        <label htmlFor={htmlFor}>{label}</label>
        {children}
        {footer}
      </div>
    );
  }

  return (
    <label className="flex flex-col gap-mio-sm text-mio-sm font-medium text-[var(--mio-text)]/85">
      <span>{label}</span>
      {children}
      {footer}
    </label>
  );
}

/** 液态玻璃原生横向设置行（配合 `single_hairline_inset` 的 0.5px 缩进分隔）。 */
export function LiquidGlassSettingRow({
  label,
  description,
  badge,
  children,
  className = "",
}: SettingRowProps) {
  return (
    <div
      className={`mio-setting-row flex flex-wrap items-center justify-between gap-x-mio-lg gap-y-mio-md border-b-mio-hairline border-[var(--mio-lg-sep)] py-mio-base first:pt-mio-2xs last:border-b-0 last:pb-mio-2xs ${className}`.trim()}
    >
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-mio-md">
          <span className="text-mio-base font-medium text-[var(--mio-text)]">{label}</span>
          {badge}
        </div>
        {description && (
          <div className="mt-mio-2xs text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <div className="flex min-w-0 max-w-full shrink-0 items-center justify-end">{children}</div>
    </div>
  );
}

/** 液态玻璃原生开关行（直连自有 `LiquidGlassTactileSwitch`，严格遵循 `.mio-switch-row` 层级契约）。 */
export function LiquidGlassSwitchRow({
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
        <div className="text-mio-base font-medium text-[var(--mio-text)]">{label}</div>
        {description && (
          <div className="mt-mio-2xs text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <div className="shrink-0" onClick={(e) => e.stopPropagation()}>
        <LiquidGlassTactileSwitch
          checked={checked}
          onChange={onChange}
          label={label}
          disabled={disabled}
        />
      </div>
    </div>
  );
}

/** 液态玻璃原生页内状态提示横幅（清透超椭圆条 + 圆形光学关闭按钮）。 */
export function LiquidGlassStatusBanner({
  error,
  notice,
  noticeTone = "info",
  onDismiss,
}: StatusBannerProps) {
  if (!error && !notice) return null;
  const status = error ? "error" : noticeTone === "success" ? "success" : "info";
  const toneCls =
    status === "error"
      ? "border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
      : status === "success"
        ? "border-mio-hairline border-[var(--mio-success)]/35 bg-[var(--mio-success)]/12 text-[var(--mio-success)]"
        : "border-mio-hairline border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]";

  return (
    <div
      role="status"
      aria-live="polite"
      data-status={status}
      className={`flex items-start justify-between gap-mio-compact rounded-mio-md px-mio-base py-mio-md text-mio-sm ${toneCls}`}
    >
      <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      {onDismiss && (
        <LiquidGlassIconButton
          label="关闭提示"
          size="sm"
          shape="circle"
          onClick={onDismiss}
          className="-mr-1 -mt-0.5 h-7 w-7 text-current opacity-75 hover:opacity-100"
        >
          <LgCloseIcon className="h-mio-icon-xs w-mio-icon-xs" />
        </LiquidGlassIconButton>
      )}
    </div>
  );
}

/** 液态玻璃原生状态指示圆点。 */
export function LiquidGlassStatusDot({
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
      className={`inline-block shrink-0 rounded-mio-pill ${dim} ${LG_DOT_TONE_CLS[tone]} ${
        pulse ? "animate-pulse" : ""
      } ${className}`.trim()}
    />
  );
}

/** 液态玻璃原生菜单与浮层分组段头。 */
export function LiquidGlassOptionSectionHeader({
  icon,
  label,
  first = false,
  className = "",
}: OptionSectionHeaderProps) {
  return (
    <div
      className={`flex items-center gap-mio-md px-mio-base pb-mio-xs ${
        first ? "pt-mio-sm" : "pt-mio-base"
      } text-mio-xs font-semibold tracking-wide text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon && <span className="inline-flex shrink-0 items-center justify-center">{icon}</span>}
      <span className="truncate">{label}</span>
    </div>
  );
}

/** 液态玻璃原生弹出菜单 0.5px 发丝缩进分隔线。 */
export function LiquidGlassMenuDivider({ className = "" }: MenuDividerProps) {
  return (
    <div
      style={{ height: "var(--mio-border-hairline)" }}
      className={`mx-mio-base my-mio-xs bg-[var(--mio-lg-sep)] ${className}`.trim()}
    />
  );
}

/** 液态玻璃原生浮层二级子页返回顶栏（直用 `NativeButton` + 1.6px 光学细线箭头）。 */
export function LiquidGlassMenuSubHeader({ title, onBack, className = "" }: MenuSubHeaderProps) {
  return (
    <NativeButton
      onClick={onBack}
      className={`mio-option-row mb-mio-2xs rounded-mio-sm px-mio-md py-mio-sm text-mio-sm font-semibold text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      <LgChevronLeftIcon className="h-mio-icon-sm w-mio-icon-sm shrink-0" />
      <span className="truncate">{title}</span>
    </NativeButton>
  );
}
