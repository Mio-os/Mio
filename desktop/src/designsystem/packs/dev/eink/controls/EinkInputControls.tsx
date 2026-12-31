import type {
  NumberFieldProps,
  TextAreaProps,
  TextInputProps,
} from "../../../../components/FormControls";
import { NativeInput, NativeTextArea } from "../../../../components/formInputBase";
import { EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";

export { EinkSelect } from "./EinkSelect";

/** 电子墨水屏原生单行输入框（直用 `NativeInput`，保留 `.mio-field` 级联与 1px 墨线）。 */
export function EinkTextInput({
  mono = false,
  invalid = false,
  className = "",
  style,
  ...rest
}: TextInputProps) {
  return (
    <NativeInput
      style={{
        ...EINK_HAIRLINE_BOX_STYLE,
        borderWidth: invalid ? "2px" : "1px",
        ...style,
      }}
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

/** 电子墨水屏原生多行文本域（直用 `NativeTextArea`，完整兼容 `unstyled` 内嵌输入舱）。 */
export function EinkTextArea({
  mono = false,
  unstyled = false,
  className = "",
  style,
  ...rest
}: TextAreaProps) {
  return (
    <NativeTextArea
      style={unstyled ? style : { ...EINK_HAIRLINE_BOX_STYLE, ...style }}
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

/** 电子墨水屏原生数字输入框（1px 墨线，0 阴影，等宽数值）。 */
export function EinkNumberField({
  suffix,
  widthClass = "w-[96px]",
  className = "",
  ...rest
}: NumberFieldProps) {
  return (
    <span
      style={EINK_HAIRLINE_BOX_STYLE}
      className={`mio-number-field ${widthClass} ${className}`.trim()}
    >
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
