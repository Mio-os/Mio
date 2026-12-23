import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { useShallow } from "zustand/react/shallow";
import { setTransportUnauthorizedListener } from "@/api/httpTransport";
import { AppIcons, Button, Checkbox, Surface, TextInput } from "@/designsystem";
import { useCreationStore } from "@/features/creation/creationStore";
import {
  DefaultUserPortraitAvatar,
  LockScreenThemeBackdrop,
  OobeSetupModal,
  TotpChallengeModal,
} from "@/shell/AuthLockPanels";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWebAuthStore } from "@/store/webAuthStore";

function formatLockClock(date: Date): string {
  const month = date.getMonth() + 1;
  const day = date.getDate();
  const hh = String(date.getHours()).padStart(2, "0");
  const mm = String(date.getMinutes()).padStart(2, "0");
  return `${month}月${day}日 · ${hh}:${mm}`;
}

interface AuthLockGateProps {
  children: ReactNode;
}

/**
 * 全站唯一 Web 门禁与三态锁屏外壳：
 * - `setup_required`：首次部署 OOBE 管理员初始化（用户名 + 强密码 + 非回环一次性 Setup Code 防抢注）；
 * - `locked`：竖向毛玻璃锁屏胶囊 → 管理员用户名 + 密码登录弹窗（彻底禁止 API Token 登 Web）；
 * - `authenticated` / `bypass`：放行主工作区。
 */
