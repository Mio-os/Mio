import type {
  NumberFieldProps,
  TextAreaProps,
  TextInputProps,
} from "../../../components/FormControls";
import { NativeInput, NativeTextArea } from "../../../components/formInputBase";

export { NeumorphismSelect } from "./NeumorphismSelect";

/** 纯新拟态原生单行输入框（物理凹陷母板槽 `mio-field`，直用 `NativeInput` 零裸 `<input>`）。 */
export function NeumorphismTextInput({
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

/** 纯新拟态原生多行文本域（凹槽文本域 `mio-field mio-textarea`，完整支持 `unstyled` 模式）。 */
export function NeumorphismTextArea({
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

/** 纯新拟态原生紧凑数值框（凹陷母板槽 `mio-number-field` + 右对齐等宽数字与单位后缀）。 */
export function NeumorphismNumberField({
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
