import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { AuthLockGate } from "@/shell/AuthLockGate";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { useWebAuthStore } from "@/store/webAuthStore";

vi.mock("@/api/webAuth", async () => {
  const actual = await vi.importActual<typeof import("@/api/webAuth")>("@/api/webAuth");
  return {
    ...actual,
    isBrowserWebRuntime: vi.fn(() => true),
    fetchWebAuthStatus: vi.fn(),
    unlockWebSession: vi.fn(),
    logoutWebSession: vi.fn(async () => true),
  };
});

import { fetchWebAuthStatus, unlockWebSession } from "@/api/webAuth";

const LOCKED_STATUS = {
  authRequired: true,
  authenticated: false,
  nodeId: "node-web-test",
  nodeName: "Home Lab Node",
  displayName: "Mio Owner",
  hasAvatar: false,
  avatarUrl: null,
  webMode: true,
  hasCustomPassword: true,
};

describe("Web Lock Screen & PC/Mobile Dual Shell", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useWebAuthStore.setState({
      phase: "idle",
      status: null,
      error: null,
      retryAfterSeconds: 0,
      submitting: false,
    });
  });

  it("blocks main shell until unlocked via two-stage vertical capsule -> login modal", async () => {
    const user = userEvent.setup();
    vi.mocked(fetchWebAuthStatus)
      .mockResolvedValueOnce(LOCKED_STATUS)
      .mockResolvedValueOnce({ ...LOCKED_STATUS, authenticated: true });
    vi.mocked(unlockWebSession)
      .mockResolvedValueOnce({ ok: false, statusCode: 401, error: "口令不正确，请重试" })
      .mockResolvedValueOnce({ ok: true, statusCode: 200, nodeId: "node-web-test", nodeName: "Home Lab Node" });

    render(
      <AuthLockGate>
        <div data-testid="protected-app-shell">Protected Workspace</div>
      </AuthLockGate>,
    );

    // 1. Lock screen capsule renders, protected workspace is NOT mounted
    expect(await screen.findByTestId("auth-lock-screen")).toBeInTheDocument();
    expect(screen.getByText("Mio Owner")).toBeInTheDocument();
    expect(screen.getByText("Home Lab Node")).toBeInTheDocument();
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();
    expect(screen.queryByTestId("auth-login-modal")).not.toBeInTheDocument();

    // 2. Clicking 「登录」 opens real login modal
    await user.click(screen.getByTestId("lock-open-login-btn"));
    expect(await screen.findByTestId("auth-login-modal")).toBeInTheDocument();

    // 3. Wrong passphrase shows error and keeps app locked
    const input = screen.getByLabelText("访问口令");
    await user.type(input, "wrong-pwd");
    await user.click(screen.getByRole("button", { name: "确认登录" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("口令不正确");
    expect(screen.queryByTestId("protected-app-shell")).not.toBeInTheDocument();

    // 4. Correct passphrase unlocks and mounts protected workspace
    await user.clear(input);
    await user.type(input, "correct-pin");
    await user.click(screen.getByRole("button", { name: "确认登录" }));

    await waitFor(() => {
      expect(screen.getByTestId("protected-app-shell")).toBeInTheDocument();
    });
    expect(unlockWebSession).toHaveBeenLastCalledWith("correct-pin", true);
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
    // Web browser mode hides Tauri native window controls
    expect(screen.queryByRole("button", { name: "最小化" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "关闭窗口" })).not.toBeInTheDocument();
  });
});
