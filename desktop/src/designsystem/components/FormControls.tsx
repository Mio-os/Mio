import type { ComponentPropsWithRef, ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { TactileSwitch } from "./TactileSwitch";

export {
  Select,
  type SelectChangeEvent,
  type SelectOption,
  type SelectProps,
  type SelectVariant,
} from "./Select";

const HAS_PAD_X_CLS_RE = /(?:^|\s)(?:p|px)-[^\s]+/;
const HAS_PAD_Y_CLS_RE = /(?:^|\s)(?:p|py)-[^\s]+/;
const HAS_RESIZE_CLS_RE = /(?:^|\s)resize(?:-[^\s]+)?(?:\s|$)/;
const HAS_TEXT_SIZE_CLS_RE =
  /(?:^|\s)text-(?:mio-(?:2xs|xs|sm|base|md|lg|xl|2xl)|xs|sm|base|lg|xl|2xl|\[length:)/;

function buildFieldBaseClass(className: string): string {
  return [
    "mio-field leading-[1.45]",
    HAS_PAD_X_CLS_RE.test(className) ? "" : "px-3",
    HAS_PAD_Y_CLS_RE.test(className) ? "" : "py-mio-sm",
    HAS_TEXT_SIZE_CLS_RE.test(className) ? "" : "text-mio-base",
  ]
    .filter(Boolean)
    .join(" ");
}

/** 标准表单字段标签容器（清晰字阶与行距，杜绝表单糊成一片；多控件并排行传入 `htmlFor`，控件组/SegmentedPill 传入 `labelId` 以避免 `<label>` 嵌套多个可标记控件）。 */
export function FieldLabel({
  label,
  htmlFor,
  labelId,
  hint,
  error,
  children,
}: {
  label: string;
  htmlFor?: string;
  labelId?: string;
  hint?: string;
  error?: string | null;
  children: ReactNode;
}) {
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

/** 全站唯一标准单行输入框（内凹低噪底色 + 聚焦主题光环）。 */
export function TextInput({
  mono = false,
  invalid = false,
  className = "",
  ...rest
}: ComponentPropsWithRef<"input"> & { mono?: boolean; invalid?: boolean }) {
  return (
    <input
      className={`${buildFieldBaseClass(className)} ${mono ? "font-mono" : ""} ${invalid ? "border-[var(--mio-danger)]" : ""} ${className}`.trim()}
      {...rest}
    />
  );
}

/** 全站唯一标准多行文本域。 */
export function TextArea({
  mono = false,
  className = "",
  ...rest
}: ComponentPropsWithRef<"textarea"> & { mono?: boolean }) {
  const resizeCls = HAS_RESIZE_CLS_RE.test(className) ? "" : "resize-y";
  return (
    <textarea
      className={`${buildFieldBaseClass(className)} ${resizeCls} ${mono ? "font-mono" : ""} ${className}`.trim()}
      {...rest}
    />
  );
}

export interface SettingRowProps {
  label: string;
  description?: string;
  badge?: ReactNode;
  children: ReactNode;
  className?: string;
}

/** 横向设置行（macOS / Linear 风格：左文案 + 右紧凑控件，卡片内自动细线分隔）。 */
export function SettingRow({
  label,
  description,
  badge,
  children,
  className = "",
}: SettingRowProps) {
  return (
    <div
      className={`mio-setting-row flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-b border-[var(--mio-hairline)] py-3 first:pt-0.5 last:border-b-0 last:pb-0.5 ${className}`.trim()}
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

export interface NumberFieldProps
  extends Omit<ComponentPropsWithRef<"input">, "type" | "className"> {
  suffix?: string;
  widthClass?: string;
  className?: string;
}

/** 紧凑带单位数字框（隐藏浏览器原生粗陋箭头，右侧柔和单位后缀）。 */
export function NumberField({
  suffix,
  widthClass = "w-[96px]",
  className = "",
  ...rest
}: NumberFieldProps) {
  return (
    <span className={`mio-number-field ${widthClass} ${className}`.trim()}>
      <input
        type="number"
        className="mio-number-no-spin w-full min-w-0 border-0 bg-transparent text-right font-mono text-mio-base font-medium text-[var(--mio-text)] outline-none disabled:cursor-default disabled:opacity-55"
        {...rest}
      />
      {suffix && (
        <span className="shrink-0 select-none font-mono text-mio-xs text-[var(--mio-text-muted)]">
          {suffix}
        </span>
      )}
    </span>
  );
}

export interface SliderProps {
  value: number;
  min: number;
  max: number;
  step?: number;
  label?: string;
  disabled?: boolean;
  onChange: (value: number) => void;
  className?: string;
}

/** 全站唯一标准滑条（统一主题强调色与键盘可访问性）。 */
export function Slider({
  value,
  min,
  max,
  step = 1,
  label,
  disabled = false,
  onChange,
  className = "w-52 max-w-full",
}: SliderProps) {
  return (
    <input
      type="range"
      aria-label={label}
      min={min}
      max={max}
      step={step}
      value={value}
      disabled={disabled}
      onChange={(e) => onChange(Number(e.target.value))}
      className={`mio-slider cursor-pointer accent-[var(--mio-accent)] disabled:cursor-default disabled:opacity-45 ${className}`.trim()}
    />
  );
}

export interface CheckboxProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label?: string;
  disabled?: boolean;
  className?: string;
  stopPropagation?: boolean;
}

/** 全站唯一标准复选框（统一主题强调色、尺寸与焦点表现）。 */
export function Checkbox({
  checked,
  onChange,
  label,
  disabled = false,
  className = "",
  stopPropagation = false,
}: CheckboxProps) {
  return (
    <input
      type="checkbox"
      aria-label={label}
      checked={checked}
      disabled={disabled}
      onClick={stopPropagation ? (e) => e.stopPropagation() : undefined}
      onChange={(e) => onChange(e.target.checked)}
      className={`h-3.5 w-3.5 shrink-0 cursor-pointer rounded-mio-xs accent-[var(--mio-accent)] disabled:cursor-default disabled:opacity-45 ${className}`.trim()}
    />
  );
}

const HAS_SWITCH_PAD_Y_CLS_RE = /(?:^|\s)(?:p|py|pt|pb)-[^\s]+/;
const HAS_SWITCH_GAP_CLS_RE = /(?:^|\s)gap(?:-[xy])?-[^\s]+/;

/** 标准开关行（对齐安卓 `PlainToggleRow`，统一左右对齐与副说明文案）。 */
export function SwitchRow({
  label,
  description,
  checked,
  onChange,
  disabled = false,
  className = "",
}: {
  label: string;
  description?: string;
  checked: boolean;
  onChange: (next: boolean) => void;
  disabled?: boolean;
  className?: string;
}) {
  const padYCls = HAS_SWITCH_PAD_Y_CLS_RE.test(className) ? "" : "py-1.5";
  const gapCls = HAS_SWITCH_GAP_CLS_RE.test(className) ? "" : "gap-4";
  return (
    <div
      onClick={disabled ? undefined : () => onChange(!checked)}
      className={`flex items-center justify-between ${gapCls} ${padYCls} ${disabled ? "" : "cursor-pointer"} ${className}`.replace(/\s+/g, " ").trim()}
    >
      <div className="min-w-0">
        <div className="text-[length:var(--mio-text-base)] font-medium text-[var(--mio-text)]">{label}</div>
        {description && (
          <div className="mt-0.5 text-[length:var(--mio-text-xs)] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <div className="shrink-0" onClick={(e) => e.stopPropagation()}>
        <TactileSwitch checked={checked} onChange={onChange} label={label} disabled={disabled} />
      </div>
    </div>
  );
}

export interface StatusBannerProps {
  error?: string | null;
  notice?: string | null;
  noticeTone?: "info" | "success";
  onDismiss?: () => void;
}

/** 页内状态提示横幅（错误 / 成功 / 通知三语义，带 aria-live="polite" 与可选关闭按钮）。 */
export function StatusBanner({
  error,
  notice,
  noticeTone = "info",
  onDismiss,
}: StatusBannerProps) {
  if (!error && !notice) return null;
  const status = error ? "error" : noticeTone === "success" ? "success" : "info";
  const toneCls =
    status === "error"
      ? "border border-[var(--mio-danger)]/28 bg-[var(--mio-danger-soft)]/85 text-[var(--mio-danger)]"
      : status === "success"
        ? "border border-[var(--mio-success)]/30 bg-[var(--mio-success)]/12 text-[var(--mio-success)]"
        : "border border-[var(--mio-accent)]/25 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]";
  return (
    <div
      role="status"
      aria-live="polite"
      data-status={status}
      className={`flex items-start justify-between gap-2.5 rounded-[var(--mio-radius-sm)] px-3.5 py-2 text-[length:var(--mio-text-sm)] ${toneCls}`}
    >
      <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      {onDismiss && (
        <button
          type="button"
          aria-label="关闭提示"
          title="关闭提示"
          onClick={onDismiss}
          className="mio-icon-btn mio-tactile -mr-1 -mt-0.5 inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full text-current opacity-75 hover:opacity-100"
        >
          <AppIcons.Close className="h-3.5 w-3.5" />
        </button>
      )}
    </div>
  );
}
