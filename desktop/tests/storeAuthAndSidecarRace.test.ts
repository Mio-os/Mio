import { beforeEach, describe, expect, it, vi } from "vitest";
import type { WebAuthStatus } from "@/api/webAuth";

const webAuthMocks = vi.hoisted(() => ({
  isBrowserWebRuntime: vi.fn(() => true),
  fetchWebAuthStatus: vi.fn<() => Promise<WebAuthStatus | null>>(),
  unlockWebSession: vi.fn(),
  logoutWebSession: vi.fn<() => Promise<void>>(),
}));

const sidecarMocks = vi.hoisted(() => ({
  startLocalSidecar: vi.fn(),
  stopLocalSidecar: vi.fn<() => Promise<void>>(),
}));

const mioClientMocks = vi.hoisted(() => ({
  health: vi.fn<() => Promise<void>>(),
  info: vi.fn(),
  subscribeEvents: vi.fn(),
}));

vi.mock("@/api/webAuth", () => webAuthMocks);
vi.mock("@/api/localSidecar", () => ({
  LOCAL_SIDECAR_NODE_ID: "__local_sidecar__",
  startLocalSidecar: sidecarMocks.startLocalSidecar,
  stopLocalSidecar: sidecarMocks.stopLocalSidecar,
}));
vi.mock("@/api/mioClient", () => ({
  HttpMioClient: class {
    health = mioClientMocks.health;
    info = mioClientMocks.info;
    subscribeEvents = mioClientMocks.subscribeEvents;
  },
}));

import { useChatStore } from "@/store/chatStore";
import { bumpConfigNodeEpoch } from "@/store/chatSessionConfigActions";
import { writeNodePetBinding } from "@/store/nodeScopeReset";
import { useNodeStore, LOCAL_SIDECAR_NODE_ID } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { usePetStore } from "@/store/petStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useWebAuthStore } from "@/store/webAuthStore";

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

