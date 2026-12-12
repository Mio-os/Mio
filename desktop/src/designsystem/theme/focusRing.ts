/**
 * 桌面端全局键盘焦点护栏（对齐 Linear / VS Code / Raycast 桌面实践）：
 * 仅在用户主动按 `Tab` 进行键盘焦点导航时才点亮柔和的主题色焦点环；
 * 鼠标点击、截屏快捷键（Alt/Ctrl/Win/F1/PrtSc 等）以及从系统文件框/外部窗口切回均绝不触发浏览器默认黑框。
 */
export function initKeyboardNavFocusGuard(): () => void {
  const root = document.documentElement;

  const enableKeyboardNav = (e: KeyboardEvent) => {
    if (e.key === "Tab") {
      root.dataset.keyboardNav = "true";
    }
  };

  const disableKeyboardNav = () => {
    if (root.dataset.keyboardNav) {
      delete root.dataset.keyboardNav;
    }
  };

  window.addEventListener("keydown", enableKeyboardNav, true);
  window.addEventListener("pointerdown", disableKeyboardNav, true);
  window.addEventListener("mousedown", disableKeyboardNav, true);
  window.addEventListener("blur", disableKeyboardNav);

  return () => {
    window.removeEventListener("keydown", enableKeyboardNav, true);
    window.removeEventListener("pointerdown", disableKeyboardNav, true);
    window.removeEventListener("mousedown", disableKeyboardNav, true);
    window.removeEventListener("blur", disableKeyboardNav);
  };
}
