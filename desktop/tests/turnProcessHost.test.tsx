import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { hasActiveEscapeLayer } from "@/designsystem";
import {
  TurnProcessHost,
  type TurnProcessHostProps,
} from "@/features/chat/process/TurnProcessHost";
import type { ProcessTurnSummary } from "@/features/chat/timeline/turnGrouping";
import { EMPTY_PROCESS_TIMELINE } from "@/features/chat/timeline/turnProcessModel";
import {
  computeWindowFluid,
  INSPECTOR_DOCK_MIN_WIDTH,
  resolveInspectorTier,
} from "@/shell/useWindowTier";
import { INSPECTOR_DEFAULT_W, INSPECTOR_MIN_W, useLayoutStore } from "@/store/layoutStore";

function makeTurn(headId = "msg-1"): ProcessTurnSummary {
  return {
    turnHeadMessageId: headId,
    isLiveStreaming: false,
    timeline: {
      ...EMPTY_PROCESS_TIMELINE,
      hasProcess: true,
      thinkingCount: 1,
      thinkingSeconds: 3,
      activity: {
        kind: "done",
        seconds: 3,
        thinkingCount: 1,
        tools: 0,
        hooks: 0,
        backgroundTools: 0,
        events: 0,
      },
      entries: [
        {
          kind: "step",
          key: "think-0",
          part: {
            type: "thinking",
            content: "分析任务步骤",
            createdAt: 1000,
            finishedAt: 4000,
          },
          pairedImages: [],
        },
      ],
    },
  };
}

function makeProps(overrides: Partial<TurnProcessHostProps> = {}): TurnProcessHostProps {
  return {
    open: true,
    visible: true,
    tier: "docked",
    viewportWidth: 1280,
    turn: makeTurn(),
    turnIndex: 0,
    turnCount: 2,
    followLive: true,
    onToggleFollowLive: vi.fn(),
    onSelectRelativeTurn: vi.fn(),
    onJumpToProse: vi.fn(),
    onClose: vi.fn(),
    ...overrides,
  };
}

describe("resolveInspectorTier 与 computeWindowFluid 断点契约", () => {
  it("严格按 < 768 -> sheet, 768..1119 -> floating, >= 1120 -> docked 分流", () => {
    expect(INSPECTOR_DOCK_MIN_WIDTH).toBe(1120);
    expect(resolveInspectorTier(390)).toBe("sheet");
    expect(resolveInspectorTier(767)).toBe("sheet");
    expect(resolveInspectorTier(768)).toBe("floating");
    expect(resolveInspectorTier(1119)).toBe("floating");
    expect(resolveInspectorTier(1120)).toBe("docked");

    expect(computeWindowFluid(390).inspectorTier).toBe("sheet");
    expect(computeWindowFluid(768).inspectorTier).toBe("floating");
    expect(computeWindowFluid(1120).inspectorTier).toBe("docked");
  });
});

