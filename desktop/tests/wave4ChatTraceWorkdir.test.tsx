import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { NetworkLogEntry, SessionLogRecord } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession } from "@/api/types";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { SessionTraceView } from "@/features/chat/views/SessionTraceView";
import {
  buildTraceTurns,
  filterSessionNetworkLogs,
  formatTraceTurnReason,
  isErrorTraceTurnReason,
} from "@/features/chat/views/traceModel";
import { HostDirectoryBrowserPanel } from "@/shared/hostfs/HostDirectoryBrowserPanel";
import { runSendMessage } from "@/store/chatMessageActions";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import { useChatStore } from "@/store/chatStore";
import { reconcileServerTimeline } from "@/store/chatTimelineMerge";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  useChatStore.setState({
    activeSessionId: null,
    activeWorkspaceId: null,
    sessions: [],
    models: [],
    selectedModelId: null,
    messages: [],
    versions: {},
    generatingSessions: {},
    liveReply: null,
    liveView: null,
    activeRunId: null,
    bannerError: null,
  });
  usePageCacheStore.setState({
    nodeId: "",
    sessionLogs: {},
    networkLogs: [],
    networkLogsUpdatedAt: 0,
  });
  useNodeStore.setState({
    client: null,
    activeNodeId: "",
  });
});

function makeMsg(id: string, role: "User" | "Assistant", content: string): ChatMessage {
  return { id, role, parts: [{ type: "text", content }], createdAt: 1000 };
}

function makeNetEntry(overrides: Partial<NetworkLogEntry> & { id: string; url: string }): NetworkLogEntry {
  return {
    timestamp: 10_000,
    method: "POST",
    requestHeaders: {},
    responseCode: 200,
    responseHeaders: {},
    responseBodyTruncated: false,
    responseBodyBytes: 128,
    responseBodyDone: true,
    responseBodyStatus: "EOF",
    durationMs: 42,
    ...overrides,
  };
}

