import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ChatMessage, ChatMessagePart, ModelInfo } from "@/api/types";
import { hasActiveEscapeLayer, pushEscapeHandler } from "@/designsystem";
import { ChatPage } from "@/features/chat/ChatPage";
import { resolveInspectedTurnAfterSessionChange } from "@/features/chat/process/useChatProcessInspector";
import { useChatStore } from "@/store/chatStore";
import { INSPECTOR_DEFAULT_W, useLayoutStore } from "@/store/layoutStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";

const TEST_MODEL: ModelInfo = {
  id: "m-test",
  providerId: "p-test",
  wireId: "gpt-test",
  name: "Test Model",
  type: "CHAT",
  modalities: ["TEXT"],
  supportsTools: true,
  thinking: null,
};

function makeMsg(
  id: string,
  role: "User" | "Assistant",
  parts: ChatMessagePart[],
  createdAt = 1000,
): ChatMessage {
  return {
    id,
    role,
    parts,
    slotOrder: 0,
    versionIndex: 0,
    isSelected: true,
    source: "user",
    modelId: role === "Assistant" ? TEST_MODEL.id : undefined,
    createdAt,
  };
}

function makeSession(id: string, title = id) {
  return {
    id,
    title,
    modelId: TEST_MODEL.id,
    assistantId: "",
    updatedAt: 1000,
    pinned: false,
  };
}

function seedChat(overrides: Partial<ReturnType<typeof useChatStore.getState>> = {}) {
  useNodeStore.setState({ activeNodeId: "node-1", status: "connected", client: null });
  useNavStore.setState({ sessionViewMode: "chat" });
  useChatStore.setState({
    activeSessionId: "s-1",
    sessions: [makeSession("s-1"), makeSession("s-other")],
    models: [TEST_MODEL],
    selectedModelId: TEST_MODEL.id,
    messages: [],
    versions: {},
    liveReply: null,
    liveStats: null,
    liveView: null,
    generatingSessions: {},
    loadingTimeline: false,
    inspectorOpen: false,
    bannerError: null,
    bannerErrorRetry: null,
    ...overrides,
  });
}