export function AuthLockGate({ children }: AuthLockGateProps) {
  const { phase, status, error, retryAfterSeconds, submitting } = useWebAuthStore(
    useShallow((s) => ({
      phase: s.phase,
      status: s.status,
      error: s.error,
      retryAfterSeconds: s.retryAfterSeconds,
      submitting: s.submitting,
    })),
  );
  const resolvedMode = useThemeStore((s) => s.resolvedMode);
  const setColorMode = useThemeStore((s) => s.setColorMode);

  const [loginOpen, setLoginOpen] = useState(false);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [setupCode, setSetupCode] = useState("");
  const [totpCode, setTotpCode] = useState("");
  const [localError, setLocalError] = useState<string | null>(null);
  const [showPassword, setShowPassword] = useState(false);
  const [remember, setRemember] = useState(true);
  const [avatarFailed, setAvatarFailed] = useState(false);
  const [shaking, setShaking] = useState(false);
  const [clockLabel, setClockLabel] = useState(() => formatLockClock(new Date()));

  useEffect(() => {
    void useWebAuthStore.getState().bootstrap();
  }, []);

  useEffect(() => {
    const syncOrientation = () => {
      const slot = window.innerHeight > window.innerWidth ? "portrait" : "landscape";
      usePreferencesStore.getState().setViewportSlot(slot);
    };
    syncOrientation();
    window.addEventListener("resize", syncOrientation);
    window.addEventListener("orientationchange", syncOrientation);
    return () => {
      window.removeEventListener("resize", syncOrientation);
      window.removeEventListener("orientationchange", syncOrientation);
    };
  }, []);

  useEffect(() => {
    setTransportUnauthorizedListener(
      () => {
        if (useWebAuthStore.getState().phase !== "authenticated") return;
        useNodeStore.getState().disconnect();
        useChatStore.getState().resetForNodeSwitch();
        useCreationStore.getState().resetForNodeSwitch();
        usePageCacheStore.getState().switchNode("");
        useWebAuthStore.getState().handleSessionExpired();
      },
      () => useWebAuthStore.getState().webSessionEpoch,
    );
    return () => setTransportUnauthorizedListener(null);
  }, []);

  function closeLoginModal() {
    if (submitting) return;
    setLoginOpen(false);
    setPassword("");
    setLocalError(null);
    setShowPassword(false);
    useWebAuthStore.getState().clearError();
  }

  useEffect(() => {
    setSetupCode("");
    setTotpCode("");
    setShowPassword(false);
    if (phase !== "locked") {
      setLoginOpen(false);
      setPassword("");
      setConfirmPassword("");
      setLocalError(null);
      // 认证进入工作区后立即清空登录框用户名，避免锁屏/退出后在共享浏览器上回显（尊重 --hide-lock-profile）
      if (phase === "authenticated") {
        setUsername("");
      }
      return;
    }
    setClockLabel(formatLockClock(new Date()));
    const timer = window.setInterval(() => setClockLabel(formatLockClock(new Date())), 15_000);
    return () => window.clearInterval(timer);
  }, [phase]);

  useEffect(() => {
    if (retryAfterSeconds <= 0) return;
    const timer = window.setInterval(() => useWebAuthStore.getState().tickRetryCountdown(), 1000);
    return () => window.clearInterval(timer);
  }, [retryAfterSeconds > 0]);

  useEffect(() => {
    if (phase !== "locked" && phase !== "totp_required") return;
    function onKeyDown(e: KeyboardEvent) {
      if (phase === "totp_required" && e.key === "Escape" && !submitting) {
        e.preventDefault();
        setTotpCode("");
        setLocalError(null);
        useWebAuthStore.getState().cancelTotp();
        return;
      }
      if (phase !== "locked") return;
      if (!loginOpen && Boolean(status) && !submitting && (e.key === "Enter" || e.key === " ")) {
        const tag = (e.target as HTMLElement | null)?.tagName;
        if (tag !== "BUTTON" && tag !== "INPUT") {
          e.preventDefault();
          useWebAuthStore.getState().clearError();
          setLoginOpen(true);
        }
      } else if (loginOpen && e.key === "Escape" && !submitting) {
        e.preventDefault();
        closeLoginModal();
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [phase, loginOpen, submitting, status]);

  useEffect(() => {
    if (!shaking) return;
    const timer = window.setTimeout(() => setShaking(false), 340);
    return () => window.clearTimeout(timer);
  }, [shaking]);

  useEffect(() => {
    setAvatarFailed(false);
  }, [status?.avatarUrl]);

  if (phase === "bypass" || phase === "authenticated") {
    return <>{children}</>;
  }

  if (phase === "idle" || phase === "checking") {
    return (
      <div className="mio-lock-stage" aria-busy="true" aria-label="正在校验访问会话">
        <LockScreenThemeBackdrop status={status} />
      </div>
    );
  }

  const displayName = status?.displayName || "Mio";
  const nodeName = status?.nodeName || "Mio Server";
  const avatarSrc = status?.hasAvatar && status.avatarUrl && !avatarFailed ? status.avatarUrl : null;
  const lockedOut = retryAfterSeconds > 0;
  const activeError = localError || error;

  function triggerShake() {
    setShaking(false);
    window.requestAnimationFrame(() => setShaking(true));
  }

  async function handleSetupSubmit(e: FormEvent) {
    e.preventDefault();
    if (submitting || lockedOut) return;
    setLocalError(null);
    if (username.trim().length < 2) {
      setLocalError("用户名至少需要 2 个字符");
      triggerShake();
      return;
    }
    if (password.length < 8) {
      setLocalError("管理员密码至少需要 8 位");
      triggerShake();
      return;
    }
    if (password !== confirmPassword) {
      setLocalError("两次输入的密码不一致");
      triggerShake();
      return;
    }
    if (status?.requiresSetupCode && !setupCode.trim()) {
      setLocalError("请输入服务端终端打印的一次性引导码");
      triggerShake();
      return;
    }
    const ok = await useWebAuthStore.getState().setupAdmin({
      username: username.trim(),
      password,
      setupCode: setupCode.trim(),
      remember,
    });
    if (!ok) {
      triggerShake();
    } else {
      setPassword("");
      setConfirmPassword("");
      setSetupCode("");
    }
  }

  async function handleLoginSubmit(e: FormEvent) {
    e.preventDefault();
    if (!username.trim() || !password || submitting || lockedOut) return;
    setLocalError(null);
    const ok = await useWebAuthStore.getState().login(username.trim(), password, remember);
    if (!ok) {
      triggerShake();
    } else {
      setPassword("");
      setLoginOpen(false);
    }
  }

  async function handleTotpSubmit(e: FormEvent) {
    e.preventDefault();
    if (!totpCode.trim() || submitting || lockedOut) return;
    setLocalError(null);
    const ok = await useWebAuthStore.getState().submitTotp(totpCode.trim());
    if (!ok) {
      triggerShake();
    } else {
      setTotpCode("");
    }
  }

  const preferAutoFocus =
    typeof window === "undefined" ||
    typeof window.matchMedia !== "function" ||
    !window.matchMedia("(pointer: coarse)").matches;

  return (
    <div className="mio-lock-stage" data-testid="auth-lock-screen">
      <LockScreenThemeBackdrop status={status} />

      <div
        style={{
          top: "var(--mio-safe-top)",
          right: "var(--mio-safe-right)",
        }}
        className="fixed z-20 flex items-center gap-2"
      >
        <Surface
          as="button"
          type="button"
          slot="pill"
          radius="pill"
          aria-label={resolvedMode === "dark" ? "切换浅色外观" : "切换深色外观"}
          onClick={() => setColorMode(resolvedMode === "dark" ? "light" : "dark")}
          className="mio-tactile inline-flex h-9 w-9 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
        >
          {resolvedMode === "dark" ? (
            <AppIcons.Light className="h-4 w-4" />
          ) : (
            <AppIcons.Dark className="h-4 w-4" />
          )}
        </Surface>
      </div>

      {phase === "setup_required" && (
        <OobeSetupModal
          nodeName={nodeName}
          requiresSetupCode={Boolean(status?.requiresSetupCode)}
          username={username}
          password={password}
          confirmPassword={confirmPassword}
          setupCode={setupCode}
          showPassword={showPassword}
          remember={remember}
          submitting={submitting}
          lockedOut={lockedOut}
          retryAfterSeconds={retryAfterSeconds}
          activeError={activeError}
          shaking={shaking}
          onUsernameChange={(v) => {
            setUsername(v);
            if (activeError) {
              setLocalError(null);
              useWebAuthStore.getState().clearError();
            }
          }}
          onPasswordChange={(v) => {
            setPassword(v);
            setLocalError(null);
            if (error) useWebAuthStore.getState().clearError();
          }}
          onConfirmPasswordChange={(v) => {
            setConfirmPassword(v);
            setLocalError(null);
            if (error) useWebAuthStore.getState().clearError();
          }}
          onSetupCodeChange={(v) => {
            setSetupCode(v);
            setLocalError(null);
            if (error) useWebAuthStore.getState().clearError();
          }}
          onToggleShowPassword={() => setShowPassword((v) => !v)}
          onRememberChange={setRemember}
          onSubmit={(e) => void handleSetupSubmit(e)}
        />
      )}

      {phase === "totp_required" && (
        <TotpChallengeModal
          nodeName={nodeName}
          code={totpCode}
          submitting={submitting}
          lockedOut={lockedOut}
          retryAfterSeconds={retryAfterSeconds}
          activeError={activeError}
          shaking={shaking}
          onCodeChange={(v) => {
            setTotpCode(v);
            if (activeError) {
              setLocalError(null);
              useWebAuthStore.getState().clearError();
            }
          }}
          onCancel={() => {
            setTotpCode("");
            setLocalError(null);
            useWebAuthStore.getState().cancelTotp();
          }}
          onSubmit={(e) => void handleTotpSubmit(e)}
        />
      )}

      {phase === "locked" && (
        <>
          <section
            aria-label="Mio 锁屏"
            data-recessed={loginOpen ? "true" : "false"}
            className="mio-lock-capsule"
          >
            <div className="mio-lock-avatar-window">
              {avatarSrc ? (
                <img
                  src={avatarSrc}
                  alt={displayName}
                  draggable={false}
                  onError={() => setAvatarFailed(true)}
                  className="h-full w-full select-none object-cover"
                />
              ) : (
                <DefaultUserPortraitAvatar />
              )}
            </div>

            <div className="mt-5 flex w-full flex-1 flex-col items-center px-2 text-center">
              <span className="max-w-full truncate text-mio-2xs font-medium uppercase tracking-[0.15em] text-[var(--mio-text-muted)]">
                {nodeName}
              </span>
              <h1 className="mt-1.5 max-w-full truncate text-mio-2xl font-light leading-tight tracking-[-0.025em] text-[var(--mio-text)]">
                {displayName}
              </h1>
              <p className="mt-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">{clockLabel}</p>
            </div>

            <div className="mt-5 flex flex-col items-center gap-2">
              {!status ? (
                <>
                  <div
                    role="alert"
                    data-testid="lock-bootstrap-error"
                    className="max-w-full rounded-mio-md border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-1.5 text-center text-mio-xs text-[var(--mio-danger)]"
                  >
                    {error || "无法连接认证服务，请重试"}
                  </div>
                  <button
                    type="button"
                    data-testid="lock-retry-bootstrap-btn"
                    onClick={() => void useWebAuthStore.getState().bootstrap()}
                    className="mio-lock-cta"
                  >
                    <AppIcons.Refresh className="h-3.5 w-3.5" />
                    <span>重新连接</span>
                  </button>
                </>
              ) : (
                <>
                  {error && !loginOpen && (
                    <div
                      role="alert"
                      data-testid="lock-status-error"
                      className="max-w-full rounded-mio-md border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-1.5 text-center text-mio-xs text-[var(--mio-danger)]"
                    >
                      {error}
                    </div>
                  )}
                  <button
                    type="button"
                    data-testid="lock-open-login-btn"
                    disabled={submitting}
                    onClick={() => {
                      useWebAuthStore.getState().clearError();
                      setLoginOpen(true);
                    }}
                    className="mio-lock-cta"
                  >
                    {submitting ? (
                      <AppIcons.Loading className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <AppIcons.Lock className="h-3.5 w-3.5" />
                    )}
                    <span>{submitting ? "正在退出…" : "登录"}</span>
                  </button>
                </>
              )}
              <span className="text-mio-2xs text-[var(--mio-text-muted)]/75">安全锁屏</span>
            </div>
          </section>

          {loginOpen && (
            <div className="mio-lock-modal-backdrop" onClick={closeLoginModal}>
              <div
                role="dialog"
                aria-modal="true"
                aria-labelledby="mio-login-title"
                data-testid="auth-login-modal"
                onClick={(e) => e.stopPropagation()}
                className={`mio-lock-modal ${shaking ? "mio-lock-shake" : ""}`}
              >
                <div className="flex items-center justify-between gap-3">
                  <div className="flex min-w-0 items-center gap-3">
                    <div className="flex h-10 w-10 shrink-0 items-center justify-center overflow-hidden rounded-full border border-[var(--mio-hairline)] bg-[var(--mio-surface-container)]">
                      {avatarSrc ? (
                        <img src={avatarSrc} alt={displayName} className="h-full w-full object-cover" />
                      ) : (
                        <DefaultUserPortraitAvatar />
                      )}
                    </div>
                    <div className="min-w-0">
                      <h2 id="mio-login-title" className="truncate text-mio-lg font-semibold text-[var(--mio-text)]">
                        登录 {displayName}
                      </h2>
                      <p className="truncate text-mio-sm text-[var(--mio-text-muted)]">{nodeName}</p>
                    </div>
                  </div>

                  <Surface
                    as="button"
                    type="button"
                    slot="pill"
                    radius="pill"
                    aria-label="返回锁屏"
                    disabled={submitting}
                    onClick={closeLoginModal}
                    className="mio-tactile inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
                  >
                    <AppIcons.Close className="h-4 w-4" />
                  </Surface>
                </div>

                <form onSubmit={(e) => void handleLoginSubmit(e)} className="mt-5 flex flex-col gap-3.5">
                  <div className="flex flex-col gap-1.5">
                    <label htmlFor="mio-lock-username" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
                      用户名
                    </label>
                    <TextInput
                      id="mio-lock-username"
                      autoFocus={preferAutoFocus}
                      autoComplete="username"
                      value={username}
                      disabled={submitting || lockedOut}
                      onChange={(e) => {
                        setUsername(e.target.value);
                        if (error) useWebAuthStore.getState().clearError();
                      }}
                      placeholder="输入管理员用户名"
                      className="h-10 rounded-mio-md px-3.5 text-mio-base"
                    />
                  </div>

                  <div className="flex flex-col gap-1.5">
                    <label htmlFor="mio-lock-password" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
                      密码
                    </label>
                    <div className="relative flex items-center">
                      <TextInput
                        id="mio-lock-password"
                        type={showPassword ? "text" : "password"}
                        autoComplete="current-password"
                        value={password}
                        disabled={submitting || lockedOut}
                        onChange={(e) => {
                          setPassword(e.target.value);
                          if (error) useWebAuthStore.getState().clearError();
                        }}
                        placeholder="输入管理员登录密码"
                        className="h-10 rounded-mio-md pl-3.5 pr-10 text-mio-base"
                      />
                      <button
                        type="button"
                        tabIndex={-1}
                        aria-label={showPassword ? "隐藏密码" : "显示密码"}
                        onClick={() => setShowPassword((v) => !v)}
                        className="mio-tactile absolute right-2 inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                      >
                        {showPassword ? <AppIcons.EyeOff className="h-4 w-4" /> : <AppIcons.Eye className="h-4 w-4" />}
                      </button>
                    </div>
                  </div>

                  <label className="flex cursor-pointer items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
                    <Checkbox checked={remember} onChange={setRemember} />
                    <span>在此浏览器保持登录 30 天</span>
                  </label>

                  {(activeError || lockedOut) && (
                    <div
                      role="alert"
                      className="rounded-mio-md border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-mio-sm text-[var(--mio-danger)]"
                    >
                      {lockedOut ? `登录尝试过于频繁，请 ${retryAfterSeconds} 秒后再试` : activeError}
                    </div>
                  )}

                  <div className="mt-1 flex items-center justify-end gap-2">
                    <Button type="button" variant="ghost" disabled={submitting} onClick={closeLoginModal}>
                      返回锁屏
                    </Button>
                    <Button
                      type="submit"
                      variant="primary"
                      disabled={!username.trim() || !password || submitting || lockedOut}
                      className="h-10 rounded-full px-5"
                    >
                      {submitting ? (
                        <AppIcons.Loading className="h-4 w-4 animate-spin" />
                      ) : (
                        <AppIcons.Unlock className="h-3.5 w-3.5" />
                      )}
                      <span>{submitting ? "验证中…" : "确认登录"}</span>
                    </Button>
                  </div>
                </form>
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
}
