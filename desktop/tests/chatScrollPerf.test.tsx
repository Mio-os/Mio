import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage } from "@/api/types";
import { ChatPage } from "@/features/chat/ChatPage";
import {
  clearAllSavedScrolls,
  readSavedScroll,
  SCROLL_END_SAFETY_MS,
} from "@/features/chat/timeline/chatScrollEngine";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import {
  MessageStatsLine,
  STATS_HOVER_OPEN_DELAY_MS,
} from "@/features/chat/timeline/MessageStatsLine";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { ProcessFoldRow, type ProcessPart } from "@/features/chat/timeline/ProcessFoldRow";
import { UserMessageBubble } from "@/features/chat/timeline/UserMessageBubble";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { usePreferencesStore } from "@/store/preferencesStore";

function makeMsg(id: string, role: "User" | "Assistant", text: string): ChatMessage {
  return {
    id,
    role,
    parts: [{ type: "text", content: text }],
    createdAt: 1_700_000_000_000,
  };
}

function makeTrackedAssistantMsg(id: string, text: string) {
  const parts: ChatMessage["parts"] = [{ type: "text", content: text }];
  let partsReadCount = 0;
  const msg: ChatMessage = {
    id,
    role: "Assistant",
    parts,
    createdAt: 1_700_000_000_000,
  };
  Object.defineProperty(msg, "parts", {
    configurable: true,
    enumerable: true,
    get() {
      partsReadCount += 1;
      return parts;
    },
  });
  return {
    msg,
    getReads: () => partsReadCount,
    resetReads: () => {
      partsReadCount = 0;
    },
  };
}

function mockScrollMetrics(
  el: HTMLElement,
  {
    clientHeight = 500,
    scrollHeight = 2000,
    scrollTop = 600,
    top = 100,
  }: { clientHeight?: number; scrollHeight?: number; scrollTop?: number; top?: number } = {},
) {
  Object.defineProperty(el, "clientHeight", { configurable: true, value: clientHeight });
  Object.defineProperty(el, "scrollHeight", { configurable: true, value: scrollHeight });
  let curTop = scrollTop;
  Object.defineProperty(el, "scrollTop", {
    configurable: true,
    get: () => curTop,
    set: (v: number) => {
      curTop = v;
    },
  });
  vi.spyOn(el, "getBoundingClientRect").mockReturnValue({
    top,
    bottom: top + clientHeight,
    left: 0,
    right: 800,
    width: 800,
    height: clientHeight,
    x: 0,
    y: top,
    toJSON: () => ({}),
  } as DOMRect);
}

function mockRowRect(row: HTMLElement, top: number, height = 180) {
  vi.spyOn(row, "getBoundingClientRect").mockReturnValue({
    top,
    bottom: top + height,
    left: 0,
    right: 760,
    width: 760,
    height,
    x: 0,
    y: top,
    toJSON: () => ({}),
  } as DOMRect);
}

const noopHandlers = {
  onRegenerate: () => {},
  onEditMessage: async () => true,
  onResetAfter: () => {},
  onUnfoldSummary: () => {},
  onDelete: () => {},
  onSelectVersion: () => {},
  onA2uiAction: () => {},
};