describe("resolveInspectedTurnAfterSessionChange 与 ChatPage 过程面板集成契约", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    useLayoutStore.setState({ inspectorWidth: INSPECTOR_DEFAULT_W });
    seedChat();
  });

  afterEach(() => {
    cleanup();
    useChatStore.setState({ inspectorOpen: false, liveReply: null, generatingSessions: {} });
    useNavStore.setState({ sessionViewMode: "chat" });
    useNodeStore.setState({ activeNodeId: "node-1", status: "connected", client: null });
    expect(hasActiveEscapeLayer()).toBe(false);
  });

  it("resolveInspectedTurnAfterSessionChange 对齐 Android 惰性建会话与跨会话清理规则", () => {
    expect(resolveInspectedTurnAfterSessionChange("a1", "s-1", "s-1")).toBe("a1");
    expect(resolveInspectedTurnAfterSessionChange("a1", null, "s-new")).toBe("a1");
    expect(resolveInspectedTurnAfterSessionChange("a1", null, null)).toBe("a1");
    expect(resolveInspectedTurnAfterSessionChange("a1", "s-new", "s-other")).toBeNull();
    expect(resolveInspectedTurnAfterSessionChange("a1", "s-new", null)).toBeNull();
  });

  it("默认关闭；点击 TurnProcessPill 打开/切换回合，再次点击同一回合关闭", () => {
    const u1 = makeMsg("u1", "User", [{ type: "text", content: "第一问" }], 1000);
    const a1 = makeMsg(
      "a1",
      "Assistant",
      [
        { type: "thinking", content: "第一回合思考内容", createdAt: 1000, finishedAt: 3000 },
        { type: "text", content: "第一答正文" },
      ],
      1000,
    );
    const u2 = makeMsg("u2", "User", [{ type: "text", content: "第二问" }], 5000);
    const a2 = makeMsg(
      "a2",
      "Assistant",
      [
        { type: "thinking", content: "第二回合思考内容", createdAt: 5000, finishedAt: 9000 },
        { type: "text", content: "第二答正文" },
      ],
      5000,
    );

    seedChat({ messages: [u1, a1, u2, a2] });
    render(<ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />);

    expect(useChatStore.getState().inspectorOpen).toBe(false);
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();

    const pill1 = screen.getByTestId("turn-process-pill:a1");
    const pill2 = screen.getByTestId("turn-process-pill:a2");
    expect(pill1).toHaveAttribute("aria-pressed", "false");

    // 点击回合 1 胶囊打开停靠面板
    fireEvent.click(pill1);
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    const docked = screen.getByTestId("turn-process-docked");
    expect(within(docked).getByText("1/2")).toBeInTheDocument();
    expect(within(docked).getByText("第一回合思考内容")).toBeInTheDocument();
    expect(pill1).toHaveAttribute("aria-pressed", "true");

    // 点击回合 2 胶囊切换至回合 2
    fireEvent.click(pill2);
    expect(within(docked).getByText("2/2")).toBeInTheDocument();
    expect(within(docked).getByText("第二回合思考内容")).toBeInTheDocument();
    expect(pill1).toHaveAttribute("aria-pressed", "false");
    expect(pill2).toHaveAttribute("aria-pressed", "true");

    // 再次点击当前回合 2 胶囊关闭
    fireEvent.click(pill2);
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();
  });

  it("惰性建会话 (null -> s-new) 保持打开并平滑对账 ID；切会话或切节点时关闭并清空", () => {
    const u1 = makeMsg("u-opt", "User", [{ type: "text", content: "新建会话提问" }], 1000);
    const liveParts: ChatMessagePart[] = [
      { type: "thinking", content: "新建会话实时思考", createdAt: 1000, finishedAt: null },
    ];
    seedChat({
      activeSessionId: null,
      sessions: [makeSession("s-new"), makeSession("s-other")],
      messages: [u1],
      generatingSessions: { __new__: true },
      liveReply: {
        sessionId: "__new__",
        replyId: "live-new-1",
        parts: liveParts,
        rev: 1,
        startedAt: 1000,
      },
    });

    render(<ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />);

    fireEvent.click(screen.getByTestId("turn-process-pill:live-new-1"));
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(screen.getByTestId("turn-process-docked")).toBeInTheDocument();

    // 惰性建会话落库：activeSessionId null -> "s-new"，同时消息 ID 从 live-new-1 对账为 a-persisted
    const persistedA = makeMsg(
      "a-persisted",
      "Assistant",
      [
        { type: "thinking", content: "新建会话实时思考", createdAt: 1000, finishedAt: 4000 },
        { type: "text", content: "已落库答复" },
      ],
      1000,
    );
    act(() => {
      useChatStore.setState({
        activeSessionId: "s-new",
        generatingSessions: {},
        liveReply: null,
        messages: [u1, persistedA],
      });
    });

    expect(useChatStore.getState().inspectorOpen).toBe(true);
    const docked = screen.getByTestId("turn-process-docked");
    expect(within(docked).getByText("新建会话实时思考")).toBeInTheDocument();

    // 切换跨会话 "s-new" -> "s-other"：关闭并清空
    act(() => {
      useChatStore.setState({ activeSessionId: "s-other", messages: [] });
    });
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();

    // 在 "s-other" 重新打开，再切换 activeNodeId：同样关闭并清空
    const otherU = makeMsg("u-other", "User", [{ type: "text", content: "节点一" }], 2000);
    const otherA = makeMsg(
      "a-other",
      "Assistant",
      [{ type: "thinking", content: "节点一思考", createdAt: 2000, finishedAt: 4000 }],
      2000,
    );
    act(() => {
      useChatStore.setState({ messages: [otherU, otherA] });
    });
    fireEvent.click(screen.getByTestId("turn-process-pill:a-other"));
    expect(useChatStore.getState().inspectorOpen).toBe(true);

    act(() => {
      useNodeStore.setState({ activeNodeId: "node-2" });
    });
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();

    // 回归：切换 activeNodeId 后（消息未变），立即点击胶囊与 Ctrl+. 仍可正常重开面板（processTurns 不得被误清为 []）
    fireEvent.click(screen.getByTestId("turn-process-pill:a-other"));
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(within(screen.getByTestId("turn-process-docked")).getByText("节点一思考")).toBeInTheDocument();
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(within(screen.getByTestId("turn-process-docked")).getByText("节点一思考")).toBeInTheDocument();

    // 回归：同一 commit 同时切换 activeNodeId 与新节点非空 messages，关闭后 Ctrl+. 与胶囊点击均可立即打开新节点回合
    const node3U = makeMsg("u-node3", "User", [{ type: "text", content: "节点三" }], 3000);
    const node3A = makeMsg(
      "a-node3",
      "Assistant",
      [{ type: "thinking", content: "节点三思考", createdAt: 3000, finishedAt: 5000 }],
      3000,
    );
    act(() => {
      useNodeStore.setState({ activeNodeId: "node-3" });
      useChatStore.setState({ messages: [node3U, node3A] });
    });
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();

    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(within(screen.getByTestId("turn-process-docked")).getByText("节点三思考")).toBeInTheDocument();
    expect(within(screen.getByTestId("turn-process-docked")).getByText("1/1")).toBeInTheDocument();

    fireEvent.click(screen.getByTestId("turn-process-pill:a-node3"));
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    fireEvent.click(screen.getByTestId("turn-process-pill:a-node3"));
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(within(screen.getByTestId("turn-process-docked")).getByText("节点三思考")).toBeInTheDocument();
  });

  it("Live Follow：跟随开启时自动追踪新流式回合；点击上一回合后暂停跟随不再拉走", () => {
    const u1 = makeMsg("u1", "User", [{ type: "text", content: "第一问" }], 1000);
    const a1 = makeMsg(
      "a1",
      "Assistant",
      [
        { type: "thinking", content: "第一回合思考", createdAt: 1000, finishedAt: 3000 },
        { type: "text", content: "第一答" },
      ],
      1000,
    );
    const u2 = makeMsg("u2", "User", [{ type: "text", content: "第二问" }], 5000);

    seedChat({ messages: [u1, a1] });
    render(<ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />);

    fireEvent.click(screen.getByTestId("turn-process-pill:a1"));
    const docked = screen.getByTestId("turn-process-docked");
    expect(within(docked).getByText("1/1")).toBeInTheDocument();
    expect(within(docked).getByRole("button", { name: "跟随中" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );

    // 新的流式回复到达：应自动追踪至 live-2 (2/2)
    act(() => {
      useChatStore.setState({
        messages: [u1, a1, u2],
        generatingSessions: { "s-1": true },
        liveReply: {
          sessionId: "s-1",
          replyId: "live-2",
          parts: [{ type: "thinking", content: "第二回合流式思考", createdAt: 5000, finishedAt: null }],
          rev: 1,
          startedAt: 5000,
        },
      });
    });

    expect(within(docked).getByText("2/2")).toBeInTheDocument();
    expect(within(docked).getByText("第二回合流式思考")).toBeInTheDocument();

    // 点击上一回合 `<`：切回 1/2 并自动暂停 followLive
    fireEvent.click(within(docked).getByRole("button", { name: "上一回合" }));
    expect(within(docked).getByText("1/2")).toBeInTheDocument();
    expect(within(docked).getByRole("button", { name: "已暂停跟随" })).toHaveAttribute(
      "aria-pressed",
      "false",
    );

    // 后续流式分块以及新回合 live-3 到来均不得把用户拉离 1/3
    act(() => {
      const a2Done = makeMsg(
        "a2-done",
        "Assistant",
        [
          { type: "thinking", content: "第二回合完成思考", createdAt: 5000, finishedAt: 7000 },
          { type: "text", content: "第二答" },
        ],
        5000,
      );
      const u3 = makeMsg("u3", "User", [{ type: "text", content: "第三问" }], 8000);
      useChatStore.setState({
        messages: [u1, a1, u2, a2Done, u3],
        generatingSessions: { "s-1": true },
        liveReply: {
          sessionId: "s-1",
          replyId: "live-3",
          parts: [{ type: "thinking", content: "第三回合流式思考", createdAt: 8000, finishedAt: null }],
          rev: 1,
          startedAt: 8000,
        },
      });
    });

    expect(within(docked).getByText("1/3")).toBeInTheDocument();
    expect(within(docked).getByText("第一回合思考")).toBeInTheDocument();
  });

  it("快捷键 Ctrl/Cmd + . 开关最新过程回合，且绝不拦截 Ctrl+Shift+I；隐藏/非聊天子视图时不触发", () => {
    const u1 = makeMsg("u1", "User", [{ type: "text", content: "问一" }], 1000);
    const a1 = makeMsg(
      "a1",
      "Assistant",
      [{ type: "thinking", content: "思考一", createdAt: 1000, finishedAt: 2000 }],
      1000,
    );
    const u2 = makeMsg("u2", "User", [{ type: "text", content: "问二" }], 3000);
    const a2 = makeMsg(
      "a2",
      "Assistant",
      [{ type: "thinking", content: "最新思考二", createdAt: 3000, finishedAt: 5000 }],
      3000,
    );
    seedChat({ messages: [u1, a1, u2, a2] });

    const { rerender } = render(
      <ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />,
    );

    // Ctrl+Shift+I 绝不触发检查器
    fireEvent.keyDown(window, { key: "I", ctrlKey: true, shiftKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);

    // Ctrl+. 打开最新过程回合 (2/2)
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    const docked = screen.getByTestId("turn-process-docked");
    expect(within(docked).getByText("2/2")).toBeInTheDocument();
    expect(within(docked).getByText("最新思考二")).toBeInTheDocument();

    // Cmd+. (metaKey) 关闭
    fireEvent.keyDown(window, { key: ".", metaKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);

    // visible=false 时不响应 Ctrl+.
    rerender(
      <ChatPage connected={true} visible={false} viewportWidth={1280} inspectorTier="docked" />,
    );
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);

    // sessionViewMode="observer" 时也不响应 Ctrl+.
    rerender(
      <ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />,
    );
    act(() => {
      useNavStore.getState().setSessionViewMode("observer");
    });
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);
  });

  it("Ctrl/Cmd + . 尊重 IME 组合态与 escapeStack，且仍可正常关闭已打开的 floating/sheet 面板", () => {
    const u1 = makeMsg("u1", "User", [{ type: "text", content: "问一" }], 1000);
    const a1 = makeMsg(
      "a1",
      "Assistant",
      [{ type: "thinking", content: "面板思考", createdAt: 1000, finishedAt: 3000 }],
      1000,
    );
    seedChat({ messages: [u1, a1] });

    const { rerender } = render(
      <ChatPage connected={true} visible={true} viewportWidth={960} inspectorTier="floating" />,
    );

    // IME 组合输入中忽略 Ctrl+.
    fireEvent.keyDown(window, { key: ".", ctrlKey: true, isComposing: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);

    // 上层存在活跃 Escape 浮层（如 ConfirmDialog / Popover）时阻止打开
    const popOverlay = pushEscapeHandler(() => {});
    try {
      expect(hasActiveEscapeLayer()).toBe(true);
      fireEvent.keyDown(window, { key: ".", ctrlKey: true });
      expect(useChatStore.getState().inspectorOpen).toBe(false);
    } finally {
      popOverlay();
    }

    // floating 打开后无其他弹窗：Ctrl+. 仍可正常关闭；若上层有模态框则不误关
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(screen.getByTestId("turn-process-floating")).toBeInTheDocument();

    fireEvent.keyDown(window, { key: ".", ctrlKey: true, isComposing: true });
    expect(useChatStore.getState().inspectorOpen).toBe(true);

    const foreignDialog = document.createElement("div");
    foreignDialog.setAttribute("role", "dialog");
    foreignDialog.setAttribute("aria-modal", "true");
    document.body.appendChild(foreignDialog);
    const popModal = pushEscapeHandler(() => {});
    try {
      fireEvent.keyDown(window, { key: ".", ctrlKey: true });
      expect(useChatStore.getState().inspectorOpen).toBe(true);
    } finally {
      popModal();
      foreignDialog.remove();
    }

    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);

    // sheet 模式下同样可用 Ctrl+. 打开与关闭
    rerender(
      <ChatPage connected={true} visible={true} viewportWidth={390} inspectorTier="sheet" />,
    );
    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(true);
    expect(screen.getByTestId("turn-process-sheet")).toBeInTheDocument();

    fireEvent.keyDown(window, { key: ".", ctrlKey: true });
    expect(useChatStore.getState().inspectorOpen).toBe(false);
  });

  it("turns 为空且 inspectorOpen=true（即使 inspectedTurnHeadId 尚未赋值）时自动收起面板", () => {
    seedChat({ messages: [], inspectorOpen: true });
    render(<ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />);
    expect(useChatStore.getState().inspectorOpen).toBe(false);
    expect(screen.queryByTestId("turn-process-docked")).not.toBeInTheDocument();
  });

  it("双向 ProseMarker 跳转：点击过程面板内正文锚点滚动并高亮闪烁对应气泡段落", () => {
    const u1 = makeMsg("u1", "User", [{ type: "text", content: "多段工具回合" }], 1000);
    const a1 = makeMsg(
      "a1",
      "Assistant",
      [
        { type: "thinking", content: "先规划", createdAt: 1000, finishedAt: 2000 },
        { type: "text", content: "第一段中间正文" },
        {
          type: "tool",
          name: "read_file",
          arguments: "{\"path\":\"a.ts\"}",
          content: "ok",
          running: false,
          status: "SUCCEEDED",
        },
        { type: "text", content: "最终结论正文" },
      ],
      1000,
    );
    seedChat({ messages: [u1, a1] });

    const { container } = render(
      <ChatPage connected={true} visible={true} viewportWidth={1280} inspectorTier="docked" />,
    );

    const anchorEl = container.querySelector('[data-prose-anchor="a1:batch:0"]') as HTMLElement;
    expect(anchorEl).not.toBeNull();
    const scrollIntoViewSpy = vi.fn();
    anchorEl.scrollIntoView = scrollIntoViewSpy;

    fireEvent.click(screen.getByTestId("turn-process-pill:a1"));
    const docked = screen.getByTestId("turn-process-docked");
    const markerBtn = within(docked).getByRole("button", { name: /第一段中间正文/ });
    fireEvent.click(markerBtn);

    expect(scrollIntoViewSpy).toHaveBeenCalledTimes(1);
    expect(anchorEl.classList.contains("mio-prose-anchor-flash")).toBe(true);
  });

  it("子视图/页面切换：切到 observer 或 visible=false 时隐藏 floating/sheet 浮层并清空 escapeStack", () => {
    const u1 = makeMsg("u1", "User", [{ type: "text", content: "浮层测试" }], 1000);
    const a1 = makeMsg(
      "a1",
      "Assistant",
      [{ type: "thinking", content: "浮层思考", createdAt: 1000, finishedAt: 3000 }],
      1000,
    );
    seedChat({ messages: [u1, a1] });

    const { rerender } = render(
      <ChatPage connected={true} visible={true} viewportWidth={960} inspectorTier="floating" />,
    );

    fireEvent.click(screen.getByTestId("turn-process-pill:a1"));
    expect(screen.getByTestId("turn-process-floating")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(true);

    // 切至 observer 子视图：隐藏浮层且清空 escapeStack
    act(() => {
      useNavStore.getState().setSessionViewMode("observer");
    });
    expect(screen.queryByTestId("turn-process-floating")).not.toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(false);

    // 切回 chat 后浮层恢复，切换为 sheet 再设 visible=false：同样卸载底板并清空 escapeStack
    act(() => {
      useNavStore.getState().setSessionViewMode("chat");
    });
    expect(screen.getByTestId("turn-process-floating")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(true);

    rerender(
      <ChatPage connected={true} visible={true} viewportWidth={390} inspectorTier="sheet" />,
    );
    expect(screen.getByTestId("turn-process-sheet")).toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(true);

    rerender(
      <ChatPage connected={true} visible={false} viewportWidth={390} inspectorTier="sheet" />,
    );
    expect(screen.queryByTestId("turn-process-sheet")).not.toBeInTheDocument();
    expect(hasActiveEscapeLayer()).toBe(false);
  });
});