describe("webAuthStore & nodeStore async race guards", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    webAuthMocks.isBrowserWebRuntime.mockReturnValue(true);
    useWebAuthStore.setState({
      phase: "idle",
      status: null,
      error: null,
      retryAfterSeconds: 0,
      submitting: false,
    });
  });

  it("ignores stale bootstrap() response that resolves after lockNow()", async () => {
    const slowBoot = deferred<WebAuthStatus | null>();
    webAuthMocks.fetchWebAuthStatus
      .mockReturnValueOnce(slowBoot.promise)
      .mockResolvedValueOnce({
        authRequired: true,
        authenticated: false,
        cookieSecure: false,
        ttlSeconds: 3600,
      });
    webAuthMocks.logoutWebSession.mockResolvedValue(undefined);

    const bootPromise = useWebAuthStore.getState().bootstrap();
    await useWebAuthStore.getState().lockNow(false);
    expect(useWebAuthStore.getState().phase).toBe("locked");

    // 迟到的 bootstrap 返回 authenticated: true 绝不能把已锁定状态翻回 authenticated
    slowBoot.resolve({
      authRequired: true,
      authenticated: true,
      cookieSecure: false,
      ttlSeconds: 3600,
    });
    await bootPromise;

    expect(useWebAuthStore.getState().phase).toBe("locked");
  });

  it("lockNow() still transitions to locked when status refresh fails on network drop", async () => {
    useWebAuthStore.setState({ phase: "authenticated", status: null });
    webAuthMocks.logoutWebSession.mockResolvedValue(undefined);
    webAuthMocks.fetchWebAuthStatus.mockRejectedValueOnce(new Error("offline"));

    await useWebAuthStore.getState().lockNow(false);

    expect(useWebAuthStore.getState().phase).toBe("locked");
  });

  it("stopLocalSidecar() resolving late does not wipe a newly connected remote node", async () => {
    const slowStop = deferred<void>();
    sidecarMocks.stopLocalSidecar.mockReturnValueOnce(slowStop.promise);
    mioClientMocks.health.mockResolvedValue(undefined);
    mioClientMocks.info.mockResolvedValue({
      protocolVersion: "1",
      serverKind: "rust",
      nodeId: "remote-1",
      nodeName: "Remote",
      capabilities: [],
      nodeCapabilities: [],
    });
    const remoteUnsub = vi.fn();
    mioClientMocks.subscribeEvents.mockReturnValue(remoteUnsub);

    const oldUnsub = vi.fn();
    useNodeStore.setState({
      nodes: [
        { id: "remote-1", name: "Remote", baseUrl: "http://127.0.0.1:9000", token: "tok" },
      ],
      activeNodeId: LOCAL_SIDECAR_NODE_ID,
      status: "connected",
      client: {} as never,
      unsubscribeSse: oldUnsub,
      sidecarInfo: { baseUrl: "http://127.0.0.1:8765", token: "sidecar-tok", port: 8765, pid: 1 },
    });

    const stopPromise = useNodeStore.getState().stopLocalSidecar();
    expect(oldUnsub).toHaveBeenCalledTimes(1);
    expect(useNodeStore.getState().status).toBe("disconnected");

    // 在 stopLocalSidecar 尚未 resolve 期间，用户立即切到远端节点并建连
    useNodeStore.getState().selectNode("remote-1");
    await useNodeStore.getState().connectActiveNode(async () => {}, () => {});
    expect(useNodeStore.getState().status).toBe("connected");
    expect(useNodeStore.getState().activeNodeId).toBe("remote-1");

    // 旧 sidecar 停服异步完成，绝不能清空新节点的连接态或 SSE
    slowStop.resolve(undefined);
    await stopPromise;

    expect(useNodeStore.getState().status).toBe("connected");
    expect(useNodeStore.getState().client).not.toBeNull();
    expect(remoteUnsub).not.toHaveBeenCalled();
  });

  it("runResolveApproval & runAnswerQuestion ignore stale rejections after node switch", async () => {
    const slowApproval = deferred<void>();
    const slowQuestion = deferred<void>();
    const fakeClient = {
      resolveApproval: vi.fn(() => slowApproval.promise),
      answerQuestion: vi.fn(() => slowQuestion.promise),
    } as never;

    const approval = {
      id: "apr-1",
      sessionId: "s-1",
      toolName: "run_shell",
      summary: "ls",
      arguments: "{}",
      createdAt: 1,
    };
    const question = {
      id: "q-1",
      sessionId: "s-1",
      question: "Continue?",
      options: [],
      createdAt: 1,
    };

    useChatStore.setState({
      activeSessionId: "s-1",
      approvalsBySession: { "s-1": [approval] },
      pendingApprovals: [approval],
      questionsBySession: { "s-1": [question] },
      pendingQuestions: [question],
      bannerError: null,
    });

    const pApproval = useChatStore.getState().resolveApproval(fakeClient, "apr-1", true);
    const pQuestion = useChatStore.getState().answerQuestion(fakeClient, "q-1", "yes");

    // 模拟切换节点，即便新节点碰巧也有 s-1，旧节点的迟到失败也绝不能污染新节点 bannerError
    bumpConfigNodeEpoch();
    useChatStore.setState({ activeSessionId: "s-1", bannerError: null });

    slowApproval.reject(new Error("old-node-approval-err"));
    slowQuestion.reject(new Error("old-node-question-err"));
    await Promise.all([pApproval, pQuestion]);

    expect(useChatStore.getState().bannerError).toBeNull();
    expect(useChatStore.getState().pendingApprovals).toEqual([]);
    expect(useChatStore.getState().pendingQuestions).toEqual([]);
  });

  it("deleteSession preserves pending approvals/questions of other workspaces when active workspace becomes empty", async () => {
    const fakeClient = {
      deleteSession: vi.fn(async () => undefined),
    } as never;

    const otherApproval = {
      id: "apr-wsA",
      sessionId: "s-wsA",
      toolName: "run_shell",
      summary: "build",
      arguments: "{}",
      createdAt: 1,
    };
    const deletedApproval = {
      id: "apr-wsB",
      sessionId: "s-wsB",
      toolName: "run_shell",
      summary: "test",
      arguments: "{}",
      createdAt: 2,
    };

    useChatStore.setState({
      workspaces: [
        { id: "wsA", name: "A", path: "/a", isDefault: true, createdAt: 1, updatedAt: 1 },
        { id: "wsB", name: "B", path: "/b", isDefault: false, createdAt: 2, updatedAt: 2 },
      ],
      activeWorkspaceId: "wsB",
      sessions: [
        { id: "s-wsA", title: "A1", assistantId: "", modelId: "", createdAt: 1, updatedAt: 1, config: { workspaceId: "wsA" } },
        { id: "s-wsB", title: "B1", assistantId: "", modelId: "", createdAt: 2, updatedAt: 2, config: { workspaceId: "wsB" } },
      ],
      activeSessionId: "s-wsB",
      approvalsBySession: {
        "s-wsA": [otherApproval],
        "s-wsB": [deletedApproval],
      },
      pendingApprovals: [deletedApproval, otherApproval],
      questionsBySession: {},
      pendingQuestions: [],
    });

    await useChatStore.getState().deleteSession(fakeClient, "s-wsB");

    const after = useChatStore.getState();
    expect(after.activeSessionId).toBeNull();
    expect(after.approvalsBySession["s-wsB"]).toBeUndefined();
    expect(after.approvalsBySession["s-wsA"]).toEqual([otherApproval]);
    expect(after.pendingApprovals).toEqual([otherApproval]);
  });

  it("selectNode switching away from a connected node immediately tears down stale client, SSE, and serverInfo", () => {
    const oldUnsub = vi.fn();
    useNodeStore.setState({
      nodes: [
        { id: "remote-1", name: "Remote 1", baseUrl: "http://127.0.0.1:9001", token: "tok1" },
        { id: "remote-2", name: "Remote 2", baseUrl: "http://127.0.0.1:9002", token: "tok2" },
      ],
      activeNodeId: "remote-1",
      connectedNodeId: "remote-1",
      connectedBaseUrl: "http://127.0.0.1:9001",
      status: "connected",
      client: {} as never,
      serverInfo: {
        protocolVersion: "1",
        serverKind: "rust",
        nodeId: "remote-1",
        nodeName: "Remote 1",
        capabilities: [],
        nodeCapabilities: [],
      } as never,
      unsubscribeSse: oldUnsub,
    });

    useNodeStore.getState().selectNode("remote-2");

    const st = useNodeStore.getState();
    expect(oldUnsub).toHaveBeenCalledTimes(1);
    expect(st.activeNodeId).toBe("remote-2");
    expect(st.status).toBe("disconnected");
    expect(st.client).toBeNull();
    expect(st.serverInfo).toBeNull();
    expect(st.connectedNodeId).toBeNull();
    expect(usePreferencesStore.getState().activeBgNodeId).toBe("remote-2");
  });

  it("selectNode while already disconnected still resets pet & wallpaper scopes to the new nodeId", () => {
    writeNodePetBinding("remote-1", { bindKind: "assistant", bindId: "asst-node-1" });
    writeNodePetBinding("remote-2", { bindKind: "session", bindId: "sess-node-2" });
    useNodeStore.setState({
      nodes: [
        { id: "remote-1", name: "Remote 1", baseUrl: "http://127.0.0.1:9001", token: "tok1" },
        { id: "remote-2", name: "Remote 2", baseUrl: "http://127.0.0.1:9002", token: "tok2" },
      ],
      activeNodeId: "remote-1",
      connectedNodeId: null,
      status: "disconnected",
      client: null,
    });
    usePreferencesStore.setState({ activeBgNodeId: "remote-1", bgLocalName: "old.png" });
    usePetStore.setState({ bindKind: "assistant", bindId: "asst-node-1" });

    useNodeStore.getState().selectNode("remote-2");

    expect(usePreferencesStore.getState().activeBgNodeId).toBe("remote-2");
    expect(usePreferencesStore.getState().bgLocalName).toBe("");
    expect(usePetStore.getState().bindKind).toBe("session");
    expect(usePetStore.getState().bindId).toBe("sess-node-2");
  });

  it("removeNode and disconnect keep wallpaper & pet scopes on resulting activeNodeId while clearing disconnected SWR pageCache", () => {
    writeNodePetBinding("remote-1", { bindKind: "assistant", bindId: "asst-1" });
    writeNodePetBinding("remote-2", { bindKind: "session", bindId: "sess-2" });
    localStorage.setItem(
      "mio.desktop.swr.usage.v1:remote-2",
      JSON.stringify({ total: { promptTokens: 42, completionTokens: 7 } }),
    );
    useNodeStore.setState({
      nodes: [
        { id: "remote-1", name: "Remote 1", baseUrl: "http://127.0.0.1:9001", token: "tok1" },
        { id: "remote-2", name: "Remote 2", baseUrl: "http://127.0.0.1:9002", token: "tok2" },
      ],
      activeNodeId: "remote-1",
      connectedNodeId: "remote-1",
      status: "connected",
      client: {} as never,
    });
    usePageCacheStore.getState().switchNode("remote-1");

    // 删除当前连接节点 remote-1 后自动回落至 remote-2：壁纸与伙伴作用域对齐 remote-2，但未连接态 SWR 用量保持清空
    useNodeStore.getState().removeNode("remote-1");
    expect(useNodeStore.getState().activeNodeId).toBe("remote-2");
    expect(usePreferencesStore.getState().activeBgNodeId).toBe("remote-2");
    expect(usePetStore.getState().bindKind).toBe("session");
    expect(usePetStore.getState().bindId).toBe("sess-2");
    expect(usePageCacheStore.getState().nodeId).toBe("");
    expect(usePageCacheStore.getState().usageStats).toBeNull();

    // 主动断开后仍保留当前选中节点 remote-2 的壁纸与伙伴作用域
    usePageCacheStore.getState().switchNode("remote-2");
    expect(usePageCacheStore.getState().usageStats).not.toBeNull();
    useNodeStore.getState().disconnect();
    expect(usePreferencesStore.getState().activeBgNodeId).toBe("remote-2");
    expect(usePetStore.getState().bindId).toBe("sess-2");
    expect(usePageCacheStore.getState().nodeId).toBe("");
    expect(usePageCacheStore.getState().usageStats).toBeNull();
    localStorage.removeItem("mio.desktop.swr.usage.v1:remote-2");
  });
});
