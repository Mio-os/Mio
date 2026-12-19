import { useCallback, useEffect, useRef, useState, type MouseEvent } from "react";
import { getShellCapabilities } from "@/api/capabilities";
import type { AppPage } from "@/store/navStore";

const NO_DRAG_SELECTOR = "button, input, select, a, [data-no-drag]";

export interface DesktopWindowChromeState {
  maximized: boolean;
  schedulePrefetch: (page: AppPage) => void;
  cancelPrefetch: () => void;
  handleMinimize: () => Promise<void>;
  handleToggleMaximize: () => Promise<void>;
  handleClose: () => Promise<void>;
  handleDragStart: (e: MouseEvent) => Promise<void>;
  handleHeaderDoubleClick: (e: MouseEvent) => void;
}

/**
 * 桌面窗口外壳的窗口控制、Portal 冒泡隔离拖拽/双击与悬停预取 Hook：
 * - 监听 Tauri `onResized`（含异步 `isMaximized` 后的 `disposed` 守卫）与 Web 全屏事件；
 * - 所有 Tauri 窗口 IPC 失败均通过 `console.warn` 记录，绝不产生未捕获 Promise 拒绝或静默吞错；
 * - `<header>` 拖拽与双击均严格检查 `currentTarget.contains(target)`，拦截 React Portal 合成冒泡。
 */
export function useDesktopWindowChrome(
  activePage: AppPage,
  onPrefetchPage?: (page: AppPage) => void,
): DesktopWindowChromeState {
  const [maximized, setMaximized] = useState(false);
  const hoverPrefetchTimerRef = useRef<number | null>(null);
  const disposedRef = useRef(false);

  useEffect(() => {
    disposedRef.current = false;
    if (!getShellCapabilities().isTauri) {
      const onFs = () => setMaximized(Boolean(document.fullscreenElement));
      document.addEventListener("fullscreenchange", onFs);
      return () => {
        disposedRef.current = true;
        document.removeEventListener("fullscreenchange", onFs);
      };
    }
    let disposed = false;
    let unlisten: (() => void) | null = null;
    void import("@tauri-apps/api/window")
      .then(async ({ getCurrentWindow }) => {
        const win = getCurrentWindow();
        const initialMax = await win.isMaximized();
        if (disposed) return;
        setMaximized(initialMax);
        const fn = await win.onResized(async () => {
          if (disposed) return;
          try {
            const nextMax = await win.isMaximized();
            if (disposed) return;
            setMaximized(nextMax);
          } catch (err) {
            if (!disposed) {
              console.warn("[DesktopWindowChrome] 监听窗口尺寸变化后查询最大化状态失败:", err);
            }
          }
        });
        if (disposed) {
          fn();
          return;
        }
        unlisten = fn;
      })
      .catch((err) => {
        if (!disposed) {
          console.warn("[DesktopWindowChrome] 初始化 Tauri 窗口状态监听失败:", err);
        }
      });
    return () => {
      disposed = true;
      disposedRef.current = true;
      unlisten?.();
    };
  }, []);

  useEffect(() => {
    return () => {
      if (hoverPrefetchTimerRef.current !== null) {
        window.clearTimeout(hoverPrefetchTimerRef.current);
      }
    };
  }, []);

  const schedulePrefetch = useCallback(
    (page: AppPage) => {
      if (!onPrefetchPage || page === activePage) return;
      if (hoverPrefetchTimerRef.current !== null) {
        window.clearTimeout(hoverPrefetchTimerRef.current);
      }
      hoverPrefetchTimerRef.current = window.setTimeout(() => {
        hoverPrefetchTimerRef.current = null;
        onPrefetchPage(page);
      }, 55);
    },
    [activePage, onPrefetchPage],
  );

  const cancelPrefetch = useCallback(() => {
    if (hoverPrefetchTimerRef.current !== null) {
      window.clearTimeout(hoverPrefetchTimerRef.current);
      hoverPrefetchTimerRef.current = null;
    }
  }, []);

  const handleMinimize = useCallback(async () => {
    if (!getShellCapabilities().isTauri) return;
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().minimize();
    } catch (err) {
      console.warn("[DesktopWindowChrome] 最小化窗口失败:", err);
    }
  }, []);

  const handleToggleMaximize = useCallback(async () => {
    if (getShellCapabilities().isTauri) {
      try {
        const { getCurrentWindow } = await import("@tauri-apps/api/window");
        const win = getCurrentWindow();
        await win.toggleMaximize();
        const nextMax = await win.isMaximized();
        if (!disposedRef.current) setMaximized(nextMax);
      } catch (err) {
        console.warn("[DesktopWindowChrome] 切换窗口最大化状态失败:", err);
      }
      return;
    }
    try {
      if (!document.fullscreenElement) {
        await document.documentElement.requestFullscreen();
      } else {
        await document.exitFullscreen();
      }
    } catch (err) {
      console.warn("[DesktopWindowChrome] 切换全屏状态失败:", err);
    }
  }, []);

  const handleClose = useCallback(async () => {
    if (!getShellCapabilities().isTauri) return;
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().close();
    } catch (err) {
      console.warn("[DesktopWindowChrome] 关闭窗口失败:", err);
    }
  }, []);

  const handleDragStart = useCallback(async (e: MouseEvent) => {
    if (e.button !== 0 || !getShellCapabilities().isTauri) return;
    // React Portal 弹窗/浮层的合成事件会沿组件树冒泡至顶栏，必须排除不在顶栏真实 DOM 内的点击
    if (!e.currentTarget.contains(e.target as Node)) return;
    if ((e.target as HTMLElement).closest(NO_DRAG_SELECTOR)) return;
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().startDragging();
    } catch (err) {
      console.warn("[DesktopWindowChrome] 启动窗口拖拽失败:", err);
    }
  }, []);

  const handleHeaderDoubleClick = useCallback(
    (e: MouseEvent) => {
      // React Portal 弹窗/浮层的合成事件会沿组件树冒泡至顶栏，必须排除不在顶栏真实 DOM 内的双击
      if (!e.currentTarget.contains(e.target as Node)) return;
      if ((e.target as HTMLElement).closest(NO_DRAG_SELECTOR)) return;
      void handleToggleMaximize();
    },
    [handleToggleMaximize],
  );

  return {
    maximized,
    schedulePrefetch,
    cancelPrefetch,
    handleMinimize,
    handleToggleMaximize,
    handleClose,
    handleDragStart,
    handleHeaderDoubleClick,
  };
}
