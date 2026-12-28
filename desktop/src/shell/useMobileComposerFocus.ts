import { useEffect, useRef, useState } from "react";
import type { AppPage } from "@/store/navStore";

/**
 * 移动端聊天输入焦点软键盘避让 Hook（归属 `shell/` Headless 控制器层）：
 * - 在聊天页聚焦 `[data-chat-composer='true']` 内可输入元素时返回 `true`（收起底部导航栏让位软键盘）；
 * - 保留 180ms 失焦防抖与 composer 内按压守卫（按下「发送」钮瞬间绝不闪回底栏顶飞按钮）；
 * - 切离聊天页或关闭移动端模式时立即复位为 `false`。
 */
export function useMobileComposerFocus(activePage: AppPage, enabled = true): boolean {
  const [composerFocused, setComposerFocused] = useState(false);
  const pointerInComposerRef = useRef(false);
  const blurTimerRef = useRef<number | null>(null);

  useEffect(() => {
    if (!enabled) {
      if (blurTimerRef.current !== null) {
        window.clearTimeout(blurTimerRef.current);
        blurTimerRef.current = null;
      }
      pointerInComposerRef.current = false;
      setComposerFocused(false);
      return;
    }

    const clearBlurTimer = () => {
      if (blurTimerRef.current !== null) {
        window.clearTimeout(blurTimerRef.current);
        blurTimerRef.current = null;
      }
    };
    const isComposerInputFocused = () => {
      const el = document.activeElement as HTMLElement | null;
      if (!el?.closest("[data-chat-composer='true']")) return false;
      return el.matches(
        "textarea, input:not([type='button']):not([type='submit']):not([type='reset']):not([type='checkbox']):not([type='radio']), [contenteditable='true']",
      );
    };
    const onFocusIn = () => {
      clearBlurTimer();
      if (isComposerInputFocused()) {
        setComposerFocused(true);
      } else if (!pointerInComposerRef.current) {
        setComposerFocused(false);
      }
    };
    const scheduleBlurSync = () => {
      clearBlurTimer();
      blurTimerRef.current = window.setTimeout(() => {
        blurTimerRef.current = null;
        if (!pointerInComposerRef.current) {
          setComposerFocused(isComposerInputFocused());
        }
      }, 180);
    };
    const onPointerDown = (e: Event) => {
      const target = e.target as HTMLElement | null;
      pointerInComposerRef.current = Boolean(target?.closest("[data-chat-composer='true']"));
    };
    const onPointerEnd = () => {
      if (!pointerInComposerRef.current) return;
      pointerInComposerRef.current = false;
      scheduleBlurSync();
    };

    document.addEventListener("focusin", onFocusIn, true);
    document.addEventListener("focusout", scheduleBlurSync, true);
    document.addEventListener("pointerdown", onPointerDown, true);
    document.addEventListener("pointerup", onPointerEnd, true);
    document.addEventListener("pointercancel", onPointerEnd, true);
    return () => {
      clearBlurTimer();
      document.removeEventListener("focusin", onFocusIn, true);
      document.removeEventListener("focusout", scheduleBlurSync, true);
      document.removeEventListener("pointerdown", onPointerDown, true);
      document.removeEventListener("pointerup", onPointerEnd, true);
      document.removeEventListener("pointercancel", onPointerEnd, true);
    };
  }, [enabled]);

  useEffect(() => {
    if (activePage !== "chat") {
      if (blurTimerRef.current !== null) {
        window.clearTimeout(blurTimerRef.current);
        blurTimerRef.current = null;
      }
      pointerInComposerRef.current = false;
      setComposerFocused(false);
    }
  }, [activePage]);

  return enabled && activePage === "chat" && composerFocused;
}
