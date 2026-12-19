import { cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, ModelInfo } from "@/api/types";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { resetChatServerEventState } from "@/store/chatServerEvents";
import { resetStreamLifecycle } from "@/store/chatStreamLifecycle";
import { useChatStore } from "@/store/chatStore";
import {
  notifyNodeScopeReset,
  readNodeLastWorkspaceId,
  writeNodeLastWorkspaceId,
} from "@/store/nodeScopeReset";

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeMsg(
  id: string,
  role: "User" | "Assistant",
  text: string,
  slotOrder = 0,
): ChatMessage {
  return {
    id,
    role,
    parts: [{ type: "text", content: text }],
    slotOrder,
    versionIndex: 0,
    isSelected: true,
    source: "user",
    createdAt: slotOrder || 1000,
  };
}

function makeModel(id: string): ModelInfo {
  return {
    id,
    wireId: id,
    name: id,
    providerId: "p1",
    providerName: "OpenAI",
    type: "CHAT",
    inputModalities: ["TEXT"],
    outputModalities: ["TEXT"],
    contextTokens: 128000,
    capabilityConfig: "",
    thinking: {
      mode: "TOGGLE",
      enabled: false,
      effort: null,
      budgetTokens: null,
      levelIndex: 0,
      levels: [
        { label: "关闭", enabled: false, effort: null, budgetTokens: null },
        { label: "开启", enabled: true, effort: null, budgetTokens: null },
      ],
    },
  };
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  localStorage.clear();
  resetStreamLifecycle();
  resetChatServerEventState();
  useChatStore.getState().resetForNodeSwitch();
});

describe("Wave 1 Cluster 1 [P0]: EMPTY_ACTIVE_SESSION_SLICE clears loadingTimeline spinner lock", () => {
  it("反例：selectSession 加载中点击新对话或切到空工作区立即解除 loadingTimeline，旧请求返回不再复活转圈", async () => {
    const tlGate = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const client = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn().mockResolvedValue(null),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn(() => tlGate.promise),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      sessions: [{ id: "s1", title: "S1", assistantId: "", updatedAt: 1, createdAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false }],
    });

    const pSelect = useChatStore.getState().selectSession(client, "s1");
    expect(useChatStore.getState().loadingTimeline).toBe(true);

    // 用户中途点击「新对话」
    useChatStore.getState().startNewChat();
    expect(useChatStore.getState().activeSessionId).toBeNull();
    expect(useChatStore.getState().loadingTimeline).toBe(false);

    // 渲染 MessageTimeline 确认无加载转圈锁死
    const st = useChatStore.getState();
    const { container } = render(
      <MessageTimeline
        sessionId={st.activeSessionId}
        messages={st.messages}
        models={[]}
        versions={st.versions}
        liveReply={null}
        loading={st.loadingTimeline}
        autoFollow
        onEditMessage={async () => true}
        onResetAfter={() => {}}
        onUnfoldSummary={() => {}}
        onDelete={() => {}}
        onSelectVersion={() => {}}
        onA2uiAction={() => {}}
      />,
    );
    expect(container.querySelector(".animate-spin")).toBeNull();

    // 旧 selectSession 晚到返回也不得污染新对话
    tlGate.resolve({ messages: [makeMsg("u1", "User", "old", 1000)], versions: {} });
    await pSelect;
    expect(useChatStore.getState().activeSessionId).toBeNull();
    expect(useChatStore.getState().loadingTimeline).toBe(false);
    expect(useChatStore.getState().messages).toEqual([]);

    // 同样覆盖 selectSession(client, null)（空工作区切换路径）
    const tlGate2 = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const client2 = { ...client, getTimeline: vi.fn(() => tlGate2.promise) } as unknown as MioBackendClient;
    const pSelect2 = useChatStore.getState().selectSession(client2, "s1");
    expect(useChatStore.getState().loadingTimeline).toBe(true);
    await useChatStore.getState().selectSession(client2, null);
    expect(useChatStore.getState().loadingTimeline).toBe(false);
    tlGate2.reject(new Error("late failure"));
    await pSelect2;
    expect(useChatStore.getState().bannerError).toBeNull();
    expect(useChatStore.getState().loadingTimeline).toBe(false);
  });

  it("正例：正常 selectSession 加载完成后 loadingTimeline 置 false 并渲染消息", async () => {
    const u1 = makeMsg("u1", "User", "hello", 1000);
    const client = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn().mockResolvedValue(null),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn().mockResolvedValue({ messages: [u1], versions: { u1: ["u1"] } }),
    } as unknown as MioBackendClient;

    await useChatStore.getState().selectSession(client, "s-ok");
    expect(useChatStore.getState().loadingTimeline).toBe(false);
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1"]);
  });
});

