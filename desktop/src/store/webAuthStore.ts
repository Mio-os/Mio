import { create } from "zustand";
import type { NodeBackground } from "@/api/configTypes";
import {
  fetchWebAuthStatus,
  isBrowserWebRuntime,
  loginWebSession,
  logoutWebSession,
  setupAdminAccount,
  verifyTotpLogin,
  type WebAuthStatus,
} from "@/api/webAuth";
import { captureEpoch } from "./epochGuard";
import { registerNodeScopeReset } from "./nodeScopeReset";
import { writeCachedLockWallpaper } from "./wallpaperStorage";

export type WebAuthPhase =
  | "idle"
  | "checking"
  | "setup_required"
  | "locked"
  | "totp_required"
  | "authenticated"
  | "bypass";

interface WebAuthState {
  phase: WebAuthPhase;
  status: WebAuthStatus | null;
  error: string | null;
  retryAfterSeconds: number;
  submitting: boolean;
  /** 两步登录时的 5 分钟短命挑战令牌（仅存内存）。 */
  totpChallengeToken: string | null;
  /** 同源 Web 会话单调代次：每次进入或退出 authenticated 时递增，防止旧会话迟到 401/onAllRevoked 误踢新登录会话。 */
  webSessionEpoch: number;
  /** 原生桌面端管理远端节点安全中心时的 15 分钟内存态管理员会话（绑定节点 ID 与目标地址，切节点或改地址立即销毁，永不落盘）。 */
  scopedAdminToken: string | null;
  scopedAdminNodeId: string | null;
  scopedAdminBaseUrl: string | null;

  bootstrap: () => Promise<void>;
  setupAdmin: (req: {
    username: string;
    password: string;
    setupCode?: string;
    remember?: boolean;
  }) => Promise<boolean>;
  login: (username: string, password: string, remember: boolean) => Promise<boolean>;
  submitTotp: (code: string) => Promise<boolean>;
  cancelTotp: () => void;
  setScopedAdminToken: (nodeId: string, token: string | null, baseUrl?: string) => void;
  clearScopedAdminTokenIfMatch: (nodeId: string, expectedToken: string | null) => boolean;
  syncLockWallpaperFromNodeBg: (dto: NodeBackground) => void;
  syncLockProfileAfterMutation: (clearAvatar?: boolean) => void;
  lockNow: (revokeAll?: boolean) => Promise<void>;
  handleSessionExpired: (silent?: boolean) => void;
  clearError: () => void;
  tickRetryCountdown: () => void;
}

function normalizeScopeBaseUrl(baseUrl?: string | null): string {
  return (baseUrl ?? "").trim().replace(/\/+$/, "");
}

function mergeAuthedStatus(
  prev: WebAuthStatus | null,
  res: { username?: string; nodeId?: string; nodeName?: string },
): WebAuthStatus {
  return {
    authRequired: prev?.authRequired ?? true,
    authenticated: true,
    setupRequired: false,
    requiresSetupCode: false,
    totpEnabled: prev?.totpEnabled ?? false,
    adminUsername: res.username ?? prev?.adminUsername ?? null,
    principalKind: "admin_session",
    nodeId: res.nodeId ?? prev?.nodeId ?? "",
    nodeName: res.nodeName ?? prev?.nodeName ?? "Mio Server",
    displayName: prev?.displayName ?? "Mio",
    hasAvatar: prev?.hasAvatar ?? false,
    avatarUrl: prev?.avatarUrl ?? null,
    lockWallpaper: prev?.lockWallpaper ?? null,
    webMode: prev?.webMode ?? true,
  };
}

