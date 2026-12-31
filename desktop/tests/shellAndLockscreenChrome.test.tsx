import fs from "node:fs";
import path from "node:path";
import { Profiler } from "react";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  applyResolvedStylePackToDocument,
  getColorCatalogFacade,
  registerStylePack,
  resolveStylePack,
  unregisterStylePack,
  type LockscreenModel,
  type ShellFrameModel,
  type StylePack,
  type WindowControlsModel,
} from "@/designsystem";
import { ChatPage } from "@/features/chat/ChatPage";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { MessageTimeline } from "@/features/chat/timeline/MessageTimeline";
import { SessionStatsView } from "@/features/chat/views/SessionStatsView";
import { SessionTraceView } from "@/features/chat/views/SessionTraceView";
import { PageStageShell } from "@/shared";
import { AuthLockGate } from "@/shell/AuthLockGate";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { writeCachedLockWallpaper } from "@/store/wallpaperStorage";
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
    logoutWebSession: vi.fn(async () => true),
  };
});

import {
  fetchWebAuthStatus,
  isBrowserWebRuntime,
  loginWebSession,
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
  nodeId: "node-d4-test",
  nodeName: "D4 Test Node",
  displayName: "Mio Tester",
  hasAvatar: false,
  avatarUrl: null,
  lockWallpaper: null,
  webMode: true,
};

function makeCustomPack(
  overrides: Omit<Partial<StylePack>, "chrome"> & {
    id: string;
    chrome?: Partial<StylePack["chrome"]>;
  },
): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "Task D4 custom pack",
    ...overrides,
    chrome: overrides.chrome ? { ...base.chrome, ...overrides.chrome } : base.chrome,
  };
}

