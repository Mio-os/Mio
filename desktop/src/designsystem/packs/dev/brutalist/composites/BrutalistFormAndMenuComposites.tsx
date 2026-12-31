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
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BrutalistIconButton } from "../controls/BrutalistActionControls";
import { BrutalistTactileSwitch } from "../controls/BrutalistSelectionControls";
import { BRUTALIST_ICON_PACK } from "../icons";

const BrutalistCloseIcon = BRUTALIST_ICON_PACK.Close;
const BrutalistChevronLeftIcon = BRUTALIST_ICON_PACK.ChevronLeft;

const BRUTALIST_DOT_TONE_CLS: Record<StatusDotTone, string> = {
  success: "bg-[var(--mio-success)]",
  danger: "bg-[var(--mio-danger)]",
  accent: "bg-[var(--mio-accent)]",
  warning: "bg-[var(--mio-flow-wait)]",
  muted: "bg-[var(--mio-outline)]",
};

/** 粗野主义原生表单字段标签容器。 */
export function BrutalistFieldLabel({
  label,
  htmlFor,
  labelId,
  hint,
  error,
  children,
}: FieldLabelProps) {
  const footer = error ? (
    <span className="font-bold text-mio-xs text-[var(--mio-danger)]">{error}</span>
  ) : hint ? (
    <span className="font-normal text-mio-xs text-[var(--mio-text-muted)]">{hint}</span>
  ) : null;

  if (labelId) {
    return (
      <div className="flex flex-col gap-1.5 text-mio-sm font-bold uppercase tracking-wide text-[var(--mio-text)]">
        <span id={labelId}>{label}</span>
        {children}
        {footer}
      </div>
    );
  }

  if (htmlFor) {
    return (
      <div className="flex flex-col gap-1.5 text-mio-sm font-bold uppercase tracking-wide text-[var(--mio-text)]">
        <label htmlFor={htmlFor}>{label}</label>
        {children}
        {footer}
      </div>
    );
  }

  return (
    <label className="flex flex-col gap-1.5 text-mio-sm font-bold uppercase tracking-wide text-[var(--mio-text)]">
      <span>{label}</span>
      {children}
      {footer}
    </label>
  );
}

/** 粗野主义原生横向设置行（保留 `.mio-setting-row` 与硬线分隔）。 */
export function BrutalistSettingRow({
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
          <span className="text-[length:var(--mio-text-base)] font-bold uppercase text-[var(--mio-text)]">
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

/** 粗野主义原生开关行（保留 `.mio-switch-row`，直连 `BrutalistTactileSwitch`）。 */
export function BrutalistSwitchRow({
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
        <div className="text-[length:var(--mio-text-base)] font-bold uppercase text-[var(--mio-text)]">
          {label}
        </div>
        {description && (
          <div className="mt-0.5 text-[length:var(--mio-text-xs)] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <div className="shrink-0" onClick={(e) => e.stopPropagation()}>
        <BrutalistTactileSwitch
          checked={checked}
          onChange={onChange}
          label={label}
          disabled={disabled}
        />
      </div>
    </div>
  );
}

/** 粗野主义原生页内状态提示横幅：0px 硬框高对比提示块。 */
export function BrutalistStatusBanner({
  error,
  notice,
  noticeTone = "info",
  onDismiss,
}: StatusBannerProps) {
  if (!error && !notice) return null;
  const status = error ? "error" : noticeTone === "success" ? "success" : "info";
  const toneCls =
    status === "error"
      ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
      : status === "success"
        ? "bg-[var(--mio-surface-elevated)] text-[var(--mio-text)]"
        : "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]";

  return (
    <div
      role="status"
      aria-live="polite"
      data-status={status}
      style={BRUTALIST_HARD_SHADOW_SM_STYLE}
      className={`flex items-start justify-between gap-2.5 rounded-none px-3.5 py-2 text-[length:var(--mio-text-sm)] font-bold ${toneCls}`}
    >
      <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      {onDismiss && (
        <BrutalistIconButton
          label="关闭提示"
          size="sm"
          onClick={onDismiss}
          className="-mr-1 -mt-0.5 h-7 w-7 text-current"
        >
          <BrutalistCloseIcon className="h-3.5 w-3.5" />
        </BrutalistIconButton>
      )}
    </div>
  );
}

/** 粗野主义原生状态指示方块（0px 直角指示块）。 */
export function BrutalistStatusDot({
  tone = "muted",
  size = "sm",
  pulse = false,
  label,
  className = "",
}: StatusDotProps) {
  const dim = size === "md" ? "h-2.5 w-2.5" : "h-2 w-2";
  return (
    <span
      aria-label={label}
      aria-hidden={label ? undefined : true}
      style={BRUTALIST_HARD_BORDER_STYLE}
      className={`inline-block shrink-0 rounded-none ${dim} ${BRUTALIST_DOT_TONE_CLS[tone]} ${
        pulse ? "animate-pulse" : ""
      } ${className}`.trim()}
    />
  );
}

/** 粗野主义原生菜单分组段头。 */
export function BrutalistOptionSectionHeader({
  icon,
  label,
  first = false,
  className = "",
}: OptionSectionHeaderProps) {
  return (
    <div
      className={`flex items-center gap-2 px-3 pb-1 ${
        first ? "pt-1.5" : "pt-3"
      } text-mio-xs font-extrabold uppercase tracking-widest text-[var(--mio-text-muted)] ${className}`.trim()}
    >
      {icon && <span className="inline-flex shrink-0 items-center justify-center">{icon}</span>}
      <span className="truncate">[{label}]</span>
    </div>
  );
}

/** 粗野主义原生菜单粗黑硬分隔线。 */
export function BrutalistMenuDivider({ className = "" }: MenuDividerProps) {
  return (
    <div
      style={{
        height: "var(--mio-pack-brutalist-border-w)",
        backgroundColor: "var(--mio-pack-brutalist-ink)",
      }}
      className={`my-1.5 ${className}`.trim()}
    />
  );
}

/** 粗野主义原生浮层二级子页返回顶栏。 */
export function BrutalistMenuSubHeader({ title, onBack, className = "" }: MenuSubHeaderProps) {
  return (
    <NativeButton
      onClick={onBack}
      style={{
        borderBottomWidth: "var(--mio-pack-brutalist-border-w)",
        borderBottomStyle: "solid",
        borderBottomColor: "var(--mio-pack-brutalist-ink)",
      }}
      className={`mio-option-row mb-1 rounded-none px-2 py-1.5 text-mio-sm font-extrabold uppercase text-[var(--mio-text)] ${className}`.trim()}
    >
      <BrutalistChevronLeftIcon className="h-4 w-4 shrink-0" />
      <span className="truncate">{title}</span>
    </NativeButton>
  );
}