describe("Wave 4 — #3 会话轨迹轮次归并与状态中文化", () => {
  it("正例：同一 runId 的 turn_before / turn/start / 请求 / turn/end / turn_committed 严格归并为 1 轮且状态为「完成」", () => {
    const records: SessionLogRecord[] = [
      {
        seq: 1,
        ts: 1000,
        type: "hook/run",
        payload: { hookId: "workspace-hook", event: "turn_before", outcome: "ALLOW", durationMs: 5, runId: "run-1" },
      },
      {
        seq: 2,
        ts: 1010,
        type: "turn/start",
        payload: { runId: "run-1", modelWireId: "mio-mock-chat", provider: "MockLocal" },
      },
      {
        seq: 3,
        ts: 1020,
        type: "request/start",
        payload: { runId: "run-1", requestId: "req-1", model: "mio-mock-chat", provider: "MockLocal" },
      },
      {
        seq: 4,
        ts: 1200,
        type: "request/end",
        payload: { runId: "run-1", requestId: "req-1", model: "mio-mock-chat", durationMs: 180, input: 12, output: 24 },
      },
      {
        seq: 5,
        ts: 1210,
        type: "turn/end",
        payload: { runId: "run-1", reason: "completed", steps: 1, durationMs: 200 },
      },
      {
        seq: 6,
        ts: 1225,
        type: "hook/run",
        payload: { hookId: "workspace-hook", event: "turn_committed", outcome: "ALLOW", durationMs: 4, runId: "run-1" },
      },
    ];

    const turns = buildTraceTurns(records);
    expect(turns).toHaveLength(1);
    expect(turns[0].index).toBe(1);
    expect(turns[0].runId).toBe("run-1");
    expect(turns[0].model).toBe("mio-mock-chat");
    expect(formatTraceTurnReason(turns[0].reason)).toBe("完成");
    expect(isErrorTraceTurnReason(turns[0].reason)).toBe(false);
    expect(turns[0].spans.some((s) => s.sublabel?.includes("turn_before"))).toBe(true);
    expect(turns[0].spans.some((s) => s.sublabel?.includes("turn_committed"))).toBe(true);
    expect(turns[0].spans.some((s) => s.category === "llm")).toBe(true);
  });

  it("正例：兼容无 runId 的旧日志，前后钩子仍归并到单轮", () => {
    const legacyRecords: SessionLogRecord[] = [
      { seq: 1, ts: 2000, type: "hook/run", payload: { hookId: "legacy", event: "turn_before", outcome: "ALLOW" } },
      { seq: 2, ts: 2010, type: "turn/start", payload: { modelWireId: "gpt-legacy" } },
      { seq: 3, ts: 2100, type: "turn/end", payload: { reason: "completed" } },
      { seq: 4, ts: 2110, type: "hook/run", payload: { hookId: "legacy", event: "turn_committed", outcome: "ALLOW" } },
    ];
    const turns = buildTraceTurns(legacyRecords);
    expect(turns).toHaveLength(1);
    expect(formatTraceTurnReason(turns[0].reason)).toBe("完成");
  });

  it("反例：不同 runId 的多轮对话保持独立拆分，且全部异常/中止/熔断/拦截状态准确中文化", () => {
    const records: SessionLogRecord[] = [
      { seq: 1, ts: 1000, type: "turn/start", payload: { runId: "run-a", modelWireId: "m1" } },
      { seq: 2, ts: 1100, type: "turn/end", payload: { runId: "run-a", reason: "completed" } },
      { seq: 3, ts: 2000, type: "hook/run", payload: { hookId: "guard", event: "turn_before", outcome: "BLOCK", runId: "run-b" } },
      { seq: 4, ts: 2010, type: "turn/end", payload: { runId: "run-b", reason: "blocked", error: "插件钩子拦截了本次回合" } },
    ];
    const turns = buildTraceTurns(records);
    expect(turns).toHaveLength(2);
    // buildTraceTurns 按最新在前倒序返回
    expect(turns[0].runId).toBe("run-b");
    expect(formatTraceTurnReason(turns[0].reason)).toBe("已拦截");
    expect(isErrorTraceTurnReason(turns[0].reason)).toBe(true);
    expect(turns[1].runId).toBe("run-a");
    expect(formatTraceTurnReason(turns[1].reason)).toBe("完成");

    expect(formatTraceTurnReason("running")).toBe("运行中");
    expect(formatTraceTurnReason("aborted")).toBe("中止");
    expect(formatTraceTurnReason("failed")).toBe("失败");
    expect(formatTraceTurnReason("doom_loop_tripped")).toBe("死循环已熔断");
    expect(formatTraceTurnReason("blocked")).toBe("已拦截");
    expect(isErrorTraceTurnReason("failed")).toBe(true);
    expect(isErrorTraceTurnReason("doom_loop_tripped")).toBe(true);
    expect(isErrorTraceTurnReason("aborted")).toBe(false);
    expect(isErrorTraceTurnReason("running")).toBe(false);
  });

  it("渲染校验：SessionTraceView 显示「执行瀑布流 (1 轮)」与中文「完成」，不泄露英文 running", () => {
    usePageCacheStore.setState({
      nodeId: "node-1",
      sessionLogs: {
        "s-trace": {
          updatedAt: Date.now(),
          records: [
            { seq: 1, ts: 1000, type: "hook/run", payload: { hookId: "h1", event: "turn_before", outcome: "ALLOW", runId: "r-1" } },
            { seq: 2, ts: 1010, type: "turn/start", payload: { runId: "r-1", modelWireId: "mio-mock-chat" } },
            { seq: 3, ts: 1050, type: "turn/end", payload: { runId: "r-1", reason: "completed" } },
            { seq: 4, ts: 1060, type: "hook/run", payload: { hookId: "h1", event: "turn_committed", outcome: "ALLOW", runId: "r-1" } },
          ],
        },
      },
      networkLogs: [],
    });

    const { container } = render(<SessionTraceView sessionId="s-trace" visible={true} />);
    expect(screen.getByText("执行瀑布流 (1 轮)")).toBeInTheDocument();
    expect(screen.getByText("完成")).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/\brunning\b/i);
  });
});