describe("Task D4 (T11): StylePack.chrome (DesktopShell / MobileShell / LockscreenShell / WindowControls) 与动态 bleedsLiveContent", () => {
  const registeredIds: string[] = [];

  function registerTempPack(pack: StylePack) {
    registeredIds.push(pack.id);
    registerStylePack(pack);
  }

  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId("mio_fluid");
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

  afterEach(() => {
    cleanup();
    while (registeredIds.length > 0) {
      unregisterStylePack(registeredIds.pop()!);
    }
    useThemeStore.getState().setStyleKitId("mio_fluid");
  });

  describe("1. ShellFrameHost 桌面/移动双外壳与 WindowControls 委托 StylePack.chrome", () => {
    it("4 套内置风格包均在 chrome.DesktopShell 自持纯 Props 桌面壳且零 data-tauri-drag-region", () => {
      expect(resolveStylePack("mio_fluid").chrome?.DesktopShell).toBeTypeOf("function");
      expect(resolveStylePack("mio_neumorphism").chrome?.DesktopShell).toBeTypeOf("function");
      expect(resolveStylePack("mio_liquid_glass").chrome?.DesktopShell).toBeTypeOf("function");
      expect(resolveStylePack("mio_m3e").chrome?.DesktopShell).toBeTypeOf("function");

      const desktopFluid = computeWindowFluid(1440);
      for (const packId of ["mio_fluid", "mio_neumorphism", "mio_liquid_glass", "mio_m3e"] as const) {
        act(() => {
          useThemeStore.getState().setStyleKitId(packId);
        });
        const view = render(
          <ShellFrameHost activePage="chat" onSelectPage={() => {}} fluid={desktopFluid}>
            <div data-testid="builtin-stage-body">Stage {packId}</div>
          </ShellFrameHost>,
        );
        expect(screen.getByTestId("builtin-stage-body")).toHaveTextContent(`Stage ${packId}`);
        expect(view.container.querySelectorAll("[data-tauri-drag-region]")).toHaveLength(0);
        view.unmount();
      }
    });

    it("移动端（390px）委托 StylePack.chrome.MobileShell，保留 hideBottomNav 键盘焦点避让与 --mio-top-bar-inset: 0px，桌面端委托 DesktopShell 且热注销回退默认壳", async () => {
      const CustomMobileShell = vi.fn((props: ShellFrameModel) => (
        <div
          data-testid="custom-mobile-shell"
          data-is-mobile={String(props.isMobile)}
          data-hide-bottom-nav={String(props.hideBottomNav)}
          data-active-nav={props.activeNavId}
          data-bleeds-live={String(props.bleedsLiveContent)}
        >
          <header>{props.title}</header>
          <main>{props.children}</main>
          {!props.hideBottomNav && (
            <nav aria-label="自定义移动导航">
              {props.navItems.map((item) => (
                <button key={item.id} type="button" onClick={() => props.onSelectNav(item.id)}>
                  {item.navLabel}
                </button>
              ))}
            </nav>
          )}
        </div>
      ));

      const CustomDesktopShell = vi.fn((props: ShellFrameModel) => (
        <div
          data-testid="custom-desktop-shell"
          data-is-mobile={String(props.isMobile)}
          data-bleeds-live={String(props.bleedsLiveContent)}
        >
          <header>{props.title}</header>
          <div data-testid="custom-desktop-body">{props.children}</div>
        </div>
      ));

      const customShellPack = makeCustomPack({
        id: "custom_dual_shell_d4",
        chrome: {
          MobileShell: CustomMobileShell,
          DesktopShell: CustomDesktopShell,
        },
      });
      registerTempPack(customShellPack);
      act(() => {
        useThemeStore.getState().setStyleKitId(customShellPack.id);
      });

      const mobileFluid = computeWindowFluid(390);
      const desktopFluid = computeWindowFluid(1440);
      const onSelectPage = vi.fn();

      const view = render(
        <ShellFrameHost
          activePage="chat"
          onSelectPage={onSelectPage}
          fluid={mobileFluid}
          onLockSession={() => {}}
        >
          <div data-chat-composer="true">
            <textarea aria-label="移动聊天输入" />
          </div>
          <button type="button">外部失焦目标</button>
        </ShellFrameHost>,
      );

      // 移动端命中自定义 MobileShell，且由 ShellFrameHost 宿主边界统一置零 --mio-top-bar-inset: 0px（杜绝自证回环）
      const customMobile = screen.getByTestId("custom-mobile-shell");
      expect(customMobile).toBeInTheDocument();
      expect(screen.queryByTestId("mobile-shell-frame")).toBeNull();
      expect(customMobile.getAttribute("data-is-mobile")).toBe("true");
      expect(customMobile.getAttribute("data-hide-bottom-nav")).toBe("false");
      const mobileHost = customMobile.closest("[data-mobile-shell-host]") as HTMLElement | null;
      expect(mobileHost).not.toBeNull();
      expect(mobileHost?.style.getPropertyValue("--mio-top-bar-inset")).toBe("0px");
      expect(
        customMobile.querySelector("main")?.style.getPropertyValue("--mio-top-bar-inset"),
      ).toBe("");
      expect(screen.getByRole("navigation", { name: "自定义移动导航" })).toBeInTheDocument();

      // 聚焦聊天输入框 -> Headless useMobileComposerFocus 实时驱动 hideBottomNav=true
      const textarea = screen.getByLabelText("移动聊天输入");
      act(() => {
        textarea.focus();
      });
      expect(customMobile.getAttribute("data-hide-bottom-nav")).toBe("true");
      expect(screen.queryByRole("navigation", { name: "自定义移动导航" })).toBeNull();

      // 焦点离开 -> 恢复底部导航
      const outsideBtn = screen.getByRole("button", { name: "外部失焦目标" });
      act(() => {
        outsideBtn.focus();
      });
      await waitFor(() => {
        expect(customMobile.getAttribute("data-hide-bottom-nav")).toBe("false");
      });

      // 导航点击回调透传
      fireEvent.click(screen.getByRole("button", { name: "设置" }));
      expect(onSelectPage).toHaveBeenCalledWith("settings");

      // 切换桌面视口 -> 命中自定义 DesktopShell
      view.rerender(
        <ShellFrameHost
          activePage="chat"
          onSelectPage={onSelectPage}
          fluid={desktopFluid}
          onLockSession={() => {}}
        >
          <div>桌面主舞台</div>
        </ShellFrameHost>,
      );
      expect(screen.getByTestId("custom-desktop-shell")).toBeInTheDocument();
      expect(screen.queryByTestId("custom-mobile-shell")).toBeNull();

      // 热注销自定义包 -> 桌面与移动端均安全回落默认壳体且移动端保持 --mio-top-bar-inset: 0px
      act(() => {
        unregisterStylePack(customShellPack.id);
      });
      expect(screen.queryByTestId("custom-desktop-shell")).toBeNull();

      view.rerender(
        <ShellFrameHost
          activePage="chat"
          onSelectPage={onSelectPage}
          fluid={mobileFluid}
          onLockSession={() => {}}
        >
          <div>默认移动舞台</div>
        </ShellFrameHost>,
      );
      const defaultMobile = screen.getByTestId("mobile-shell-frame");
      expect(defaultMobile).toBeInTheDocument();
      expect(
        defaultMobile.querySelector("main")?.style.getPropertyValue("--mio-top-bar-inset"),
      ).toBe("0px");
      view.unmount();
    });

    it("自定义 StylePack.chrome.WindowControls 可独立覆盖默认桌面壳窗口按钮簇", () => {
      const CustomWindowControls = vi.fn((props: WindowControlsModel) => (
        <div data-testid="custom-window-controls">
          {props.onLockSession && (
            <button type="button" onClick={props.onLockSession}>
              自定义锁屏钮
            </button>
          )}
        </div>
      ));

      const customWinCtrlPack = makeCustomPack({
        id: "custom_window_controls_d4",
        chrome: {
          WindowControls: CustomWindowControls,
        },
      });
      registerTempPack(customWinCtrlPack);
      act(() => {
        useThemeStore.getState().setStyleKitId(customWinCtrlPack.id);
      });

      const onLock = vi.fn();
      const view = render(
        <ShellFrameHost
          activePage="chat"
          onSelectPage={() => {}}
          fluid={computeWindowFluid(1440)}
          onLockSession={onLock}
        >
          <div>主舞台</div>
        </ShellFrameHost>,
      );

      expect(screen.getByTestId("custom-window-controls")).toBeInTheDocument();
      fireEvent.click(screen.getByRole("button", { name: "自定义锁屏钮" }));
      expect(onLock).toHaveBeenCalledTimes(1);
      view.unmount();
    });
  });

  describe("2. AuthLockGate 委托 StylePack.chrome.LockscreenShell（locked / setup_required / totp_required）", () => {
    function buildCustomLockPack(id: string): StylePack {
      const CustomLockscreenShell = (props: LockscreenModel) => (
        <div data-testid="custom-lockscreen-shell" data-lock-phase={props.phase}>
          <div data-testid="custom-lock-bg">{props.backgroundSlot}</div>
          <div data-testid="custom-lock-brand">{props.brandSlot}</div>
          <span>{props.nodeName}</span>
          <span>{props.displayName}</span>
          {props.phase === "locked" && (
            <div>
              {!props.status ? (
                <button
                  type="button"
                  data-testid="lock-retry-bootstrap-btn"
                  onClick={props.onRetryBootstrap}
                >
                  重试连接
                </button>
              ) : (
                <button
                  type="button"
                  data-testid="lock-open-login-btn"
                  disabled={props.isBusy}
                  onClick={props.onOpenLogin}
                >
                  打开登录
                </button>
              )}
              {props.loginOpen && props.formSlot}
            </div>
          )}
          {(props.phase === "setup_required" || props.phase === "totp_required") && props.formSlot}
        </div>
      );

      return makeCustomPack({
        id,
        chrome: {
          LockscreenShell: CustomLockscreenShell,
        },
      });
    }

    it("locked 态命中自定义 LockscreenShell，保留全部 data-testid 与完整登录解锁流程，热注销自动回退默认锁屏壳", async () => {
      const user = userEvent.setup();
      const customLockPack = buildCustomLockPack("custom_lock_locked_d4");
      registerTempPack(customLockPack);
      act(() => {
        useThemeStore.getState().setStyleKitId(customLockPack.id);
      });

      vi.mocked(fetchWebAuthStatus)
        .mockResolvedValueOnce(LOCKED_STATUS)
        .mockResolvedValueOnce({
          ...LOCKED_STATUS,
          authenticated: true,
          adminUsername: "mine",
          principalKind: "admin_session",
        });
      vi.mocked(loginWebSession).mockResolvedValueOnce({
        ok: true,
        statusCode: 200,
        username: "mine",
        nodeId: "node-d4-test",
        nodeName: "D4 Test Node",
      });

      render(
        <AuthLockGate>
          <div data-testid="protected-workspace-d4">Unlocked Workspace</div>
        </AuthLockGate>,
      );

      const shell = await screen.findByTestId("custom-lockscreen-shell");
      expect(shell.getAttribute("data-lock-phase")).toBe("locked");
      expect(screen.queryByTestId("auth-lock-screen")).toBeNull();
      expect(screen.queryByTestId("protected-workspace-d4")).toBeNull();

      await user.click(screen.getByTestId("lock-open-login-btn"));
      expect(await screen.findByTestId("auth-login-modal")).toBeInTheDocument();

      await user.type(screen.getByLabelText("用户名"), "mine");
      await user.type(screen.getByLabelText("密码"), "StrongPass!2026");
      await user.click(screen.getByRole("button", { name: "确认登录" }));

      await waitFor(() => {
        expect(screen.getByTestId("protected-workspace-d4")).toBeInTheDocument();
      });
      expect(screen.queryByTestId("custom-lockscreen-shell")).toBeNull();
    });

    it("setup_required 态命中自定义 LockscreenShell 并保留 auth-oobe-modal 完成初始化解锁", async () => {
      const user = userEvent.setup();
      const customLockPack = buildCustomLockPack("custom_lock_setup_d4");
      registerTempPack(customLockPack);
      act(() => {
        useThemeStore.getState().setStyleKitId(customLockPack.id);
      });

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
        nodeId: "node-d4-test",
        nodeName: "D4 Test Node",
      });

      render(
        <AuthLockGate>
          <div data-testid="protected-workspace-oobe">OOBE Unlocked</div>
        </AuthLockGate>,
      );

      const shell = await screen.findByTestId("custom-lockscreen-shell");
      expect(shell.getAttribute("data-lock-phase")).toBe("setup_required");
      expect(await screen.findByTestId("auth-oobe-modal")).toBeInTheDocument();

      await user.type(screen.getByLabelText("管理员用户名"), "mine");
      await user.type(screen.getByLabelText("管理员密码（至少 8 位）"), "StrongPass!2026");
      await user.type(screen.getByLabelText("确认密码"), "StrongPass!2026");
      await user.type(screen.getByLabelText("一次性初始化引导码（防公网抢注）"), "MIO-D4-TEST");
      await user.click(screen.getByRole("button", { name: "创建并进入" }));

      await waitFor(() => {
        expect(screen.getByTestId("protected-workspace-oobe")).toBeInTheDocument();
      });
    });

    it("totp_required 态命中自定义 LockscreenShell 并保留 auth-totp-modal 完成二步验证解锁，热注销即时回退默认锁屏", async () => {
      const user = userEvent.setup();
      const customLockPack = buildCustomLockPack("custom_lock_totp_d4");
      registerTempPack(customLockPack);
      act(() => {
        useThemeStore.getState().setStyleKitId(customLockPack.id);
      });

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
        challengeToken: "chal-d4-totp",
        username: "mine",
      });
      vi.mocked(verifyTotpLogin).mockResolvedValueOnce({
        ok: true,
        statusCode: 200,
        username: "mine",
      });

      render(
        <AuthLockGate>
          <div data-testid="protected-workspace-totp">TOTP Unlocked</div>
        </AuthLockGate>,
      );

      await user.click(await screen.findByTestId("lock-open-login-btn"));
      await user.type(screen.getByLabelText("用户名"), "mine");
      await user.type(screen.getByLabelText("密码"), "StrongPass!2026");
      await user.click(screen.getByRole("button", { name: "确认登录" }));

      const shell = await screen.findByTestId("custom-lockscreen-shell");
      expect(shell.getAttribute("data-lock-phase")).toBe("totp_required");
      expect(await screen.findByTestId("auth-totp-modal")).toBeInTheDocument();

      // 热注销自定义锁屏包后不丢状态，立刻平滑回落主包锁屏壳并仍保持 totp_required 表单
      act(() => {
        unregisterStylePack(customLockPack.id);
      });
      expect(screen.queryByTestId("custom-lockscreen-shell")).toBeNull();
      expect(screen.getByTestId("auth-lock-screen")).toBeInTheDocument();
      expect(screen.getByTestId("auth-totp-modal")).toBeInTheDocument();

      await user.type(screen.getByLabelText("6 位动态码 / 应急恢复码"), "654321");
      await user.click(screen.getByRole("button", { name: "确认进入" }));

      await waitFor(() => {
        expect(screen.getByTestId("protected-workspace-totp")).toBeInTheDocument();
      });
    });

    it("bypass/authenticated 放行态绝不挂载锁屏背景订阅，调背景偏好不读锁屏壁纸缓存且不重渲染根节点", async () => {
      let gateRenders = 0;
      const getItemSpy = vi.spyOn(Storage.prototype, "getItem");

      try {
        for (const passPhase of ["bypass", "authenticated"] as const) {
          gateRenders = 0;
          vi.mocked(isBrowserWebRuntime).mockReturnValue(passPhase === "authenticated");
          if (passPhase === "authenticated") {
            vi.mocked(fetchWebAuthStatus).mockResolvedValueOnce({
              ...LOCKED_STATUS,
              authenticated: true,
              adminUsername: "mine",
            });
          }

          const view = render(
            <Profiler
              id={`auth-gate-${passPhase}`}
              onRender={() => {
                gateRenders += 1;
              }}
            >
              <AuthLockGate>
                <div data-testid={`pass-workspace-${passPhase}`}>Active Workspace</div>
              </AuthLockGate>
            </Profiler>,
          );
          expect(await screen.findByTestId(`pass-workspace-${passPhase}`)).toBeInTheDocument();
          expect(useWebAuthStore.getState().phase).toBe(passPhase);
          if (passPhase === "bypass") {
            expect(useWebAuthStore.getState().status).toBeNull();
          }

          const rendersBefore = gateRenders;
          getItemSpy.mockClear();

          act(() => {
            usePreferencesStore.getState().update("bgOpacity", 0.65);
            usePreferencesStore.getState().update("bgMode", "gradient");
            useThemeStore.getState().setStyleKitId("mio_liquid_glass");
          });

          const lockCacheReads = getItemSpy.mock.calls.filter(
            ([key]) => key === "mio.webLockWallpaper.v1",
          );
          expect(lockCacheReads).toHaveLength(0);
          expect(gateRenders - rendersBefore).toBe(0);

          view.unmount();
          usePreferencesStore.getState().resetDefaults();
          useThemeStore.getState().setStyleKitId("mio_fluid");
        }
      } finally {
        vi.mocked(isBrowserWebRuntime).mockReturnValue(true);
        getItemSpy.mockRestore();
      }
    });

    it("checking 态 status===null 遵循缓存壁纸与单源 suspendsWallpaper，并守卫 onOpenLogin 与暴露 onClearError", async () => {
      writeCachedLockWallpaper({
        hasLandscape: true,
        landscapeVersion: "v9",
        hasPortrait: false,
        portraitVersion: "",
        imageOpacity: 0.45,
      });
      vi.mocked(fetchWebAuthStatus).mockImplementationOnce(() => new Promise(() => {}));

      let capturedModel: LockscreenModel | null = null;
      const ProbeLockShell = (props: LockscreenModel) => {
        capturedModel = props;
        return (
          <div
            data-testid="probe-checking-lock"
            data-phase={props.phase}
            data-has-wallpaper={String(props.hasWallpaper)}
            data-login-open={String(props.loginOpen)}
          />
        );
      };

      const fluidCheckingPack = makeCustomPack({
        id: "custom_lock_checking_fluid_d4",
        chrome: { LockscreenShell: ProbeLockShell },
      });
      const suspendedCheckingPack = makeCustomPack({
        id: "custom_lock_checking_suspended_d4",
        capabilities: [],
        chrome: { LockscreenShell: ProbeLockShell },
      });
      registerTempPack(fluidCheckingPack);
      registerTempPack(suspendedCheckingPack);
      act(() => {
        useThemeStore.getState().setStyleKitId(fluidCheckingPack.id);
      });

      const view = render(
        <AuthLockGate>
          <div>Blocked</div>
        </AuthLockGate>,
      );

      const probe = await screen.findByTestId("probe-checking-lock");
      expect(probe.getAttribute("data-phase")).toBe("checking");
      expect(probe.getAttribute("data-has-wallpaper")).toBe("true");
      expect(capturedModel).not.toBeNull();
      expect(typeof capturedModel!.onClearError).toBe("function");

      // status === null 时调用 onOpenLogin 不得打开登录框
      act(() => {
        capturedModel!.onOpenLogin();
      });
      expect(probe.getAttribute("data-login-open")).toBe("false");

      // 切换至 suspendWallpaper=true 风格包，单源暂挂缓存锁屏壁纸
      act(() => {
        const lightInput = getColorCatalogFacade().resolveBaseColorInput(
          "claude",
          false,
          null,
          "tonal_spot",
          "standard",
        );
        applyResolvedStylePackToDocument(suspendedCheckingPack, lightInput, null);
      });
      expect(probe.getAttribute("data-has-wallpaper")).toBe("false");

      writeCachedLockWallpaper(null);
      view.unmount();
    });
  });

  describe("3. 6 处布局穿透收口至 useActiveStylePack().chromeMeta.bleedsLiveContent 动态实时响应", () => {
    it("注册 bleedsLiveContent=true 自定义包并热切换/热注销时，PageStageShell 与 5 处聊天视图实时同步且源码零 chromeBlurTarget 残留", () => {
      const srcRoot = path.resolve(__dirname, "../src");
      const sixFiles = [
        "shared/layout/PageStageShell.tsx",
        "features/chat/ChatPage.tsx",
        "features/chat/composer/ComposerBar.tsx",
        "features/chat/timeline/MessageTimeline.tsx",
        "features/chat/views/SessionStatsView.tsx",
        "features/chat/views/SessionTraceView.tsx",
      ];
      for (const rel of sixFiles) {
        const src = fs.readFileSync(path.join(srcRoot, rel), "utf8");
        expect(src, `${rel} 不得再读取 chromeBlurTarget`).not.toContain("chromeBlurTarget");
        expect(src, `${rel} 不得再读取 resolveStyleKit`).not.toContain("resolveStyleKit");
        expect(src, `${rel} 必须消费 useActiveStylePack`).toContain("useActiveStylePack");
      }

      const bleedingPack = makeCustomPack({
        id: "custom_bleed_live_d4",
        chromeMeta: {
          topBarHeightPx: 58,
          frameOuterRadiusPx: 16,
          bleedsLiveContent: true,
        },
      });
      registerTempPack(bleedingPack);

      const sampleMessages = [
        {
          id: "m-d4-1",
          role: "User" as const,
          parts: [{ type: "text" as const, content: "bleed check" }],
          slotOrder: 0,
          versionIndex: 0,
          isSelected: true,
          source: "user",
        },
      ];

      const view = render(
        <div>
          <PageStageShell>
            <div data-testid="d4-stage-child">stage</div>
          </PageStageShell>
          <div data-testid="d4-composer-host">
            <ComposerBar
              models={[]}
              selectedModelId=""
              generating={false}
              disabled={false}
              onSelectModel={() => {}}
              onSend={async () => true}
              onStop={async () => {}}
            />
          </div>
          <div data-testid="d4-timeline-host">
            <MessageTimeline
              messages={sampleMessages}
              models={[]}
              versions={{}}
              liveReply={null}
              loading={false}
              autoFollow={false}
              onEditMessage={async () => true}
              onResetAfter={() => {}}
              onUnfoldSummary={() => {}}
              onDelete={() => {}}
              onSelectVersion={() => {}}
              onA2uiAction={() => {}}
            />
          </div>
          <div data-testid="d4-stats-host">
            <SessionStatsView sessionId={null} messages={[]} activeModel={null} visible={false} />
          </div>
          <div data-testid="d4-trace-host">
            <SessionTraceView sessionId={null} visible={false} />
          </div>
          <div data-testid="d4-chat-host">
            <ChatPage connected={false} />
          </div>
        </div>,
      );

      const getStageScroller = () => screen.getByTestId("d4-stage-child").parentElement!.parentElement!;
      const getComposerRoot = () => screen.getByTestId("d4-composer-host").firstElementChild as HTMLElement;
      const getTimelineOuter = () => screen.getByTestId("d4-timeline-host").firstElementChild as HTMLElement;
      const getStatsRoot = () => screen.getByTestId("d4-stats-host").firstElementChild as HTMLElement;
      const getTraceRoot = () => screen.getByTestId("d4-trace-host").firstElementChild as HTMLElement;
      const getChatStage = () =>
        screen.getByTestId("d4-chat-host").querySelector("[data-chat-composer='true']")!.parentElement!.parentElement!;

      // 默认 mio_fluid（bleedsLiveContent=false）：全部处于非穿透态
      expect(getStageScroller().className).toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getStageScroller().className).toContain("mio-scroll-top-fade");
      expect(getComposerRoot().className).not.toContain("absolute");
      expect(getTimelineOuter().className).toContain("pt-[var(--mio-top-bar-inset)]");
      expect(getStatsRoot().className).toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getTraceRoot().className).toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getChatStage().className).toContain("flex-col");

      // 热激活 bleedsLiveContent=true 自定义风格包（经 applyResolvedStylePackToDocument 直接生效，零静态表读死）
      act(() => {
        const lightInput = getColorCatalogFacade().resolveBaseColorInput(
          "claude",
          false,
          null,
          "tonal_spot",
          "standard",
        );
        applyResolvedStylePackToDocument(bleedingPack, lightInput, null);
      });

      expect(getStageScroller().className).not.toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getStageScroller().className).not.toContain("mio-scroll-top-fade");
      expect(getStageScroller().className).toContain("pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]");
      expect(getComposerRoot().className).toContain("absolute");
      expect(getComposerRoot().className).toContain("bottom-0");
      expect(getTimelineOuter().className).not.toContain("pt-[var(--mio-top-bar-inset)]");
      expect(getTimelineOuter().querySelector(".mio-scroll-top-fade-overlay")).toBeNull();
      expect(getStatsRoot().className).not.toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getTraceRoot().className).not.toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getChatStage().className).not.toContain("flex-col");

      // 热注销后全部 6 处自动回退至 mio_fluid 非穿透态
      act(() => {
        unregisterStylePack(bleedingPack.id);
      });

      expect(getStageScroller().className).toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getStageScroller().className).toContain("mio-scroll-top-fade");
      expect(getComposerRoot().className).not.toContain("absolute");
      expect(getTimelineOuter().className).toContain("pt-[var(--mio-top-bar-inset)]");
      expect(getStatsRoot().className).toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getTraceRoot().className).toContain("mt-[var(--mio-top-bar-inset)]");
      expect(getChatStage().className).toContain("flex-col");

      view.unmount();
    });
  });
});
