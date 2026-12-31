import type {
  NumberFieldProps,
  TextAreaProps,
  TextInputProps,
} from "../../../components/FormControls";
import { NativeInput, NativeTextArea } from "../../../components/formInputBase";

export { LiquidGlassSelect } from "./LiquidGlassSelect";

/** 液态玻璃原生单行输入框（直用 `NativeInput`，零裸 `<input>`、零默认回落，完整遵循 `@layer components` 级联）。 */
export function LiquidGlassTextInput({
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

/** 液态玻璃原生多行文本域（直用 `NativeTextArea`，完整兼容 `unstyled` 内嵌模式）。 */
export function LiquidGlassTextArea({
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

/** 液态玻璃原生紧凑数值框（直用 `NativeInput` + 光学细线边框 + 单位后缀）。 */
export function LiquidGlassNumberField({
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
