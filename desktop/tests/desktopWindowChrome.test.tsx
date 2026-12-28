import { fireEvent, render, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { useThemeStore } from "@/store/themeStore";

const mockInvoke = vi.fn();
const mockStartDragging = vi.fn();
const mockIsMaximized = vi.fn();
const mockOnResized = vi.fn();
const mockMinimize = vi.fn();
const mockClose = vi.fn();

vi.mock("@tauri-apps/api/core", () => ({
  invoke: (...args: unknown[]) => mockInvoke(...args),
}));

vi.mock("@tauri-apps/api/window", () => ({
  getCurrentWindow: () => ({
    startDragging: mockStartDragging,
    isMaximized: mockIsMaximized,
    onResized: mockOnResized,
    minimize: mockMinimize,
    close: mockClose,
  }),
}));

vi.mock("@/api/capabilities", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/api/capabilities")>();
  return {
    ...actual,
    getShellCapabilities: () => ({
      ...actual.getShellCapabilities(),
      isTauri: true,
      framelessWindow: true,
    }),
  };
});

describe("ShellFrameHost (mio_fluid) & useDesktopWindowChrome：单一入口防双击打架与拖曳阈值", () => {
  beforeEach(() => {
    useThemeStore.getState().setStyleKitId("mio_fluid");
    mockInvoke.mockReset();
    mockStartDragging.mockReset().mockResolvedValue(undefined);
    mockIsMaximized.mockReset().mockResolvedValue(true);
    mockOnResized.mockReset().mockResolvedValue(() => {});
    mockMinimize.mockReset().mockResolvedValue(undefined);
    mockClose.mockReset().mockResolvedValue(undefined);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  function renderFrame() {
    return render(
      <ShellFrameHost
        activePage="chat"
        onSelectPage={() => {}}
        fluid={computeWindowFluid(1200)}
      >
        <div>主舞台内容</div>
      </ShellFrameHost>,
    );
  }

  it("顶栏零 data-tauri-drag-region 残留，双击仅调用一次 window_toggle_maximize 且首拍绝不触发 startDragging", async () => {
    mockInvoke.mockResolvedValue(false);
    const { container } = renderFrame();

    expect(container.querySelectorAll("[data-tauri-drag-region]")).toHaveLength(0);

    const header = container.querySelector("header")!;
    expect(header).not.toBeNull();

    // 模拟真实双击完整事件序列：第 1 击（detail=1）→ 抬起 → 第 2 击（detail=2）→ 抬起 → dblclick
    fireEvent.mouseDown(header, { button: 0, buttons: 1, detail: 1, clientX: 200, clientY: 16 });
    fireEvent.mouseUp(window, { button: 0, buttons: 0, clientX: 200, clientY: 16 });
    fireEvent.mouseDown(header, { button: 0, buttons: 1, detail: 2, clientX: 200, clientY: 16 });
    fireEvent.mouseUp(window, { button: 0, buttons: 0, clientX: 200, clientY: 16 });
    fireEvent.doubleClick(header, { button: 0, detail: 2, clientX: 200, clientY: 16 });

    await waitFor(() => {
      expect(mockInvoke).toHaveBeenCalledWith("window_toggle_maximize");
    });
    expect(mockInvoke).toHaveBeenCalledTimes(1);
    expect(mockStartDragging).not.toHaveBeenCalled();
  });

  it("单击按住并移动满 4px 阈值后才触发一次 startDragging，微小抖动与点击按钮不误触发", async () => {
    const { container, getByRole } = renderFrame();
    const header = container.querySelector("header")!;

    // 1. 按下后仅抖动 2px 即松开：绝不触发 startDragging
    fireEvent.mouseDown(header, { button: 0, buttons: 1, detail: 1, clientX: 120, clientY: 14 });
    fireEvent.mouseMove(window, { buttons: 1, clientX: 122, clientY: 15 });
    fireEvent.mouseUp(window, { button: 0, buttons: 0, clientX: 122, clientY: 15 });
    expect(mockStartDragging).not.toHaveBeenCalled();

    // 2. 按下并拖动 >= 4px：触发一次 startDragging，后续移动不重复调用
    fireEvent.mouseDown(header, { button: 0, buttons: 1, detail: 1, clientX: 120, clientY: 14 });
    fireEvent.mouseMove(window, { buttons: 1, clientX: 126, clientY: 14 });
    fireEvent.mouseMove(window, { buttons: 1, clientX: 150, clientY: 20 });
    await waitFor(() => {
      expect(mockStartDragging).toHaveBeenCalledTimes(1);
    });

    // 3. 在最小化/导航按钮上按下并拖动：被 NO_DRAG_SELECTOR 拦截，不触发拖拽
    mockStartDragging.mockClear();
    const minBtn = getByRole("button", { name: "最小化" });
    fireEvent.mouseDown(minBtn, { button: 0, buttons: 1, detail: 1, clientX: 10, clientY: 10 });
    fireEvent.mouseMove(window, { buttons: 1, clientX: 30, clientY: 10 });
    fireEvent.mouseUp(window, { button: 0, buttons: 0, clientX: 30, clientY: 10 });
    expect(mockStartDragging).not.toHaveBeenCalled();
  });

  it("窗口最大化/还原切换具备防重入锁，并发连击仅发送一次 window_toggle_maximize", async () => {
    let resolveToggle!: (val: boolean) => void;
    mockInvoke.mockImplementation(
      () =>
        new Promise<boolean>((resolve) => {
          resolveToggle = resolve;
        }),
    );

    const { container } = renderFrame();
    const header = container.querySelector("header")!;

    fireEvent.mouseDown(header, { button: 0, buttons: 1, detail: 2, clientX: 220, clientY: 12 });
    fireEvent.mouseDown(header, { button: 0, buttons: 1, detail: 2, clientX: 220, clientY: 12 });
    await waitFor(() => {
      expect(mockInvoke).toHaveBeenCalledTimes(1);
    });

    resolveToggle(false);
    await waitFor(() => {
      expect(container.querySelector('button[aria-label="最大化窗口"]')).not.toBeNull();
    });
  });
});