afterEach(() => {
  cleanup();
  clearAllSavedScrolls();
  usePreferencesStore.setState({
    renderMarkdown: true,
    renderLatex: true,
    pinUserMessage: false,
    autoScroll: true,
    showMessageNav: false,
    bgMode: "default",
    bgSolidColor: "#FAF8F5",
  });
  useNavStore.setState({ activePage: "chat", sessionViewMode: "chat" });
  useChatStore.setState({
    activeSessionId: null,
    messages: [],
    versions: {},
    liveReply: null,
    liveStats: null,
    liveView: null,
    loadingTimeline: false,
    generatingSessions: {},
  });
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("Slice B: 顶部渐变覆盖条按 bgMode 精准适配（壁纸/渐变零接缝）", () => {
  it("default/solid 渲染轻量覆盖条（solid 绑定 bgSolidColor）；image/gradient 彻底省略覆盖条", () => {
    const msgs = [makeMsg("bg1", "User", "测试背景")];

    usePreferencesStore.setState({ bgMode: "default" });
    const { container, rerender } = render(
      <MessageTimeline
        sessionId="s-bg"
        messages={msgs}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        {...noopHandlers}
      />,
    );

    const scrollEl = container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    expect(scrollEl.className).not.toContain("mio-scroll-top-fade");
    const defaultOverlay = container.querySelector(".mio-scroll-top-fade-overlay") as HTMLElement;
    expect(defaultOverlay).not.toBeNull();
    expect(defaultOverlay.style.getPropertyValue("--mio-top-fade-color")).toBe("");

    act(() => {
      usePreferencesStore.setState({ bgMode: "solid", bgSolidColor: "rgb(28, 34, 42)" });
    });
    const solidOverlay = container.querySelector(".mio-scroll-top-fade-overlay") as HTMLElement;
    expect(solidOverlay).not.toBeNull();
    expect(solidOverlay.style.getPropertyValue("--mio-top-fade-color")).toBe("rgb(28, 34, 42)");

    act(() => {
      usePreferencesStore.setState({ bgMode: "image" });
    });
    expect(container.querySelector(".mio-scroll-top-fade-overlay")).toBeNull();
    expect(scrollEl.className).not.toContain("mio-scroll-top-fade");

    act(() => {
      usePreferencesStore.setState({ bgMode: "gradient" });
    });
    rerender(
      <MessageTimeline
        sessionId="s-bg"
        messages={msgs}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={true}
        {...noopHandlers}
      />,
    );
    expect(container.querySelector(".mio-scroll-top-fade-overlay")).toBeNull();
    expect(scrollEl.className).not.toContain("mio-scroll-top-fade");
  });
});

describe("Slice B: ScrollAnchorTracker 混合 scrollend + 220ms 安全网、全路径所有权守卫与防回归测试", () => {
  it("混合机制正例：活跃滚动零 DOM 扫描；scrollend 立即落盘并取消安全网定时器；脏标志清除后重复 scrollend 零扫描", () => {
    vi.useFakeTimers();
    const msgs = [
      makeMsg("m1", "User", "问题一"),
      makeMsg("m2", "Assistant", "回答一"),
      makeMsg("m3", "User", "问题二"),
    ];

    const { container } = render(
      <MessageTimeline
        sessionId="s-hybrid"
        messages={msgs}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );

    const scrollEl = container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    const rows = Array.from(scrollEl.querySelectorAll<HTMLElement>("[data-message-id]"));
    for (const row of rows) {
      expect(row).toHaveClass("mio-message-row");
    }

    mockScrollMetrics(scrollEl, { clientHeight: 500, scrollHeight: 2000, scrollTop: 420, top: 100 });
    mockRowRect(rows[0], -120, 180);
    mockRowRect(rows[1], 72, 220);
    mockRowRect(rows[2], 300, 180);

    const qsaSpy = vi.spyOn(scrollEl, "querySelectorAll");
    const rowRectSpies = rows.map((r) => vi.spyOn(r, "getBoundingClientRect"));

    // 活跃滚动 10 帧：零 querySelectorAll / getBoundingClientRect
    for (let i = 0; i < 10; i++) {
      scrollEl.scrollTop = 420 + i * 10;
      fireEvent.scroll(scrollEl);
    }
    expect(qsaSpy).not.toHaveBeenCalled();
    for (const spy of rowRectSpies) {
      expect(spy).not.toHaveBeenCalled();
    }
    expect(readSavedScroll("s-hybrid")).toBeNull();

    // 原生 scrollend 触发：落盘一次并取消 220ms 安全网定时器
    fireEvent(scrollEl, new Event("scrollend"));
    expect(qsaSpy).toHaveBeenCalledTimes(1);
    expect(readSavedScroll("s-hybrid")).toEqual({
      kind: "anchor",
      messageId: "m2",
      offsetPx: 28,
    });

    // 推进安全网时间 + 再次触发伪造 scrollend（dirty=false）：绝不重复扫描 DOM
    act(() => {
      vi.advanceTimersByTime(SCROLL_END_SAFETY_MS + 100);
    });
    fireEvent(scrollEl, new Event("scrollend"));
    expect(qsaSpy).toHaveBeenCalledTimes(1);
  });

  it("混合安全网兜底：若 scrollend 未派发，静止 220ms 后安全网自动落盘一次，且后续迟到 scrollend 零重复扫描", () => {
    vi.useFakeTimers();
    const msgs = [makeMsg("sn1", "User", "问"), makeMsg("sn2", "Assistant", "答")];
    const { container } = render(
      <MessageTimeline
        sessionId="s-safety"
        messages={msgs}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );

    const scrollEl = container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    const rows = Array.from(scrollEl.querySelectorAll<HTMLElement>("[data-message-id]"));
    mockScrollMetrics(scrollEl, { clientHeight: 400, scrollHeight: 1600, scrollTop: 300, top: 80 });
    mockRowRect(rows[0], 60, 200);
    mockRowRect(rows[1], 270, 200);

    const qsaSpy = vi.spyOn(scrollEl, "querySelectorAll");
    fireEvent.scroll(scrollEl);
    act(() => {
      vi.advanceTimersByTime(120);
    });
    fireEvent.scroll(scrollEl);
    expect(qsaSpy).not.toHaveBeenCalled();
    expect(readSavedScroll("s-safety")).toBeNull();

    act(() => {
      vi.advanceTimersByTime(SCROLL_END_SAFETY_MS);
    });
    expect(qsaSpy).toHaveBeenCalledTimes(1);
    expect(readSavedScroll("s-safety")).toEqual({
      kind: "anchor",
      messageId: "sn1",
      offsetPx: 20,
    });

    // 迟到的原生 scrollend 因 dirty=false 零 DOM 扫描
    fireEvent(scrollEl, new Event("scrollend"));
    expect(qsaSpy).toHaveBeenCalledTimes(1);
  });

  it("正例：切页 visible: true -> false 与切会话 loading: false -> true 均在 scrollend 前精准冲刷原会话锚点", () => {
    const msgsA = [makeMsg("a1", "User", "A1"), makeMsg("a2", "Assistant", "A2")];
    const view1 = render(
      <MessageTimeline
        sessionId="s-hide"
        messages={msgsA}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        visible={true}
        autoFollow={false}
        {...noopHandlers}
      />,
    );
    const el1 = view1.container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    const rows1 = Array.from(el1.querySelectorAll<HTMLElement>("[data-message-id]"));
    mockScrollMetrics(el1, { clientHeight: 400, scrollHeight: 1600, scrollTop: 250, top: 50 });
    mockRowRect(rows1[0], -100, 120);
    mockRowRect(rows1[1], 30, 220);

    fireEvent.scroll(el1);
    expect(readSavedScroll("s-hide")).toBeNull();

    // 切走标签页（visible: true -> false）自动冲刷锚点
    view1.rerender(
      <MessageTimeline
        sessionId="s-hide"
        messages={msgsA}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        visible={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );
    expect(readSavedScroll("s-hide")).toEqual({
      kind: "anchor",
      messageId: "a2",
      offsetPx: 20,
    });
    view1.unmount();

    // 真实切会话路径（loading: false -> true）：旧滚动容器卸载前准确将 a2 落盘到 s-alpha
    const view2 = render(
      <MessageTimeline
        sessionId="s-alpha"
        messages={msgsA}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );
    const el2 = view2.container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    const rows2 = Array.from(el2.querySelectorAll<HTMLElement>("[data-message-id]"));
    mockScrollMetrics(el2, { clientHeight: 400, scrollHeight: 1600, scrollTop: 260, top: 50 });
    mockRowRect(rows2[0], -110, 120);
    mockRowRect(rows2[1], 25, 220);

    fireEvent.scroll(el2);
    expect(readSavedScroll("s-alpha")).toBeNull();

    view2.rerender(
      <MessageTimeline
        sessionId="s-beta"
        messages={[]}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={true}
        autoFollow={false}
        {...noopHandlers}
      />,
    );
    expect(readSavedScroll("s-alpha")).toEqual({
      kind: "anchor",
      messageId: "a2",
      offsetPx: 25,
    });

    // 组件卸载时也自动冲刷脏滚动锚点
    const view3 = render(
      <MessageTimeline
        sessionId="s-unmount"
        messages={msgsA}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );
    const el3 = view3.container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    const rows3 = Array.from(el3.querySelectorAll<HTMLElement>("[data-message-id]"));
    mockScrollMetrics(el3, { clientHeight: 400, scrollHeight: 1600, scrollTop: 240, top: 50 });
    mockRowRect(rows3[0], -90, 120);
    mockRowRect(rows3[1], 32, 220);
    fireEvent.scroll(el3);
    expect(readSavedScroll("s-unmount")).toBeNull();
    view3.unmount();
    expect(readSavedScroll("s-unmount")).toEqual({
      kind: "anchor",
      messageId: "a2",
      offsetPx: 18,
    });
  });

  it("非安慰剂反例：无 loading 过渡同步切会话且新会话行已落位并带真实 rect 时，所有权守卫强拦截跨会话串写", () => {
    const msgsA = [makeMsg("a1", "User", "A1"), makeMsg("a2", "Assistant", "A2")];
    const msgsB = [makeMsg("b1", "User", "B1"), makeMsg("b2", "Assistant", "B2")];

    const view = render(
      <MessageTimeline
        sessionId="s-alpha"
        messages={msgsA}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );

    const scrollEl = view.container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
    mockScrollMetrics(scrollEl, { clientHeight: 400, scrollHeight: 1600, scrollTop: 200, top: 50 });
    fireEvent.scroll(scrollEl);

    // 拦截新会话行 b1/b2 的 getBoundingClientRect，确保移除所有权守卫时必会错误写入 messageId="b1"
    const origGetRect = HTMLElement.prototype.getBoundingClientRect;
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function (
      this: HTMLElement,
    ) {
      if (this.dataset?.messageId === "b1") {
        return {
          top: 60,
          bottom: 260,
          left: 0,
          right: 760,
          width: 760,
          height: 200,
          x: 0,
          y: 60,
          toJSON: () => ({}),
        } as DOMRect;
      }
      if (this.dataset?.messageId === "b2") {
        return {
          top: 270,
          bottom: 470,
          left: 0,
          right: 760,
          width: 760,
          height: 200,
          x: 0,
          y: 270,
          toJSON: () => ({}),
        } as DOMRect;
      }
      return origGetRect.call(this);
    });

    view.rerender(
      <MessageTimeline
        sessionId="s-beta"
        messages={msgsB}
        models={[]}
        versions={{}}
        liveReply={null}
        loading={false}
        autoFollow={false}
        {...noopHandlers}
      />,
    );

    // 无条件断言：s-alpha 绝不能被新会话 b1/b2 污染
    expect(readSavedScroll("s-alpha")).toBeNull();
  });

  it("ResizeObserver 在流式追加时不拆建，已脱跟态连续向上滚轮零布局读取，回底胶囊隐藏不挂载", () => {
    const observeSpy = vi.fn();
    const disconnectSpy = vi.fn();
    let constructCount = 0;

    class CountingResizeObserver {
      constructor(_cb: ResizeObserverCallback) {
        constructCount += 1;
      }
      observe = observeSpy;
      unobserve = vi.fn();
      disconnect = disconnectSpy;
    }

    const prevResizeObserver = window.ResizeObserver;
    window.ResizeObserver = CountingResizeObserver as unknown as typeof ResizeObserver;
    try {
      const msgs1 = [makeMsg("r1", "User", "你好"), makeMsg("r2", "Assistant", "第一段")];
      const { rerender, container } = render(
        <MessageTimeline
          sessionId="s-ro"
          messages={msgs1}
          models={[]}
          versions={{}}
          liveReply={null}
          loading={false}
          autoFollow={true}
          {...noopHandlers}
        />,
      );

      expect(screen.queryByRole("button", { name: "回到底部" })).toBeNull();
      const initialConstructs = constructCount;
      const initialDisconnects = disconnectSpy.mock.calls.length;
      expect(initialConstructs).toBeGreaterThanOrEqual(1);

      rerender(
        <MessageTimeline
          sessionId="s-ro"
          messages={msgs1}
          models={[]}
          versions={{}}
          liveReply={{
            replyId: "live-1",
            startedAt: Date.now(),
            parts: [{ type: "text", content: "流式回复片段 1" }],
          }}
          loading={false}
          autoFollow={true}
          {...noopHandlers}
        />,
      );
      rerender(
        <MessageTimeline
          sessionId="s-ro"
          messages={[...msgs1, makeMsg("r3", "Assistant", "最终落库回复")]}
          models={[]}
          versions={{}}
          liveReply={null}
          loading={false}
          autoFollow={false}
          {...noopHandlers}
        />,
      );

      expect(constructCount).toBe(initialConstructs);
      expect(disconnectSpy.mock.calls.length).toBe(initialDisconnects);

      // 脱跟态向上滚轮零 scrollHeight 布局读取
      const scrollEl = container.querySelector(".mio-scroll-reserved") as HTMLDivElement;
      let scrollHeightReads = 0;
      Object.defineProperty(scrollEl, "clientHeight", { configurable: true, value: 400 });
      Object.defineProperty(scrollEl, "scrollHeight", {
        configurable: true,
        get: () => {
          scrollHeightReads += 1;
          return 1600;
        },
      });
      Object.defineProperty(scrollEl, "scrollTop", { configurable: true, value: 400 });
      scrollHeightReads = 0;
      for (let i = 0; i < 8; i++) {
        fireEvent.wheel(scrollEl, { deltaY: -120 });
      }
      expect(scrollHeightReads).toBe(0);
    } finally {
      window.ResizeObserver = prevResizeObserver;
    }
  });
});

describe("Slice B: 真渲染计数（历史气泡零重渲染 / ProcessFoldRow 逐元素 memo）、延迟悬停与次级页首帧同步挂载", () => {
  it("流式回复持续追加分片时，未触碰的历史 MessageBubble 渲染次数严格为 0", () => {
    const h1 = makeTrackedAssistantMsg("h1", "历史回复一");
    const h2 = makeTrackedAssistantMsg("h2", "历史回复二");
    const h3 = makeTrackedAssistantMsg("h3", "历史回复三");
    const historyMsgs = [h1.msg, h2.msg, h3.msg];

    const { rerender } = render(
      <MessageTimeline
        sessionId="s-memo"
        messages={historyMsgs}
        models={[]}
        versions={{}}
        liveReply={{
          replyId: "live-stream",
          startedAt: 1_700_000_000_000,
          parts: [{ type: "text", content: "第一块" }],
        }}
        loading={false}
        autoFollow={true}
        {...noopHandlers}
      />,
    );

    expect(h1.getReads()).toBeGreaterThan(0);
    expect(h2.getReads()).toBeGreaterThan(0);
    expect(h3.getReads()).toBeGreaterThan(0);
    h1.resetReads();
    h2.resetReads();
    h3.resetReads();

    // 连续推送 5 个流式文本分片：所有历史气泡（h1/h2/h3）必须 0 次重渲染
    for (let step = 2; step <= 6; step++) {
      rerender(
        <MessageTimeline
          sessionId="s-memo"
          messages={historyMsgs}
          models={[]}
          versions={{}}
          liveReply={{
            replyId: "live-stream",
            startedAt: 1_700_000_000_000,
            parts: [{ type: "text", content: `第 ${step} 块增量文本` }],
          }}
          loading={false}
          autoFollow={true}
          {...noopHandlers}
        />,
      );
    }

    expect(h1.getReads()).toBe(0);
    expect(h2.getReads()).toBe(0);
    expect(h3.getReads()).toBe(0);
  });

  it("ProcessFoldRow 自定义逐元素比较器：新数组壳承载相同元素引用时零重渲染，元素变化才重渲染", () => {
    let typeReads = 0;
    const thinkPart: ProcessPart = {
      type: "thinking",
      content: "先思考再行动",
      createdAt: 1000,
      finishedAt: 2500,
    };
    Object.defineProperty(thinkPart, "type", {
      configurable: true,
      enumerable: true,
      get() {
        typeReads += 1;
        return "thinking";
      },
    });
    const toolPart: ProcessPart = {
      type: "tool",
      name: "read_file",
      arguments: "{}",
      content: "ok",
      running: false,
    };

    const anchor = { onManualExpand: vi.fn(), onManualCollapse: vi.fn(), enterReading: vi.fn() };
    const { rerender } = render(
      <ListAnchorProvider value={anchor}>
        <ProcessFoldRow parts={[thinkPart, toolPart]} streaming={true} />
      </ListAnchorProvider>,
    );
    expect(typeReads).toBeGreaterThan(0);
    typeReads = 0;

    // 模拟 groupParts() 返回全新数组壳，但内部 part 元素引用未变：应零重渲染
    rerender(
      <ListAnchorProvider value={anchor}>
        <ProcessFoldRow parts={[thinkPart, toolPart]} streaming={true} />
      </ListAnchorProvider>,
    );
    expect(typeReads).toBe(0);

    // 仅当 part 元素或 streaming 真正变化时才重渲染
    rerender(
      <ListAnchorProvider value={anchor}>
        <ProcessFoldRow parts={[thinkPart, { ...toolPart, content: "updated" }]} streaming={true} />
      </ListAnchorProvider>,
    );
    expect(typeReads).toBeGreaterThan(0);
  });

  it("MessageStatsLine 250ms 悬停延迟、React.memo 包装与懒挂载 ConfirmDialog", () => {
    vi.useFakeTimers();

    const memoSym = Symbol.for("react.memo");
    expect((MessageBubble as unknown as { $$typeof?: symbol }).$$typeof).toBe(memoSym);
    expect((UserMessageBubble as unknown as { $$typeof?: symbol }).$$typeof).toBe(memoSym);
    expect((ProcessFoldRow as unknown as { $$typeof?: symbol }).$$typeof).toBe(memoSym);
    expect((MessageStatsLine as unknown as { $$typeof?: symbol }).$$typeof).toBe(memoSym);

    const { unmount } = render(
      <MessageStatsLine
        usage={{ promptTokens: 1200, cachedTokens: 600, completionTokens: 300 }}
        stats={{ requestCount: 2, modelTimeMs: 3000, toolTimeMs: 400, ttftSumMs: 500, ttftCount: 1 }}
      />,
    );

    const speedTrigger = screen.getByText(/2req/).parentElement!;
    fireEvent.mouseEnter(speedTrigger);
    act(() => {
      vi.advanceTimersByTime(120);
    });
    expect(screen.queryByText("模型用时")).toBeNull();
    fireEvent.mouseLeave(speedTrigger);
    act(() => {
      vi.advanceTimersByTime(400);
    });
    expect(screen.queryByText("模型用时")).toBeNull();

    fireEvent.mouseEnter(speedTrigger);
    act(() => {
      vi.advanceTimersByTime(STATS_HOVER_OPEN_DELAY_MS - 1);
    });
    expect(screen.queryByText("模型用时")).toBeNull();
    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(screen.getByText("模型用时")).toBeInTheDocument();
    fireEvent.mouseLeave(speedTrigger);
    expect(screen.queryByText("模型用时")).toBeNull();
    unmount();

    const onDelete = vi.fn();
    render(
      <ListAnchorProvider
        value={{ onManualExpand: vi.fn(), onManualCollapse: vi.fn(), enterReading: vi.fn() }}
      >
        <MessageBubble message={makeMsg("d1", "Assistant", "测试正文")} onDelete={onDelete} />
      </ListAnchorProvider>,
    );
    expect(screen.queryByText("删除消息")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "删除" }));
    expect(screen.getByText("删除消息")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.queryByText("删除消息")).toBeNull();
  });

  it("ChatPage 未访问次级子视图不预挂离屏 DOM，首次切入首帧同步挂载且切回后热保活", () => {
    useNavStore.setState({ sessionViewMode: "chat" });
    render(<ChatPage connected={true} visible={true} />);

    // 初始聊天态：未访问的会话统计/轨迹子视图不挂载
    expect(screen.queryByText("会话统计")).toBeNull();
    expect(screen.queryByText("会话轨迹")).toBeNull();

    // 首次切换至 stats：首帧即同步挂载渲染（零 1 帧白屏闪烁）
    act(() => {
      useNavStore.getState().setSessionViewMode("stats");
    });
    const statsTitle = screen.getByText("会话统计");
    expect(statsTitle).toBeInTheDocument();
    const statsPanel = statsTitle.closest("[aria-hidden]") as HTMLElement;
    expect(statsPanel).toHaveAttribute("aria-hidden", "false");

    // 切回 chat：已访问的 stats 热保活但保持 hidden + aria-hidden=true
    act(() => {
      useNavStore.getState().setSessionViewMode("chat");
    });
    expect(screen.getByText("会话统计")).toBeInTheDocument();
    expect(statsPanel).toHaveAttribute("aria-hidden", "true");
    expect(statsPanel).toHaveClass("hidden");
  });
});
