import { useCallback, useEffect, useRef, useState, type MouseEvent } from "react";
import { getShellCapabilities } from "@/api/capabilities";
import type { AppPage } from "@/store/navStore";

const NO_DRAG_SELECTOR = "button, input, select, a, [data-no-drag]";
/** 对齐 Win32 `SM_CXDRAG` 阈值：按下后移动满 4px 才触发原生拖拽，杜绝单击首拍抢占捕获破坏双击还原。 */
const DRAG_THRESHOLD_PX = 4;

export interface DesktopWindowChromeState {
  maximized: boolean;
  schedulePrefetch: (page: AppPage) => void;
  cancelPrefetch: () => void;
  handleMinimize: () => Promise<void>;
  handleToggleMaximize: () => Promise<void>;
  handleClose: () => Promise<void>;
  handleHeaderMouseDown: (e: MouseEvent) => void;
}

/**
 * 桌面窗口外壳的窗口控制、单一入口防冲突拖拽/双击与悬停预取 Hook：
 * - 监听 Tauri `onResized`（含异步 `isMaximized` 后的 `disposed` 守卫）与 Web 全屏事件；
 * - 彻底摒弃 `data-tauri-drag-region` + `onMouseDown` + `onDoubleClick` 三路叠加竞态，
 *   改为单一 `onMouseDown` 分流：`e.detail >= 2` 经 Rust `window_toggle_maximize` 原位还原/最大化，
 *   `e.detail === 1` 移动满 4px 后才触发 `startDragging()`，避免首拍窃取 Win32 鼠标捕获吞双击或触发顶边误吸附；
 * - 所有 Tauri 窗口 IPC 失败均通过 `console.warn` 记录，绝不产生未捕获 Promise 拒绝或静默吞错。
 */
export function useDesktopWindowChrome(
  activePage: AppPage,
  onPrefetchPage?: (page: AppPage) => void,
): DesktopWindowChromeState {
  const [maximized, setMaximized] = useState(false);
  const hoverPrefetchTimerRef = useRef<number | null>(null);
  const disposedRef = useRef(false);
  const toggleInFlightRef = useRef(false);
  const cancelArmedDragRef = useRef<(() => void) | null>(null);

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
      cancelArmedDragRef.current?.();
      cancelArmedDragRef.current = null;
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
    if (toggleInFlightRef.current) return;
    toggleInFlightRef.current = true;
    try {
      if (getShellCapabilities().isTauri) {
        const { invoke } = await import("@tauri-apps/api/core");
        const nextMax = await invoke<boolean>("window_toggle_maximize");
        if (!disposedRef.current) setMaximized(Boolean(nextMax));
        return;
      }
      if (!document.fullscreenElement) {
        await document.documentElement.requestFullscreen();
      } else {
        await document.exitFullscreen();
      }
    } catch (err) {
      console.warn("[DesktopWindowChrome] 切换窗口最大化/全屏状态失败:", err);
    } finally {
      toggleInFlightRef.current = false;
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

  const handleHeaderMouseDown = useCallback(
    (e: MouseEvent) => {
      if (e.button !== 0) return;
      // React Portal 弹窗/浮层的合成事件会沿组件树冒泡至顶栏，必须排除不在顶栏真实 DOM 内的点击
      if (!e.currentTarget.contains(e.target as Node)) return;
      if ((e.target as HTMLElement).closest(NO_DRAG_SELECTOR)) return;

      cancelArmedDragRef.current?.();
      cancelArmedDragRef.current = null;

      if (e.detail >= 2) {
        e.preventDefault();
        void handleToggleMaximize();
        return;
      }

      if (!getShellCapabilities().isTauri) return;

      const startX = e.clientX;
      const startY = e.clientY;
      const disarm = () => {
        window.removeEventListener("mousemove", onMouseMove);
        window.removeEventListener("mouseup", disarm);
        window.removeEventListener("blur", disarm);
        if (cancelArmedDragRef.current === disarm) {
          cancelArmedDragRef.current = null;
        }
      };
      const onMouseMove = (moveEvent: globalThis.MouseEvent) => {
        if ((moveEvent.buttons & 1) === 0) {
          disarm();
          return;
        }
        const dx = Math.abs(moveEvent.clientX - startX);
        const dy = Math.abs(moveEvent.clientY - startY);
        if (dx < DRAG_THRESHOLD_PX && dy < DRAG_THRESHOLD_PX) return;
        disarm();
        void import("@tauri-apps/api/window")
          .then(({ getCurrentWindow }) => getCurrentWindow().startDragging())
          .catch((err) => {
            console.warn("[DesktopWindowChrome] 启动窗口拖拽失败:", err);
          });
      };

      cancelArmedDragRef.current = disarm;
      window.addEventListener("mousemove", onMouseMove);
      window.addEventListener("mouseup", disarm);
      window.addEventListener("blur", disarm);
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
    handleHeaderMouseDown,
  };
}
