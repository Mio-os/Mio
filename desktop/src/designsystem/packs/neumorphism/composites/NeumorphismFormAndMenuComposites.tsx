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
import { NeumorphismIconButton } from "../controls/NeumorphismActionControls";
import { NEUMORPHISM_ICON_PACK } from "../icons";
import { NeumorphismTactileSwitch } from "../NeumorphismControls";

const NeuCloseIcon = NEUMORPHISM_ICON_PACK.Close;
const NeuChevronLeftIcon = NEUMORPHISM_ICON_PACK.ChevronLeft;

const NEU_DOT_TONE_CLS: Record<StatusDotTone, string> = {
  success: "bg-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger)]",
  accent: "bg-[var(--mio-accent)]",
  warning: "bg-[var(--mio-flow-wait)]",
  muted: "bg-[var(--mio-outline)]",
};

/** 纯新拟态原生表单字段标签容器。 */
export function NeumorphismFieldLabel({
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

/** 纯新拟态原生横向设置行（蚀刻底线分隔 + 紧凑主从层级）。 */
export function NeumorphismSettingRow({
  label,
  description,
  badge,
  children,
  className = "",
}: SettingRowProps) {
  return (
    <div
      className={`mio-setting-row flex flex-wrap items-center justify-between gap-x-mio-lg gap-y-mio-md border-b-mio-hairline border-[var(--mio-hairline)] py-mio-base first:pt-mio-2xs last:border-b-0 last:pb-mio-2xs ${className}`.trim()}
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

/** 纯新拟态原生开关行（直连 `NeumorphismTactileSwitch` 物理指示灯开关，保留 `mio-switch-row` 级联）。 */
export function NeumorphismSwitchRow({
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
        <NeumorphismTactileSwitch
          checked={checked}
          onChange={onChange}
          label={label}
          disabled={disabled}
        />
      </div>
    </div>
  );
}

/** 纯新拟态原生页内状态提示横幅（凹陷母板槽 + 状态指示点 + 圆形关闭键）。 */
export function NeumorphismStatusBanner({
  error,
  notice,
  noticeTone = "info",
  onDismiss,
}: StatusBannerProps) {
  if (!error && !notice) return null;
  const status = error ? "error" : noticeTone === "success" ? "success" : "info";
  const toneCls =
    status === "error"
      ? "border-mio-hairline border-[var(--mio-danger)]/40 text-[var(--mio-danger)]"
      : status === "success"
        ? "border-mio-hairline border-[var(--mio-success)]/40 text-[var(--mio-success)]"
        : "border-mio-hairline border-[var(--mio-accent)]/35 text-[var(--mio-text)]";
  const dotCls =
    status === "error"
      ? "bg-[var(--mio-danger)]"
      : status === "success"
        ? "bg-[var(--mio-success)]"
        : "bg-[var(--mio-accent)]";

  return (
    <div
      role="status"
      aria-live="polite"
      data-status={status}
      style={{ boxShadow: "var(--mio-neu-shadow-inset-sm)" }}
      className={`flex items-start justify-between gap-mio-compact rounded-mio-md bg-[var(--mio-neu-base)] px-mio-base py-mio-md text-mio-sm ${toneCls}`}
    >
      <span className="flex min-w-0 flex-1 items-start gap-mio-sm">
        <span
          aria-hidden="true"
          className={`mt-1.5 inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill ${dotCls}`}
        />
        <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      </span>
      {onDismiss && (
        <NeumorphismIconButton
          label="关闭提示"
          size="sm"
          shape="circle"
          onClick={onDismiss}
          className="-mr-1 -mt-0.5 h-7 w-7 text-current opacity-75 hover:opacity-100"
        >
          <NeuCloseIcon className="h-mio-icon-xs w-mio-icon-xs" />
        </NeumorphismIconButton>
      )}
    </div>
  );
}

/** 纯新拟态原生状态指示圆点（物理 LED 灯珠样式）。 */
export function NeumorphismStatusDot({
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
      className={`inline-block shrink-0 rounded-mio-pill ${dim} ${NEU_DOT_TONE_CLS[tone]} ${
        pulse ? "animate-pulse" : ""
      } ${className}`.trim()}
    />
  );
}

/** 纯新拟态原生菜单与浮层分组段头。 */
export function NeumorphismOptionSectionHeader({
  icon,
  label,
  first = false,
  className = "",
}: OptionSectionHeaderProps) {
  return (
    <div
      className={`flex items-center gap-mio-sm px-mio-base pb-mio-xs ${
        first ? "pt-mio-sm" : "pt-mio-base"
      } text-mio-xs font-semibold tracking-wide text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon ? (
        <span className="inline-flex shrink-0 items-center justify-center text-[var(--mio-accent)]">
          {icon}
        </span>
      ) : (
        <span
          aria-hidden="true"
          className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
        />
      )}
      <span className="truncate">{label}</span>
    </div>
  );
}

/** 纯新拟态原生弹出菜单 2px 物理蚀刻双线分隔（上暗凹槽 + 下亮反光）。 */
export function NeumorphismMenuDivider({ className = "" }: MenuDividerProps) {
  return (
    <div aria-hidden="true" className={`my-mio-xs flex flex-col ${className}`.trim()}>
      <span className="block h-px w-full bg-[var(--mio-neu-etch-dark)]" />
      <span className="block h-px w-full bg-[var(--mio-neu-etch-light)]" />
    </div>
  );
}

/** 纯新拟态原生浮层二级子页返回顶栏（直用 `NativeButton` + 2.0px 浮雕左箭头）。 */
export function NeumorphismMenuSubHeader({ title, onBack, className = "" }: MenuSubHeaderProps) {
  return (
    <NativeButton
      onClick={onBack}
      className={`mio-option-row mb-mio-2xs rounded-mio-sm px-mio-md py-mio-sm text-mio-sm font-semibold text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      <NeuChevronLeftIcon className="h-mio-icon-sm w-mio-icon-sm shrink-0" />
      <span className="truncate">{title}</span>
    </NativeButton>
  );
}
