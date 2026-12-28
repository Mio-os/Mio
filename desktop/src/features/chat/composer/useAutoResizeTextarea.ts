import { useEffect, type RefObject } from "react";

/**
 * 同步自适应高度 `<textarea>` 的行内高度：
 * - 处于 `display: none` 或未完成排版时 `scrollHeight === 0`，必须清空内联 `height`（回退 `rows={1}` / `min-h`），
 *   严禁写入 `"0px"` 导致切回可见态后永久塌陷为不可点击的 0px；
 * - 实测正高度时按 `maxHeightPx` 封顶。
 */
export function syncAutoResizeTextareaHeight(
  el: HTMLTextAreaElement,
  maxHeightPx: number,
): void {
  el.style.height = "auto";
  const measured = el.scrollHeight;
  if (measured > 0) {
    el.style.height = `${Math.min(measured, maxHeightPx)}px`;
  } else {
    el.style.height = "";
  }
}

/**
 * 聊天输入框自适应高度钩子：
 * - 草稿内容变化或换壳重挂（`rebindKey` 变化）时立即重测；
 * - 经轻量 `ResizeObserver` 监听宽度变化（含 `display: none` 0px → 可见正宽度切换与窗口缩窄换行），
 *   切回可见态或重绑新 `<textarea>` 时立即按真实宽度重测，且仅宽度变动才触发以避免高度自激循环。
 */
export function useAutoResizeTextarea(
  ref: RefObject<HTMLTextAreaElement | null>,
  value: string,
  maxHeightPx = 190,
  rebindKey?: unknown,
): void {
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    syncAutoResizeTextareaHeight(el, maxHeightPx);
  }, [ref, value, maxHeightPx, rebindKey]);

  useEffect(() => {
    const el = ref.current;
    if (!el || typeof ResizeObserver === "undefined") return;
    let lastWidth = Math.round(el.clientWidth);
    let rafId = 0;
    const ro = new ResizeObserver((entries) => {
      const entry = entries[entries.length - 1];
      const nextWidth = Math.round(entry?.contentRect?.width ?? el.clientWidth);
      if (nextWidth === lastWidth) return;
      lastWidth = nextWidth;
      if (nextWidth <= 0) return;
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        const current = ref.current;
        if (current) syncAutoResizeTextareaHeight(current, maxHeightPx);
      });
    });
    ro.observe(el);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, [ref, maxHeightPx, rebindKey]);
}
