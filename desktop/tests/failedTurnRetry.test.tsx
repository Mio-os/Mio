import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, ModelInfo, SessionSnapshot } from "@/api/types";
import { ChatPage } from "@/features/chat/ChatPage";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import { resetStreamLifecycle } from "@/store/chatStreamLifecycle";
import { resolveBannerRetryMessageId, useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";

const TEST_MODEL: ModelInfo = {
  id: "m-mock",
  wireId: "mio-mock-chat",
  name: "Mio Mock Chat",
  providerId: "p-mock",
  providerName: "Mock",
  type: "CHAT",
};

const HTTP_500_ERR =
  "服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/chat/completions";

function textMsg(id: string, role: "User" | "Assistant", content: string): ChatMessage {
  return { id, role, parts: [{ type: "text", content }], createdAt: 1000 };
}

function sendSse(client: MioBackendClient | null, event: Record<string, unknown>, seq = 1) {
  dispatchServerEvent(
    useChatStore.setState,
    useChatStore.getState,
    client,
    { seq, timestampMs: Date.now(), event } as never,
    () => {},
    () => 0,
  );
}

function makeFakeClient(overrides: Record<string, unknown> = {}): MioBackendClient {
  return {
    getUserProfile: vi.fn().mockResolvedValue({
      name: "Mio 用户",
      persona: "",
      hasAvatar: false,
      avatarVersion: "",
    }),
    getWorkspaceHooks: vi.fn().mockResolvedValue({ exists: false, trusted: true, hooks: [] }),
    regenerateMessage: vi.fn().mockResolvedValue("run-retry-1"),
    updateSelection: vi.fn().mockResolvedValue(undefined),
    chooseModel: vi.fn().mockResolvedValue(undefined),
    renameSession: vi.fn().mockResolvedValue(undefined),
    unwatchSession: vi.fn().mockResolvedValue(undefined),
    watchSession: vi.fn().mockResolvedValue({ sessionId: "s-1", running: false, live: null }),
    getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    listSubagentSessions: vi.fn().mockResolvedValue([]),
    listSessions: vi.fn().mockResolvedValue([]),
    listWorkspaces: vi.fn().mockResolvedValue([]),
    listAssistants: vi.fn().mockResolvedValue([]),
    listProviders: vi.fn().mockResolvedValue([]),
    listModels: vi.fn().mockResolvedValue([TEST_MODEL]),
    getSelection: vi.fn().mockResolvedValue({
      modelId: TEST_MODEL.id,
      assistantId: "",
      sessionId: "",
      restoreLastSession: true,
    }),
    getGlobalConfig: vi.fn().mockResolvedValue({}),
    listRuns: vi.fn().mockResolvedValue([]),
    deleteMessage: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  } as unknown as MioBackendClient;
}

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

afterEach(() => {
  cleanup();
  resetStreamLifecycle();
  useChatStore.getState().resetForNodeSwitch();
  useNodeStore.setState({ client: null, status: "disconnected", serverInfo: null });
  useNavStore.setState({ sessionViewMode: "chat" });
});

describe("BUG-0009: 失败回合重试横幅、尾部/中段用户消息重新生成与状态隔离", () => {
  it("正例：http_500 耗尽重试后顶部 alert 横幅展示「重试」与「关闭提示」，尾部用户消息常显操作栏，点横幅重试立即清横幅且不重复用户消息", async () => {
    const client = makeFakeClient();
    const session: ChatSession = {
      id: "s-500",
      title: "测试 http_500",
      modelId: TEST_MODEL.id,
      assistantId: "",
      updatedAt: 1000,
      pinned: false,
    };
    const u1 = textMsg("user_req-500-1", "User", "测试 http_500 故障注入与重试");
    useNodeStore.setState({ client, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-500",
      sessions: [session],
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [u1],
      versions: { [u1.id]: [u1.id] },
      generatingSessions: { "s-500": true },
      liveReply: {
        sessionId: "s-500",
        replyId: "reply-500-1",
        parts: [],
        rev: 0,
        startedAt: 1000,
      },
      bannerError: null,
      bannerErrorRetry: null,
    });

    sendSse(client, {
      type: "display_failed",
      sessionId: "s-500",
      runId: "run-500-1",
      message: HTTP_500_ERR,
    }, 1);
    sendSse(client, {
      type: "display_ended",
      sessionId: "s-500",
      replyId: "reply-500-1",
    }, 2);
    sendSse(client, {
      type: "terminal",
      sessionId: "s-500",
      runId: "run-500-1",
      replyId: "reply-500-1",
      kind: "FAILED",
      message: HTTP_500_ERR,
    }, 3);

    const { container } = render(<ChatPage connected={true} />);

    // 1. 顶部 role="alert" 横幅：截断文本 + title 提示 + 「重试」pill danger xs 按钮 + 「关闭提示」
    const alert = screen.getByRole("alert");
    const msgSpan = within(alert).getByText(HTTP_500_ERR);
    expect(msgSpan).toHaveAttribute("title", HTTP_500_ERR);
    const retryBtn = within(alert).getByRole("button", { name: "重试" });
    expect(retryBtn.className).toContain("mio-btn-danger");
    expect(retryBtn.className).toContain("rounded-[var(--mio-radius-pill)]");
    expect(within(alert).getByRole("button", { name: "关闭提示" })).toBeInTheDocument();

    // 2. 未悬停时，尾部未回复用户消息操作栏常显 opacity-100 且含 重新生成/复制/编辑消息/删除（无 清空此条之后的消息）
    const userNode = container.querySelector(`[data-message-id="${u1.id}"]`) as HTMLElement;
    expect(userNode).not.toBeNull();
    const tailRegenBtn = within(userNode).getByRole("button", { name: "重新生成" });
    expect(tailRegenBtn.parentElement?.className).toContain("opacity-100");
    expect(tailRegenBtn.parentElement?.className).not.toContain("opacity-0");
    expect(within(userNode).getByRole("button", { name: "复制" })).toBeInTheDocument();
    expect(within(userNode).getByRole("button", { name: "编辑消息" })).toBeInTheDocument();
    expect(within(userNode).getByRole("button", { name: "删除" })).toBeInTheDocument();
    expect(within(userNode).queryByRole("button", { name: "清空此条之后的消息" })).toBeNull();

    // 3. 点击顶部横幅「重试」：立即清空错误横幅并触发 regenerate，不重复用户消息
    fireEvent.click(retryBtn);
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(useChatStore.getState().bannerError).toBeNull();
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();
    expect(client.regenerateMessage).toHaveBeenCalledTimes(1);
    const [calledSid, calledMsgId, calledReplyId] = (
      client.regenerateMessage as ReturnType<typeof vi.fn>
    ).mock.calls[0] as [string, string, string];
    expect(calledSid).toBe("s-500");
    expect(calledMsgId).toBe(u1.id);

    // 4. 模拟服务端恢复并完成流式回复
    act(() => {
      sendSse(client, { type: "display_started", sessionId: "s-500", replyId: calledReplyId }, 4);
      sendSse(client, {
        type: "display_parts_delta",
        sessionId: "s-500",
        replyId: calledReplyId,
        rev: 1,
        ops: [{ type: "append_text", index: 0, delta: "[Mio-Mock 回复] 恢复成功" }],
      }, 5);
      sendSse(client, {
        type: "invalidate",
        scope: "messages",
        id: "s-500",
        replyId: calledReplyId,
        message: textMsg(calledReplyId, "Assistant", "[Mio-Mock 回复] 恢复成功"),
        versions: [calledReplyId],
      }, 6);
      sendSse(client, { type: "display_ended", sessionId: "s-500", replyId: calledReplyId }, 7);
      sendSse(client, {
        type: "terminal",
        sessionId: "s-500",
        runId: "run-retry-1",
        replyId: calledReplyId,
        kind: "COMPLETED",
      }, 8);
    });

    const finalMsgs = useChatStore.getState().messages;
    expect(finalMsgs.map((m) => m.role)).toEqual(["User", "Assistant"]);
    expect(finalMsgs.filter((m) => m.role === "User")).toHaveLength(1);
    expect(finalMsgs[1].parts[0]).toEqual({ type: "text", content: "[Mio-Mock 回复] 恢复成功" });
  });

  it("正例：关闭错误横幅后，尾部未回复用户消息仍常显「重新生成」，点击无弹窗直接重答且不重复用户消息", async () => {
    const client = makeFakeClient();
    const u1 = textMsg("u1", "User", "第一轮");
    const a1 = textMsg("a1", "Assistant", "第一轮回复");
    const u2 = textMsg("u2", "User", "第二轮失败消息");
    useNodeStore.setState({ client, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-tail",
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [u1, a1, u2],
      versions: { u1: ["u1"], a1: ["a1"], u2: ["u2"] },
      bannerError: HTTP_500_ERR,
      bannerErrorRetry: { sessionId: "s-tail", error: HTTP_500_ERR },
    });

    const { container } = render(<ChatPage connected={true} />);
    fireEvent.click(within(screen.getByRole("alert")).getByRole("button", { name: "关闭提示" }));
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    // 关闭横幅后，u2 仍是未回复尾部用户消息，操作栏依然 opacity-100 可直接点「重新生成」
    const u2Node = container.querySelector('[data-message-id="u2"]') as HTMLElement;
    const regenBtn = within(u2Node).getByRole("button", { name: "重新生成" });
    expect(regenBtn.parentElement?.className).toContain("opacity-100");

    fireEvent.click(regenBtn);
    expect(screen.queryByText("重新生成并清空后续对话")).not.toBeInTheDocument();
    expect(client.regenerateMessage).toHaveBeenCalledTimes(1);
    expect((client.regenerateMessage as ReturnType<typeof vi.fn>).mock.calls[0][1]).toBe("u2");
    expect(useChatStore.getState().messages.filter((m) => m.id === "u2")).toHaveLength(1);
  });

  it("正反例：中段用户消息操作栏默认悬停显现，点「重新生成」必弹危险确认框；取消零副作用，确认后截断下游并重答", async () => {
    const client = makeFakeClient();
    const u1 = textMsg("u1", "User", "早先提问");
    const a1 = textMsg("a1", "Assistant", "早先回复");
    const u2 = textMsg("u2", "User", "后续提问");
    const a2 = textMsg("a2", "Assistant", "后续回复");
    useNodeStore.setState({ client, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-mid",
      models: [TEST_MODEL],
      selectedModelId: TEST_MODEL.id,
      messages: [u1, a1, u2, a2],
      versions: { u1: ["u1"], a1: ["a1"], u2: ["u2"], a2: ["a2"] },
    });

    const { container } = render(<ChatPage connected={true} />);
    const u1Node = container.querySelector('[data-message-id="u1"]') as HTMLElement;
    const u1RegenBtn = within(u1Node).getByRole("button", { name: "重新生成" });
    expect(u1RegenBtn.parentElement?.className).toContain("opacity-0");
    expect(u1RegenBtn.parentElement?.className).toContain("group-hover:opacity-100");
    expect(within(u1Node).getByRole("button", { name: "清空此条之后的消息" })).toBeInTheDocument();

    // 首次点击弹确认框，点击取消不发送请求且不改动消息列表
    fireEvent.click(u1RegenBtn);
    expect(screen.getByText("重新生成并清空后续对话")).toBeInTheDocument();
    expect(client.regenerateMessage).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.queryByText("重新生成并清空后续对话")).not.toBeInTheDocument();
    expect(client.regenerateMessage).not.toHaveBeenCalled();
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1", "a1", "u2", "a2"]);

    // 再次点击并确认重新生成：立即截断下游并调用 regenerateMessage
    fireEvent.click(u1RegenBtn);
    fireEvent.click(screen.getByRole("button", { name: "确认重新生成" }));
    expect(client.regenerateMessage).toHaveBeenCalledTimes(1);
    expect((client.regenerateMessage as ReturnType<typeof vi.fn>).mock.calls[0][1]).toBe("u1");
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1"]);
    expect(useChatStore.getState().liveReply?.replacingMessageId).toBeNull();
  });

  it("正例边界：纯附件（图片/文档无纯文本）用户消息在空闲非乐观态仍渲染「重新生成」与横幅「重试」", () => {
    const onRegenerate = vi.fn();
    const anchor = { onManualExpand: vi.fn(), onManualCollapse: vi.fn(), enterReading: vi.fn() };
    const imgOnlyUser: ChatMessage = {
      id: "u-img",
      role: "User",
      parts: [{ type: "image", url: "/api/v1/blobs/pic1" }],
      createdAt: 1000,
    };
    const docOnlyUser: ChatMessage = {
      id: "u-doc",
      role: "User",
      parts: [{ type: "document", url: "/api/v1/blobs/doc1", fileName: "report.pdf" }],
      createdAt: 1001,
    };

    const { rerender } = render(
      <ListAnchorProvider value={anchor}>
        <MessageBubble
          message={imgOnlyUser}
          hasDownstreamMessages={false}
          sessionBusy={false}
          onRegenerate={onRegenerate}
        />
      </ListAnchorProvider>,
    );
    const imgRegen = screen.getByRole("button", { name: "重新生成" });
    expect(imgRegen.parentElement?.className).toContain("opacity-100");
    fireEvent.click(imgRegen);
    expect(onRegenerate).toHaveBeenCalledWith("u-img");

    onRegenerate.mockClear();
    rerender(
      <ListAnchorProvider value={anchor}>
        <MessageBubble
          message={docOnlyUser}
          hasDownstreamMessages={true}
          sessionBusy={false}
          onRegenerate={onRegenerate}
        />
      </ListAnchorProvider>,
    );
    fireEvent.click(screen.getByRole("button", { name: "重新生成" }));
    expect(screen.getByText("重新生成并清空后续对话")).toBeInTheDocument();
    expect(onRegenerate).not.toHaveBeenCalled();

    expect(
      resolveBannerRetryMessageId({
        connected: true,
        hasClient: true,
        activeSessionId: "s-att",
        bannerError: HTTP_500_ERR,
        bannerErrorRetry: { sessionId: "s-att", error: HTTP_500_ERR },
        isGenerating: false,
        messages: [imgOnlyUser],
      }),
    ).toBe("u-img");
  });

  it("反例：非回合错误（切模型/改名/预检拒收/运维错误覆写）、纯开场白、断连、生成中、尾部摘要与 optimistic-* 严禁显示「重试」或「重新生成」", async () => {
    const client = makeFakeClient({
      chooseModel: vi.fn().mockRejectedValueOnce(new Error("模型不可用")).mockResolvedValue(undefined),
      renameSession: vi.fn().mockRejectedValue(new Error(HTTP_500_ERR)),
      sendMessage: vi.fn().mockResolvedValue({
        accepted: false,
        sessionId: "s-neg",
        runId: "",
        queued: false,
        message: "配额超限被拒",
      }),
    });
    const u1 = textMsg("u-neg-1", "User", "正常用户消息");
    useNodeStore.setState({ client, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-neg",
      sessions: [
        {
          id: "s-neg",
          title: "Neg",
          modelId: TEST_MODEL.id,
          assistantId: "",
          updatedAt: 1000,
          pinned: false,
        },
      ],
      models: [TEST_MODEL, { ...TEST_MODEL, id: "m-2", name: "M2" }],
      selectedModelId: TEST_MODEL.id,
      messages: [u1],
      versions: { [u1.id]: [u1.id] },
    });

    const { rerender } = render(<ChatPage connected={true} />);

    // 1) 模型切换失败 -> 无「重试」
    await act(async () => {
      await useChatStore.getState().selectModel(client, "m-2");
    });
    expect(screen.getByRole("alert")).toHaveTextContent("切换模型失败");
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();

    // 2) 先有可重试 display_failed，随后会话改名失败覆写（哪怕报错文案完全一致！）-> 必须清掉 bannerErrorRetry，严禁显示「重试」
    act(() => {
      sendSse(client, {
        type: "display_failed",
        sessionId: "s-neg",
        runId: "run-neg",
        message: HTTP_500_ERR,
      }, 1);
    });
    expect(within(screen.getByRole("alert")).getByRole("button", { name: "重试" })).toBeInTheDocument();
    await act(async () => {
      await useChatStore.getState().renameSession(client, "s-neg", "新标题");
    });
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();

    // 纵深防线：即便外部误将 bannerError 覆写为不同文案而漏清 bannerErrorRetry，纯函数也不允许显示「重试」
    expect(
      resolveBannerRetryMessageId({
        connected: true,
        hasClient: true,
        activeSessionId: "s-neg",
        bannerError: "其他运维错误",
        bannerErrorRetry: { sessionId: "s-neg", error: HTTP_500_ERR },
        isGenerating: false,
        messages: [u1],
      }),
    ).toBeNull();

    // 3) sendMessage accepted=false 预检拒收 -> 无「重试」
    await act(async () => {
      useChatStore.setState({ selectedModelId: TEST_MODEL.id });
      await useChatStore.getState().sendMessage(client, "被拒消息");
    });
    expect(screen.getByRole("alert")).toHaveTextContent("配额超限被拒");
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();

    // 4) 纯开场白会话（无 User 消息）-> 即使强置 bannerErrorRetry 也无「重试」和「重新生成」
    act(() => {
      useChatStore.setState({
        messages: [textMsg("g1", "Assistant", "欢迎来到 Mio")],
        versions: { g1: ["g1", "g2"] },
        bannerError: HTTP_500_ERR,
        bannerErrorRetry: { sessionId: "s-neg", error: HTTP_500_ERR },
      });
    });
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();
    expect(screen.queryByRole("button", { name: "重新生成" })).toBeNull();

    // 5) 断连态 connected=false -> 即使有可重试错误与尾部用户消息，也无横幅「重试」与用户「重新生成」
    act(() => {
      useChatStore.setState({
        messages: [u1],
        versions: { [u1.id]: [u1.id] },
        bannerError: HTTP_500_ERR,
        bannerErrorRetry: { sessionId: "s-neg", error: HTTP_500_ERR },
      });
    });
    rerender(<ChatPage connected={false} />);
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();
    expect(screen.queryByRole("button", { name: "重新生成" })).toBeNull();

    // 6) 生成中 generatingSessions[sid]=true -> 无横幅「重试」与用户「重新生成」
    act(() => {
      useChatStore.setState({ generatingSessions: { "s-neg": true } });
    });
    rerender(<ChatPage connected={true} />);
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();
    expect(screen.queryByRole("button", { name: "重新生成" })).toBeNull();

    // 7) 尾部 summary 消息 -> 无横幅「重试」与「重新生成」
    const summaryMsg: ChatMessage = {
      id: "sum-1",
      role: "Assistant",
      parts: [{ type: "summary", content: "压缩摘要" }],
      createdAt: 1002,
    };
    act(() => {
      useChatStore.setState({
        generatingSessions: {},
        messages: [u1, summaryMsg],
        versions: { [u1.id]: [u1.id], "sum-1": ["sum-1"] },
        bannerError: HTTP_500_ERR,
        bannerErrorRetry: { sessionId: "s-neg", error: HTTP_500_ERR },
      });
    });
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();

    // 8) optimistic-* 用户消息 -> 无横幅「重试」与用户「重新生成」
    const optMsg = textMsg("optimistic-123", "User", "乐观占位");
    act(() => {
      useChatStore.setState({
        messages: [optMsg],
        versions: {},
        bannerError: HTTP_500_ERR,
        bannerErrorRetry: { sessionId: "s-neg", error: HTTP_500_ERR },
      });
    });
    expect(within(screen.getByRole("alert")).queryByRole("button", { name: "重试" })).toBeNull();
    expect(screen.queryByRole("button", { name: "重新生成" })).toBeNull();
    await act(async () => {
      await useChatStore.getState().regenerateMessage(client, "optimistic-123");
    });
    expect(client.regenerateMessage).not.toHaveBeenCalled();
  });

  it("状态生命周期卫生：所有切换/清理/新回合动作必清 bannerErrorRetry；新建快失败记录 retry；regenerate 回滚保留可重试横幅", async () => {
    const client = makeFakeClient({
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    });
    const seedRetry = () => {
      useChatStore.setState({
        activeSessionId: "s-life",
        messages: [textMsg("u-life", "User", "hello")],
        bannerError: HTTP_500_ERR,
        bannerErrorRetry: { sessionId: "s-life", error: HTTP_500_ERR },
        models: [TEST_MODEL],
        selectedModelId: TEST_MODEL.id,
      });
    };

    // clearError / resetForNodeSwitch / startNewChat / selectSession(null & non-null) / hydrateFromClient / deleteMessage / display_started / terminal(COMPLETED)
    seedRetry();
    useChatStore.getState().clearError();
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    useChatStore.getState().resetForNodeSwitch();
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    useChatStore.getState().startNewChat();
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    await useChatStore.getState().selectSession(client, null);
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();
    expect(useChatStore.getState().bannerError).toBeNull();

    seedRetry();
    await useChatStore.getState().selectSession(client, "s-other");
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    await useChatStore.getState().hydrateFromClient(client);
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    await useChatStore.getState().deleteMessage(client, "u-life");
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    sendSse(client, { type: "display_started", sessionId: "s-life", replyId: "r-new" }, 10);
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    seedRetry();
    sendSse(client, { type: "terminal", sessionId: "s-life", runId: "run-ok", kind: "COMPLETED" }, 11);
    expect(useChatStore.getState().bannerErrorRetry).toBeNull();

    // 新建会话快失败（activeSessionId=null 期间 SSE 先到 display_failed）：consumePendingSessionError 必须同步写入 bannerErrorRetry 且对账掉 optimistic-*
    resetStreamLifecycle();
    useChatStore.getState().resetForNodeSwitch();
    useChatStore.setState({ models: [TEST_MODEL], selectedModelId: TEST_MODEL.id });
    const sendGate = deferred<{ accepted: boolean; sessionId: string; runId: string; queued: boolean }>();
    let capturedReqId = "";
    const fastClient = makeFakeClient({
      sendMessage: vi.fn((req: { requestId?: string }) => {
        capturedReqId = req.requestId || "req-ff";
        return sendGate.promise;
      }),
      watchSession: vi.fn(async (): Promise<SessionSnapshot> => ({
        sessionId: "s-fast-500",
        running: false,
        live: null,
      })),
      getTimeline: vi.fn(async () => ({
        messages: [textMsg(`user_${capturedReqId}`, "User", "快失败首轮")],
        versions: { [`user_${capturedReqId}`]: [`user_${capturedReqId}`] },
      })),
    });

    const p = useChatStore.getState().sendMessage(fastClient, "快失败首轮");
    await vi.waitFor(() => expect(fastClient.sendMessage).toHaveBeenCalledTimes(1));
    sendSse(fastClient, {
      type: "display_failed",
      sessionId: "s-fast-500",
      runId: "run-ff",
      message: HTTP_500_ERR,
    }, 20);
    sendSse(fastClient, {
      type: "terminal",
      sessionId: "s-fast-500",
      runId: "run-ff",
      kind: "FAILED",
      message: HTTP_500_ERR,
    }, 21);
    sendGate.resolve({ accepted: true, sessionId: "s-fast-500", runId: "run-ff", queued: false });
    await p;

    const afterFast = useChatStore.getState();
    expect(afterFast.activeSessionId).toBe("s-fast-500");
    expect(afterFast.bannerError).toBe(HTTP_500_ERR);
    expect(afterFast.bannerErrorRetry).toEqual({ sessionId: "s-fast-500", error: HTTP_500_ERR });
    expect(afterFast.messages.every((m) => !m.id.startsWith("optimistic-"))).toBe(true);

    // runRegenerateMessage 拒收（runId=null）与异常回滚：原子清 generatingSessions/liveReply、无重复还原 messages、保留可重试 bannerErrorRetry
    const nullRegenClient = makeFakeClient({
      regenerateMessage: vi.fn().mockResolvedValue(null),
    });
    const uKeep = textMsg("u-rb", "User", "回滚保留");
    useChatStore.setState({
      activeSessionId: "s-rb",
      messages: [uKeep],
      versions: { "u-rb": ["u-rb"] },
      generatingSessions: {},
      liveReply: null,
      bannerError: HTTP_500_ERR,
      bannerErrorRetry: { sessionId: "s-rb", error: HTTP_500_ERR },
    });
    await useChatStore.getState().regenerateMessage(nullRegenClient, "u-rb");
    const afterNullRb = useChatStore.getState();
    expect(afterNullRb.generatingSessions["s-rb"]).toBeUndefined();
    expect(afterNullRb.liveReply).toBeNull();
    expect(afterNullRb.messages.map((m) => m.id)).toEqual(["u-rb"]);
    expect(afterNullRb.bannerErrorRetry).toEqual({
      sessionId: "s-rb",
      error: "未能开始重新生成（当前会话正忙或目标不可重生成）",
    });

    const failRegenClient = makeFakeClient({
      regenerateMessage: vi.fn().mockRejectedValue(new Error("网络短暂抖动")),
    });
    await useChatStore.getState().regenerateMessage(failRegenClient, "u-rb");
    const afterRb = useChatStore.getState();
    expect(afterRb.generatingSessions["s-rb"]).toBeUndefined();
    expect(afterRb.liveReply).toBeNull();
    expect(afterRb.messages.map((m) => m.id)).toEqual(["u-rb"]);
    expect(afterRb.bannerError).toBe("网络短暂抖动");
    expect(afterRb.bannerErrorRetry).toEqual({ sessionId: "s-rb", error: "网络短暂抖动" });

    // 反例竞态：regenerate 截断广播触发的慢 getTimeline 绝不覆写已通过 SSE 落库的新助手回复
    const staleTlGate = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const raceClient = makeFakeClient({
      getTimeline: vi.fn(() => staleTlGate.promise),
    });
    const uRace = textMsg("u-race", "User", "极速重试");
    useChatStore.setState({
      activeSessionId: "s-race",
      messages: [uRace],
      versions: { "u-race": ["u-race"] },
      generatingSessions: { "s-race": true },
      liveReply: {
        sessionId: "s-race",
        replyId: "r-race",
        parts: [],
        rev: 0,
        startedAt: 1000,
      },
    });
    sendSse(raceClient, { type: "invalidate", scope: "messages", id: "s-race" }, 30);
    sendSse(raceClient, {
      type: "invalidate",
      scope: "messages",
      id: "s-race",
      replyId: "r-race",
      message: textMsg("r-race", "Assistant", "[Mio-Mock 回复] 极速落库"),
      versions: ["r-race"],
    }, 31);
    staleTlGate.resolve({ messages: [uRace], versions: { "u-race": ["u-race"] } });
    await Promise.resolve();
    await Promise.resolve();
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u-race", "r-race"]);
  });
});
