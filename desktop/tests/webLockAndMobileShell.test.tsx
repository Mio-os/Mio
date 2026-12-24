import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { MioApiError } from "@/api/httpErrorParser";
import type { NodeBackground } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import { SecuritySection } from "@/features/settings/SecuritySection";
import { AuthLockGate } from "@/shell/AuthLockGate";
import { SecurityTotpCard } from "@/features/settings/SecurityTotpCard";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { captureEpoch } from "@/store/epochGuard";
import { hydrateNodeSlotBlobs, type NodeBgSlotSlice } from "@/store/nodeBackgroundSync";
import { useNodeStore } from "@/store/nodeStore";
import { useWebAuthStore } from "@/store/webAuthStore";

vi.mock("@/api/webAuth", async () => {
  const actual = await vi.importActual<typeof import("@/api/webAuth")>("@/api/webAuth");
  return {
    ...actual,
    isBrowserWebRuntime: vi.fn(() => true),
    fetchWebAuthStatus: vi.fn(),
    setupAdminAccount: vi.fn(),
    loginWebSession: vi.fn(),
    verifyTotpLogin: vi.fn(),
    beginTotpSetup: vi.fn(),
    enableTotp: vi.fn(),
    listAuthSessions: vi.fn(async () => []),
    listApiTokens: vi.fn(async () => []),
    revokeApiToken: vi.fn(async () => undefined),
    revokeAuthSession: vi.fn(async () => undefined),
    getTotpStatus: vi.fn(async () => ({ ok: true, enabled: false, remaining: 0 })),
    logoutWebSession: vi.fn(async () => true),
  };
});

import {
  beginTotpSetup,
  enableTotp,
  fetchWebAuthStatus,
  isBrowserWebRuntime,
  listApiTokens,
  listAuthSessions,
  loginWebSession,
  logoutWebSession,
  revokeApiToken,
  revokeAuthSession,
  setupAdminAccount,
  verifyTotpLogin,
} from "@/api/webAuth";

const LOCKED_STATUS = {
  authRequired: true,
  authenticated: false,
  setupRequired: false,
  requiresSetupCode: false,
  totpEnabled: false,
  adminUsername: null,
  principalKind: null,
  nodeId: "node-web-test",
  nodeName: "Home Lab Node",
  displayName: "Mio Owner",
  hasAvatar: false,
  avatarUrl: null,
  lockWallpaper: null,
  webMode: true,
};