describe("Wave 4 — #4 新建对话首条用户消息操作栏与乐观消息对账", () => {
  it("反例与正例：服务端未落库时保留乐观气泡防闪烁；落库后立即替换为真实消息并保留在途 SSE 助手回复", () => {
    const optUser = makeMsg("optimistic-u1", "User", "首条消息");
    const sseAssistant = makeMsg("asst-1", "Assistant", "流式回复已完成");

    // 反例：服务端时间线尚无该用户消息 -> 不覆盖、不闪丢
    const pending = reconcileServerTimeline([optUser], {}, [], {}, "user_req-1");
    expect(pending.reconciled).toBe(false);
    expect(pending.messages).toEqual([optUser]);

    // 正例：服务端已落库 user_req-1，但尚未包含 SSE 刚提交的 asst-1 -> 替换 optimistic 且保留 asst-1
    const serverUser = makeMsg("user_req-1", "User", "首条消息");
    const merged = reconcileServerTimeline(
      [optUser, sseAssistant],
      {},
      [serverUser],
      { "user_req-1": ["user_req-1"] },
      "user_req-1",
    );
    expect(merged.reconciled).toBe(true);
    expect(merged.messages.map((m) => m.id)).toEqual(["user_req-1", "asst-1"]);
    expect(merged.messages.some((m) => m.id.startsWith("optimistic-"))).toBe(false);
  });

  it("竞态回归：新建对话懒建会话时错过早期 User Invalidate，runSendMessage 与终态事件均能自愈消除 optimistic-*", async () => {
    const getTimeline = vi
      .fn()
      .mockResolvedValueOnce({
        messages: [makeMsg("user_srv-1", "User", "新建首条消息")],
        versions: { "user_srv-1": ["user_srv-1"] },
      });
    const fakeClient = {
      sendMessage: vi.fn().mockResolvedValue({
        accepted: true,
        sessionId: "s-lazy-new",
        runId: "run-lazy-1",
      }),
      watchSession: vi.fn().mockResolvedValue({
        running: true,
        approvals: [],
        questions: [],
      }),
      listSessions: vi.fn().mockResolvedValue([
        { id: "s-lazy-new", title: "新建首条消息", createdAt: 1, updatedAt: 2 },
      ]),
      getTimeline,
      updateSelection: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: null,
      models: [{ id: "m-1", name: "Mock", wireId: "mio-mock-chat", providerId: "p-1" } as never],
      selectedModelId: "m-1",
      sessions: [],
      messages: [],
      versions: {},
      generatingSessions: {},
    });

    await runSendMessage(useChatStore.setState, useChatStore.getState, fakeClient, "新建首条消息");

    const stateAfterSend = useChatStore.getState();
    expect(stateAfterSend.activeSessionId).toBe("s-lazy-new");
    expect(stateAfterSend.messages.map((m) => m.id)).toEqual(["user_srv-1"]);
    expect(stateAfterSend.messages.some((m) => m.id.startsWith("optimistic-"))).toBe(false);

    // 兜底验证：即使 optimistic-* 意外残留到助手提交/terminal，dispatchServerEvent 仍触发自愈
    const healTimeline = vi.fn().mockResolvedValue({
      messages: [
        makeMsg("user_srv-2", "User", "兜底消息"),
        makeMsg("asst-2", "Assistant", "回复内容"),
      ],
      versions: { "user_srv-2": ["user_srv-2"], "asst-2": ["asst-2"] },
    });
    const healClient = { getTimeline: healTimeline } as unknown as MioBackendClient;
    useChatStore.setState({
      activeSessionId: "s-heal",
      messages: [makeMsg("optimistic-stuck", "User", "兜底消息")],
      versions: {},
    });

    dispatchServerEvent(
      useChatStore.setState,
      useChatStore.getState,
      healClient,
      {
        seq: 9,
        timestampMs: Date.now(),
        event: { type: "terminal", sessionId: "s-heal", kind: "COMPLETED" },
      },
      () => {},
    );

    await waitFor(() => {
      expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["user_srv-2", "asst-2"]);
    });
  });

  it("组件正反例：optimistic 用户气泡隐藏编辑/清空/删除，真实落库后完整渲染 4 个操作按钮", () => {
    const anchor = { onManualExpand: vi.fn(), onManualCollapse: vi.fn(), enterReading: vi.fn() };
    const { rerender } = render(
      <ListAnchorProvider value={anchor}>
        <MessageBubble
          message={makeMsg("optimistic-123", "User", "刚发出的消息")}
          hasDownstreamMessages={true}
          sessionBusy={false}
          onEditMessage={async () => true}
          onResetAfter={() => {}}
          onDelete={() => {}}
        />
      </ListAnchorProvider>,
    );

    // 反例：optimistic 期间仅剩复制
    expect(screen.getByRole("button", { name: "复制" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "编辑消息" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "清空此条之后的消息" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "删除" })).not.toBeInTheDocument();

    // 正例：真实服务端消息 ID 渲染全部 4 个按钮
    rerender(
      <ListAnchorProvider value={anchor}>
        <MessageBubble
          message={makeMsg("user_req-123", "User", "刚发出的消息")}
          hasDownstreamMessages={true}
          sessionBusy={false}
          onEditMessage={async () => true}
          onResetAfter={() => {}}
          onDelete={() => {}}
        />
      </ListAnchorProvider>,
    );

    expect(screen.getByRole("button", { name: "复制" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "编辑消息" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "清空此条之后的消息" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "删除" })).toBeInTheDocument();
  });
});

