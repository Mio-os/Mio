import { create } from "zustand";
import {
  fetchWebAuthStatus,
  isBrowserWebRuntime,
  logoutWebSession,
  unlockWebSession,
  type WebAuthStatus,
} from "@/api/webAuth";

export type WebAuthPhase = "idle" | "checking" | "locked" | "authenticated" | "bypass";

interface WebAuthState {
  phase: WebAuthPhase;
  status: WebAuthStatus | null;
  error: string | null;
  retryAfterSeconds: number;
  submitting: boolean;

  bootstrap: () => Promise<void>;
  unlock: (passphrase: string, remember: boolean) => Promise<boolean>;
  lockNow: (revokeAll?: boolean) => Promise<void>;
  handleSessionExpired: () => void;
  clearError: () => void;
  tickRetryCountdown: () => void;
}

export const useWebAuthStore = create<WebAuthState>((set, get) => ({
  phase: isBrowserWebRuntime() ? "idle" : "bypass",
  status: null,
  error: null,
  retryAfterSeconds: 0,
  submitting: false,

  async bootstrap() {
    if (!isBrowserWebRuntime()) {
      set({ phase: "bypass", status: null, error: null });
      return;
    }
    set({ phase: "checking", error: null });
    try {
      const status = await fetchWebAuthStatus();
      if (!status) {
        // 独立开发服务器（未挂载于 mio-server 同源端口）：放行原本地节点模式
        set({ phase: "bypass", status: null, error: null });
        return;
      }
      if (!status.authRequired || status.authenticated) {
        set({ phase: "authenticated", status, error: null, retryAfterSeconds: 0 });
        return;
      }
      set({ phase: "locked", status, error: null });
    } catch (err) {
      set({
        phase: "locked",
        error: err instanceof Error ? err.message : "连接认证服务失败，请重试",
      });
    }
  },

  async unlock(passphrase, remember) {
    if (get().submitting) return false;
    set({ submitting: true, error: null });
    try {
      const res = await unlockWebSession(passphrase, remember);
      if (res.ok) {
        const refreshed = await fetchWebAuthStatus().catch(() => null);
        set({
          phase: "authenticated",
          status: refreshed ?? get().status,
          error: null,
          retryAfterSeconds: 0,
          submitting: false,
        });
        return true;
      }
      set({
        submitting: false,
        error: res.error ?? "口令不正确，请重试",
        retryAfterSeconds: res.retryAfterSeconds ?? 0,
      });
      return false;
    } catch (err) {
      set({
        submitting: false,
        error: err instanceof Error ? err.message : "解锁请求失败，请检查网络连接",
      });
      return false;
    }
  },

  async lockNow(revokeAll = false) {
    try {
      await logoutWebSession(revokeAll);
    } catch (err) {
      console.warn("[webAuthStore] logoutWebSession failed:", err);
    }
    const refreshed = await fetchWebAuthStatus().catch(() => null);
    if (refreshed && refreshed.authRequired) {
      set({
        phase: "locked",
        status: { ...refreshed, authenticated: false },
        error: null,
        retryAfterSeconds: 0,
      });
    } else if (get().status) {
      set((s) => ({
        phase: "locked",
        status: s.status ? { ...s.status, authenticated: false } : null,
        error: null,
        retryAfterSeconds: 0,
      }));
    }
  },

  handleSessionExpired() {
    const current = get();
    if (current.phase !== "authenticated" || !current.status?.authRequired) return;
    set({
      phase: "locked",
      status: { ...current.status, authenticated: false },
      error: "会话已失效，请重新验证口令",
    });
  },

  clearError() {
    set({ error: null });
  },

  tickRetryCountdown() {
    set((s) => ({
      retryAfterSeconds: s.retryAfterSeconds > 0 ? s.retryAfterSeconds - 1 : 0,
    }));
  },
}));
