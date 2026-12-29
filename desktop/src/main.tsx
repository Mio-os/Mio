import "@/designsystem/core/styles/index.css";
import "./bootstrapStyleSystem";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { initKeyboardNavFocusGuard } from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { App } from "./App";

// 首帧同步主题变量、系统明暗监听与键盘焦点护栏（冷启动 GPU 预热由 AppShell 在三份主题/偏好/布局文档同步后接管）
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