describe("Wave 4 — #21 侧栏会话语义化 button 与零嵌套无障碍", () => {
  const sampleSessions: ChatSession[] = [
    { id: "s-1", title: "Rust 所有权总结", createdAt: Date.now(), updatedAt: Date.now(), pinned: false },
    { id: "s-2", title: "轨迹与目录验证", createdAt: Date.now() - 1000, updatedAt: Date.now() - 1000, pinned: false },
  ];

  it("正例与反例：每条会话主交互元素为语义化 <button>，当前激活带 aria-current=page，且严禁嵌套子 <button>", () => {
    const onSelect = vi.fn();
    const onDelete = vi.fn();

    const { container } = render(
      <ChatSidebar
        workspaces={[{ id: "ws-1", name: "默认工作区", path: "D:\\work" } as never]}
        activeWorkspaceId="ws-1"
        sessions={sampleSessions}
        activeSessionId="s-1"
        activePage="chat"
        generatingSessions={{}}
        connected={true}
        onSelectWorkspace={() => {}}
        onCreateWorkspace={async () => null}
        onRenameWorkspace={() => {}}
        onDeleteWorkspace={() => {}}
        onSelectSession={onSelect}
        onRenameSession={() => {}}
        onTogglePin={() => {}}
        onBranchSession={() => {}}
        onDeleteSession={onDelete}
        onBatchPinSessions={() => {}}
        onBatchDeleteSessions={() => {}}
      />,
    );

    const btn1 = screen.getByRole("button", { name: "Rust 所有权总结" });
    const btn2 = screen.getByRole("button", { name: "轨迹与目录验证" });
    expect(btn1.tagName).toBe("BUTTON");
    expect(btn2.tagName).toBe("BUTTON");
    expect(btn1).toHaveAttribute("aria-current", "page");
    expect(btn2).not.toHaveAttribute("aria-current");

    fireEvent.click(btn2);
    expect(onSelect).toHaveBeenCalledWith("s-2");

    // 强反例校验：整个侧栏不允许出现任何 <button> 嵌套 <button>
    const allButtons = Array.from(container.querySelectorAll("button"));
    for (const btn of allButtons) {
      expect(btn.querySelector("button")).toBeNull();
    }

    // 悬停或键盘焦点进入时快捷操作栏应配置 group-focus-within:flex 且可直接点击
    const deleteBtns = screen.getAllByRole("button", { name: "删除会话" });
    expect(deleteBtns).toHaveLength(2);
    expect(deleteBtns[0].parentElement?.className).toContain("group-focus-within:flex");
    fireEvent.click(deleteBtns[0]);
    expect(onDelete).toHaveBeenCalledWith("s-1");
  });
});

