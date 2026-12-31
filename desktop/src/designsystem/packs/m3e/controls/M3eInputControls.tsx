import type {
  NumberFieldProps,
  TextAreaProps,
  TextInputProps,
} from "../../../components/FormControls";
import { NativeInput, NativeTextArea } from "../../../components/formInputBase";

export { M3eSelect } from "./M3eSelect";

/** M3E 原生单行输入框（直用 `NativeInput`，零裸 `<input>`、零默认回落）。 */
export function M3eTextInput({
  mono = false,
  invalid = false,
  className = "",
  ...rest
}: TextInputProps) {
  return (
    <NativeInput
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

/** M3E 原生多行文本域（直用 `NativeTextArea`，完整兼容 `unstyled` 内嵌输入舱模式）。 */
export function M3eTextArea({
  mono = false,
  unstyled = false,
  className = "",
  ...rest
}: TextAreaProps) {
  return (
    <NativeTextArea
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

/** M3E 原生紧凑数值框（直用 `NativeInput`，吨位圆角外壳 + 单位后缀）。 */
export function M3eNumberField({
  suffix,
  widthClass = "w-[96px]",
  className = "",
  ...rest
}: NumberFieldProps) {
  return (
    <span className={`mio-number-field ${widthClass} ${className}`.trim()}>
      <NativeInput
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