describe("Wave 1 Cluster 4 [P1]: selectSession bounce/SSE coordination & cross-node epoch/rollback guards", () => {
  it("反例：A→B→A 快速折返时旧 selectSession(A)#1 晚到绝不覆盖 #2；selectSession 期间到达的 SSE 新消息绝不丢失", async () => {
    const gateA1 = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const gateB = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const gateA2 = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    let aCalls = 0;

    const client = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn().mockResolvedValue(null),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn((sid: string) => {
        if (sid === "s-A") {
          aCalls += 1;
          return aCalls === 1 ? gateA1.promise : gateA2.promise;
        }
        return gateB.promise;
      }),
    } as unknown as MioBackendClient;

    const pA1 = useChatStore.getState().selectSession(client, "s-A");
    const pB = useChatStore.getState().selectSession(client, "s-B");
    const pA2 = useChatStore.getState().selectSession(client, "s-A");

    // 在 #2 在途期间收到 SSE 实时落库 a-live
    const aLive = makeMsg("a-live", "Assistant", "live-sse", 3000);
    useChatStore.getState().handleServerEvent(
      client,
      { seq: 5, timestampMs: 5, event: { type: "invalidate", scope: "messages", id: "s-A", message: aLive } } as never,
      () => {},
    );

    // #2 返回历史 [u1, a1] -> 必须与 live SSE a-live 合并，两者都不丢
    gateA2.resolve({
      messages: [makeMsg("u1", "User", "q1", 1000), makeMsg("a1", "Assistant", "old-a1", 2000)],
      versions: {},
    });
    await pA2;
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1", "a1", "a-live"]);

    // 迟到的 #1 与 B 返回，绝不能覆写 #2 结果
    gateA1.resolve({ messages: [makeMsg("stale-a1", "User", "stale", 100)], versions: {} });
    gateB.resolve({ messages: [makeMsg("b1", "User", "b", 100)], versions: {} });
    await Promise.all([pA1, pB]);
    expect(useChatStore.getState().activeSessionId).toBe("s-A");
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1", "a1", "a-live"]);
  });

  it("反例：createWorkspace / deleteWorkspace 跨节点切换时中止全部状态与 localStorage 写入，并记录 deleteMemoryScope 告警", async () => {
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => {});
    notifyNodeScopeReset("node-A");
    writeNodeLastWorkspaceId("node-A", "ws-a1");
    writeNodeLastWorkspaceId("node-B", "ws-b1");

    const createGate = deferred<{ id: string; name: string; path: string; avatar: string; createdAt: number; updatedAt: number }>();
    const clientA = {
      createWorkspace: vi.fn(() => createGate.promise),
      listWorkspaces: vi.fn().mockResolvedValue([]),
      deleteWorkspace: vi.fn().mockResolvedValue(undefined),
      deleteMemoryScope: vi.fn().mockRejectedValue(new Error("mem-scope-500")),
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      getWorkspaceConfig: vi.fn().mockResolvedValue({ effective: {}, overrides: {} }),
    } as unknown as MioBackendClient;

    const pCreate = useChatStore.getState().createWorkspace(clientA, "LateWS", "/late");
    // 切换至 node-B
    notifyNodeScopeReset("node-B");
    useChatStore.setState({
      workspaces: [{ id: "ws-b1", name: "B1", path: "/b1", avatar: "", createdAt: 1, updatedAt: 1 }],
      activeWorkspaceId: "ws-b1",
    });

    createGate.resolve({ id: "ws-from-A", name: "LateWS", path: "/late", avatar: "", createdAt: 2, updatedAt: 2 });
    await pCreate;

    // node-B 的 Store 与 localStorage 均保持纯净
    expect(useChatStore.getState().activeWorkspaceId).toBe("ws-b1");
    expect(useChatStore.getState().workspaces.map((w) => w.id)).toEqual(["ws-b1"]);
    expect(readNodeLastWorkspaceId("node-B")).toBe("ws-b1");

    // 同节点 deleteWorkspace 时 deleteMemoryScope 失败需通过 console.warn 留痕
    useChatStore.setState({
      workspaces: [
        { id: "ws-b1", name: "B1", path: "/b1", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-b2", name: "B2", path: "/b2", avatar: "", createdAt: 2, updatedAt: 2 },
      ],
      activeWorkspaceId: "ws-b1",
    });
    await useChatStore.getState().deleteWorkspace(clientA, "ws-b2");
    expect(warnSpy).toHaveBeenCalled();
    expect(useChatStore.getState().workspaces.map((w) => w.id)).toEqual(["ws-b1"]);
  });

  it("正反例：selectModel / selectThinkingLevel 失败时精准回滚；跨节点切换时中止权限、工作区与 stopCurrent 写入", async () => {
    const m1 = makeModel("m1");
    const m2 = makeModel("m2");
    useChatStore.setState({
      activeSessionId: "s1",
      selectedModelId: "m1",
      models: [m1, m2],
      sessions: [
        { id: "s1", title: "S1", assistantId: "", modelId: "m1", updatedAt: 1, createdAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false },
      ],
    });

    const failClient = {
      chooseModel: vi.fn().mockRejectedValue(new Error("model-500")),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      upsertModel: vi.fn().mockRejectedValue(new Error("think-500")),
    } as unknown as MioBackendClient;

    // selectModel HTTP 错误 -> 回滚 selectedModelId 与 sessions[s1].modelId
    await useChatStore.getState().selectModel(failClient, "m2");
    expect(useChatStore.getState().selectedModelId).toBe("m1");
    expect(useChatStore.getState().sessions[0].modelId).toBe("m1");
    expect(useChatStore.getState().bannerError).toContain("model-500");

    // selectThinkingLevel HTTP 错误 -> 回滚 models[m1].thinking.enabled
    await useChatStore.getState().selectThinkingLevel(failClient, 1);
    expect(useChatStore.getState().models[0].thinking?.enabled).toBe(false);
    expect(useChatStore.getState().bannerError).toContain("think-500");

    // 跨节点切换：在途 selectPermission / confirmPermission / renameWorkspace / updateWorkspaceAvatar / stopCurrent 报错或成功都绝不污染新节点
    const permGate = deferred<{ mode: "FULL"; challengeId?: string | null }>();
    const confirmGate = deferred<{ mode: "FULL"; challengeId?: string | null }>();
    const renameGate = deferred<void>();
    const avatarGate = deferred<void>();
    const stopGate = deferred<boolean>();
    const slowClient = {
      requestSessionPermission: vi.fn(() => permGate.promise),
      confirmSessionPermission: vi.fn(() => confirmGate.promise),
      renameWorkspace: vi.fn(() => renameGate.promise),
      updateWorkspaceAvatar: vi.fn(() => avatarGate.promise),
      stopSession: vi.fn(() => stopGate.promise),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: "s-old",
      permissionChallengeId: "ch-1",
      workspaces: [{ id: "ws-old", name: "Old", path: "/old", avatar: "", createdAt: 1, updatedAt: 1 }],
    });
    const pPerm = useChatStore.getState().selectPermission(slowClient, "FULL");
    const pConfirm = useChatStore.getState().confirmPermission(slowClient);
    const pRename = useChatStore.getState().renameWorkspace(slowClient, "ws-old", "Renamed");
    const pAvatar = useChatStore.getState().updateWorkspaceAvatar(slowClient, "ws-old", "cat.png");
    const pStop = useChatStore.getState().stopCurrent(slowClient);

    // 切换节点
    useChatStore.getState().resetForNodeSwitch();
    useChatStore.setState({
      activeSessionId: "s-old",
      sessionPermission: "GUARDED",
      workspaces: [{ id: "ws-old", name: "NewNodeWS", path: "/new", avatar: "new.png", createdAt: 1, updatedAt: 1 }],
    });

    permGate.resolve({ mode: "FULL", challengeId: "ch-stale" });
    confirmGate.resolve({ mode: "FULL", challengeId: null });
    renameGate.reject(new Error("stale-rename-err"));
    avatarGate.resolve(undefined);
    stopGate.reject(new Error("stale-stop-err"));
    await Promise.all([pPerm, pConfirm, pRename, pAvatar, pStop]);

    expect(useChatStore.getState().sessionPermission).toBe("GUARDED");
    expect(useChatStore.getState().workspaces[0].name).toBe("NewNodeWS");
    expect(useChatStore.getState().workspaces[0].avatar).toBe("new.png");
    expect(useChatStore.getState().bannerError).toBeNull();
  });

  it("反例：hydrateFromClient 并发竞态时旧水合被 hydrateSeq 拦截，且部分接口失败打印 console.warn", async () => {
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => {});
    const gateSlow = deferred<ChatSession[]>();

    const slowClient = {
      listWorkspaces: vi.fn().mockRejectedValue(new Error("ws-fail")),
      listAssistants: vi.fn().mockResolvedValue([]),
      listSessions: vi.fn(() => gateSlow.promise),
      listProviders: vi.fn().mockResolvedValue([]),
      listModels: vi.fn().mockResolvedValue([]),
      getSelection: vi.fn().mockResolvedValue({ modelId: "", assistantId: "", sessionId: "", restoreLastSession: true }),
      getGlobalConfig: vi.fn().mockResolvedValue({}),
      listRuns: vi.fn().mockResolvedValue([]),
      getWorkspaceConfig: vi.fn().mockResolvedValue({ effective: {}, overrides: {} }),
    } as unknown as MioBackendClient;

    const fastClient = {
      ...slowClient,
      listWorkspaces: vi.fn().mockResolvedValue([{ id: "ws-fresh", name: "Fresh", path: "/f", avatar: "", createdAt: 1, updatedAt: 1 }]),
      listSessions: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    const pSlow = useChatStore.getState().hydrateFromClient(slowClient);
    await useChatStore.getState().hydrateFromClient(fastClient);
    expect(useChatStore.getState().activeWorkspaceId).toBe("ws-fresh");

    gateSlow.resolve([{ id: "s-stale", title: "Stale", assistantId: "", updatedAt: 1, createdAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false }]);
    await pSlow;

    // 慢水合绝不覆盖新水合结果
    expect(useChatStore.getState().activeWorkspaceId).toBe("ws-fresh");
    expect(useChatStore.getState().sessions).toEqual([]);
    // 同步核验独立失败水合会触发 console.warn 留痕
    const warnClient = {
      ...fastClient,
      listProviders: vi.fn().mockRejectedValue(new Error("providers-500")),
    } as unknown as MioBackendClient;
    await useChatStore.getState().hydrateFromClient(warnClient);
    expect(warnSpy).toHaveBeenCalled();
  });

  it("正反例 [Wave2 P1-1]：同会话重载期间 SSE 原地编辑不被旧 getTimeline 回退；切会话期间 optimistic-* 走对账绝不重复气泡；reconcileOptimisticIfNeeded 记满全量水位阻断慢 selectSession", async () => {
    // 1) 同会话重载（hadExistingMessages=true）：SSE 将 m1_v1 原地编辑为 m1_v2，旧 getTimeline 返回 m1_v1 绝不回退
    const m1v1 = makeMsg("m1", "Assistant", "old-v1", 2000);
    const m1v2 = makeMsg("m1", "Assistant", "edited-v2", 2000);
    const u1 = makeMsg("u1", "User", "q1", 1000);
    useChatStore.setState({
      activeSessionId: "s-edit",
      messages: [u1, m1v1],
      versions: { u1: ["u1"], m1: ["m1"] },
    });
    const editTlGate = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const editClient = {
      unwatchSession: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      watchSession: vi.fn().mockResolvedValue(null),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn(() => editTlGate.promise),
    } as unknown as MioBackendClient;

    const pReload = useChatStore.getState().selectSession(editClient, "s-edit");
    useChatStore.getState().handleServerEvent(
      editClient,
      { seq: 1, timestampMs: 1, event: { type: "invalidate", scope: "messages", id: "s-edit", message: m1v2 } } as never,
      () => {},
    );
    expect(useChatStore.getState().messages[1].parts[0]).toEqual({ type: "text", content: "edited-v2" });

    editTlGate.resolve({ messages: [u1, m1v1], versions: { u1: ["u1"], m1: ["m1"] } });
    await pReload;
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u1", "m1"]);
    expect(useChatStore.getState().messages[1].parts[0]).toEqual({ type: "text", content: "edited-v2" });

    // 2) 切会话（hadExistingMessages=false）期间若存在 optimistic-* 与新 SSE 助手回复，绝不把 optimistic-* 送入 mergeCommittedMessage 导致双用户气泡
    const optTlGate = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    const optClient = {
      ...editClient,
      getTimeline: vi.fn(() => optTlGate.promise),
    } as unknown as MioBackendClient;

    const pSwitch = useChatStore.getState().selectSession(optClient, "s-opt");
    const optBubble = makeMsg("optimistic-99", "User", "hello", 0);
    const liveAns = makeMsg("a-live-99", "Assistant", "world", 2000);
    useChatStore.setState({ messages: [optBubble] });
    useChatStore.getState().handleServerEvent(
      optClient,
      { seq: 2, timestampMs: 2, event: { type: "invalidate", scope: "messages", id: "s-opt", message: liveAns } } as never,
      () => {},
    );
    // 服务端时间线已落库真实用户消息 u-persisted
    optTlGate.resolve({
      messages: [makeMsg("u-persisted", "User", "hello", 1000)],
      versions: { "u-persisted": ["u-persisted"] },
    });
    await pSwitch;
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u-persisted", "a-live-99"]);
    expect(useChatStore.getState().messages.some((m) => m.id.startsWith("optimistic-"))).toBe(false);

    // 3) reconcileOptimisticIfNeeded 对账成功后写入 markFullTimelineApplied，慢 selectSession 随后返回绝不覆写
    const slowSelGate = deferred<{ messages: ChatMessage[]; versions: Record<string, string[]> }>();
    let recCalls = 0;
    const recClient = {
      ...editClient,
      listPendingMessages: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn(() => {
        recCalls += 1;
        return recCalls === 1
          ? slowSelGate.promise
          : Promise.resolve({
              messages: [makeMsg("u-fresh", "User", "new", 1000), makeMsg("a-fresh", "Assistant", "done", 2000)],
              versions: { "u-fresh": ["u-fresh"], "a-fresh": ["a-fresh"] },
            });
      }),
    } as unknown as MioBackendClient;

    const pSlowSel = useChatStore.getState().selectSession(recClient, "s-rec-full");
    useChatStore.setState({ messages: [makeMsg("optimistic-full", "User", "new", 0)] });
    useChatStore.getState().handleServerEvent(
      recClient,
      { seq: 3, timestampMs: 3, event: { type: "display_ended", sessionId: "s-rec-full", replyId: "r-full" } } as never,
      () => {},
    );
    await vi.waitFor(() => {
      expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u-fresh", "a-fresh"]);
    });
    slowSelGate.resolve({ messages: [makeMsg("u-stale-sel", "User", "old", 500)], versions: {} });
    await pSlowSel;
    expect(useChatStore.getState().messages.map((m) => m.id)).toEqual(["u-fresh", "a-fresh"]);
  });
});
