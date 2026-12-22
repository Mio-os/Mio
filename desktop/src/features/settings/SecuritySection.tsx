import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { MioApiError } from "@/api/httpErrorParser";
import {
  createScopedAdminSession,
  fetchWebAuthStatus,
  getTotpStatus,
  isBrowserWebRuntime,
  isSameOriginBaseUrl,
  listApiTokens,
  listAuthSessions,
  setupAdminAccount,
  verifyTotpLogin,
  type ApiTokenItem,
  type AuthSessionItem,
  type WebAuthStatus,
} from "@/api/webAuth";
import { Badge, Button, CardGroup, showToast, StatusBanner, TextInput } from "@/designsystem";
import { useChatStore } from "@/store/chatStore";
import { LOCAL_SIDECAR_NODE_ID, useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { useWebAuthStore } from "@/store/webAuthStore";
import { SecurityPasswordCard } from "./SecurityPasswordCard";
import { SecuritySessionsCard } from "./SecuritySessionsCard";
import { SecurityTokensCard } from "./SecurityTokensCard";
import { SecurityTotpCard } from "./SecurityTotpCard";

function disconnectWebAndLock(silent: boolean) {
  // nodeStore.disconnect() 会统一广播 notifyNodeScopeReset("")，同步清理 creationStore 等全部节点域 Store
  useNodeStore.getState().disconnect();
  useChatStore.getState().resetForNodeSwitch();
  usePageCacheStore.getState().switchNode("");
  useWebAuthStore.getState().handleSessionExpired(silent);
}

/** 安全中心主面板：统一管理当前节点的管理员账号密码、二步验证、持久化网页会话与多设备 API 令牌（PAT）。 */
export function SecuritySection() {
  const isWeb = isBrowserWebRuntime();
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const nodes = useNodeStore((s) => s.nodes);
  const nodeStatus = useNodeStore((s) => s.status);
  const webSessionEpoch = useWebAuthStore((s) => s.webSessionEpoch);
  const scopedAdminToken = useWebAuthStore((s) => s.scopedAdminToken);
  const scopedAdminNodeId = useWebAuthStore((s) => s.scopedAdminNodeId);
  const scopedAdminBaseUrl = useWebAuthStore((s) => s.scopedAdminBaseUrl);
  const setScopedAdminToken = useWebAuthStore((s) => s.setScopedAdminToken);

  const activeNode = nodes.find((n) => n.id === activeNodeId) ?? null;
  const isLocalSidecar = !isWeb && activeNodeId === LOCAL_SIDECAR_NODE_ID;
  const isSameOriginWeb = isWeb && isSameOriginBaseUrl(activeNode?.baseUrl);
  const baseUrl = isSameOriginWeb ? "" : (activeNode?.baseUrl ?? "");
  const normalizedBaseUrl = baseUrl.trim().replace(/\/+$/, "");
  const effectiveAdminToken =
    !isSameOriginWeb &&
    scopedAdminNodeId === activeNodeId &&
    scopedAdminBaseUrl === normalizedBaseUrl
      ? scopedAdminToken
      : null;

  const isMountedRef = useRef(true);
  const scopeEpochRef = useRef(0);
  const refreshEpochRef = useRef(0);
  const [authStatus, setAuthStatus] = useState<WebAuthStatus | null>(null);
  const [sessions, setSessions] = useState<AuthSessionItem[]>([]);
  const [tokens, setTokens] = useState<ApiTokenItem[]>([]);
  const [remainingRecoveryCodes, setRemainingRecoveryCodes] = useState(0);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);

  // 解锁/初始化表单（支持原生/跨源两步 TOTP 挑战）
  const [unlockUser, setUnlockUser] = useState("");
  const [unlockPwd, setUnlockPwd] = useState("");
  const [unlockConfirm, setUnlockConfirm] = useState("");
  const [unlockCode, setUnlockCode] = useState("");
  const [nativeTotpChallenge, setNativeTotpChallenge] = useState<string | null>(null);
  const [nativeTotpCode, setNativeTotpCode] = useState("");
  const [unlocking, setUnlocking] = useState(false);
  const [unlockErr, setUnlockErr] = useState<string | null>(null);

  // 切换节点、修改地址或组件卸载时立即作废在途请求并清空所有敏感输入/列表与忙碌态
  useEffect(() => {
    isMountedRef.current = true;
    scopeEpochRef.current += 1;
    refreshEpochRef.current += 1;
    setLoading(false);
    setUnlocking(false);
    setAuthStatus(null);
    setSessions([]);
    setTokens([]);
    setRemainingRecoveryCodes(0);
    setLoadError(null);
    setUnlockUser("");
    setUnlockPwd("");
    setUnlockConfirm("");
    setUnlockCode("");
    setNativeTotpChallenge(null);
    setNativeTotpCode("");
    setUnlockErr(null);
    return () => {
      isMountedRef.current = false;
      scopeEpochRef.current += 1;
      refreshEpochRef.current += 1;
    };
  }, [activeNodeId, normalizedBaseUrl]);

  const dropExpiredSession = useCallback(
    (notify: boolean) => {
      if (isSameOriginWeb) {
        if (useWebAuthStore.getState().webSessionEpoch !== webSessionEpoch) return;
        disconnectWebAndLock(!notify);
        return;
      }
      // Compare-And-Swap 清理：仅当当前令牌与触发失败的旧令牌匹配时才清理并重置本地 UI，防陈旧请求打散同节点新解锁会话
      const cleared = useWebAuthStore
        .getState()
        .clearScopedAdminTokenIfMatch(activeNodeId, effectiveAdminToken);
      if (!cleared) return;
      if (!isMountedRef.current || useNodeStore.getState().activeNodeId !== activeNodeId) return;
      setSessions([]);
      setTokens([]);
      setRemainingRecoveryCodes(0);
      setAuthStatus((prev) =>
        prev ? { ...prev, authenticated: false, principalKind: null } : prev,
      );
      if (notify) {
        showToast("管理员会话已过期，请重新验证身份", "error");
      }
    },
    [isSameOriginWeb, webSessionEpoch, activeNodeId, effectiveAdminToken],
  );

  const isLiveRefreshScope = useCallback(() => {
    const ns = useNodeStore.getState();
    const as = useWebAuthStore.getState();
    if (ns.activeNodeId !== activeNodeId) return false;
    if (isSameOriginWeb) return as.webSessionEpoch === webSessionEpoch;
    const curBase = (ns.nodes.find((n) => n.id === activeNodeId)?.baseUrl ?? "").trim().replace(/\/+$/, "");
    if (curBase !== normalizedBaseUrl) return false;
    const liveTok =
      as.scopedAdminNodeId === activeNodeId && as.scopedAdminBaseUrl === normalizedBaseUrl
        ? as.scopedAdminToken
        : null;
    return liveTok === effectiveAdminToken;
  }, [activeNodeId, isSameOriginWeb, webSessionEpoch, normalizedBaseUrl, effectiveAdminToken]);

  const handleAdminAuthError = useCallback(
    async (err: unknown, strict401: boolean): Promise<boolean> => {
      if (!(err instanceof MioApiError)) return false;
      if (err.status !== 401 && err.status !== 403) return false;
      // 未解锁状态下的 401/403（如反代/WAF 拦截）交由调用方原样呈现 loadError，绝不静默吞掉
      if (!isSameOriginWeb && !effectiveAdminToken) return false;
      if (err.status === 403 || strict401) {
        dropExpiredSession(true);
        return true;
      }
      if (!isLiveRefreshScope()) return true;
      const scopeEpoch = scopeEpochRef.current;
      const st = await fetchWebAuthStatus(baseUrl, effectiveAdminToken).catch(() => null);
      if (!isLiveRefreshScope()) return true;
      if (st && st.principalKind !== "admin_session") {
        dropExpiredSession(true);
        return true;
      }
      return !isMountedRef.current || scopeEpochRef.current !== scopeEpoch;
    },
    [isSameOriginWeb, baseUrl, effectiveAdminToken, isLiveRefreshScope, dropExpiredSession],
  );

  const refreshAll = useCallback(async () => {
    if (!isMountedRef.current || !isLiveRefreshScope()) return;
    if (isLocalSidecar || (!isSameOriginWeb && (!baseUrl || nodeStatus !== "connected"))) {
      refreshEpochRef.current += 1;
      setLoading(false);
      return;
    }
    const epoch = ++refreshEpochRef.current;
    setLoading(true);
    setLoadError(null);
    try {
      const st = await fetchWebAuthStatus(baseUrl, effectiveAdminToken);
      if (!isMountedRef.current || !isLiveRefreshScope() || refreshEpochRef.current !== epoch) return;
      if (isSameOriginWeb && st?.authRequired && !st.authenticated) {
        disconnectWebAndLock(false);
        return;
      }
      if (!isSameOriginWeb && effectiveAdminToken && st?.principalKind !== "admin_session") {
        useWebAuthStore.getState().clearScopedAdminTokenIfMatch(activeNodeId, effectiveAdminToken);
      }
      setAuthStatus(st);
      if (st?.principalKind === "admin_session") {
        const [sessList, tokList, totpSt] = await Promise.all([
          listAuthSessions(baseUrl, effectiveAdminToken),
          listApiTokens(baseUrl, effectiveAdminToken),
          getTotpStatus(baseUrl, effectiveAdminToken).catch(() => ({ ok: false, remaining: 0 })),
        ]);
        if (!isMountedRef.current || !isLiveRefreshScope() || refreshEpochRef.current !== epoch) return;
        setSessions(sessList);
        setTokens(tokList);
        setRemainingRecoveryCodes(totpSt.remaining ?? 0);
      } else {
        setSessions([]);
        setTokens([]);
        setRemainingRecoveryCodes(0);
      }
    } catch (err) {
      if (!isMountedRef.current || !isLiveRefreshScope() || refreshEpochRef.current !== epoch) return;
      if (await handleAdminAuthError(err, true)) return;
      if (!isMountedRef.current || !isLiveRefreshScope() || refreshEpochRef.current !== epoch) return;
      setLoadError(err instanceof Error ? err.message : "加载节点安全状态失败");
    } finally {
      if (isMountedRef.current && refreshEpochRef.current === epoch) {
        setLoading(false);
      }
    }
  }, [isLocalSidecar, isSameOriginWeb, baseUrl, nodeStatus, effectiveAdminToken, activeNodeId, isLiveRefreshScope, handleAdminAuthError]);

  const refreshAllRef = useRef(refreshAll);
  refreshAllRef.current = refreshAll;
  const handleChildRefresh = useCallback(async () => {
    if (!isMountedRef.current) return;
    const ns = useNodeStore.getState();
    if (ns.activeNodeId !== activeNodeId) return;
    if (isSameOriginWeb) {
      if (useWebAuthStore.getState().webSessionEpoch !== webSessionEpoch) return;
    } else {
      const curBase = (ns.nodes.find((n) => n.id === activeNodeId)?.baseUrl ?? "").trim().replace(/\/+$/, "");
      if (curBase !== normalizedBaseUrl) return;
    }
    await refreshAllRef.current();
  }, [activeNodeId, isSameOriginWeb, webSessionEpoch, normalizedBaseUrl]);

  useEffect(() => {
    void refreshAll();
  }, [refreshAll]);

  async function handleNativeUnlock(e: FormEvent) {
    e.preventDefault();
    const trimmedUser = unlockUser.trim();
    if (!trimmedUser || !unlockPwd) return;
    if (isSameOriginWeb && !authStatus?.setupRequired) return;
    setUnlockErr(null);
    if (authStatus?.setupRequired) {
      if (trimmedUser.length < 2) {
        setUnlockErr("用户名至少需要 2 个字符");
        return;
      }
      if (unlockPwd.length < 8) {
        setUnlockErr("管理员密码至少需要 8 位");
        return;
      }
      if (unlockPwd !== unlockConfirm) {
        setUnlockErr("两次输入的密码不一致");
        return;
      }
      if (authStatus.requiresSetupCode && !unlockCode.trim()) {
        setUnlockErr("请输入服务端终端打印的一次性引导码");
        return;
      }
    }
    const scopeEpoch = scopeEpochRef.current;
    setUnlocking(true);
    try {
      if (authStatus?.setupRequired) {
        const setupRes = await setupAdminAccount(
          { username: trimmedUser, password: unlockPwd, setupCode: unlockCode.trim() },
          baseUrl,
        );
        if (scopeEpochRef.current !== scopeEpoch) return;
        if (!setupRes.ok) {
          setUnlockErr(setupRes.error ?? "初始化失败");
          return;
        }
        setAuthStatus((prev) =>
          prev
            ? { ...prev, setupRequired: false, requiresSetupCode: false, adminUsername: trimmedUser }
            : prev,
        );
        if (isSameOriginWeb) {
          setUnlockPwd("");
          setUnlockConfirm("");
          setUnlockCode("");
          showToast("管理员账号已初始化并自动登录", "success");
          await refreshAll();
          return;
        }
      }
      const res = await createScopedAdminSession(
        { username: trimmedUser, password: unlockPwd },
        baseUrl,
      );
      if (
        scopeEpochRef.current !== scopeEpoch ||
        useNodeStore.getState().activeNodeId !== activeNodeId
      ) {
        return;
      }
      if (res.ok && res.requiresTotp && res.challengeToken) {
        setNativeTotpChallenge(res.challengeToken);
        setNativeTotpCode("");
        setUnlockPwd("");
        showToast("请输入身份验证器 6 位动态码或应急恢复码", "info");
        return;
      }
      if (!res.ok || !res.adminSessionToken) {
        setUnlockErr(res.error ?? "管理员身份验证失败");
        return;
      }
      setScopedAdminToken(activeNodeId, res.adminSessionToken, normalizedBaseUrl);
      setUnlockPwd("");
      setUnlockConfirm("");
      setUnlockCode("");
      showToast(
        !isSameOriginWeb && !activeNode?.token?.trim()
          ? "已解锁安全中心；如尚未配置节点令牌，请在下方签发 PAT 并填入「服务器节点」"
          : "已解锁节点安全中心（15 分钟内存态会话）",
        "success",
      );
    } finally {
      if (scopeEpochRef.current === scopeEpoch) {
        setUnlocking(false);
      }
    }
  }

  async function handleNativeTotpSubmit(e: FormEvent) {
    e.preventDefault();
    if (!nativeTotpChallenge || !nativeTotpCode.trim()) return;
    const scopeEpoch = scopeEpochRef.current;
    setUnlockErr(null);
    setUnlocking(true);
    try {
      const res = await verifyTotpLogin(
        { challengeToken: nativeTotpChallenge, code: nativeTotpCode.trim() },
        baseUrl,
      );
      if (
        scopeEpochRef.current !== scopeEpoch ||
        useNodeStore.getState().activeNodeId !== activeNodeId
      ) {
        return;
      }
      if (!res.ok || !res.adminSessionToken) {
        setUnlockErr(res.error ?? "动态码或恢复码无效");
        return;
      }
      setScopedAdminToken(activeNodeId, res.adminSessionToken, normalizedBaseUrl);
      setNativeTotpChallenge(null);
      setNativeTotpCode("");
      showToast(
        res.usedRecoveryCode
          ? "已使用应急恢复码解锁安全中心，请注意剩余恢复码数量"
          : "已通过二步验证解锁安全中心",
        "success",
      );
    } finally {
      if (scopeEpochRef.current === scopeEpoch) {
        setUnlocking(false);
      }
    }
  }

  if (isLocalSidecar) {
    return (
      <CardGroup title="安全中心" bodyClassName="flex flex-col gap-3">
        <StatusBanner
          notice="当前连接本机桌面托管内核（Sidecar），仅监听 127.0.0.1 并使用进程级随机临时凭证，无需额外账号密码。切换到远程独立部署的云端/局域网节点后，可在此集中管理账号密码、两步验证、已登录设备与 API 连接令牌。"
          noticeTone="info"
        />
      </CardGroup>
    );
  }

  if (!isSameOriginWeb && (!activeNode || nodeStatus !== "connected")) {
    return (
      <CardGroup title="安全中心" bodyClassName="flex flex-col gap-3">
        <StatusBanner
          notice="尚未连接到远端节点。请先在「服务器节点」连接目标节点后再管理其认证与设备令牌。"
          noticeTone="info"
        />
      </CardGroup>
    );
  }

  const hasAdminAccess = authStatus?.principalKind === "admin_session";
  const showUnlockCard =
    authStatus !== null && !hasAdminAccess && (!isSameOriginWeb || authStatus.setupRequired);
  const setupSubmitBlocked =
    Boolean(authStatus?.setupRequired) &&
    (!unlockConfirm || (Boolean(authStatus?.requiresSetupCode) && !unlockCode.trim()));

  return (
    <div className="flex flex-col gap-4">
      <CardGroup
        title="节点身份与认证概览"
        titleAction={
          <Button size="sm" variant="ghost" disabled={loading} onClick={() => void refreshAll()}>
            {loading ? "刷新中…" : "刷新"}
          </Button>
        }
        bodyClassName="flex flex-col gap-3"
      >
        <div className="flex flex-wrap items-center gap-2 text-[12.5px]">
          <Badge tone={hasAdminAccess ? "success" : authStatus ? "warning" : "neutral"}>
            {hasAdminAccess
              ? "管理员会话已验证"
              : !authStatus
                ? loading
                  ? "正在获取认证状态…"
                  : "暂未连接认证状态"
                : authStatus.setupRequired
                  ? "待首次初始化"
                  : "需要管理员解锁"}
          </Badge>
          {authStatus?.adminUsername && (
            <Badge tone="neutral">管理员：{authStatus.adminUsername}</Badge>
          )}
          <Badge tone={authStatus?.totpEnabled ? "accent" : "neutral"}>
            两步验证：{authStatus?.totpEnabled ? "已开启" : "未开启"}
          </Badge>
        </div>
        {loadError && (
          <div className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
            {loadError}
          </div>
        )}
      </CardGroup>

      {showUnlockCard && (
        <CardGroup
          title={
            nativeTotpChallenge
              ? "输入二步验证码以完成安全中心解锁"
              : authStatus?.setupRequired
                ? "初始化远端节点管理员账号"
                : "验证管理员身份以进入安全中心"
          }
          bodyClassName="flex flex-col gap-3"
        >
          {nativeTotpChallenge ? (
            <form
              onSubmit={(e) => void handleNativeTotpSubmit(e)}
              className="flex flex-col gap-2.5 sm:max-w-md"
            >
              <div className="text-[12px] text-[var(--mio-text-muted)]">
                该节点已开启 TOTP 二步验证，请输入身份验证器 6 位动态码或一枚一次性应急恢复码。
              </div>
              <TextInput
                mono
                value={nativeTotpCode}
                onChange={(e) => setNativeTotpCode(e.target.value)}
                placeholder="6 位动态码或 XXXX-XXXX-XX"
              />
              {unlockErr && (
                <div className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
                  {unlockErr}
                </div>
              )}
              <div className="flex gap-2">
                <Button
                  type="submit"
                  variant="primary"
                  disabled={unlocking || !nativeTotpCode.trim()}
                >
                  {unlocking ? "验证中…" : "验证并解锁"}
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  disabled={unlocking}
                  onClick={() => {
                    scopeEpochRef.current += 1;
                    setNativeTotpChallenge(null);
                    setNativeTotpCode("");
                    setUnlockErr(null);
                  }}
                >
                  返回
                </Button>
              </div>
            </form>
          ) : (
            <>
              <div className="text-[12px] text-[var(--mio-text-muted)]">
                为防止设备 API 令牌泄漏导致账号被夺权，查看或修改安全设置需单独校验管理员账号密码（仅保留 15 分钟内存态，切节点即清空）。
              </div>
              <form
                onSubmit={(e) => void handleNativeUnlock(e)}
                className="flex flex-col gap-2.5 sm:max-w-md"
              >
                <TextInput
                  value={unlockUser}
                  onChange={(e) => setUnlockUser(e.target.value)}
                  placeholder="管理员用户名"
                />
                <TextInput
                  type="password"
                  value={unlockPwd}
                  onChange={(e) => setUnlockPwd(e.target.value)}
                  placeholder={authStatus?.setupRequired ? "设置管理员密码（至少 8 位）" : "管理员密码"}
                />
                {authStatus?.setupRequired && (
                  <>
                    <TextInput
                      type="password"
                      value={unlockConfirm}
                      onChange={(e) => setUnlockConfirm(e.target.value)}
                      placeholder="确认管理员密码"
                    />
                    {authStatus.requiresSetupCode && (
                      <TextInput
                        mono
                        value={unlockCode}
                        onChange={(e) => setUnlockCode(e.target.value)}
                        placeholder="一次性引导码 MIO-XXXX-XXXX"
                        className="uppercase"
                      />
                    )}
                  </>
                )}
                {unlockErr && (
                  <div className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
                    {unlockErr}
                  </div>
                )}
                <div className="flex justify-start">
                  <Button
                    type="submit"
                    variant="primary"
                    disabled={unlocking || !unlockUser.trim() || !unlockPwd || setupSubmitBlocked}
                  >
                    {unlocking
                      ? "验证中…"
                      : authStatus?.setupRequired
                        ? "初始化并解锁"
                        : "验证并解锁"}
                  </Button>
                </div>
              </form>
            </>
          )}
        </CardGroup>
      )}

      {hasAdminAccess && (
        <>
          <SecurityTotpCard
            key={`totp-${activeNodeId}`}
            totpEnabled={Boolean(authStatus?.totpEnabled)}
            remainingRecoveryCodes={remainingRecoveryCodes}
            baseUrl={baseUrl}
            adminSessionToken={effectiveAdminToken}
            onRefresh={handleChildRefresh}
            onAuthError={handleAdminAuthError}
          />

          <SecurityPasswordCard
            key={`pwd-${activeNodeId}`}
            baseUrl={baseUrl}
            adminSessionToken={effectiveAdminToken}
            onRefresh={handleChildRefresh}
            onAuthError={handleAdminAuthError}
          />

          <SecurityTokensCard
            key={`tokens-${activeNodeId}`}
            tokens={tokens}
            baseUrl={baseUrl}
            adminSessionToken={effectiveAdminToken}
            onRefresh={handleChildRefresh}
            onAuthError={handleAdminAuthError}
          />

          <SecuritySessionsCard
            key={`sessions-${activeNodeId}`}
            sessions={sessions}
            baseUrl={baseUrl}
            adminSessionToken={effectiveAdminToken}
            onRefresh={handleChildRefresh}
            onAuthError={handleAdminAuthError}
            onAllRevoked={() => dropExpiredSession(false)}
          />
        </>
      )}
    </div>
  );
}