describe("Wave 4 — #22 会话轨迹网络请求严格按当前会话隔离", () => {
  const globalAndCrossSessionLogs: NetworkLogEntry[] = [
    makeNetEntry({
      id: "net-global-models",
      method: "GET",
      url: "http://127.0.0.1:9999/v1/models",
      sessionId: null,
      runId: null,
    }),
    makeNetEntry({
      id: "net-sess-a",
      url: "http://127.0.0.1:9999/v1/chat/completions#sessionA",
      sessionId: "s-a",
      runId: "run-a",
    }),
    makeNetEntry({
      id: "net-sess-b",
      url: "http://127.0.0.1:9999/v1/chat/completions#sessionB",
      sessionId: "s-b",
      runId: "run-b",
    }),
    makeNetEntry({
      id: "net-legacy-b",
      url: "http://127.0.0.1:9999/v1/chat/completions#legacyB",
      runId: "run-b-legacy",
    }),
  ];

  it("正反例：仅保留当前会话请求（含旧节点 runId 兼容），严格剔除其他会话与设置页全局请求", () => {
    const recordsB: SessionLogRecord[] = [
      { seq: 1, ts: 1000, type: "turn/start", payload: { runId: "run-b" } },
      { seq: 2, ts: 2000, type: "turn/start", payload: { runId: "run-b-legacy" } },
    ];

    const filteredB = filterSessionNetworkLogs(globalAndCrossSessionLogs, recordsB, "s-b");
    expect(filteredB.map((e) => e.id)).toEqual(["net-sess-b", "net-legacy-b"]);

    // 反例：空白新会话或未选中会话必须返回 0 条，不得混入全局或旧会话请求
    expect(filterSessionNetworkLogs(globalAndCrossSessionLogs, [], "s-blank")).toEqual([]);
    expect(filterSessionNetworkLogs(globalAndCrossSessionLogs, recordsB, null)).toEqual([]);
  });

  it("UI 渲染校验：会话 B 轨迹网络请求仅计数并展示会话 B；空白会话显示 网络请求 (0)", () => {
    usePageCacheStore.setState({
      nodeId: "node-1",
      sessionLogs: {
        "s-b": { updatedAt: Date.now(), records: [{ seq: 1, ts: 1000, type: "turn/start", payload: { runId: "run-b" } }] },
        "s-blank": { updatedAt: Date.now(), records: [] },
      },
      networkLogs: globalAndCrossSessionLogs.slice(0, 3),
    });

    const { rerender } = render(<SessionTraceView sessionId="s-b" visible={true} />);
    expect(screen.getByText("网络请求 (1)")).toBeInTheDocument();
    fireEvent.click(screen.getByText("网络请求 (1)"));
    expect(screen.getByText("http://127.0.0.1:9999/v1/chat/completions#sessionB")).toBeInTheDocument();
    expect(screen.queryByText("http://127.0.0.1:9999/v1/chat/completions#sessionA")).not.toBeInTheDocument();
    expect(screen.queryByText("http://127.0.0.1:9999/v1/models")).not.toBeInTheDocument();

    rerender(<SessionTraceView sessionId="s-blank" visible={true} />);
    expect(screen.getByText("网络请求 (0)")).toBeInTheDocument();
  });
});

describe("Wave 4 — #23 工作目录弹窗长路径面包屑自动滚至末尾", () => {
  it("正反例：长路径打开及切换目录时自动滚至最右端展示当前层级，短路径保持 scrollLeft=0", () => {
    const longPath = "D:\\Users\\Developer\\Projects\\MineChat\\data\\workenv\\default";
    const { rerender } = render(
      <HostDirectoryBrowserPanel
        title="工作目录"
        loaded={true}
        loading={false}
        creating={false}
        roots={{ defaultPath: longPath, roots: [] }}
        listing={{ currentPath: longPath, parentPath: "D:\\Users\\Developer\\Projects\\MineChat\\data\\workenv", canCreate: true, entries: [] }}
        onBrowse={() => {}}
        onRefresh={() => {}}
        onCreateDirectory={async () => {}}
      />,
    );

    const crumbBar = screen.getByLabelText("当前路径");
    Object.defineProperty(crumbBar, "scrollWidth", { configurable: true, value: 760 });
    Object.defineProperty(crumbBar, "clientWidth", { configurable: true, value: 260 });

    // 路径变化触发自动滚到末尾 (760 - 260 = 500)
    const subPath = `${longPath}\\subdir`;
    rerender(
      <HostDirectoryBrowserPanel
        title="工作目录"
        loaded={true}
        loading={false}
        creating={false}
        roots={{ defaultPath: longPath, roots: [] }}
        listing={{ currentPath: subPath, parentPath: longPath, canCreate: true, entries: [] }}
        onBrowse={() => {}}
        onRefresh={() => {}}
        onCreateDirectory={async () => {}}
      />,
    );
    expect(crumbBar.scrollLeft).toBe(500);
    expect(screen.getByRole("button", { name: "subdir" })).toHaveAttribute("aria-current", "location");

    // 反例边界：短路径 scrollWidth <= clientWidth 时归零不出现负值
    Object.defineProperty(crumbBar, "scrollWidth", { configurable: true, value: 180 });
    rerender(
      <HostDirectoryBrowserPanel
        title="工作目录"
        loaded={true}
        loading={false}
        creating={false}
        roots={{ defaultPath: "D:\\", roots: [] }}
        listing={{ currentPath: "D:\\", parentPath: null, canCreate: true, entries: [] }}
        onBrowse={() => {}}
        onRefresh={() => {}}
        onCreateDirectory={async () => {}}
      />,
    );
    expect(crumbBar.scrollLeft).toBe(0);
  });
});
