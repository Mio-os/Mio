import type { StatusDotProps, StatusDotTone } from "../../../../components/Badge";
import { NativeButton } from "../../../../components/buttonBase";
import type {
  FieldLabelProps,
  SettingRowProps,
  StatusBannerProps,
  SwitchRowProps,
} from "../../../../components/FormComposites";
import type {
  MenuDividerProps,
  MenuSubHeaderProps,
  OptionSectionHeaderProps,
} from "../../../../components/OptionRow";
import { EinkIconButton } from "../controls/EinkActionControls";
import { EinkTactileSwitch } from "../controls/EinkSelectionControls";
import { EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

const EinkCloseIcon = EINK_ICON_PACK.Close;
const EinkChevronLeftIcon = EINK_ICON_PACK.ChevronLeft;

const EINK_DOT_TONE_CLS: Record<StatusDotTone, string> = {
  success: "bg-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger)]",
  accent: "bg-[var(--mio-accent)]",
  warning: "bg-[var(--mio-flow-wait)]",
  muted: "bg-[var(--mio-outline)]",
};

/** 电子墨水屏原生表单字段标签容器。 */
export function EinkFieldLabel({
  label,
  htmlFor,
  labelId,
  hint,
  error,
  children,
}: FieldLabelProps) {
  const footer = error ? (
    <span className="font-medium text-mio-xs text-[var(--mio-danger)]">{error}</span>
  ) : hint ? (
    <span className="font-normal text-mio-xs text-[var(--mio-text-muted)]">{hint}</span>
  ) : null;

  if (labelId) {
    return (
      <div className="flex flex-col gap-1.5 text-mio-sm font-medium text-[var(--mio-text)]">
        <span id={labelId}>{label}</span>
        {children}
        {footer}
      </div>
    );
  }

  if (htmlFor) {
    return (
      <div className="flex flex-col gap-1.5 text-mio-sm font-medium text-[var(--mio-text)]">
        <label htmlFor={htmlFor}>{label}</label>
        {children}
        {footer}
      </div>
    );
  }

  return (
    <label className="flex flex-col gap-1.5 text-mio-sm font-medium text-[var(--mio-text)]">
      <span>{label}</span>
      {children}
      {footer}
    </label>
  );
}

/** 电子墨水屏原生横向设置行（保留 `.mio-setting-row` 与 1px 墨线分隔）。 */
export function EinkSettingRow({
  label,
  description,
  badge,
  children,
  className = "",
}: SettingRowProps) {
  return (
    <div
      className={`mio-setting-row flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-b-mio-hairline border-[var(--mio-border)] py-3 first:pt-0.5 last:border-b-0 last:pb-0.5 ${className}`.trim()}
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

/** 电子墨水屏原生开关行（保留 `.mio-switch-row`，直连 `EinkTactileSwitch`）。 */
export function EinkSwitchRow({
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
        <EinkTactileSwitch
          checked={checked}
          onChange={onChange}
          label={label}
          disabled={disabled}
        />
      </div>
    </div>
  );
}

/** 电子墨水屏原生页内状态提示横幅：1px 墨线纯灰阶纸条，0 阴影。 */
export function EinkStatusBanner({
  error,
  notice,
  noticeTone = "info",
  onDismiss,
}: StatusBannerProps) {
  if (!error && !notice) return null;
  const status = error ? "error" : noticeTone === "success" ? "success" : "info";

  return (
    <div
      role="status"
      aria-live="polite"
      data-status={status}
      style={{
        ...EINK_HAIRLINE_BOX_STYLE,
        borderWidth: status === "error" ? "2px" : "1px",
        backgroundColor:
          status === "error" ? "var(--mio-danger-soft)" : "var(--mio-pack-eink-surface)",
      }}
      className="flex items-start justify-between gap-2.5 rounded-mio-xs px-3.5 py-2 text-[length:var(--mio-text-sm)] text-[var(--mio-text)]"
    >
      <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      {onDismiss && (
        <EinkIconButton
          label="关闭提示"
          size="sm"
          onClick={onDismiss}
          className="-mr-1 -mt-0.5 h-7 w-7 text-current"
        >
          <EinkCloseIcon className="h-3.5 w-3.5" />
        </EinkIconButton>
      )}
    </div>
  );
}

/** 电子墨水屏原生状态指示点（静态零脉冲）。 */
export function EinkStatusDot({
  tone = "muted",
  size = "sm",
  pulse: _pulse = false,
  label,
  className = "",
}: StatusDotProps) {
  const dim = size === "md" ? "h-2.5 w-2.5" : "h-1.5 w-1.5";
  return (
    <span
      aria-label={label}
      aria-hidden={label ? undefined : true}
      className={`inline-block shrink-0 rounded-mio-pill ${dim} ${EINK_DOT_TONE_CLS[tone]} ${className}`.trim()}
    />
  );
}

/** 电子墨水屏原生菜单分组段头。 */
export function EinkOptionSectionHeader({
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

/** 电子墨水屏原生弹出菜单 1px 墨线分隔线。 */
export function EinkMenuDivider({ className = "" }: MenuDividerProps) {
  return (
    <div
      style={{ backgroundColor: "var(--mio-pack-eink-border)" }}
      className={`my-1 h-px ${className}`.trim()}
    />
  );
}

/** 电子墨水屏原生浮层二级子页返回顶栏。 */
export function EinkMenuSubHeader({ title, onBack, className = "" }: MenuSubHeaderProps) {
  return (
    <NativeButton
      onClick={onBack}
      style={{
        borderBottomWidth: "1px",
        borderBottomStyle: "solid",
        borderBottomColor: "var(--mio-pack-eink-border)",
        transition: "none",
      }}
      className={`mio-option-row mb-0.5 px-2 py-1.5 text-mio-sm font-semibold text-[var(--mio-text)] ${className}`.trim()}
    >
      <EinkChevronLeftIcon className="h-4 w-4 shrink-0" />
      <span className="truncate">{title}</span>
    </NativeButton>
  );
}
