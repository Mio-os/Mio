import { getShellCapabilities } from "./capabilities";

export interface WebAuthStatus {
  authRequired: boolean;
  authenticated: boolean;
  nodeId: string;
  nodeName: string;
  displayName: string;
  hasAvatar: boolean;
  avatarUrl: string | null;
  webMode: boolean;
  hasCustomPassword: boolean;
}

export interface WebUnlockResult {
  ok: boolean;
  statusCode: number;
  error?: string;
  retryAfterSeconds?: number;
  nodeId?: string;
  nodeName?: string;
}

const API_AUTH_BASE = "/api/v1/auth";

/**
 * 判断当前是否处于纯浏览器 HTTP(S) 运行环境（排除 Tauri 原生桌面壳与 Vitest jsdom 单元态）。
 */
export function isBrowserWebRuntime(): boolean {
  if (typeof window === "undefined") return false;
  if (import.meta.env?.MODE === "test") return false;
  if (getShellCapabilities().isTauri) return false;
  return /^https?:$/i.test(window.location.protocol);
}

/**
 * 查询同源服务端 Web 锁屏与 Cookie 会话状态。
 * 返回 `null` 表示当前未挂载于具备 `/api/v1/auth/status` 的 Mio 服务端（例如独立 `vite dev`）。
 */
export async function fetchWebAuthStatus(): Promise<WebAuthStatus | null> {
  try {
    const resp = await fetch(`${API_AUTH_BASE}/status`, {
      method: "GET",
      credentials: "same-origin",
      headers: { Accept: "application/json" },
    });
    if (!resp.ok) return null;
    const ct = resp.headers.get("content-type") ?? "";
    if (!ct.includes("application/json")) return null;
    const data = (await resp.json()) as Partial<WebAuthStatus>;
    if (typeof data.authRequired !== "boolean" || typeof data.authenticated !== "boolean") {
      return null;
    }
    return {
      authRequired: data.authRequired,
      authenticated: data.authenticated,
      nodeId: data.nodeId ?? "",
      nodeName: data.nodeName ?? "Mio Server",
      displayName: data.displayName?.trim() || "Mio",
      hasAvatar: Boolean(data.hasAvatar),
      avatarUrl: data.avatarUrl ?? null,
      webMode: Boolean(data.webMode),
      hasCustomPassword: Boolean(data.hasCustomPassword),
    };
  } catch {
    return null;
  }
}

/** 提交口令解锁并由服务端写入 `HttpOnly` Cookie 会话。 */
export async function unlockWebSession(
  passphrase: string,
  remember: boolean,
): Promise<WebUnlockResult> {
  try {
    const resp = await fetch(`${API_AUTH_BASE}/unlock`, {
      method: "POST",
      credentials: "same-origin",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: JSON.stringify({ passphrase, remember }),
    });
    const payload = (await resp.json().catch(() => ({}))) as {
      authenticated?: boolean;
      nodeId?: string;
      nodeName?: string;
      retryAfterSeconds?: number;
      error?: { message?: string };
    };
    if (resp.ok && payload.authenticated) {
      return {
        ok: true,
        statusCode: resp.status,
        nodeId: payload.nodeId,
        nodeName: payload.nodeName,
      };
    }
    return {
      ok: false,
      statusCode: resp.status,
      error: payload.error?.message || (resp.status === 429 ? "尝试过于频繁，请稍后再试" : "口令不正确，请重试"),
      retryAfterSeconds: payload.retryAfterSeconds,
    };
  } catch (err) {
    return {
      ok: false,
      statusCode: 0,
      error: err instanceof Error ? err.message : "无法连接到服务端",
    };
  }
}

/** 主动退出登录并撤销服务端当前 Cookie 会话（`all = true` 时踢出全部设备）。 */
export async function logoutWebSession(all = false): Promise<boolean> {
  try {
    const url = all ? `${API_AUTH_BASE}/logout?all=1` : `${API_AUTH_BASE}/logout`;
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: { Accept: "application/json" },
    });
    return resp.ok;
  } catch {
    return false;
  }
}
