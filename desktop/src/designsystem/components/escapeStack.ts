/**
 * 全局 LIFO Escape 浮层调度栈（DesignSystem 唯一 Escape 出口）：
 * - 按真实打开先后顺序压栈，每次按 Escape 严格只关闭最顶层一个浮层（Select / 右键菜单 / Popover / ModalDialog / 移动抽屉）；
 * - 统一在 window bubble 阶段拦截并 `preventDefault()` + `stopPropagation()`，既让行内 `<input>`（如重命名框）先一步响应 Escape，
 *   又彻底杜绝 `<Select>` 穿透关闭外层 `<ModalDialog>` 或 `<Popover>` 穿透误中断聊天 AI 生成。
 */
type EscapeEntry = {
  id: symbol;
  onEscape: () => void;
};

const stack: EscapeEntry[] = [];
let listening = false;

function handleWindowEscape(e: KeyboardEvent) {
  if (e.key !== "Escape" || e.defaultPrevented || stack.length === 0) return;
  const top = stack[stack.length - 1];
  e.preventDefault();
  e.stopImmediatePropagation();
  top.onEscape();
}

export function pushEscapeHandler(onEscape: () => void): () => void {
  const id = Symbol("escape");
  stack.push({ id, onEscape });
  if (!listening && typeof window !== "undefined") {
    window.addEventListener("keydown", handleWindowEscape);
    listening = true;
  }
  return () => {
    const idx = stack.findIndex((item) => item.id === id);
    if (idx >= 0) stack.splice(idx, 1);
    if (stack.length === 0 && listening && typeof window !== "undefined") {
      window.removeEventListener("keydown", handleWindowEscape);
      listening = false;
    }
  };
}

export function hasActiveEscapeLayer(): boolean {
  return stack.length > 0;
}
