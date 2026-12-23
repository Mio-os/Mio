import { StrictMode } from "react";
import { act, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { NodeBackground } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import {
  purgeUserAvatarCache,
  seedUserAvatarCache,
  useUserAvatarUrl,
} from "@/shared";
import { isSecuritySectionAvailable } from "@/shell/routeRegistry";
import { SettingsTreeNav } from "@/shell/SettingsTreeNav";
import {
  isSameOriginWebNode,
  LOCAL_SIDECAR_NODE_ID,
  useNodeStore,
  WEB_ORIGIN_NODE_ID,
} from "@/store/nodeStore";
import { readCachedLockWallpaper, writeCachedLockWallpaper } from "@/store/wallpaperStorage";
import { useWebAuthStore } from "@/store/webAuthStore";

vi.mock("@/api/webAuth", async () => {
  const actual = await vi.importActual<typeof import("@/api/webAuth")>("@/api/webAuth");
  return {
    ...actual,
    isBrowserWebRuntime: vi.fn(() => true),
    fetchWebAuthStatus: vi.fn(),
  };
});

import { fetchWebAuthStatus, isBrowserWebRuntime, type WebAuthStatus } from "@/api/webAuth";

function AvatarProbe({
  client,
  nodeId,
  hasAvatar,
  version,
}: {
  client: MioBackendClient | null;
  nodeId: string;
  hasAvatar: boolean;
  version: string;
}) {
  const url = useUserAvatarUrl(client, nodeId, hasAvatar, version);
  return <div data-testid="avatar-url">{url ?? "none"}</div>;
}

describe("Pass 3 regression guards: origin check, sidecar node delete, lock sync domains & avatar store", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    purgeUserAvatarCache();
    writeCachedLockWallpaper(null);
    useNodeStore.setState({
      client: null,
      connectedNodeId: null,
      connectedBaseUrl: null,
      status: "disconnected",
      unsubscribeSse: null,
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
    purgeUserAvatarCache();
    writeCachedLockWallpaper(null);
  });

  it("isSameOriginWebNode checks edited web-origin-node baseUrl and allows empty relative baseUrl", () => {
    useNodeStore.setState({
      nodes: [
        {
          id: WEB_ORIGIN_NODE_ID,
          name: "已改向远端",
          baseUrl: "https://remote.example.com",
          token: "tok",
        },
        {
          id: "relative-node",
          name: "相对同源",
          baseUrl: "",
          token: "",
        },
      ],
    });
    expect(isSameOriginWebNode(WEB_ORIGIN_NODE_ID)).toBe(false);
    expect(isSameOriginWebNode("relative-node")).toBe(true);
    expect(isSameOriginWebNode("   ")).toBe(false);
  });

  it("removeNode preserves LOCAL_SIDECAR_NODE_ID when deleting an unrelated saved remote node", () => {
    const fakeSidecarClient = { kind: "sidecar" } as unknown as MioBackendClient;
    useNodeStore.setState({
      nodes: [
        { id: "remote-1", name: "R1", baseUrl: "http://10.0.0.1:8765", token: "a" },
        { id: "remote-2", name: "R2", baseUrl: "http://10.0.0.2:8765", token: "b" },
      ],
      activeNodeId: LOCAL_SIDECAR_NODE_ID,
      status: "connected",
      client: fakeSidecarClient,
    });

    useNodeStore.getState().removeNode("remote-2");

    const st = useNodeStore.getState();
    expect(st.activeNodeId).toBe(LOCAL_SIDECAR_NODE_ID);
    expect(st.client).toBe(fakeSidecarClient);
    expect(st.nodes.map((n) => n.id)).toEqual(["remote-1"]);
  });

  it("isolates lockWallpaperSeq and lockProfileSeq so wallpaper sync never cancels profile refresh or resurrects disabled wallpaper", async () => {
    const initialStatus: WebAuthStatus = {
      authRequired: true,
      authenticated: true,
      setupRequired: false,
      requiresSetupCode: false,
      totpEnabled: false,
      adminUsername: "admin",
      principalKind: "admin_session",
      nodeId: "n1",
      nodeName: "Cloud",
      displayName: "Alice",
      hasAvatar: false,
      avatarUrl: null,
      lockWallpaper: {
        hasLandscape: true,
        landscapeVersion: "v1",
        hasPortrait: false,
        portraitVersion: "",
        imageOpacity: 0.35,
      },
      webMode: true,
    };
    useWebAuthStore.setState({
      phase: "authenticated",
      webSessionEpoch: 3,
      status: initialStatus,
    });

    let resolveStatus!: (s: WebAuthStatus | null) => void;
    vi.mocked(fetchWebAuthStatus).mockImplementationOnce(
      () =>
        new Promise((r) => {
          resolveStatus = r;
        }),
    );

    // 1. 先发起资料同步（挂起）
    useWebAuthStore.getState().syncLockProfileAfterMutation(false);

    // 2. 期间用户关闭锁屏壁纸展示（同步路径）
    const disabledBg: NodeBackground = {
      mode: "image",
      solidColor: "",
      gradientId: "aurora",
      imageOpacity: 0.35,
      showOnLockScreen: false,
      hasLandscape: true,
      landscapeVersion: "v1",
      hasPortrait: false,
      portraitVersion: "",
      updatedAt: 2000,
    };
    useWebAuthStore.getState().syncLockWallpaperFromNodeBg(disabledBg);
    expect(useWebAuthStore.getState().status?.lockWallpaper).toBeNull();
    expect(readCachedLockWallpaper()).toBeNull();

    // 3. 迟到的 /auth/status（仍带旧 lockWallpaper）返回：必须应用新昵称/头像，同时绝不复活已关闭的锁屏壁纸
    resolveStatus({
      ...initialStatus,
      displayName: "Bob",
      hasAvatar: true,
      avatarUrl: "/api/v1/auth/lock-avatar?v=av2",
    });

    await waitFor(() => {
      expect(useWebAuthStore.getState().status?.displayName).toBe("Bob");
    });
    expect(useWebAuthStore.getState().status?.hasAvatar).toBe(true);
    expect(useWebAuthStore.getState().status?.avatarUrl).toBe("/api/v1/auth/lock-avatar?v=av2");
    expect(useWebAuthStore.getState().status?.lockWallpaper).toBeNull();
    expect(readCachedLockWallpaper()).toBeNull();
  });

  it("useUserAvatarUrl updates under StrictMode, survives other-node purge, and drops revoked URLs on same-node purge", async () => {
    let seq = 0;
    const revokes: string[] = [];
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => `blob:av-${++seq}`);
    vi.spyOn(URL, "revokeObjectURL").mockImplementation((u) => {
      revokes.push(u);
    });

    let resolveBlob!: (b: Blob | null) => void;
    const client = {
      fetchUserAvatarBlob: vi.fn(
        () =>
          new Promise<Blob | null>((r) => {
            resolveBlob = r;
          }),
      ),
    } as unknown as MioBackendClient;

    render(
      <StrictMode>
        <AvatarProbe client={client} nodeId="node-A" hasAvatar={true} version="v1" />
      </StrictMode>,
    );
    expect(screen.getByTestId("avatar-url").textContent).toBe("none");

    // 删除无关离线节点 node-B 的缓存，不得误杀 node-A 正在途中的头像拉取
    seedUserAvatarCache("node-B", "v9", new Blob(["b"]));
    purgeUserAvatarCache("node-B");

    await act(async () => {
      resolveBlob(new Blob(["avatar-a"]));
      await Promise.resolve();
    });

    await waitFor(() => {
      expect(screen.getByTestId("avatar-url").textContent).toBe("blob:av-2");
    });

    // 同节点缓存被清除后，活跃组件必须立即脱离已 revoke 的 blob URL
    act(() => {
      purgeUserAvatarCache("node-A");
    });
    expect(revokes).toContain("blob:av-2");
    expect(screen.getByTestId("avatar-url").textContent).toBe("none");
  });

  it("isSameOriginWebNode honors active connectedBaseUrl even after saving a different baseUrl without reconnecting", () => {
    const fakeClient = { kind: "live" } as unknown as MioBackendClient;
    useNodeStore.setState({
      nodes: [
        { id: "remote-1", name: "改回同源但未重连", baseUrl: window.location.origin, token: "t" },
        { id: WEB_ORIGIN_NODE_ID, name: "改去远端但未重连", baseUrl: "https://other.example.com", token: "" },
      ],
      client: fakeClient,
      connectedNodeId: "remote-1",
      connectedBaseUrl: "https://other.example.com",
    });
    // 仍连在远端主机时，即便配置表里把 baseUrl 改成同源并点“仅保存”，也绝不视为同源节点
    expect(isSameOriginWebNode("remote-1")).toBe(false);

    // 反向：仍连在当前源主机时，把配置表改成远端地址点“仅保存”，实际连接仍是同源
    useNodeStore.setState({
      connectedNodeId: WEB_ORIGIN_NODE_ID,
      connectedBaseUrl: window.location.origin,
    });
    expect(isSameOriginWebNode(WEB_ORIGIN_NODE_ID)).toBe(true);
  });

  it("older async syncLockWallpaperFromNodeBg cannot overwrite newer lockWallpaper committed by syncLockProfileAfterMutation", async () => {
    const baseStatus: WebAuthStatus = {
      authRequired: true,
      authenticated: true,
      setupRequired: false,
      requiresSetupCode: false,
      totpEnabled: false,
      adminUsername: "admin",
      principalKind: "admin_session",
      nodeId: "n1",
      nodeName: "Cloud",
      displayName: "Alice",
      hasAvatar: false,
      avatarUrl: null,
      lockWallpaper: null,
      webMode: true,
    };
    useWebAuthStore.setState({
      phase: "authenticated",
      webSessionEpoch: 5,
      status: baseStatus,
    });

    let resolveReqW!: (s: WebAuthStatus | null) => void;
    let resolveReqP!: (s: WebAuthStatus | null) => void;
    vi.mocked(fetchWebAuthStatus)
      .mockImplementationOnce(
        () =>
          new Promise((r) => {
            resolveReqW = r;
          }),
      )
      .mockImplementationOnce(
        () =>
          new Promise((r) => {
            resolveReqP = r;
          }),
      );

    // T1: 发起壁纸对账 Req W（原先 lockWallpaper 为 null）
    const enabledBg: NodeBackground = {
      mode: "image",
      solidColor: "",
      gradientId: "aurora",
      imageOpacity: 0.35,
      showOnLockScreen: true,
      hasLandscape: true,
      landscapeVersion: "v1_old",
      hasPortrait: false,
      portraitVersion: "",
      updatedAt: 1000,
    };
    useWebAuthStore.getState().syncLockWallpaperFromNodeBg(enabledBg);

    // T2: 随后发起资料对账 Req P
    useWebAuthStore.getState().syncLockProfileAfterMutation(false);

    // T3: 较新的 Req P 先回来，表明服务端最新 lockWallpaper 为 v2_new
    const v2Lock = {
      hasLandscape: true,
      landscapeVersion: "v2_new",
      hasPortrait: false,
      portraitVersion: "",
      imageOpacity: 0.5,
    };
    resolveReqP({ ...baseStatus, displayName: "Bob", lockWallpaper: v2Lock });
    await waitFor(() => {
      expect(useWebAuthStore.getState().status?.lockWallpaper?.landscapeVersion).toBe("v2_new");
    });

    // T4: 较旧的 Req W 迟到返回 v1_old，绝不得覆盖较新的 v2_new
    resolveReqW({
      ...baseStatus,
      lockWallpaper: { ...v2Lock, landscapeVersion: "v1_old" },
    });
    await new Promise((r) => setTimeout(r, 15));
    expect(useWebAuthStore.getState().status?.lockWallpaper?.landscapeVersion).toBe("v2_new");
    expect(readCachedLockWallpaper()?.landscapeVersion).toBe("v2_new");
  });

  it("out-of-order stale resolveUserAvatar responses never evict or revoke the active avatar version", async () => {
    let seq = 0;
    const revokes: string[] = [];
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => `blob:ooo-${++seq}`);
    vi.spyOn(URL, "revokeObjectURL").mockImplementation((u) => {
      revokes.push(u);
    });

    const pending = new Map<string, (b: Blob | null) => void>();
    const client = {
      fetchUserAvatarBlob: vi.fn(
        (ver?: string) =>
          new Promise<Blob | null>((r) => {
            pending.set(ver ?? "current", r);
          }),
      ),
    } as unknown as MioBackendClient;

    const { rerender } = render(
      <AvatarProbe client={client} nodeId="node-A" hasAvatar={true} version="v1" />,
    );
    rerender(<AvatarProbe client={client} nodeId="node-A" hasAvatar={true} version="v2" />);

    // v3 通过上传立即 seed 成为活跃头像
    act(() => {
      seedUserAvatarCache("node-A", "v3", new Blob(["v3"]));
    });
    rerender(<AvatarProbe client={client} nodeId="node-A" hasAvatar={true} version="v3" />);
    expect(screen.getByTestId("avatar-url").textContent).toBe("blob:ooo-1");

    // 较旧的 v1 与 v2 慢速乱序回来：必须全部丢弃，不得驱逐或 revoke 活跃的 v3
    await act(async () => {
      pending.get("v1")?.(new Blob(["v1"]));
      pending.get("v2")?.(new Blob(["v2"]));
      await Promise.resolve();
    });

    expect(screen.getByTestId("avatar-url").textContent).toBe("blob:ooo-1");
    expect(revokes).not.toContain("blob:ooo-1");
  });

  it("older cached-drawer mount never aborts a live component's newer in-flight avatar fetch", async () => {
    let seq = 0;
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => `blob:coexist-${++seq}`);
    vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => undefined);

    const pending = new Map<string, (b: Blob | null) => void>();
    const client = {
      fetchUserAvatarBlob: vi.fn(
        (ver?: string) =>
          new Promise<Blob | null>((r) => {
            pending.set(ver ?? "current", r);
          }),
      ),
    } as unknown as MioBackendClient;

    // ChatPage 先挂载并拉取较新 v2
    const mainView = render(
      <AvatarProbe client={client} nodeId="node-A" hasAvatar={true} version="v2" />,
    );
    // 移动端抽屉以旧 localStorage 缓存 v1 同时挂载
    const drawerView = render(
      <AvatarProbe client={client} nodeId="node-A" hasAvatar={true} version="v1" />,
    );

    // v2 返回后必须正常提交，不得被 v1 挂载误杀
    await act(async () => {
      pending.get("v2")?.(new Blob(["v2"]));
      await Promise.resolve();
    });
    drawerView.unmount();

    expect(mainView.container.textContent).toBe("blob:coexist-1");
  });

  it("removeNode tears down live connection when deleting connectedNodeId even if activeNodeId diverged", () => {
    const unsub = vi.fn();
    const fakeClient = { kind: "live" } as unknown as MioBackendClient;
    useNodeStore.setState({
      nodes: [
        { id: "n1", name: "N1", baseUrl: "https://n1.example.com", token: "a" },
        { id: "n2", name: "N2", baseUrl: "https://n2.example.com", token: "b" },
      ],
      activeNodeId: "n2",
      connectedNodeId: "n1",
      connectedBaseUrl: "https://n1.example.com",
      status: "connected",
      client: fakeClient,
      unsubscribeSse: unsub,
    });

    useNodeStore.getState().removeNode("n1");

    const st = useNodeStore.getState();
    expect(unsub).toHaveBeenCalledTimes(1);
    expect(st.client).toBeNull();
    expect(st.connectedNodeId).toBeNull();
    expect(st.connectedBaseUrl).toBeNull();
    expect(st.status).toBe("disconnected");
    expect(st.activeNodeId).toBe("n2");
  });

  it("dynamically hides Security Center in SettingsTreeNav for Desktop local sidecar and shows it for remote/web nodes", () => {
    vi.mocked(isBrowserWebRuntime).mockReturnValue(false);
    useNodeStore.setState({ activeNodeId: LOCAL_SIDECAR_NODE_ID, serverInfo: null });
    expect(isSecuritySectionAvailable(LOCAL_SIDECAR_NODE_ID)).toBe(false);
    expect(isSecuritySectionAvailable("remote-1")).toBe(true);

    const { rerender } = render(
      <SettingsTreeNav
        activeSection="nodes"
        onSelectSection={() => {}}
        expandedMap={{ group_service: true }}
      />,
    );
    expect(screen.queryByText("安全中心")).not.toBeInTheDocument();

    act(() => {
      useNodeStore.setState({ activeNodeId: "remote-1" });
    });
    rerender(
      <SettingsTreeNav
        activeSection="nodes"
        onSelectSection={() => {}}
        expandedMap={{ group_service: true }}
      />,
    );
    expect(screen.getByText("安全中心")).toBeInTheDocument();

    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
    expect(isSecuritySectionAvailable(LOCAL_SIDECAR_NODE_ID)).toBe(true);
  });
});
