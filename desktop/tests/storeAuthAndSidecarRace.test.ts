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

import { useNodeStore, LOCAL_SIDECAR_NODE_ID } from "@/store/nodeStore";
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
});
