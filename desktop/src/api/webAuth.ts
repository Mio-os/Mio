import { getShellCapabilities } from "./capabilities";
import { MioApiError } from "./httpErrorParser";
import type {
  ApiTokenItem,
  AuthLoginResult,
  AuthSessionItem,
  CreatedApiToken,
  NodeBackgroundSlot,
  TotpEnableResponse,
  TotpSetupResponse,
  TotpStatusResponse,
  WebAuthStatus,
} from "./webAuthTypes";

export type {
  ApiTokenItem,
  AuthLoginResult,
  AuthSessionItem,
  CreatedApiToken,
  TotpEnableResponse,
  TotpSetupResponse,
  TotpStatusResponse,
  WebAuthStatus,
};

const API_AUTH_PATH = "/api/v1/auth";

function authUrl(path: string, baseUrl = ""): string {
  const cleanBase = baseUrl.trim().replace(/\/+$/, "");
  return cleanBase ? `${cleanBase}${API_AUTH_PATH}${path}` : `${API_AUTH_PATH}${path}`;
}

function buildAuthHeaders(
  jsonBody: boolean,
  adminSessionToken?: string | null,
): Record<string, string> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (jsonBody) headers["Content-Type"] = "application/json";
  if (adminSessionToken?.trim()) {
    headers["X-Mio-Admin-Session"] = adminSessionToken.trim();
  }
  return headers;
}

function credentialsMode(baseUrl = ""): RequestCredentials {
  return baseUrl.trim() ? "omit" : "same-origin";
}

async function parseErrorInfo(
  resp: Response,
  fallback: string,
): Promise<{ message: string; code?: string; retryAfterSeconds?: number }> {
  const payload = (await resp.json().catch(() => ({}))) as {
    code?: string;
    message?: string;
    retryAfterSeconds?: number;
    error?: { code?: string; message?: string };
  };
  return {
    message: payload.error?.message || payload.message || fallback,
    code: payload.error?.code || payload.code,
    retryAfterSeconds: payload.retryAfterSeconds,
  };
}

async function requestAuthJson<T>(
  method: "GET" | "POST" | "DELETE",
  path: string,
  opts: {
    baseUrl?: string;
    adminSessionToken?: string | null;
    body?: unknown;
    fallbackError: string;
  },
): Promise<T> {
  const baseUrl = opts.baseUrl ?? "";
  const hasBody = opts.body !== undefined;
  const resp = await fetch(authUrl(path, baseUrl), {
    method,
    credentials: credentialsMode(baseUrl),
    headers: buildAuthHeaders(hasBody, opts.adminSessionToken),
    body: hasBody ? JSON.stringify(opts.body) : undefined,
  });
  if (!resp.ok) {
    const err = await parseErrorInfo(resp, opts.fallbackError);
    throw new MioApiError(err.message, {
      status: resp.status,
      code: err.code ?? `HTTP_${resp.status}`,
      retryable: resp.status >= 500 || resp.status === 429,
    });
  }
  return (await resp.json()) as T;
}

/** 判断当前是否处于纯浏览器 HTTP(S) 运行环境（排除 Tauri 原生桌面壳与 Vitest jsdom 单元态）。 */
export function isBrowserWebRuntime(): boolean {
  if (typeof window === "undefined") return false;
  if (import.meta.env?.MODE === "test") return false;
  if (getShellCapabilities().isTauri) return false;
  return /^https?:$/i.test(window.location.protocol);
}

/** 判断目标节点 baseUrl 是否与当前浏览器窗口同源（空字符串亦代表同源）。 */
export function isSameOriginBaseUrl(baseUrl?: string | null): boolean {
  const clean = (baseUrl ?? "").trim();
  if (!clean) return true;
  if (typeof window === "undefined") return false;
  try {
    return new URL(clean, window.location.origin).origin === window.location.origin;
  } catch {
    return false;
  }
}

export function buildLockWallpaperUrl(slot: NodeBackgroundSlot, version: string): string {
  const safeVer = encodeURIComponent(version || "1");
  return `${API_AUTH_PATH}/lock-wallpaper/${slot}?v=${safeVer}`;
}

/**
 * 查询目标节点认证与 OOBE 状态：
 * - 仅在服务端明确不支持认证路由（404 或 Vite 开发态返回非 JSON HTML）时返回 `null`；
 * - 网络异常或 5xx 故障一律抛出 `MioApiError`（Fail-Closed，绝不误放行锁屏门禁）。
 */
