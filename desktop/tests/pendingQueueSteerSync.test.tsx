import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { PendingMessageItem, SessionSnapshot } from "@/api/types";
import { ChatStatusStrip } from "@/features/chat/composer/ChatStatusStrip";
import { dispatchServerEvent } from "@/store/chatServerEvents";
import { resetStreamLifecycle } from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";
import { projectObserverEvent } from "@/store/observerProjector";
import { createEmptyObserverSession } from "@/store/observerTypes";

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makePending(id: string, preview: string, kind = "STEER"): PendingMessageItem {
  return {
    id,
    preview,
    kind,
    source: "USER",
    parts: [{ type: "text", content: preview }],
    texts: [preview],
  };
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

afterEach(() => {
  cleanup();
  resetStreamLifecycle();
  useChatStore.getState().resetForNodeSwitch();
});

describe("BUG-0004: 待发队列 SSE 线性同步、HTTP 版本防覆盖、异常回滚守卫与状态条零幽灵", () => {
  it("反例：runEnqueueMessage 后迟到的 listPendingMessages HTTP 响应绝不复活已被 SSE pending_queue([]) 清空的插话", async () => {
    const steer = makePending("p-steer-1", "排队插话消息");
    useChatStore.setState({
      activeSessionId: "s-1",
      generatingSessions: { "s-1": true },
      pendingQueue: [],
      bannerError: null,
    });

    const staleListGate = deferred<PendingMessageItem[]>();
    const fakeClient = {
      enqueueMessage: vi.fn().mockResolvedValue(true),
      listPendingMessages: vi.fn(() => staleListGate.promise),
    } as unknown as MioBackendClient;

    const enqueuePromise = useChatStore
      .getState()
      .enqueueMessage(fakeClient, [{ type: "text", content: "排队插话消息" }]);

    await vi.waitFor(() => {
      expect(fakeClient.listPendingMessages).toHaveBeenCalledWith("s-1");
    });

    // 在 listPendingMessages 在途期间，服务端先后推送入队与消费完成的权威 SSE pending_queue
    sendSse(fakeClient, { type: "pending_queue", sessionId: "s-1", items: [steer] }, 10);
    expect(useChatStore.getState().pendingQueue).toEqual([steer]);

    sendSse(fakeClient, { type: "pending_queue", sessionId: "s-1", items: [] }, 11);
    expect(useChatStore.getState().pendingQueue).toEqual([]);

    // 迟到的 HTTP GET /pending 返回旧 [steer]，必须因单调版本号不匹配而被丢弃
    staleListGate.resolve([steer]);
    await expect(enqueuePromise).resolves.toBe(true);
    expect(useChatStore.getState().pendingQueue).toEqual([]);
  });

  it("反例：selectSession 中迟到的 watchSession 快照绝不覆盖在途期间到达的更新鲜 SSE pending_queue", async () => {
    const staleSteer = makePending("p-stale", "已消费的旧插话");
    const watchGate = deferred<SessionSnapshot>();
    const fakeClient = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn(() => watchGate.promise),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    const selectPromise = useChatStore.getState().selectSession(fakeClient, "s-watch-race");

    await vi.waitFor(() => {
      expect(fakeClient.watchSession).toHaveBeenCalledWith("s-watch-race");
    });

    // watchSession 在途期间收到最新 SSE pending_queue([])
    sendSse(fakeClient, { type: "pending_queue", sessionId: "s-watch-race", items: [] }, 20);

    // 迟到的 watchSession 携带旧 pending=[staleSteer] 返回，不得复活幽灵条目
    watchGate.resolve({
      sessionId: "s-watch-race",
      running: false,
      pending: [staleSteer],
    });
    await selectPromise;
    expect(useChatStore.getState().pendingQueue).toEqual([]);
  });

  it("正反例：runDeletePending 在切会话或收到更新鲜 SSE 后失败绝不误回滚；无竞态失败时正常回滚并报错", async () => {
    const itemA = makePending("p-a", "待发 A");
    const itemB = makePending("p-b", "待发 B");

    // 1. 反例（收到更新鲜 SSE 后 deletePending 抛错）：绝不复活旧列表
    useChatStore.setState({
      activeSessionId: "s-del-1",
      pendingQueue: [itemA, itemB],
      bannerError: null,
    });
    const delGate1 = deferred<boolean>();
    const client1 = {
      deletePending: vi.fn(() => delGate1.promise),
    } as unknown as MioBackendClient;

    const p1 = useChatStore.getState().deletePending(client1, itemA.id);
    expect(useChatStore.getState().pendingQueue).toEqual([itemB]);

    // 在途期间服务端消费完队列并推空列表
    sendSse(client1, { type: "pending_queue", sessionId: "s-del-1", items: [] }, 30);
    delGate1.reject(new Error("网络波动"));
    await p1;
    expect(useChatStore.getState().pendingQueue).toEqual([]);
    expect(useChatStore.getState().bannerError).toContain("取消排队消息失败");

    // 2. 反例（在途期间切到另一个会话后 deletePending 抛错）：绝不污染新会话队列或横幅
    useChatStore.setState({
      activeSessionId: "s-del-2",
      pendingQueue: [itemA],
      bannerError: null,
    });
    const delGate2 = deferred<boolean>();
    const client2 = {
      deletePending: vi.fn(() => delGate2.promise),
    } as unknown as MioBackendClient;
    const p2 = useChatStore.getState().deletePending(client2, itemA.id);
    useChatStore.setState({ activeSessionId: "s-other", pendingQueue: [], bannerError: null });
    delGate2.reject(new Error("404"));
    await p2;
    expect(useChatStore.getState().activeSessionId).toBe("s-other");
    expect(useChatStore.getState().pendingQueue).toEqual([]);
    expect(useChatStore.getState().bannerError).toBeNull();

    // 3. 正例（无会话切换且无更新鲜事件时 deletePending 抛错）：正确回滚并提示错误
    useChatStore.setState({
      activeSessionId: "s-del-3",
      pendingQueue: [itemA, itemB],
      bannerError: null,
    });
    const client3 = {
      deletePending: vi.fn().mockRejectedValue(new Error("服务端拒绝")),
    } as unknown as MioBackendClient;
    await useChatStore.getState().deletePending(client3, itemA.id);
    expect(useChatStore.getState().pendingQueue).toEqual([itemA, itemB]);
    expect(useChatStore.getState().bannerError).toContain("服务端拒绝");
  });

  it("正反例：SSE terminal 对账清掉漏帧幽灵，但保留 /stop CANCELLED 后服务端合法持有的排队 Turn", async () => {
    const ghostSteer = makePending("p-ghost", "漏收 SSE 的幽灵插话", "STEER");
    const queuedTurn = makePending("p-turn", "停止后保留的排队回合", "TURN");

    // 1. 正例：COMPLETED 终态时前端残留幽灵，服务端已空 → 回查自动清零
    useChatStore.setState({
      activeSessionId: "s-term-1",
      generatingSessions: { "s-term-1": true },
      pendingQueue: [ghostSteer],
    });
    const clientClear = {
      listPendingMessages: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    sendSse(
      clientClear,
      { type: "terminal", sessionId: "s-term-1", runId: "r-1", kind: "COMPLETED" },
      40,
    );
    await vi.waitFor(() => {
      expect(clientClear.listPendingMessages).toHaveBeenCalledWith("s-term-1");
      expect(useChatStore.getState().pendingQueue).toEqual([]);
    });

    // 2. 反例：CANCELLED（/stop）终态时后端仍持有合法排队 Turn → 绝不盲清
    useChatStore.setState({
      activeSessionId: "s-term-2",
      generatingSessions: { "s-term-2": true },
      pendingQueue: [queuedTurn],
    });
    const clientRetain = {
      listPendingMessages: vi.fn().mockResolvedValue([queuedTurn]),
    } as unknown as MioBackendClient;

    sendSse(
      clientRetain,
      { type: "terminal", sessionId: "s-term-2", runId: "r-2", kind: "CANCELLED" },
      41,
    );
    await vi.waitFor(() => {
      expect(clientRetain.listPendingMessages).toHaveBeenCalledWith("s-term-2");
    });
    expect(useChatStore.getState().pendingQueue).toEqual([queuedTurn]);

    // 3. 反例：terminal 回查在途期间收到更新鲜 SSE pending_queue([fresh]) → 迟到空列表绝不覆写
    const freshItem = makePending("p-fresh", "新一轮排队项", "STEER");
    const reconcileGate = deferred<PendingMessageItem[]>();
    useChatStore.setState({
      activeSessionId: "s-term-3",
      generatingSessions: { "s-term-3": true },
      pendingQueue: [ghostSteer],
    });
    const clientRace = {
      listPendingMessages: vi.fn(() => reconcileGate.promise),
    } as unknown as MioBackendClient;
    sendSse(
      clientRace,
      { type: "terminal", sessionId: "s-term-3", runId: "r-3", kind: "COMPLETED" },
      42,
    );
    await vi.waitFor(() => {
      expect(clientRace.listPendingMessages).toHaveBeenCalledWith("s-term-3");
    });
    sendSse(clientRace, { type: "pending_queue", sessionId: "s-term-3", items: [freshItem] }, 43);
    reconcileGate.resolve([]);
    await Promise.resolve();
    expect(useChatStore.getState().pendingQueue).toEqual([freshItem]);
  });

  it("UI 零幽灵：ChatStatusStrip 在浮层展开期间待发清空时瞬间收起且绝不渲染「排队待发（0）」，重入队后默认收起", () => {
    const steer1 = makePending("p-ui-1", "排队插话消息");
    const steer2 = makePending("p-ui-2", "第二条插话");
    const noop = vi.fn().mockResolvedValue(undefined);

    const { rerender, container } = render(
      <ChatStatusStrip
        generating={true}
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[steer1]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );

    const pill = screen.getByRole("button", { name: /我的待发 1/ });
    fireEvent.click(pill);
    expect(screen.getByText("排队待发（1）")).toBeTruthy();
    expect(screen.getByText("排队插话消息")).toBeTruthy();
    expect(screen.getByRole("button", { name: "打断直发" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "取消排队" })).toBeTruthy();

    // 流式仍在进行（liveBanner 仍在），pendingQueue 消费变空：胶囊与浮层同步消失，绝不闪出「排队待发（0）」
    rerender(
      <ChatStatusStrip
        generating={true}
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(screen.queryByText(/我的待发/)).toBeNull();
    expect(screen.queryByText(/排队待发/)).toBeNull();
    expect(screen.queryByRole("button", { name: "打断直发" })).toBeNull();
    expect(screen.queryByRole("button", { name: "取消排队" })).toBeNull();
    expect(screen.getByText("等待模型响应…")).toBeTruthy();

    // 后续再次入队时，浮层保持收起（不被旧 openDetail 残留状态自动弹出）
    rerender(
      <ChatStatusStrip
        generating={true}
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[steer2]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(screen.getByRole("button", { name: /我的待发 1/ })).toBeTruthy();
    expect(screen.queryByText(/排队待发/)).toBeNull();

    // 最终回合结束且队列为空：整个状态条彻底卸载
    rerender(
      <ChatStatusStrip
        generating={false}
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[]}
        onStopAndSendPending={noop}
        onPromotePending={noop}
        onDeletePending={noop}
      />,
    );
    expect(container.firstChild).toBeNull();
  });

  it("Observer 投影同步：pending_queue 清空后 input 节点从 waiting 恢复 done 且计数归零", () => {
    const s0 = createEmptyObserverSession();
    const s1 = projectObserverEvent(s0, {
      seq: 1,
      timestampMs: 1000,
      event: { type: "pending_queue", sessionId: "s-obs", items: [makePending("p-1", "插话")] },
    } as never);
    expect(s1.pendingQueueCount).toBe(1);
    expect(s1.nodes.input.status).toBe("waiting");

    const s2 = projectObserverEvent(s1, {
      seq: 2,
      timestampMs: 2000,
      event: { type: "pending_queue", sessionId: "s-obs", items: [] },
    } as never);
    expect(s2.pendingQueueCount).toBe(0);
    expect(s2.nodes.input.status).toBe("done");
    expect(s2.nodes.input.summary).toBe("输入通道空闲");
  });
});
