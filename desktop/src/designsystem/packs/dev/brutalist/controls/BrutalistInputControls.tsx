import type {
  NumberFieldProps,
  TextAreaProps,
  TextInputProps,
} from "../../../../components/FormControls";
import { NativeInput, NativeTextArea } from "../../../../components/formInputBase";
import { BRUTALIST_HARD_BORDER_STYLE } from "../brutalistStyles";

export { BrutalistSelect } from "./BrutalistSelect";

/** 粗野主义原生单行输入框（直用 `NativeInput`，保留 `.mio-field` 级联 + 0px 硬框）。 */
export function BrutalistTextInput({
  mono = false,
  invalid = false,
  className = "",
  style,
  ...rest
}: TextInputProps) {
  return (
    <NativeInput
      style={{
        ...BRUTALIST_HARD_BORDER_STYLE,
        borderColor: invalid ? "var(--mio-danger)" : "var(--mio-pack-brutalist-ink)",
        ...style,
      }}
      className={[
        "mio-field rounded-none",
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

/** 粗野主义原生多行文本域（直用 `NativeTextArea`，兼容 `unstyled` 内嵌输入舱与 `.mio-textarea`）。 */
export function BrutalistTextArea({
  mono = false,
  unstyled = false,
  className = "",
  style,
  ...rest
}: TextAreaProps) {
  return (
    <NativeTextArea
      style={unstyled ? style : { ...BRUTALIST_HARD_BORDER_STYLE, ...style }}
      className={[
        unstyled ? "" : "mio-field mio-textarea rounded-none",
        mono ? "font-mono" : "",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    />
  );
}

/** 粗野主义原生数字输入框（直用 `NativeInput`，0px 硬边框 + 等宽数值）。 */
export function BrutalistNumberField({
  suffix,
  widthClass = "w-[96px]",
  className = "",
  ...rest
}: NumberFieldProps) {
  return (
    <span
      style={BRUTALIST_HARD_BORDER_STYLE}
      className={`mio-number-field rounded-none ${widthClass} ${className}`.trim()}
    >
      <NativeInput
        type="number"
        className="mio-number-no-spin w-full min-w-0 border-0 bg-transparent text-right font-mono text-mio-base font-bold text-[var(--mio-text)] outline-none disabled:cursor-default disabled:opacity-55"
        {...rest}
      />
      {suffix && (
        <span className="shrink-0 select-none font-mono text-mio-xs font-bold uppercase text-[var(--mio-text-muted)]">
          {suffix}
        </span>
      )}
    </span>
  );
}
