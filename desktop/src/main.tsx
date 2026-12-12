import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { initKeyboardNavFocusGuard, scheduleGpuCompositorWarmup } from "@/designsystem";
import "@/designsystem/theme/tokens.css";
import { useThemeStore } from "@/store/themeStore";
import { App } from "./App";

// 首帧同步主题变量、系统明暗监听、键盘焦点护栏与 GPU 毛玻璃着色器空闲预热
useThemeStore.getState().syncDocument();
initKeyboardNavFocusGuard();
scheduleGpuCompositorWarmup();
window
  .matchMedia("(prefers-color-scheme: dark)")
  .addEventListener("change", () => useThemeStore.getState().syncDocument());

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