describe("TurnProcessHost 三态响应式宿主与 Escape 栈契约", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    useLayoutStore.setState({ inspectorWidth: INSPECTOR_DEFAULT_W });
  });

  afterEach(() => {
    cleanup();
    expect(hasActiveEscapeLayer()).toBe(false);
  });

  it("tier=docked：渲染停靠面板与左边缘 ResizeHandle，不占 escapeStack 且按 Escape 不关闭", () => {
    const onClose = vi.fn();
    render(<TurnProcessHost {...makeProps({ tier: "docked", viewportWidth: 1280, onClose })} />);

    const docked = screen.getByTestId("turn-process-docked");
    expect(screen.getByTestId("turn-process-docked")).toBeInTheDocument();
    expect(docked).toHaveAttribute("aria-hidden", "false");
    expect(within(docked).getByText("分析任务步骤")).toBeInTheDocument();
    expect(within(docked).getByRole("button", { name: /思考 · 3\.0s/ })).toBeInTheDocument();
    expect(screen.getByRole("separator")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(false);

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onClose).not.toHaveBeenCalled();

    // 验证宽幅被 clamp 且左边缘 ResizeHandle 双击复位
    const expectedWidth = Math.min(
      INSPECTOR_DEFAULT_W,
      Math.max(INSPECTOR_MIN_W, Math.round(1280 * 0.34)),
    );
    expect(docked.style.width).toBe(`${expectedWidth + 14}px`);

    useLayoutStore.setState({ inspectorWidth: 420 });
    fireEvent.doubleClick(screen.getByRole("separator"));
    expect(useLayoutStore.getState().inspectorWidth).toBe(INSPECTOR_DEFAULT_W);

    // 验证 ResizeHandle 与 overflow-hidden 的 <aside> 为同级兄弟节点，共享 relative 父容器且不被裁切
    const sep = screen.getByRole("separator");
    const aside = screen.getByRole("complementary", { name: "执行过程" });
    expect(aside.contains(sep)).toBe(false);
    expect(sep.parentElement).toBe(aside.parentElement);
    expect(sep.parentElement).toHaveClass("relative");
    expect(sep.parentElement).not.toHaveClass("overflow-hidden");

    // 验证左边缘手柄向左拖（dx < 0）加宽面板（jsdom 不跟踪真实活跃 pointerId，仅在测试中桩化 setPointerCapture）
    Object.defineProperty(sep, "setPointerCapture", { value: vi.fn(), configurable: true });
    fireEvent.pointerDown(sep, { pointerId: 10, clientX: 900, pointerType: "mouse" });
    fireEvent.pointerMove(sep, { pointerId: 10, clientX: 880, pointerType: "mouse" });
    fireEvent.pointerUp(sep, { pointerId: 10, clientX: 880, pointerType: "mouse" });
    expect(useLayoutStore.getState().inspectorWidth).toBe(INSPECTOR_DEFAULT_W + 20);

    // 向左大幅拖拽时不得突破 maxDockedWidth（Math.round(1280 * 0.34) = 435）写入存储
    const prevInnerWidth = window.innerWidth;
    Object.defineProperty(window, "innerWidth", { value: 1280, configurable: true });
    try {
      const maxDockedWidth = Math.max(INSPECTOR_MIN_W, Math.round(1280 * 0.34));
      fireEvent.pointerDown(sep, { pointerId: 11, clientX: 900, pointerType: "mouse" });
      fireEvent.pointerMove(sep, { pointerId: 11, clientX: 400, pointerType: "mouse" });
      fireEvent.pointerUp(sep, { pointerId: 11, clientX: 400, pointerType: "mouse" });
      expect(useLayoutStore.getState().inspectorWidth).toBe(maxDockedWidth);
    } finally {
      Object.defineProperty(window, "innerWidth", { value: prevInnerWidth, configurable: true });
    }
  });

  it("tier=docked 关闭态：渲染零宽折叠容器且不挂载内容主体", () => {
    const { container } = render(
      <TurnProcessHost {...makeProps({ tier: "docked", open: false })} />,
    );
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();
    expect(screen.queryByText("执行过程")).not.toBeInTheDocument();
    const collapsed = container.firstElementChild as HTMLElement;
    expect(collapsed).toHaveAttribute("aria-hidden", "true");
    expect(collapsed.style.width).toBe("0px");
    expect(hasActiveEscapeLayer()).toBe(false);
  });

  it("tier=floating：渲染右滑浮动抽屉，注册 escapeStack，Escape 与点击遮罩均可关闭", () => {
    const onClose = vi.fn();
    render(
      <TurnProcessHost {...makeProps({ tier: "floating", viewportWidth: 960, onClose })} />,
    );

    expect(screen.getByTestId("turn-process-floating")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(true);

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onClose).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByTestId("turn-process-scrim"));
    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it("tier=sheet：Portal 至 document.body 默认 half，点击手柄切 full，快向下滑/遮罩/Escape 可关闭", () => {
    let now = 1000;
    vi.spyOn(performance, "now").mockImplementation(() => now);
    const onClose = vi.fn();
    const { rerender } = render(
      <TurnProcessHost {...makeProps({ tier: "sheet", viewportWidth: 390, onClose })} />,
    );

    const sheet = screen.getByTestId("turn-process-sheet");
    expect(sheet.closest("body")).toBe(document.body);
    expect(sheet).toHaveAttribute("role", "dialog");
    expect(sheet).toHaveAttribute("aria-modal", "true");
    expect(sheet).toHaveAttribute("data-sheet-snap", "half");
    expect(sheet.style.paddingBottom).toBe("var(--mio-safe-bottom)");
    expect(hasActiveEscapeLayer()).toBe(true);

    // 点击顶栏把手切换 half <-> full
    const handleBtn = screen.getByRole("button", { name: "展开至全屏" });
    fireEvent.click(handleBtn);
    expect(sheet).toHaveAttribute("data-sheet-snap", "full");

    // 慢速小幅下拉（60px / 1000ms = 0.06 <= 0.11）回弹至 half，不关闭
    const handleZone = screen.getByTestId("turn-process-sheet-handle-zone");
    now = 1000;
    fireEvent.pointerDown(handleZone, { pointerId: 1, clientY: 200, pointerType: "touch" });
    now = 2000;
    fireEvent.pointerMove(handleZone, { pointerId: 1, clientY: 260, pointerType: "touch" });
    fireEvent.pointerUp(handleZone, { pointerId: 1, clientY: 260, pointerType: "touch" });
    expect(sheet).toHaveAttribute("data-sheet-snap", "half");
    expect(onClose).not.toHaveBeenCalled();

    // 点击 headerExtra 切换按钮也可切换 half <-> full
    fireEvent.click(screen.getByRole("button", { name: "全屏显示" }));
    expect(sheet).toHaveAttribute("data-sheet-snap", "full");
    fireEvent.click(screen.getByRole("button", { name: "半屏显示" }));
    expect(sheet).toHaveAttribute("data-sheet-snap", "half");

    // 向上拖 -52px 从 half 展开至 full，紧随的合成 click 不会误切回 half
    now = 2100;
    fireEvent.pointerDown(handleBtn, { pointerId: 4, clientY: 300, pointerType: "touch" });
    now = 2300;
    fireEvent.pointerMove(handleBtn, { pointerId: 4, clientY: 248, pointerType: "touch" });
    fireEvent.pointerUp(handleBtn, { pointerId: 4, clientY: 248, pointerType: "touch" });
    fireEvent.click(handleBtn);
    expect(sheet).toHaveAttribute("data-sheet-snap", "full");

    // 慢速大幅下拉（100px / 2000ms = 0.05 <= 0.11，但 dy >= 96）触发关闭
    now = 2400;
    fireEvent.pointerDown(handleZone, { pointerId: 5, clientY: 200, pointerType: "touch" });
    now = 4400;
    fireEvent.pointerMove(handleZone, { pointerId: 5, clientY: 300, pointerType: "touch" });
    fireEvent.pointerUp(handleZone, { pointerId: 5, clientY: 300, pointerType: "touch" });
    expect(onClose).toHaveBeenCalledTimes(1);

    // 快速向下甩滑（velocity = 60 / 100 = 0.6 > 0.11）触发关闭
    now = 5000;
    fireEvent.pointerDown(handleZone, { pointerId: 2, clientY: 200, pointerType: "touch" });
    now = 5100;
    fireEvent.pointerMove(handleZone, { pointerId: 2, clientY: 260, pointerType: "touch" });
    fireEvent.pointerUp(handleZone, { pointerId: 2, clientY: 260, pointerType: "touch" });
    expect(onClose).toHaveBeenCalledTimes(2);

    // 点击遮罩关闭 & Escape 关闭
    fireEvent.click(screen.getByTestId("turn-process-scrim"));
    expect(onClose).toHaveBeenCalledTimes(3);
    fireEvent.keyDown(window, { key: "Escape" });
    expect(onClose).toHaveBeenCalledTimes(4);

    // 当前处于 full，关闭再重开应重置为 half
    expect(screen.getByTestId("turn-process-sheet")).toHaveAttribute("data-sheet-snap", "full");
    rerender(
      <TurnProcessHost
        {...makeProps({ tier: "sheet", viewportWidth: 390, open: false, onClose })}
      />,
    );
    expect(hasActiveEscapeLayer()).toBe(false);
    rerender(
      <TurnProcessHost
        {...makeProps({ tier: "sheet", viewportWidth: 390, open: true, onClose })}
      />,
    );
    expect(screen.getByTestId("turn-process-sheet")).toHaveAttribute("data-sheet-snap", "half");
  });

  it("visible=false 卸载浮层/底板并清空 escapeStack", () => {
    const { rerender } = render(
      <TurnProcessHost {...makeProps({ tier: "floating", viewportWidth: 900, visible: true })} />,
    );
    expect(screen.getByTestId("turn-process-floating")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(true);

    rerender(
      <TurnProcessHost {...makeProps({ tier: "floating", viewportWidth: 900, visible: false })} />,
    );
    expect(screen.queryByTestId("turn-process-floating")).not.toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(false);

    rerender(
      <TurnProcessHost {...makeProps({ tier: "sheet", viewportWidth: 390, visible: true })} />,
    );
    expect(screen.getByTestId("turn-process-sheet")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(true);

    rerender(
      <TurnProcessHost {...makeProps({ tier: "sheet", viewportWidth: 390, visible: false })} />,
    );
    expect(screen.queryByTestId("turn-process-sheet")).not.toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(false);
  });

  it("Review Focus #1：打开态动态缩放 docked -> floating -> sheet -> docked 时 escapeStack 精确进出且零泄漏", () => {
    const onClose = vi.fn();
    const { rerender } = render(
      <TurnProcessHost {...makeProps({ tier: "docked", viewportWidth: 1280, onClose })} />,
    );
    expect(hasActiveEscapeLayer()).toBe(false);

    rerender(
      <TurnProcessHost {...makeProps({ tier: "floating", viewportWidth: 960, onClose })} />,
    );
    expect(hasActiveEscapeLayer()).toBe(true);

    rerender(<TurnProcessHost {...makeProps({ tier: "sheet", viewportWidth: 390, onClose })} />);
    expect(hasActiveEscapeLayer()).toBe(true);

    rerender(<TurnProcessHost {...makeProps({ tier: "docked", viewportWidth: 1280, onClose })} />);
    expect(hasActiveEscapeLayer()).toBe(false);

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onClose).not.toHaveBeenCalled();
  });
});
