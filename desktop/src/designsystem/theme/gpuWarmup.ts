import { FONT_FAMILY_PRESETS } from "./typography";

/**
 * Windows WebView2 / Chromium GPU 合成层、毛玻璃着色器与字体字形表冷启动预热器：
 *
 * 根因：应用更新或冷启动后，首次挂载带 `backdrop-filter: blur(...)` + 圆角阴影的浮层（如 `+` 菜单、
 * 模型弹层、居中弹窗、聊天气泡）或首次滚动到折页下的多字体预览按钮时，ANGLE/Skia/DirectComposition
 * 与 DirectWrite 会现场同步编译着色器、分配离屏纹理并扫描系统字体表，导致“第一次滚动/点击卡顿、第二次丝滑”。
 *
 * 解法：在首屏稳定后的空闲窗口内，于视口左上角挂入极小且人眼不可见（`opacity: 0.001`、不可交互）的
 * 语义材质与字体幽灵节点，驱动 GPU 与字体引擎完成 2 帧合成缓存后立刻销毁，零常驻内存。
 */
export function scheduleGpuCompositorWarmup(): () => void {
  if (typeof window === "undefined" || typeof document === "undefined") {
    return () => {};
  }

  let cancelled = false;
  let host: HTMLDivElement | null = null;
  let raf1 = 0;
  let raf2 = 0;
  let idleHandle: number | null = null;
  let timerHandle: number | null = null;

  const cleanupDom = () => {
    if (raf1) window.cancelAnimationFrame(raf1);
    if (raf2) window.cancelAnimationFrame(raf2);
    raf1 = 0;
    raf2 = 0;
    if (host?.parentNode) {
      host.parentNode.removeChild(host);
    }
    host = null;
  };

  const runWarmup = () => {
    if (cancelled || !document.body) return;
    const container = document.createElement("div");
    container.setAttribute("aria-hidden", "true");
    container.style.cssText =
      "position:fixed;left:0;top:0;width:44px;height:44px;opacity:0.001;pointer-events:none;z-index:-1;overflow:hidden;contain:strict;";

    const slots = [
      "mio-slot-float rounded-mio-xl",
      "mio-modal-backdrop",
      "mio-slot-card rounded-mio-lg",
      "mio-slot-pill rounded-full",
      "mio-slot-panel rounded-mio-xl",
      "mio-slot-assistant-bubble rounded-mio-xl",
      "mio-slot-user-bubble rounded-mio-xl",
    ];
    for (const cls of slots) {
      const node = document.createElement("div");
      node.className = cls;
      node.style.cssText =
        "position:absolute;inset:2px;transform:translate3d(0,0,0) scale(0.96);will-change:transform,opacity;";
      container.appendChild(node);
    }
    // 同步预热外观页与正文使用的内置字体栈，避免首次向下滚动到字体卡片时 DirectWrite 冷扫表卡顿
    for (const preset of FONT_FAMILY_PRESETS) {
      const span = document.createElement("span");
      span.textContent = "Aa字";
      span.style.cssText = `position:absolute;left:0;top:0;font-size:12px;font-family:${preset.css};`;
      container.appendChild(span);
    }

    document.body.appendChild(container);
    host = container;
    // 强制完成一次样式解析，随后经两帧 rAF 让 DirectComposition / Skia 编译并缓存着色器
    void container.offsetHeight;

    raf1 = window.requestAnimationFrame(() => {
      if (cancelled) return;
      raf2 = window.requestAnimationFrame(() => {
        cleanupDom();
      });
    });
  };

  if (typeof window.requestIdleCallback === "function") {
    idleHandle = window.requestIdleCallback(runWarmup, { timeout: 900 });
  } else {
    timerHandle = window.setTimeout(runWarmup, 260);
  }

  return () => {
    cancelled = true;
    if (idleHandle !== null && typeof window.cancelIdleCallback === "function") {
      window.cancelIdleCallback(idleHandle);
    }
    if (timerHandle !== null) {
      window.clearTimeout(timerHandle);
    }
    cleanupDom();
  };
}
