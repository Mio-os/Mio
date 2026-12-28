import { Z_LAYER } from "./layers";
import { isSafeStyleKitCssValue } from "./styleKitCssCompiler";
import { getAllStylePacks } from "./stylePackRegistry";

export interface GpuWarmupOptions {
  timeoutMs?: number;
}

export interface GpuWarmupResult {
  timedOut: boolean;
}

const DEFAULT_GPU_WARMUP_TIMEOUT_MS = 600;

/**
 * Windows WebView2 / Chromium GPU 合成层、毛玻璃着色器与字体字形表冷启动预热器：
 *
 * 根因：应用更新或冷启动后，首次挂载带 `backdrop-filter: blur(...)` + 圆角阴影的浮层（如 `+` 菜单、
 * 模型弹层、居中弹窗）或首次滚动到折页下的多字体预览时，ANGLE/Skia/DirectComposition 与 DirectWrite
 * 会同步编译着色器、分配离屏纹理并扫描系统字体表，导致首次交互卡顿。
 *
 * 解法：挂载贴近真实浮层尺寸（280x220px、`opacity: 0.005`、显式 `z-index` 高于 `Z_LAYER.toast` 且自带
 * `var(--mio-bg)` 实底，避免被 `z-10` 主舞台遮挡裁剪或形成空透明 Backdrop Root 导致 `backdrop-filter` 短路）
 * 的幽灵合成宿主，经 3 帧 `requestAnimationFrame`（第 2 帧触发 transform / border-radius 变更）强制
 * GPU 管线完成着色器编译与圆角阴影纹理分配后立即卸载，并施加 600ms 硬超时上限确保绝不阻塞首屏。
 */
export function runGpuCompositorWarmup(
  options?: GpuWarmupOptions,
): Promise<GpuWarmupResult> {
  if (typeof window === "undefined" || typeof document === "undefined" || !document.body) {
    return Promise.resolve({ timedOut: false });
  }

  const rawTimeout = options?.timeoutMs ?? DEFAULT_GPU_WARMUP_TIMEOUT_MS;
  const timeoutMs = Number.isFinite(rawTimeout) && rawTimeout >= 0
    ? rawTimeout
    : DEFAULT_GPU_WARMUP_TIMEOUT_MS;

  return new Promise<GpuWarmupResult>((resolve) => {
    let settled = false;
    let rafId = 0;
    let timerId: number | null = null;

    const container = document.createElement("div");
    container.setAttribute("data-mio-gpu-warmup", "true");
    container.setAttribute("aria-hidden", "true");
    const warmupZIndex = Z_LAYER.toast + 10;
    container.style.cssText =
      `position:fixed;left:0;top:0;width:280px;height:220px;z-index:${warmupZIndex};background:var(--mio-bg);opacity:0.005;pointer-events:none;overflow:hidden;`;

    const backdrop = document.createElement("div");
    backdrop.className = "mio-modal-backdrop";
    backdrop.style.cssText = "position:absolute;inset:0;";
    container.appendChild(backdrop);

    const panel = document.createElement("div");
    panel.className = "mio-slot-panel rounded-mio-xl";
    panel.style.cssText = "position:absolute;left:8px;top:8px;width:264px;height:204px;";
    container.appendChild(panel);

    const floatNode = document.createElement("div");
    floatNode.className = "mio-slot-float rounded-mio-xl";
    floatNode.style.cssText =
      "position:absolute;left:16px;top:16px;width:220px;height:140px;border-radius:16px;transform:translate3d(0,0,0) scale(0.92);will-change:transform,opacity;";
    container.appendChild(floatNode);

    const pill = document.createElement("div");
    pill.className = "mio-slot-pill rounded-mio-pill";
    pill.style.cssText = "position:absolute;left:16px;bottom:16px;width:120px;height:32px;";
    container.appendChild(pill);

    const warmedFonts = new Set<string>();
    for (const pack of getAllStylePacks()) {
      const candidates = [pack.tokens.typography.fontFamily, pack.tokens.typography.monoFontFamily];
      for (const stack of candidates) {
        if (!isSafeStyleKitCssValue(stack)) continue;
        const cleanStack = stack.trim();
        if (warmedFonts.has(cleanStack)) continue;
        warmedFonts.add(cleanStack);
        const span = document.createElement("span");
        span.textContent = "AaBb0123模型提供商";
        span.style.position = "absolute";
        span.style.left = "0";
        span.style.top = "0";
        span.style.fontSize = "12px";
        span.style.fontFamily = cleanStack;
        container.appendChild(span);
      }
    }

    const finish = (timedOut: boolean) => {
      if (settled) return;
      settled = true;
      if (rafId) {
        window.cancelAnimationFrame(rafId);
        rafId = 0;
      }
      if (timerId !== null) {
        window.clearTimeout(timerId);
        timerId = null;
      }
      if (container.parentNode) {
        container.parentNode.removeChild(container);
      }
      resolve({ timedOut });
    };

    document.body.appendChild(container);
    // 强制完成一次样式解析与初始布局提交
    void container.offsetHeight;

    timerId = window.setTimeout(() => {
      finish(true);
    }, timeoutMs);

    if (typeof window.requestAnimationFrame !== "function") {
      finish(false);
      return;
    }

    // Frame 1: 提交初始合成层
    rafId = window.requestAnimationFrame(() => {
      if (settled) return;
      // Frame 2: 触发浮层缩放与圆角路径变更，编译动态合成/裁剪管线
      rafId = window.requestAnimationFrame(() => {
        if (settled) return;
        floatNode.style.transform = "translate3d(0,0,0) scale(1)";
        floatNode.style.borderRadius = "20px";
        void container.offsetHeight;
        // Frame 3: 完成稳定帧渲染后卸载幽灵宿主
        rafId = window.requestAnimationFrame(() => {
          finish(false);
        });
      });
    });
  });
}
