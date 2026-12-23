/**
 * 跨环境剪贴板写入原语：
 * - 优先走现代异步 `navigator.clipboard.writeText`（HTTPS / localhost / Tauri）；
 * - 在局域网或纯 HTTP 移动端浏览器（`navigator.clipboard` 为 `undefined` 或权限受限）自动降级为
 *   隐藏 `<textarea>` + `document.execCommand("copy")`，彻底杜绝 `TypeError` 崩掉复制按钮。
 */
export async function copyTextToClipboard(text: string): Promise<boolean> {
  if (typeof navigator !== "undefined" && navigator.clipboard && typeof navigator.clipboard.writeText === "function") {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // 权限受限或非安全上下文时继续尝试传统降级路径
    }
  }

  if (typeof document === "undefined" || !document.body) {
    return false;
  }

  const ta = document.createElement("textarea");
  ta.value = text;
  ta.readOnly = true;
  ta.setAttribute("readonly", "true");
  ta.setAttribute("inputmode", "none");
  ta.setAttribute("aria-hidden", "true");
  ta.tabIndex = -1;
  ta.style.position = "fixed";
  ta.style.top = "0";
  ta.style.left = "0";
  ta.style.width = "1px";
  ta.style.height = "1px";
  ta.style.padding = "0";
  ta.style.border = "0";
  ta.style.fontSize = "16px";
  ta.style.pointerEvents = "none";
  ta.style.opacity = "0";
  document.body.appendChild(ta);

  const selection = document.getSelection();
  const savedRange = selection && selection.rangeCount > 0 ? selection.getRangeAt(0) : null;
  let ok = false;
  try {
    ta.focus({ preventScroll: true });
    ta.select();
    ta.setSelectionRange(0, text.length);
    ok = typeof document.execCommand === "function" && document.execCommand("copy");
  } catch {
    ok = false;
  } finally {
    ta.blur();
    document.body.removeChild(ta);
    if (selection && savedRange) {
      try {
        selection.removeAllRanges();
        selection.addRange(savedRange);
      } catch {
        // 忽略选区已失效时的恢复异常
      }
    }
  }
  return ok;
}
