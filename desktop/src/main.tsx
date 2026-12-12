import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { initKeyboardNavFocusGuard } from "@/designsystem";
import "@/designsystem/theme/tokens.css";
import { useThemeStore } from "@/store/themeStore";
import { App } from "./App";

// 首帧同步主题变量、系统明暗监听与键盘焦点护栏（零首帧闪白，消灭 WebView2 截屏黑框）
useThemeStore.getState().syncDocument();
initKeyboardNavFocusGuard();
window
  .matchMedia("(prefers-color-scheme: dark)")
  .addEventListener("change", () => useThemeStore.getState().syncDocument());

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