describe("Web Lock Screen, OOBE & PC/Mobile Dual Shell", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useWebAuthStore.setState({
      phase: "idle",
      status: null,
      error: null,
      retryAfterSeconds: 0,
      submitting: false,
      totpChallengeToken: null,
      webSessionEpoch: 0,
      scopedAdminToken: null,
      scopedAdminNodeId: null,
      scopedAdminBaseUrl: null,
    });
  });

  it("guides first-run OOBE with setup code before unlocking protected workspace", async () => {
    const user = userEvent.setup();
    vi.mocked(fetchWebAuthStatus)
      .mockResolvedValueOnce({ ...LOCKED_STATUS, setupRequired: true, requiresSetupCode: true })
      .mockResolvedValueOnce({
        ...LOCKED_STATUS,
        authenticated: true,
        adminUsername: "mine",
        principalKind: "admin_session",
      });
    vi.mocked(setupAdminAccount).mockResolvedValueOnce({
      ok: true,
      statusCode: 200,
      username: "mine",
      nodeId: "node-web-test",
      nodeName: "Home Lab Node",
    });

    render(
      <AuthLockGate>
        <div data-testid="protected-app-shell">Protected Workspace</div>
      </AuthLockGate>,
    );

    expect(await screen.findByTestId("auth-oobe-modal")).toBeInTheDocument();
    await user.type(screen.getByLabelText("管理员用户名"), "mine");
    await user.type(screen.getByLabelText("管理员密码（至少 8 位）"), "StrongPass!2026");
    await user.type(screen.getByLabelText("确认密码"), "StrongPass!2026");
    await user.type(screen.getByLabelText("一次性初始化引导码（防公网抢注）"), "MIO-7K4P-9XQ2");
    await user.click(screen.getByRole("button", { name: "创建并进入" }));

    await waitFor(() => {
      expect(screen.getByTestId("protected-app-shell")).toBeInTheDocument();
    });
    expect(setupAdminAccount).toHaveBeenCalledWith({
      username: "mine",
      password: "StrongPass!2026",
      setupCode: "MIO-7K4P-9XQ2",
      remember: true,
    });
  });

  it("blocks main shell until unlocked via two-stage vertical capsule -> username/password modal", async () => {
    const user = userEvent.setup();
    vi.mocked(fetchWebAuthStatus)
      .mockResolvedValueOnce(LOCKED_STATUS)
      .mockResolvedValueOnce({
        ...LOCKED_STATUS,
        authenticated: true,
        adminUsername: "mine",
        principalKind: "admin_session",
      });
    vi.mocked(loginWebSession)
      .mockResolvedValueOnce({ ok: false, statusCode: 401, error: "用户名或密码不正确" })
      .mockResolvedValueOnce({
        ok: true,
        statusCode: 200,
        username: "mine",
        nodeId: "node-web-test",
        nodeName: "Home Lab Node",
      });

    render(
      <AuthLockGate>
        <div data-testid="protected-app-shell">Protected Workspace</div>
      </AuthLockGate>,
    );

    expect(await screen.findByTestId("auth-lock-screen")).toBeInTheDocument();
    expect(screen.getByText("Mio Owner")).toBeInTheDocument();
    expect(screen.getByText("Home Lab Node")).toBeInTheDocument();
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();

    await user.click(screen.getByTestId("lock-open-login-btn"));
    expect(await screen.findByTestId("auth-login-modal")).toBeInTheDocument();

    const userInput = screen.getByLabelText("用户名");
    const pwdInput = screen.getByLabelText("密码");
    await user.type(userInput, "mine");
    await user.type(pwdInput, "wrong-pwd");
    await user.click(screen.getByRole("button", { name: "确认登录" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("用户名或密码不正确");
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();

    await user.clear(pwdInput);
    await user.type(pwdInput, "StrongPass!2026");
    await user.click(screen.getByRole("button", { name: "确认登录" }));

    await waitFor(() => {
      expect(screen.getByTestId("protected-app-shell")).toBeInTheDocument();
    });
    expect(loginWebSession).toHaveBeenLastCalledWith({
      username: "mine",
      password: "StrongPass!2026",
      remember: true,
    });
  });

  it("handles two-step TOTP challenge and renders offline SVG QR + 8 recovery codes in SecurityTotpCard", async () => {
    const user = userEvent.setup();
    vi.mocked(fetchWebAuthStatus)
      .mockResolvedValueOnce({ ...LOCKED_STATUS, totpEnabled: true })
      .mockResolvedValueOnce({
        ...LOCKED_STATUS,
        authenticated: true,
        totpEnabled: true,
        adminUsername: "mine",
        principalKind: "admin_session",
      });
    vi.mocked(loginWebSession).mockResolvedValueOnce({
      ok: true,
      statusCode: 200,
      requiresTotp: true,
      challengeToken: "mio_chal_abc",
      username: "mine",
    });
    vi.mocked(verifyTotpLogin).mockResolvedValueOnce({
      ok: true,
      statusCode: 200,
      username: "mine",
    });

    const { unmount } = render(
      <AuthLockGate>
        <div data-testid="protected-app-shell">Protected Workspace</div>
      </AuthLockGate>,
    );

    await user.click(await screen.findByTestId("lock-open-login-btn"));
    await user.type(screen.getByLabelText("用户名"), "mine");
    await user.type(screen.getByLabelText("密码"), "StrongPass!2026");
    await user.click(screen.getByRole("button", { name: "确认登录" }));

    expect(await screen.findByTestId("auth-totp-modal")).toBeInTheDocument();
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();
    await user.type(screen.getByLabelText("6 位动态码 / 应急恢复码"), "123456");
    await user.click(screen.getByRole("button", { name: "确认进入" }));

    await waitFor(() => {
      expect(screen.getByTestId("protected-app-shell")).toBeInTheDocument();
    });
    expect(verifyTotpLogin).toHaveBeenCalledWith({
      challengeToken: "mio_chal_abc",
      code: "123456",
    });
    unmount();

    vi.mocked(beginTotpSetup).mockResolvedValueOnce({
      secretBase32: "JBSWY3DPEHPK3PXP",
      otpauthUri: "otpauth://totp/Mio:mine?secret=JBSWY3DPEHPK3PXP&issuer=Mio",
      qrSize: 4,
      qrModules: [1, 0, 1, 0, 0, 1, 0, 1, 1, 1, 0, 0, 0, 0, 1, 1],
    });
    vi.mocked(enableTotp).mockResolvedValueOnce({
      ok: true,
      recoveryCodes: ["AAAA-BBBB-CC", "DDDD-EEEE-FF"],
    });
    const onRefresh = vi.fn(async () => {});
    render(
      <SecurityTotpCard
        totpEnabled={false}
        remainingRecoveryCodes={0}
        baseUrl=""
        adminSessionToken={null}
        onRefresh={onRefresh}
      />,
    );
    await user.type(screen.getByPlaceholderText("输入当前管理员密码以生成绑定二维码"), "StrongPass!2026");
    await user.click(screen.getByRole("button", { name: "开启二步验证" }));
    expect(await screen.findByTestId("totp-qr-svg")).toBeInTheDocument();
    await user.type(screen.getByPlaceholderText("输入验证器显示的 6 位动态码"), "654321");
    await user.click(screen.getByRole("button", { name: "确认并启用" }));
    expect(await screen.findByTestId("totp-recovery-box")).toBeInTheDocument();
    expect(screen.getByText("AAAA-BBBB-CC")).toBeInTheDocument();
    expect(onRefresh).toHaveBeenCalledTimes(1);
  });

  it("dispatches MobileShellFrame on <768px and DesktopFolderFrame without Tauri window buttons on Web PC", () => {
    const mobileFluid = computeWindowFluid(390);
    expect(mobileFluid.isMobile).toBe(true);

    const { rerender } = render(
      <ShellFrameHost
        activePage="chat"
        onSelectPage={() => {}}
        fluid={mobileFluid}
        onLockSession={() => {}}
      >
        <div>Mobile Content</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("mobile-shell-frame")).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "移动端主导航" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "锁屏" })).toBeInTheDocument();

    const desktopFluid = computeWindowFluid(1440);
    expect(desktopFluid.isMobile).toBe(false);
    rerender(
      <ShellFrameHost
        activePage="chat"
        onSelectPage={() => {}}
        fluid={desktopFluid}
        onLockSession={() => {}}
      >
        <div>Desktop Content</div>
      </ShellFrameHost>,
    );
    expect(screen.queryByTestId("mobile-shell-frame")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "锁屏" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "最小化" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "关闭窗口" })).not.toBeInTheDocument();
  });

  it("fails closed on transient 503 during bootstrap and offers retry instead of bypassing lock", async () => {
    const user = userEvent.setup();
    vi.mocked(fetchWebAuthStatus)
      .mockRejectedValueOnce(new MioApiError("网关暂不可用", { status: 503, code: "HTTP_503", retryable: true }))
      .mockResolvedValueOnce(LOCKED_STATUS);

    render(
      <AuthLockGate>
        <div data-testid="protected-app-shell">Protected Workspace</div>
      </AuthLockGate>,
    );

    expect(await screen.findByTestId("lock-bootstrap-error")).toHaveTextContent("网关暂不可用");
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();
    expect(useWebAuthStore.getState().phase).toBe("locked");

    await user.click(screen.getByTestId("lock-retry-bootstrap-btn"));
    expect(await screen.findByTestId("lock-open-login-btn")).toBeInTheDocument();
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();
  });

  it("hydrateNodeSlotBlobs avoids premature ObjectURL revoke and drops stale epoch fetches cleanly", async () => {
    const created: string[] = [];
    const revoked: string[] = [];
    const createSpy = vi.spyOn(URL, "createObjectURL").mockImplementation(() => {
      const next = `blob:test-${created.length + 1}`;
      created.push(next);
      return next;
    });
    const revokeSpy = vi.spyOn(URL, "revokeObjectURL").mockImplementation((u) => {
      revoked.push(u);
    });

    try {
      let epoch = 1;
      let state: NodeBgSlotSlice = {
        nodeBg: null,
        nodeBgSyncing: true,
        nodeBgLandscapeUrl: "blob:existing-v1",
        nodeBgLandscapeVer: "v1",
        nodeBgPortraitUrl: "",
        nodeBgPortraitVer: "",
      };
      let resolveBlob!: (b: Blob) => void;
      const client = {
        fetchNodeBackgroundBlob: vi.fn(
          () =>
            new Promise<Blob>((resolve) => {
              resolveBlob = resolve;
            }),
        ),
      } as unknown as MioBackendClient;
      const dto: NodeBackground = {
        mode: "image",
        solidColor: "",
        gradientId: "aurora",
        imageOpacity: 0.4,
        showOnLockScreen: false,
        hasLandscape: true,
        landscapeVersion: "v2",
        hasPortrait: false,
        portraitVersion: "",
        updatedAt: 10,
      };
      const guard = captureEpoch(() => epoch);
      const pending = hydrateNodeSlotBlobs(
        client,
        "node-test-bg",
        dto,
        guard,
        () => state,
        (partial) => {
          state = { ...state, ...partial };
        },
        () => {},
      );
      // 等待期间旧 URL 不应被提前销毁
      expect(revoked).toEqual([]);
      // 模拟节点切换导致代次过期
      epoch = 2;
      resolveBlob(new Blob(["png"]));
      await pending;
      // 过期响应不得创建或泄漏 ObjectURL，也不得破坏当前 URL
      expect(created).toEqual([]);
      expect(revoked).toEqual([]);
      expect(state.nodeBgLandscapeUrl).toBe("blob:existing-v1");
    } finally {
      createSpy.mockRestore();
      revokeSpy.mockRestore();
    }
  });

  it("discards stale SecuritySection responses and clears sensitive state on active node switch", async () => {
    vi.mocked(isBrowserWebRuntime).mockReturnValue(false);
    let resolveNodeA!: (v: typeof LOCKED_STATUS) => void;
    vi.mocked(fetchWebAuthStatus)
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveNodeA = resolve;
          }),
      )
      .mockResolvedValueOnce({
        ...LOCKED_STATUS,
        nodeId: "node-b",
        nodeName: "Node B",
        authenticated: false,
        principalKind: null,
      });

    useNodeStore.setState({
      nodes: [
        { id: "node-a", name: "Node A", baseUrl: "https://a.example.com", token: "t-a" },
        { id: "node-b", name: "Node B", baseUrl: "https://b.example.com", token: "t-b" },
      ],
      activeNodeId: "node-a",
      status: "connected",
    });
    useWebAuthStore.setState({
      scopedAdminNodeId: "node-a",
      scopedAdminBaseUrl: "https://a.example.com",
      scopedAdminToken: "admin-a",
    });

    const { rerender } = render(<SecuritySection key="node-a" />);

    // 切到 Node B（key 切换触发 Node A 卸载，且先于 Node A 响应返回）
    useNodeStore.setState({ activeNodeId: "node-b" });
    useWebAuthStore.setState({
      scopedAdminNodeId: "node-b",
      scopedAdminBaseUrl: "https://b.example.com",
      scopedAdminToken: "admin-b",
    });
    rerender(<SecuritySection key="node-b" />);

    // Node A 的迟到管理员态响应不得污染或清空 Node B 的令牌
    resolveNodeA({
      ...LOCKED_STATUS,
      nodeId: "node-a",
      nodeName: "Node A",
      authenticated: false,
      adminUsername: "leaked-admin-a",
      principalKind: null,
    });

    await waitFor(() => {
      expect(screen.getByText("需要管理员解锁")).toBeInTheDocument();
    });
    expect(screen.queryByText("管理员：leaked-admin-a")).not.toBeInTheDocument();
    expect(listAuthSessions).not.toHaveBeenCalled();
    expect(listApiTokens).not.toHaveBeenCalled();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
  });

  it("refuses post-login bypass when browser rejects session cookie (refreshed authenticated=false)", async () => {
    vi.mocked(loginWebSession).mockResolvedValueOnce({
      ok: true,
      statusCode: 200,
      username: "mine",
      nodeId: "node-web-test",
      nodeName: "Home Lab Node",
    });
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
      ...LOCKED_STATUS,
      authenticated: false,
    });
    useWebAuthStore.setState({ phase: "locked", status: LOCKED_STATUS });

    const ok = await useWebAuthStore.getState().login("mine", "StrongPass!2026", true);
    expect(ok).toBe(false);
    expect(useWebAuthStore.getState().phase).toBe("locked");
    expect(useWebAuthStore.getState().error).toContain("Cookie");
  });

  it("fetchWebAuthStatus throws in non-dev runtime when 200 OK returns HTML instead of JSON", async () => {
    const actual = await vi.importActual<typeof import("@/api/webAuth")>("@/api/webAuth");
    const fetchSpy = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      new Response("<html>Maintenance</html>", {
        status: 200,
        headers: { "content-type": "text/html" },
      }),
    );
    try {
      await expect(actual.fetchWebAuthStatus()).rejects.toThrow(/非 JSON/);
    } finally {
      fetchSpy.mockRestore();
    }
  });

  it("shows explicit warning on lock capsule when server logout fails and preserves error before modal opens", async () => {
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
      ...LOCKED_STATUS,
      authenticated: true,
    });
    render(
      <AuthLockGate>
        <div data-testid="protected-app-shell">Protected Workspace</div>
      </AuthLockGate>,
    );
    expect(await screen.findByTestId("protected-app-shell")).toBeInTheDocument();

    let resolveLogout!: (ok: boolean) => void;
    vi.mocked(logoutWebSession).mockImplementationOnce(
      () =>
        new Promise<boolean>((resolve) => {
          resolveLogout = resolve;
        }),
    );
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
      ...LOCKED_STATUS,
      authenticated: true,
    });

    const lockPromise = useWebAuthStore.getState().lockNow(false);
    // Logout in flight: lock screen is shown immediately and login CTA is disabled until server logout settles
    const loginBtn = await screen.findByTestId("lock-open-login-btn");
    expect(loginBtn).toBeDisabled();

    resolveLogout(false);
    await lockPromise;

    expect(useWebAuthStore.getState().phase).toBe("locked");
    expect(useWebAuthStore.getState().submitting).toBe(false);
    expect(await screen.findByTestId("lock-status-error")).toHaveTextContent("退出登录未完成");
    expect(screen.getByTestId("lock-open-login-btn")).not.toBeDisabled();
  });

  it("clears scopedAdminToken when active node baseUrl changes and prevents cross-host exfiltration", () => {
    useNodeStore.setState({
      nodes: [{ id: "n1", name: "Server A", baseUrl: "https://a.example.com", token: "tok" }],
      activeNodeId: "n1",
      status: "connected",
    });
    useWebAuthStore.getState().setScopedAdminToken("n1", "secret-admin-a", "https://a.example.com/");
    expect(useWebAuthStore.getState().scopedAdminToken).toBe("secret-admin-a");
    expect(useWebAuthStore.getState().scopedAdminBaseUrl).toBe("https://a.example.com");

    // 仅保存改地址（不 disconnect）必须立即销毁绑定旧主机的管理员令牌
    useNodeStore.getState().upsertNode({
      id: "n1",
      name: "Server B",
      baseUrl: "https://b.example.com",
      token: "tok",
    });
    expect(useWebAuthStore.getState().scopedAdminToken).toBeNull();
    expect(useWebAuthStore.getState().scopedAdminBaseUrl).toBeNull();

    // 异节点清零调用不得误清当前节点的令牌；同节点 CAS 清零仅在令牌一致时才清空
    useWebAuthStore.getState().setScopedAdminToken("n1", "secret-admin-b", "https://b.example.com");
    useWebAuthStore.getState().setScopedAdminToken("other-node", null);
    expect(useWebAuthStore.getState().clearScopedAdminTokenIfMatch("n1", "stale-tok-old")).toBe(
      false,
    );
    expect(useWebAuthStore.getState().scopedAdminToken).toBe("secret-admin-b");
    expect(useWebAuthStore.getState().clearScopedAdminTokenIfMatch("n1", "secret-admin-b")).toBe(
      true,
    );
    expect(useWebAuthStore.getState().scopedAdminToken).toBeNull();
  });

  it("ignores late 401 during totp_required and refreshes /auth/status on session expiry (--reset-admin)", async () => {
    // 1. 处于 totp_required 期间的迟到 401 不得抹掉 challengeToken 或踢回 locked
    useWebAuthStore.setState({
      phase: "totp_required",
      status: LOCKED_STATUS,
      totpChallengeToken: "chal-123",
    });
    useWebAuthStore.getState().handleSessionExpired(false);
    expect(useWebAuthStore.getState().phase).toBe("totp_required");
    expect(useWebAuthStore.getState().totpChallengeToken).toBe("chal-123");

    // 2. authenticated 态收到 401：立即抹除 adminUsername 并后台重拉 /auth/status，若已 --reset-admin 自动切 setup_required
    vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
      ...LOCKED_STATUS,
      setupRequired: true,
      requiresSetupCode: true,
      adminUsername: null,
    });
    useWebAuthStore.setState({
      phase: "authenticated",
      status: { ...LOCKED_STATUS, authenticated: true, adminUsername: "alice" },
    });
    useWebAuthStore.getState().handleSessionExpired(false);
    expect(useWebAuthStore.getState().status?.adminUsername).toBeNull();
    await waitFor(() => {
      expect(useWebAuthStore.getState().phase).toBe("setup_required");
    });
  });

  it("refuses empty nodeId in preferencesStore local wallpaper save when disconnected", async () => {
    const { usePreferencesStore } = await import("@/store/preferencesStore");
    usePreferencesStore.setState({ activeBgNodeId: "" });
    const fakeFile = new File([new Uint8Array([1, 2, 3])], "bg.png", { type: "image/png" });
    await expect(usePreferencesStore.getState().setLocalWallpaper(fakeFile)).rejects.toThrow(
      /未选择节点/,
    );
  });

  it("CAS preserves remote tok2 store & unlocked UI when stale tok1 revoke 401 or 200 OK settles late", async () => {
    const user = userEvent.setup();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(false);
    const adminStatus = {
      ...LOCKED_STATUS,
      nodeId: "node-a",
      nodeName: "Node A",
      authenticated: true,
      adminUsername: "mine",
      principalKind: "admin_session",
    };
    const tokItem = {
      id: "tok-1",
      name: "主力机",
      prefix: "mio_pat_1234…",
      createdAt: 1700000000000,
    };
    const sessItem = {
      id: "sess-1",
      label: "Desktop",
      ipAddr: "127.0.0.1",
      createdAt: 1700000000000,
      lastSeenAt: 1700000000000,
      expiresAt: 1800000000000,
      current: true,
    };
    // 根据实际携带令牌模拟真实服务端：tok1 已失效，tok2 有效
    vi.mocked(fetchWebAuthStatus).mockImplementation(async (_base, tok) =>
      tok === "tok2" || tok === "tok1"
        ? tok === "tok2" || useWebAuthStore.getState().scopedAdminToken === "tok1"
          ? adminStatus
          : { ...LOCKED_STATUS, nodeId: "node-a", nodeName: "Node A", authenticated: false, principalKind: null }
        : { ...LOCKED_STATUS, nodeId: "node-a", nodeName: "Node A", authenticated: false, principalKind: null },
    );
    vi.mocked(listApiTokens).mockResolvedValue([tokItem, { ...tokItem, id: "tok-2", name: "备用机" }]);
    vi.mocked(listAuthSessions).mockResolvedValue([sessItem]);

    let rejectOldTokenRevoke!: (err: unknown) => void;
    let resolveOldTokenRevokeOk!: () => void;
    vi.mocked(revokeApiToken)
      .mockImplementationOnce(() => new Promise<void>((_, reject) => { rejectOldTokenRevoke = reject; }))
      .mockImplementationOnce(() => new Promise<void>((resolve) => { resolveOldTokenRevokeOk = resolve; }));
    let resolveOldSessionRevoke!: () => void;
    vi.mocked(revokeAuthSession).mockImplementationOnce(
      () => new Promise<void>((resolve) => { resolveOldSessionRevoke = resolve; }),
    );

    useNodeStore.setState({
      nodes: [{ id: "node-a", name: "Node A", baseUrl: "https://a.example.com", token: "pat-a" }],
      activeNodeId: "node-a",
      status: "connected",
    });
    useWebAuthStore.getState().setScopedAdminToken("node-a", "tok1", "https://a.example.com");

    render(<SecuritySection />);
    await waitFor(() => {
      expect(screen.getByText("管理员会话已验证")).toBeInTheDocument();
      expect(screen.getByText("主力机")).toBeInTheDocument();
    });

    // 在 tok1 下发起三个慢请求（吊销 PAT #1 将 401、吊销 PAT #2 将 200 OK 调 onRefresh、退出当前会话将 200 OK 调 onAllRevoked）
    const revokeBtns = screen.getAllByRole("button", { name: "吊销" });
    await user.click(revokeBtns[0]);
    await user.click(screen.getByRole("button", { name: "确认吊销" }));
    await user.click(revokeBtns[1]);
    await user.click(screen.getByRole("button", { name: "确认吊销" }));
    await user.click(screen.getByRole("button", { name: "退出当前" }));

    // 请求在途期间同节点重新解锁拿到 tok2
    await act(async () => {
      useWebAuthStore.getState().setScopedAdminToken("node-a", "tok2", "https://a.example.com");
    });
    await waitFor(() => {
      expect(useWebAuthStore.getState().scopedAdminToken).toBe("tok2");
    });

    const casSpy = vi.spyOn(useWebAuthStore.getState(), "clearScopedAdminTokenIfMatch");
    // 旧 tok1 迟到 401 / 200 OK revoke / 200 OK 退出当前会话均由卡片 opEpochRef 与 store CAS 双层拦截
    await act(async () => {
      rejectOldTokenRevoke(new MioApiError("会话已过期", { status: 401, code: "UNAUTHORIZED", retryable: false }));
      resolveOldTokenRevokeOk();
      resolveOldSessionRevoke();
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(casSpy).not.toHaveBeenCalled();
    expect(useWebAuthStore.getState().clearScopedAdminTokenIfMatch("node-a", "tok1")).toBe(false);
    expect(useWebAuthStore.getState().scopedAdminToken).toBe("tok2");
    expect(screen.getByText("管理员会话已验证")).toBeInTheDocument();
    expect(screen.getByText("主力机")).toBeInTheDocument();
    casSpy.mockRestore();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
  });

  it("node switch drops in-flight same-origin session revoke without disconnecting new remote node", async () => {
    const user = userEvent.setup();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
    const authed = { ...LOCKED_STATUS, authenticated: true, adminUsername: "mine", principalKind: "admin_session" };
    vi.mocked(fetchWebAuthStatus).mockResolvedValue(authed);
    vi.mocked(listApiTokens).mockResolvedValue([]);
    vi.mocked(listAuthSessions).mockResolvedValue([
      { id: "s1", label: "Web Browser", ipAddr: "127.0.0.1", createdAt: 1, lastSeenAt: 1, expiresAt: 2, current: true },
    ]);
    let resolveRevoke!: () => void;
    vi.mocked(revokeAuthSession).mockImplementationOnce(() => new Promise<void>((r) => { resolveRevoke = r; }));
    useNodeStore.setState({
      nodes: [
        { id: "web-origin-node", name: "当前服务", baseUrl: window.location.origin, token: "" },
        { id: "remote-node-b", name: "Node B", baseUrl: "https://b.example.com", token: "pat-b" },
      ],
      activeNodeId: "web-origin-node",
      status: "connected",
    });
    useWebAuthStore.setState({ phase: "authenticated", webSessionEpoch: 3, status: authed });
    render(<SecuritySection />);
    await waitFor(() => expect(screen.getByText("Web Browser")).toBeInTheDocument());
    await user.click(screen.getByRole("button", { name: "退出当前" }));
    await act(async () => { useNodeStore.setState({ activeNodeId: "remote-node-b", status: "connected" }); });
    await act(async () => { resolveRevoke(); await Promise.resolve(); await Promise.resolve(); });
    expect(useNodeStore.getState().activeNodeId).toBe("remote-node-b");
    expect(useNodeStore.getState().status).toBe("connected");
    expect(useWebAuthStore.getState().phase).toBe("authenticated");
  });

  it("webSessionEpoch prevents stale Session 1 401 from kicking out newly re-authenticated Session 2", async () => {
    const user = userEvent.setup();
    vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
    const webOrigin = window.location.origin;
    const authedStatus = {
      ...LOCKED_STATUS,
      authenticated: true,
      adminUsername: "mine",
      principalKind: "admin_session",
    };
    const tokItem = {
      id: "tok-web-1",
      name: "旧设备",
      prefix: "mio_pat_web…",
      createdAt: 1700000000000,
    };
    vi.mocked(fetchWebAuthStatus).mockResolvedValue(authedStatus);
    vi.mocked(listApiTokens).mockResolvedValue([tokItem]);
    vi.mocked(listAuthSessions).mockResolvedValue([]);

    let rejectSession1Revoke!: (err: unknown) => void;
    vi.mocked(revokeApiToken).mockImplementationOnce(
      () => new Promise<void>((_, reject) => { rejectSession1Revoke = reject; }),
    );
    vi.mocked(loginWebSession).mockResolvedValueOnce({
      ok: true,
      statusCode: 200,
      username: "mine",
      nodeId: "node-web-test",
      nodeName: "Home Lab Node",
    });

    useNodeStore.setState({
      nodes: [{ id: "web-origin-node", name: "当前服务", baseUrl: webOrigin, token: "" }],
      activeNodeId: "web-origin-node",
      status: "connected",
    });
    useWebAuthStore.setState({
      phase: "authenticated",
      webSessionEpoch: 1,
      status: authedStatus,
    });

    const { unmount } = render(<SecuritySection />);
    await waitFor(() => {
      expect(screen.getByText("旧设备")).toBeInTheDocument();
    });

    // Session 1 发起吊销 PAT（在途）
    await user.click(screen.getByRole("button", { name: "吊销" }));
    await user.click(screen.getByRole("button", { name: "确认吊销" }));

    // 锁屏卸载并重新登录进入 Session 2（webSessionEpoch 递增）
    unmount();
    await useWebAuthStore.getState().lockNow(false);
    const relogged = await useWebAuthStore.getState().login("mine", "StrongPass!2026", true);
    expect(relogged).toBe(true);
    expect(useWebAuthStore.getState().phase).toBe("authenticated");
    const session2Epoch = useWebAuthStore.getState().webSessionEpoch;
    expect(session2Epoch).toBeGreaterThan(1);

    // 使用真实 MioApiError(message, { status: 401 }) 验证 Session 1 迟到 401 绝不可把 Session 2 踢回锁屏
    await act(async () => {
      rejectSession1Revoke(
        new MioApiError("旧会话已失效", { status: 401, code: "UNAUTHORIZED", retryable: false }),
      );
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(useWebAuthStore.getState().phase).toBe("authenticated");
    expect(useWebAuthStore.getState().webSessionEpoch).toBe(session2Epoch);
  });
});
