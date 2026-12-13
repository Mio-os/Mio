import type {
  InputHTMLAttributes,
  ReactNode,
  SelectHTMLAttributes,
  TextareaHTMLAttributes,
} from "react";
import { TactileSwitch } from "./TactileSwitch";

export const FIELD_CLS = "mio-field px-3 py-[7px] text-[13px] leading-[1.45]";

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
    <label className="flex flex-col gap-1.5 text-[12px] font-medium text-[var(--mio-text-muted)]">
      <span>{label}</span>
      {children}
      {error ? (
        <span className="font-normal text-[11px] text-[var(--mio-danger)]">{error}</span>
      ) : hint ? (
        <span className="font-normal text-[11px] text-[var(--mio-text-muted)]/80">{hint}</span>
      ) : null}
    </label>
  );
}

/** 标准单行输入框（内凹低噪底色 + 聚焦主题光环）。 */
export function TextInput({
  mono = false,
  invalid = false,
  className = "",
  ...rest
}: InputHTMLAttributes<HTMLInputElement> & { mono?: boolean; invalid?: boolean }) {
  return (
    <input
      className={`${FIELD_CLS} ${mono ? "font-mono" : ""} ${invalid ? "border-[var(--mio-danger)]" : ""} ${className}`.trim()}
      {...rest}
    />
  );
}

/** 标准多行文本域。 */
export function TextArea({
  mono = false,
  className = "",
  ...rest
}: TextareaHTMLAttributes<HTMLTextAreaElement> & { mono?: boolean }) {
  return (
    <textarea
      className={`${FIELD_CLS} resize-y ${mono ? "font-mono" : ""} ${className}`.trim()}
      {...rest}
    />
  );
}

/** 标准下拉选择框（暗色原生选项同步底色与文字色）。 */
export function Select({
  className = "",
  children,
  ...rest
}: SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <select className={`${FIELD_CLS} ${className}`.trim()} {...rest}>
      {children}
    </select>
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
        <div className="text-[13px] font-medium text-[var(--mio-text)]">{label}</div>
        {description && (
          <div className="mt-0.5 text-[11.5px] leading-relaxed text-[var(--mio-text-muted)]">
            {description}
          </div>
        )}
      </div>
      <TactileSwitch checked={checked} onChange={onChange} label={label} disabled={disabled} />
    </div>
  );
}

/** 页内状态提示横幅（错误 / 通知双语义，带 aria-live="polite"）。 */
export function StatusBanner({
  error,
  notice,
}: {
  error?: string | null;
  notice?: string | null;
}) {
  if (!error && !notice) return null;
  return (
    <div
      role="status"
      aria-live="polite"
      className={`rounded-[10px] px-3.5 py-2 text-[12.5px] ${
        error
          ? "border border-[var(--mio-danger)]/28 bg-[var(--mio-danger-soft)]/85 text-[var(--mio-danger)]"
          : "border border-[var(--mio-accent)]/25 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]"
      }`}
    >
      {error || notice}
    </div>
  );
}