export async function fetchWebAuthStatus(
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<WebAuthStatus | null> {
  const resp = await fetch(authUrl("/status", baseUrl), {
    method: "GET",
    credentials: credentialsMode(baseUrl),
    headers: buildAuthHeaders(false, adminSessionToken),
  });
  if (resp.status === 404) return null;
  if (!resp.ok) {
    const err = await parseErrorInfo(resp, `认证服务暂不可用（HTTP ${resp.status}）`);
    throw new MioApiError(err.message, {
      status: resp.status,
      code: err.code ?? `HTTP_${resp.status}`,
      retryable: resp.status >= 500,
    });
  }
  const ct = resp.headers.get("content-type") ?? "";
  const isDevRuntime = Boolean(import.meta.env?.DEV) && import.meta.env?.MODE !== "test";
  if (!ct.includes("application/json")) {
    if (isDevRuntime) return null;
    throw new MioApiError("认证服务返回了非 JSON 响应，已拒绝自动放行", {
      status: resp.status,
      code: "INVALID_AUTH_STATUS",
      retryable: true,
    });
  }
  const data = (await resp.json().catch(() => null)) as Partial<WebAuthStatus> | null;
  if (!data || typeof data.authRequired !== "boolean" || typeof data.authenticated !== "boolean") {
    if (isDevRuntime) return null;
    throw new MioApiError("认证服务状态格式异常，已拒绝自动放行", {
      status: resp.status,
      code: "INVALID_AUTH_STATUS",
      retryable: true,
    });
  }
  return {
    authRequired: data.authRequired,
    authenticated: data.authenticated,
    setupRequired: Boolean(data.setupRequired),
    requiresSetupCode: Boolean(data.requiresSetupCode),
    totpEnabled: Boolean(data.totpEnabled),
    adminUsername: data.adminUsername ?? null,
    principalKind: data.principalKind ?? null,
    nodeId: data.nodeId ?? "",
    nodeName: data.nodeName ?? "Mio Server",
    displayName: data.displayName?.trim() || "Mio",
    hasAvatar: Boolean(data.hasAvatar),
    avatarUrl: data.avatarUrl ?? null,
    lockWallpaper: data.lockWallpaper
      ? {
          hasLandscape: Boolean(data.lockWallpaper.hasLandscape),
          landscapeVersion: String(data.lockWallpaper.landscapeVersion ?? ""),
          hasPortrait: Boolean(data.lockWallpaper.hasPortrait),
          portraitVersion: String(data.lockWallpaper.portraitVersion ?? ""),
          imageOpacity:
            typeof data.lockWallpaper.imageOpacity === "number"
              ? data.lockWallpaper.imageOpacity
              : 0.32,
        }
      : null,
    webMode: Boolean(data.webMode),
  };
}

/** 首次部署初始化管理员账号（OOBE，公网部署需传一次性 Setup Code；跨源原生调用不留 30 天孤儿 Cookie 会话）。 */
export async function setupAdminAccount(
  req: { username: string; password: string; setupCode?: string; remember?: boolean },
  baseUrl = "",
): Promise<AuthLoginResult> {
  try {
    const resp = await fetch(authUrl("/setup", baseUrl), {
      method: "POST",
      credentials: credentialsMode(baseUrl),
      headers: buildAuthHeaders(true),
      body: JSON.stringify({
        username: req.username,
        password: req.password,
        setupCode: req.setupCode ?? "",
        remember: req.remember ?? !baseUrl.trim(),
      }),
    });
    if (resp.ok) {
      const data = (await resp.json().catch(() => ({}))) as {
        authenticated?: boolean;
        username?: string;
        nodeId?: string;
        nodeName?: string;
      };
      return {
        ok: Boolean(data.authenticated),
        statusCode: resp.status,
        username: data.username,
        nodeId: data.nodeId,
        nodeName: data.nodeName,
      };
    }
    const err = await parseErrorInfo(resp, "初始化管理员账号失败");
    return {
      ok: false,
      statusCode: resp.status,
      error: err.message,
      retryAfterSeconds: err.retryAfterSeconds,
    };
  } catch (err) {
    return {
      ok: false,
      statusCode: 0,
      error: err instanceof Error ? err.message : "无法连接到服务端",
    };
  }
}

export async function loginWebSession(
  req: { username: string; password: string; remember: boolean },
  baseUrl = "",
): Promise<AuthLoginResult> {
  return postAuthFlow("/login", req, baseUrl, "用户名或密码不正确");
}

export async function createScopedAdminSession(
  req: { username: string; password: string },
  baseUrl = "",
): Promise<AuthLoginResult> {
  return postAuthFlow("/admin-session", { ...req, remember: false }, baseUrl, "用户名或密码不正确");
}

export async function verifyTotpLogin(
  req: { challengeToken: string; code: string },
  baseUrl = "",
): Promise<AuthLoginResult> {
  return postAuthFlow("/login/totp", req, baseUrl, "动态码或恢复码无效");
}

async function postAuthFlow(
  endpoint: "/login" | "/admin-session" | "/login/totp",
  payload: unknown,
  baseUrl: string,
  fallback401: string,
): Promise<AuthLoginResult> {
  try {
    const resp = await fetch(authUrl(endpoint, baseUrl), {
      method: "POST",
      credentials: credentialsMode(baseUrl),
      headers: buildAuthHeaders(true),
      body: JSON.stringify(payload),
    });
    if (resp.ok) {
      const data = (await resp.json().catch(() => ({}))) as {
        authenticated?: boolean;
        requiresTotp?: boolean;
        challengeToken?: string;
        adminSessionToken?: string;
        usedRecoveryCode?: boolean;
        username?: string;
        nodeId?: string;
        nodeName?: string;
      };
      return {
        ok: Boolean(data.authenticated || data.requiresTotp),
        statusCode: resp.status,
        requiresTotp: Boolean(data.requiresTotp),
        challengeToken: data.challengeToken,
        adminSessionToken: data.adminSessionToken,
        usedRecoveryCode: Boolean(data.usedRecoveryCode),
        username: data.username,
        nodeId: data.nodeId,
        nodeName: data.nodeName,
      };
    }
    const err = await parseErrorInfo(
      resp,
      resp.status === 429 ? "尝试过于频繁，请稍后再试" : fallback401,
    );
    return {
      ok: false,
      statusCode: resp.status,
      error: err.message,
      retryAfterSeconds: err.retryAfterSeconds,
    };
  } catch (err) {
    return {
      ok: false,
      statusCode: 0,
      error: err instanceof Error ? err.message : "无法连接到服务端",
    };
  }
}

export async function revokeAllAuthSessions(
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<void> {
  await requestAuthJson("POST", "/logout?all=true", {
    baseUrl,
    adminSessionToken,
    fallbackError: "全设备登出失败",
  });
}

export async function logoutWebSession(
  all = false,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<boolean> {
  try {
    const path = all ? "/logout?all=true" : "/logout";
    const resp = await fetch(authUrl(path, baseUrl), {
      method: "POST",
      credentials: credentialsMode(baseUrl),
      headers: buildAuthHeaders(false, adminSessionToken),
    });
    return resp.ok;
  } catch (err) {
    console.warn("[webAuth] 退出登录请求失败:", err);
    return false;
  }
}

export async function changeAdminPassword(
  req: { currentPassword: string; newPassword: string; revokeOtherSessions?: boolean },
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<void> {
  await requestAuthJson("POST", "/password", {
    baseUrl,
    adminSessionToken,
    body: {
      currentPassword: req.currentPassword,
      newPassword: req.newPassword,
      revokeOtherSessions: Boolean(req.revokeOtherSessions),
    },
    fallbackError: "修改密码失败",
  });
}

export function listAuthSessions(
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<AuthSessionItem[]> {
  return requestAuthJson("GET", "/sessions", {
    baseUrl,
    adminSessionToken,
    fallbackError: "读取已登录会话失败",
  });
}

export async function revokeAuthSession(
  id: string,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<void> {
  await requestAuthJson("DELETE", `/sessions/${encodeURIComponent(id)}`, {
    baseUrl,
    adminSessionToken,
    fallbackError: "吊销会话失败",
  });
}

export function listApiTokens(
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<ApiTokenItem[]> {
  return requestAuthJson("GET", "/tokens", {
    baseUrl,
    adminSessionToken,
    fallbackError: "读取 API 令牌列表失败",
  });
}

export function createApiToken(
  req: { name: string; currentPassword: string; expiresInDays?: number },
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<CreatedApiToken> {
  return requestAuthJson("POST", "/tokens", {
    baseUrl,
    adminSessionToken,
    body: req,
    fallbackError: "创建 API 令牌失败",
  });
}

export async function revokeApiToken(
  id: string,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<void> {
  await requestAuthJson("DELETE", `/tokens/${encodeURIComponent(id)}`, {
    baseUrl,
    adminSessionToken,
    fallbackError: "吊销 API 令牌失败",
  });
}

export function getTotpStatus(
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<TotpStatusResponse> {
  return requestAuthJson("GET", "/totp/status", {
    baseUrl,
    adminSessionToken,
    fallbackError: "读取二步验证状态失败",
  });
}

export function beginTotpSetup(
  currentPassword: string,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<TotpSetupResponse> {
  return requestAuthJson("POST", "/totp/setup", {
    baseUrl,
    adminSessionToken,
    body: { currentPassword },
    fallbackError: "生成二步验证二维码失败",
  });
}

export function enableTotp(
  code: string,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<TotpEnableResponse> {
  return requestAuthJson("POST", "/totp/enable", {
    baseUrl,
    adminSessionToken,
    body: { code },
    fallbackError: "启用二步验证失败",
  });
}

export async function disableTotp(
  currentPassword: string,
  code: string,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<void> {
  await requestAuthJson("POST", "/totp/disable", {
    baseUrl,
    adminSessionToken,
    body: { currentPassword, code },
    fallbackError: "停用二步验证失败",
  });
}

export function regenerateRecoveryCodes(
  currentPassword: string,
  code: string,
  baseUrl = "",
  adminSessionToken?: string | null,
): Promise<TotpStatusResponse> {
  return requestAuthJson("POST", "/totp/recovery-codes/regenerate", {
    baseUrl,
    adminSessionToken,
    body: { currentPassword, code },
    fallbackError: "重置应急恢复码失败",
  });
}
