import type { ComponentPropsWithRef, ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { TactileSwitch } from "./TactileSwitch";

const FIELD_BASE_CLS = "mio-field px-3 py-[7px] text-[var(--mio-text-base)] leading-[1.45]";

/** 标准表单字段标签容器（清晰字阶与行距，杜绝表单糊成一片）。 */
export function FieldLabel({
  label,
  hint,
  error,
  children,
}: {
  label: string;
  hint?: string;
  error?: string | null;
  children: ReactNode;
}) {
  return (
    <label className="flex flex-col gap-1.5 text-[12px] font-medium text-[var(--mio-text)]/80">
      <span>{label}</span>
      {children}
      {error ? (
        <span className="font-normal text-[11px] text-[var(--mio-danger)]">{error}</span>
      ) : hint ? (
        <span className="font-normal text-[11px] text-[var(--mio-text-muted)]">{hint}</span>
      ) : null}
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
      className={`${FIELD_BASE_CLS} ${mono ? "font-mono" : ""} ${invalid ? "border-[var(--mio-danger)]" : ""} ${className}`.trim()}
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
  return (
    <textarea
      className={`${FIELD_BASE_CLS} resize-y ${mono ? "font-mono" : ""} ${className}`.trim()}
      {...rest}
    />
  );
}

/** 全站唯一标准下拉选择框（暗色原生选项同步底色与文字色）。 */
export function Select({
  className = "",
  children,
  ...rest
}: ComponentPropsWithRef<"select">) {
  return (
    <select className={`${FIELD_BASE_CLS} ${className}`.trim()} {...rest}>
      {children}
    </select>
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
  className = "w-52",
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
      className={`cursor-pointer accent-[var(--mio-accent)] disabled:cursor-default disabled:opacity-45 ${className}`.trim()}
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
      className={`h-3.5 w-3.5 shrink-0 cursor-pointer rounded-[4px] accent-[var(--mio-accent)] disabled:cursor-default disabled:opacity-45 ${className}`.trim()}
    />
  );
}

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
  return (
    <div className={`flex items-center justify-between gap-4 py-1.5 ${className}`.trim()}>
      <div className="min-w-0">
        <div className="text-[var(--mio-text-base)] font-medium text-[var(--mio-text)]">{label}</div>
        {description && (
          <div className="mt-0.5 text-[var(--mio-text-xs)] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <TactileSwitch checked={checked} onChange={onChange} label={label} disabled={disabled} />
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
      className={`flex items-start justify-between gap-2.5 rounded-[var(--mio-radius-sm)] px-3.5 py-2 text-[var(--mio-text-sm)] ${toneCls}`}
    >
      <span className="min-w-0 flex-1 break-words">{error || notice}</span>
      {onDismiss && (
        <button
          type="button"
          aria-label="关闭提示"
          title="关闭提示"
          onClick={onDismiss}
          className="mio-icon-btn mio-tactile -mr-1 -mt-0.5 inline-flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-full text-current opacity-75 hover:opacity-100"
        >
          <AppIcons.Close className="h-3.5 w-3.5" />
        </button>
      )}
    </div>
  );
}
