import type { ComponentPropsWithRef, ReactNode } from "react";
import { useStylePackControl } from "../core/stylePackContext";
import { AppIcons } from "../icons/AppIcons";
import { IconButton } from "./IconButton";
import { TactileSwitch } from "./TactileSwitch";

export {
  Select,
  type SelectChangeEvent,
  type SelectOption,
  type SelectProps,
  type SelectVariant,
} from "./Select";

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

export interface TextInputProps extends ComponentPropsWithRef<"input"> {
  mono?: boolean;
  invalid?: boolean;
}

/** `TextInput` 默认实现（供未覆写 `StylePack.controls.TextInput` 时及风格包覆写复用）。 */
export function DefaultTextInput({
  mono = false,
  invalid = false,
  className = "",
  ...rest
}: TextInputProps) {
  return (
    <input
      className={[
        "mio-field",
        mono ? "font-mono" : "",
        invalid ? "border-[var(--mio-danger)]" : "",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    />
  );
}

/** 全站唯一标准单行输入框（支持 `StylePack.controls.TextInput` 覆写；默认内凹低噪底色 + 聚焦主题光环）。 */
export function TextInput(props: TextInputProps) {
  const Override = useStylePackControl("TextInput");
  if (Override) return <Override {...props} />;
  return <DefaultTextInput {...props} />;
}

export interface TextAreaProps extends ComponentPropsWithRef<"textarea"> {
  mono?: boolean;
  unstyled?: boolean;
}

/** `TextArea` 默认实现（`unstyled` 允许内嵌输入舱复用插槽且不叠双层边框）。 */
export function DefaultTextArea({
  mono = false,
  unstyled = false,
  className = "",
  ...rest
}: TextAreaProps) {
  return (
    <textarea
      className={[
        unstyled ? "" : "mio-field mio-textarea",
        mono ? "font-mono" : "",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    />
  );
}

/** 全站唯一标准多行文本域（支持 `StylePack.controls.TextArea` 覆写）。 */
export function TextArea(props: TextAreaProps) {
  const Override = useStylePackControl("TextArea");
  if (Override) return <Override {...props} />;
  return <DefaultTextArea {...props} />;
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

export interface NumberFieldProps
  extends Omit<ComponentPropsWithRef<"input">, "type" | "className"> {
  suffix?: string;
  widthClass?: string;
  className?: string;
}

/** `NumberField` 默认实现（隐藏浏览器原生粗陋箭头，右侧柔和单位后缀，全量消费 `--mio-field-*` 与 `--mio-radius-sm` 令牌）。 */
export function DefaultNumberField({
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

/** 紧凑带单位数字框（支持 `StylePack.controls.NumberField` 覆写）。 */
export function NumberField(props: NumberFieldProps) {
  const Override = useStylePackControl("NumberField");
  if (Override) return <Override {...props} />;
  return <DefaultNumberField {...props} />;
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

/** `Slider` 默认实现。 */
export function DefaultSlider({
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

/** 全站唯一标准滑条（统一主题强调色与键盘可访问性，支持 `StylePack.controls.Slider` 覆写）。 */
export function Slider(props: SliderProps) {
  const Override = useStylePackControl("Slider");
  if (Override) return <Override {...props} />;
  return <DefaultSlider {...props} />;
}

export interface CheckboxProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label?: string;
  danger?: boolean;
  disabled?: boolean;
  className?: string;
  stopPropagation?: boolean;
}

/** `Checkbox` 默认实现（全令牌视觉复选框，透明覆盖原生 `<input type="checkbox">` 兼顾直接点击与外层 `<label>` 无嵌套语义）。 */
export function DefaultCheckbox({
  checked,
  onChange,
  label,
  danger = false,
  disabled = false,
  className = "",
  stopPropagation = false,
}: CheckboxProps) {
  return (
    <span
      onClick={stopPropagation ? (e) => e.stopPropagation() : undefined}
      data-checked={checked ? "true" : "false"}
      data-disabled={disabled ? "true" : "false"}
      data-tone={danger ? "danger" : undefined}
      className={`mio-checkbox ${disabled ? "cursor-default opacity-45" : "cursor-pointer"} ${className}`.trim()}
    >
      <input
        type="checkbox"
        aria-label={label}
        checked={checked}
        disabled={disabled}
        onChange={(e) => onChange(e.target.checked)}
        className="mio-checkbox-input"
      />
      <span aria-hidden="true" className="mio-checkbox-box">
        {checked && (
          <svg
            viewBox="0 0 12 12"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
            strokeLinejoin="round"
            className="mio-checkbox-check"
          >
            <path d="M2.5 6.2 5 8.7 9.5 3.5" />
          </svg>
        )}
      </span>
    </span>
  );
}

/** 全站唯一标准复选框（统一主题强调色、尺寸与焦点表现，支持 `StylePack.controls.Checkbox` 覆写）。 */
export function Checkbox(props: CheckboxProps) {
  const Override = useStylePackControl("Checkbox");
  if (Override) return <Override {...props} />;
  return <DefaultCheckbox {...props} />;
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
        <IconButton
          label="关闭提示"
          size="sm"
          shape="circle"
          onClick={onDismiss}
          className="-mr-1 -mt-0.5 h-7 w-7 text-current opacity-75 hover:opacity-100"
        >
          <AppIcons.Close className="h-3.5 w-3.5" />
        </IconButton>
      )}
    </div>
  );
}