export const useWebAuthStore = create<WebAuthState>((set, get) => {
  let authEpoch = 0;
  let lockWallpaperSeq = 0;
  let lockProfileSeq = 0;
  const nextAuthGuard = () => {
    authEpoch += 1;
    lockWallpaperSeq += 1;
    lockProfileSeq += 1;
    return captureEpoch(() => authEpoch);
  };

  async function finalizeAuthenticatedFlow(
    guard: ReturnType<typeof captureEpoch>,
    res: { username?: string; nodeId?: string; nodeName?: string },
    cookieMissingHint: string,
  ): Promise<boolean> {
    const refreshed = await fetchWebAuthStatus().catch(() => null);
    if (!guard.isFresh()) return false;
    if (refreshed) {
      writeCachedLockWallpaper(refreshed.lockWallpaper);
    }
    if (refreshed && refreshed.authRequired && !refreshed.authenticated) {
      set({
        phase: "locked",
        status: refreshed,
        totpChallengeToken: null,
        error: cookieMissingHint,
        retryAfterSeconds: 0,
        submitting: false,
      });
      return false;
    }
    set((prev) => ({
      phase: "authenticated",
      webSessionEpoch: prev.webSessionEpoch + 1,
      status: refreshed ?? mergeAuthedStatus(prev.status, res),
      totpChallengeToken: null,
      error: null,
      retryAfterSeconds: 0,
      submitting: false,
    }));
    return true;
  }

  return {
    phase: isBrowserWebRuntime() ? "idle" : "bypass",
    status: null,
    error: null,
    retryAfterSeconds: 0,
    submitting: false,
    totpChallengeToken: null,
    webSessionEpoch: 0,
    scopedAdminToken: null,
    scopedAdminNodeId: null,
    scopedAdminBaseUrl: null,

    async bootstrap() {
      const guard = nextAuthGuard();
      if (!isBrowserWebRuntime()) {
        set({
          phase: "bypass",
          status: null,
          error: null,
          submitting: false,
          retryAfterSeconds: 0,
          totpChallengeToken: null,
        });
        return;
      }
      set({
        phase: "checking",
        error: null,
        submitting: false,
        retryAfterSeconds: 0,
        totpChallengeToken: null,
      });
      try {
        const status = await fetchWebAuthStatus();
        if (!guard.isFresh()) return;
        if (!status) {
          writeCachedLockWallpaper(null);
          set({ phase: "bypass", status: null, error: null });
          return;
        }
        writeCachedLockWallpaper(status.lockWallpaper);
        if (status.setupRequired) {
          set({ phase: "setup_required", status, error: null, retryAfterSeconds: 0 });
          return;
        }
        if (!status.authRequired || status.authenticated) {
          set((prev) => ({
            phase: "authenticated",
            webSessionEpoch: prev.webSessionEpoch + 1,
            status,
            error: null,
            retryAfterSeconds: 0,
          }));
          return;
        }
        set({ phase: "locked", status, error: null });
      } catch (err) {
        guard.apply(() =>
          set({
            phase: "locked",
            status: null,
            error: err instanceof Error ? err.message : "连接认证服务失败，请稍后重试",
          }),
        );
      }
    },

    async setupAdmin(req) {
      if (get().submitting) return false;
      const guard = nextAuthGuard();
      set({ submitting: true, error: null });
      try {
        const res = await setupAdminAccount(req);
        if (!guard.isFresh()) return false;
        if (res.ok) {
          return finalizeAuthenticatedFlow(
            guard,
            res,
            "账号已创建，但浏览器未保留会话 Cookie（请检查 HTTPS/Cookie 设置后重试）",
          );
        }
        set({
          submitting: false,
          error: res.error ?? "初始化管理员账号失败",
          retryAfterSeconds: res.retryAfterSeconds ?? 0,
        });
        return false;
      } catch (err) {
        guard.apply(() =>
          set({
            submitting: false,
            error: err instanceof Error ? err.message : "初始化请求失败，请重试",
          }),
        );
        return false;
      }
    },

    async login(username, password, remember) {
      if (get().submitting) return false;
      const guard = nextAuthGuard();
      set({ submitting: true, error: null });
      try {
        const res = await loginWebSession({ username, password, remember });
        if (!guard.isFresh()) return false;
        if (res.ok && res.requiresTotp && res.challengeToken) {
          set({
            phase: "totp_required",
            totpChallengeToken: res.challengeToken,
            error: null,
            retryAfterSeconds: 0,
            submitting: false,
          });
          return true;
        }
        if (res.ok && !res.requiresTotp) {
          return finalizeAuthenticatedFlow(
            guard,
            res,
            "登录已验证，但浏览器未保留会话 Cookie（请检查 HTTPS/Cookie 设置后重试）",
          );
        }
        set({
          submitting: false,
          error: res.error ?? "用户名或密码不正确",
          retryAfterSeconds: res.retryAfterSeconds ?? 0,
        });
        return false;
      } catch (err) {
        guard.apply(() =>
          set({
            submitting: false,
            error: err instanceof Error ? err.message : "认证请求失败，请重试",
          }),
        );
        return false;
      }
    },

    async submitTotp(code) {
      const challengeToken = get().totpChallengeToken;
      if (!challengeToken || get().submitting) return false;
      const guard = nextAuthGuard();
      set({ submitting: true, error: null });
      try {
        const res = await verifyTotpLogin({ challengeToken, code: code.trim() });
        if (!guard.isFresh()) return false;
        if (res.ok) {
          return finalizeAuthenticatedFlow(
            guard,
            res,
            "二步验证已通过，但浏览器未保留会话 Cookie（请检查 HTTPS/Cookie 设置后重试）",
          );
        }
        set({
          submitting: false,
          error: res.error ?? "动态码或恢复码无效",
          retryAfterSeconds: res.retryAfterSeconds ?? 0,
        });
        return false;
      } catch (err) {
        guard.apply(() =>
          set({
            submitting: false,
            error: err instanceof Error ? err.message : "二步验证请求失败，请重试",
          }),
        );
        return false;
      }
    },

    cancelTotp() {
      nextAuthGuard();
      set({
        phase: "locked",
        totpChallengeToken: null,
        error: null,
        submitting: false,
      });
    },

    setScopedAdminToken(nodeId, token, baseUrl) {
      if (!token) {
        if (get().scopedAdminNodeId === nodeId) {
          set({
            scopedAdminNodeId: null,
            scopedAdminBaseUrl: null,
            scopedAdminToken: null,
          });
        }
        return;
      }
      set({
        scopedAdminNodeId: nodeId,
        scopedAdminBaseUrl: normalizeScopeBaseUrl(baseUrl),
        scopedAdminToken: token,
      });
    },

    clearScopedAdminTokenIfMatch(nodeId, expectedToken) {
      if (!expectedToken) return false;
      const st = get();
      if (st.scopedAdminNodeId === nodeId && st.scopedAdminToken === expectedToken) {
        set({
          scopedAdminNodeId: null,
          scopedAdminBaseUrl: null,
          scopedAdminToken: null,
        });
        return true;
      }
      return false;
    },

    syncLockWallpaperFromNodeBg(dto) {
      if (!isBrowserWebRuntime()) return;
      const wallSeq = ++lockWallpaperSeq;
      const shouldShow =
        dto.showOnLockScreen && dto.mode === "image" && (dto.hasLandscape || dto.hasPortrait);
      if (!shouldShow) {
        writeCachedLockWallpaper(null);
        set((prev) =>
          prev.status?.lockWallpaper
            ? { status: { ...prev.status, lockWallpaper: null } }
            : prev,
        );
        return;
      }
      const nextLock = {
        hasLandscape: dto.hasLandscape,
        landscapeVersion: dto.landscapeVersion,
        hasPortrait: dto.hasPortrait,
        portraitVersion: dto.portraitVersion,
        imageOpacity: dto.imageOpacity,
      };
      const cur = get().status;
      if (cur?.lockWallpaper) {
        writeCachedLockWallpaper(nextLock);
        set((prev) =>
          prev.status
            ? { status: { ...prev.status, lockWallpaper: nextLock } }
            : prev,
        );
        return;
      }
      // 原先 lockWallpaper 为 null 时，必须向服务端静默对账，严格尊重 --hide-lock-profile
      if (get().phase !== "authenticated") return;
      const epoch = get().webSessionEpoch;
      void fetchWebAuthStatus()
        .then((refreshed) => {
          if (
            !refreshed ||
            wallSeq !== lockWallpaperSeq ||
            get().phase !== "authenticated" ||
            get().webSessionEpoch !== epoch
          ) {
            return;
          }
          writeCachedLockWallpaper(refreshed.lockWallpaper);
          set((prev) => ({
            status: prev.status
              ? { ...prev.status, lockWallpaper: refreshed.lockWallpaper }
              : refreshed,
          }));
        })
        .catch((err) => {
          console.warn("[webAuthStore] 同步锁屏壁纸状态失败:", err);
        });
    },

    syncLockProfileAfterMutation(clearAvatar = false) {
      if (!isBrowserWebRuntime()) return;
      const profSeq = ++lockProfileSeq;
      const wallSeq = lockWallpaperSeq;
      if (clearAvatar) {
        set((prev) =>
          prev.status && (prev.status.hasAvatar || prev.status.avatarUrl)
            ? { status: { ...prev.status, hasAvatar: false, avatarUrl: null } }
            : prev,
        );
      }
      if (get().phase !== "authenticated") return;
      const epoch = get().webSessionEpoch;
      void fetchWebAuthStatus()
        .then((refreshed) => {
          if (
            !refreshed ||
            profSeq !== lockProfileSeq ||
            get().phase !== "authenticated" ||
            get().webSessionEpoch !== epoch
          ) {
            return;
          }
          const canUpdateWallpaper = wallSeq === lockWallpaperSeq;
          if (canUpdateWallpaper) {
            lockWallpaperSeq += 1;
            writeCachedLockWallpaper(refreshed.lockWallpaper);
          }
          set((prev) => {
            if (!prev.status) {
              return canUpdateWallpaper
                ? { status: refreshed }
                : { status: { ...refreshed, lockWallpaper: null } };
            }
            return {
              status: {
                ...prev.status,
                displayName: refreshed.displayName,
                hasAvatar: refreshed.hasAvatar,
                avatarUrl: refreshed.avatarUrl,
                ...(canUpdateWallpaper ? { lockWallpaper: refreshed.lockWallpaper } : {}),
              },
            };
          });
        })
        .catch((err) => {
          console.warn("[webAuthStore] 同步锁屏个人资料失败:", err);
        });
    },

    async lockNow(revokeAll = false) {
      const guard = nextAuthGuard();
      const prev = get().status;
      // 立即收起主工作区防止慢速登出期间继续暴露界面，同时置 submitting=true 阻止并发登录与 Set-Cookie: Max-Age=0 竞态互踩
      set((s) => ({
        phase: prev?.setupRequired ? "setup_required" : "locked",
        webSessionEpoch: s.webSessionEpoch + 1,
        status: prev
          ? { ...prev, authenticated: false, principalKind: null, adminUsername: null }
          : null,
        totpChallengeToken: null,
        error: null,
        retryAfterSeconds: 0,
        submitting: true,
      }));
      const loggedOut = await logoutWebSession(revokeAll);
      if (!guard.isFresh()) return;
      const refreshed = await fetchWebAuthStatus().catch(() => null);
      if (!guard.isFresh()) return;
      if (refreshed) {
        writeCachedLockWallpaper(refreshed.lockWallpaper);
      }
      const stillAuthenticated = !loggedOut || Boolean(refreshed?.authenticated);
      const logoutWarn = stillAuthenticated
        ? "服务端退出登录未完成，当前浏览器会话可能仍有效，请检查网络后重试退出或关闭浏览器"
        : null;
      if (refreshed?.setupRequired) {
        set({
          phase: "setup_required",
          status: refreshed,
          error: logoutWarn,
          submitting: false,
        });
        return;
      }
      if (refreshed && !refreshed.authRequired) {
        set((s) => ({
          phase: "authenticated",
          webSessionEpoch: s.webSessionEpoch + 1,
          status: refreshed,
          error: null,
          submitting: false,
        }));
        return;
      }
      set({
        phase: "locked",
        status: refreshed
          ? { ...refreshed, authenticated: false, principalKind: null, adminUsername: null }
          : prev
            ? { ...prev, authenticated: false, principalKind: null, adminUsername: null }
            : null,
        error: logoutWarn,
        submitting: false,
      });
    },

    handleSessionExpired(silent = false) {
      // 仅在已放行 authenticated 态响应迟到 401，杜绝打断进行中的 lockNow / login / totp_required 流程
      if (!isBrowserWebRuntime() || get().phase !== "authenticated") return;
      const guard = nextAuthGuard();
      const prev = get().status;
      set((s) => ({
        phase: prev?.setupRequired ? "setup_required" : "locked",
        webSessionEpoch: s.webSessionEpoch + 1,
        status: prev
          ? { ...prev, authenticated: false, principalKind: null, adminUsername: null }
          : null,
        totpChallengeToken: null,
        retryAfterSeconds: 0,
        error: silent ? null : "登录会话已失效，请重新验证身份",
        submitting: false,
      }));
      // 后台刷新一次 /auth/status：若服务端刚刚执行 --reset-admin 或更新了锁屏隐身/壁纸策略，自动同步最新状态
      void fetchWebAuthStatus()
        .then((refreshed) => {
          if (!guard.isFresh() || !refreshed) return;
          writeCachedLockWallpaper(refreshed.lockWallpaper);
          if (refreshed.setupRequired) {
            set({ phase: "setup_required", status: refreshed, error: null, submitting: false });
            return;
          }
          if (!refreshed.authRequired) {
            set((s) => ({
              phase: "authenticated",
              webSessionEpoch: s.webSessionEpoch + 1,
              status: refreshed,
              error: null,
              submitting: false,
            }));
            return;
          }
          set({
            status: {
              ...refreshed,
              authenticated: false,
              principalKind: null,
              adminUsername: null,
            },
          });
        })
        .catch((err) => {
          console.warn("[webAuthStore] 会话失效后刷新认证状态失败:", err);
        });
    },

    clearError() {
      set({ error: null });
    },

    tickRetryCountdown() {
      const cur = get().retryAfterSeconds;
      if (cur <= 1) {
        set({ retryAfterSeconds: 0, error: null });
      } else {
        set({ retryAfterSeconds: cur - 1 });
      }
    },
  };
});

registerNodeScopeReset(() => {
  useWebAuthStore.setState({
    scopedAdminToken: null,
    scopedAdminNodeId: null,
    scopedAdminBaseUrl: null,
  });
});
