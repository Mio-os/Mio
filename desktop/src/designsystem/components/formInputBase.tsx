import type { ComponentPropsWithRef } from "react";

/** 零上下文底层原生 `<input>` 叶子原语（零默认类名与样式上下文，供各风格包原生表单控件复用）。 */
export function NativeInput(props: ComponentPropsWithRef<"input">) {
  return <input {...props} />;
}

/** 零上下文底层原生 `<textarea>` 叶子原语（零默认类名与样式上下文，供各风格包原生文本域复用）。 */
export function NativeTextArea(props: ComponentPropsWithRef<"textarea">) {
  return <textarea {...props} />;
}
