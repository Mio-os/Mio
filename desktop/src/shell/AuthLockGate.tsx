import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { useShallow } from "zustand/react/shallow";
import { setTransportUnauthorizedListener } from "@/api/httpTransport";
import {
  AppIcons,
  DefaultLockscreenShell,
  ImageWithFallback,
  useActiveStylePack,
  type LockscreenIcons,
  type LockscreenModel,
  type LockscreenPhase,
  type LockscreenStatusSnapshot,
} from "@/designsystem";
import { useCreationStore } from "@/features/creation/creationStore";
import { LockScreenBackdropView, useLockscreenBackdropState } from "@/shell/AuthLockBackdrop";
import {
  DefaultUserPortraitAvatar,
  LoginChallengeModal,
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

const LOCKSCREEN_ICONS: LockscreenIcons = Object.freeze({
  lightMode: AppIcons.Light,
  darkMode: AppIcons.Dark,
  lock: AppIcons.Lock,
  refresh: AppIcons.Refresh,
  loading: AppIcons.Loading,
  close: AppIcons.Close,
});

interface AuthLockGateProps {
  children: ReactNode;
}

/**
 * 全站唯一 Web 门禁与 6 态锁屏外层放行守卫：
 * - 放行态（`bypass` / `authenticated`）仅保留 `phase` 订阅、`bootstrap`、屏幕方向同步与 401 级联清理，
 *   绝不常驻挂载锁屏背景/风格包订阅或同步读取 `localStorage`；
 * - 其余 5 拦截态自动挂载内层 `AuthLockActiveController` 驱动视觉壳体委派。
 */
export function AuthLockGate({ children }: AuthLockGateProps) {
  const phase = useWebAuthStore((s) => s.phase);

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

  if (phase === "bypass" || phase === "authenticated") {
    return <>{children}</>;
  }

  return <AuthLockActiveController phase={phase} />;
}

/**
 * 锁屏拦截态内层 Headless 控制器（仅在 `idle`/`checking`/`setup_required`/`locked`/`totp_required` 挂载）：
 * - 放行卸载时自动销毁全部本地输入草稿（杜绝共享浏览器回显用户名，尊重 `--hide-lock-profile`）；
 * - 视觉外壳委派给当前激活风格包的 `activePack.chrome?.LockscreenShell ?? DefaultLockscreenShell`。
 */
function AuthLockActiveController({ phase }: { phase: LockscreenPhase }) {
  const { status, error, retryAfterSeconds, submitting } = useWebAuthStore(
    useShallow((s) => ({
      status: s.status,
      error: s.error,
      retryAfterSeconds: s.retryAfterSeconds,
      submitting: s.submitting,
    })),
  );
  const resolvedMode = useThemeStore((s) => s.resolvedMode);
  const setColorMode = useThemeStore((s) => s.setColorMode);
  const activePack = useActiveStylePack();
  const backdropState = useLockscreenBackdropState(
    status,
    activePack.suspensions.suspendWallpaper,
  );

  const [loginOpen, setLoginOpen] = useState(false);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [setupCode, setSetupCode] = useState("");
  const [totpCode, setTotpCode] = useState("");
  const [localError, setLocalError] = useState<string | null>(null);
  const [showPassword, setShowPassword] = useState(false);
  const [remember, setRemember] = useState(true);
  const [shaking, setShaking] = useState(false);
  const [clockLabel, setClockLabel] = useState(() => formatLockClock(new Date()));

  function clearAllErrors() {
    setLocalError(null);
    useWebAuthStore.getState().clearError();
  }

  function closeLoginModal() {
    if (submitting) return;
    setLoginOpen(false);
    setPassword("");
    setShowPassword(false);
    clearAllErrors();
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
          clearAllErrors();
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

  const displayName = status?.displayName || "Mio";
  const nodeName = status?.nodeName || "Mio Server";
  const avatarSrc = status?.hasAvatar && status.avatarUrl ? status.avatarUrl : null;
  const lockedOut = retryAfterSeconds > 0;
  const activeError = localError || error;

  function triggerShake() {
    setShaking(false);
    window.requestAnimationFrame(() => setShaking(true));
  }

  async function performSetup(payload: {
    username: string;
    password: string;
    setupCode?: string;
    remember?: boolean;
  }): Promise<boolean> {
    if (submitting || lockedOut) return false;
    setLocalError(null);
    const trimmedUser = payload.username.trim();
    const trimmedCode = (payload.setupCode ?? "").trim();
    if (trimmedUser.length < 2) {
      setLocalError("用户名至少需要 2 个字符");
      triggerShake();
      return false;
    }
    if (payload.password.length < 8) {
      setLocalError("管理员密码至少需要 8 位");
      triggerShake();
      return false;
    }
    if (status?.requiresSetupCode && !trimmedCode) {
      setLocalError("请输入服务端终端打印的一次性引导码");
      triggerShake();
      return false;
    }
    const ok = await useWebAuthStore.getState().setupAdmin({
      username: trimmedUser,
      password: payload.password,
      setupCode: trimmedCode,
      remember: payload.remember ?? remember,
    });
    if (!ok) {
      triggerShake();
    } else {
      setPassword("");
      setConfirmPassword("");
      setSetupCode("");
    }
    return ok;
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
    await performSetup({ username, password, setupCode, remember });
  }

  async function performUnlock(
    rawUsername: string,
    rawPassword: string,
    keepSignedIn = remember,
  ): Promise<boolean> {
    if (!rawUsername.trim() || !rawPassword || submitting || lockedOut) return false;
    setLocalError(null);
    const ok = await useWebAuthStore
      .getState()
      .login(rawUsername.trim(), rawPassword, keepSignedIn);
    if (!ok) {
      triggerShake();
    } else {
      setPassword("");
      setLoginOpen(false);
    }
    return ok;
  }

  async function handleLoginSubmit(e: FormEvent) {
    e.preventDefault();
    await performUnlock(username, password, remember);
  }

  async function performVerifyTotp(rawCode: string): Promise<boolean> {
    if (!rawCode.trim() || submitting || lockedOut) return false;
    setLocalError(null);
    const ok = await useWebAuthStore.getState().submitTotp(rawCode.trim());
    if (!ok) {
      triggerShake();
    } else {
      setTotpCode("");
    }
    return ok;
  }

  async function handleTotpSubmit(e: FormEvent) {
    e.preventDefault();
    await performVerifyTotp(totpCode);
  }

  const handleCancelTotp = () => {
    setTotpCode("");
    setLocalError(null);
    useWebAuthStore.getState().cancelTotp();
  };

  const statusSnapshot: LockscreenStatusSnapshot | null = status
    ? {
        nodeName: status.nodeName,
        displayName: status.displayName,
        hasAvatar: status.hasAvatar,
        avatarUrl: status.avatarUrl,
        requiresSetupCode: status.requiresSetupCode,
        totpEnabled: status.totpEnabled,
      }
    : null;

  const backgroundSlot = <LockScreenBackdropView state={backdropState} />;

  const brandSlot = (
    <ImageWithFallback
      src={avatarSrc}
      alt={displayName}
      draggable={false}
      className="h-full w-full select-none object-cover"
      fallback={<DefaultUserPortraitAvatar />}
    />
  );

  let formSlot: ReactNode = null;
  if (phase === "setup_required") {
    formSlot = (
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
          if (activeError) clearAllErrors();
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
    );
  } else if (phase === "totp_required") {
    formSlot = (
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
          if (activeError) clearAllErrors();
        }}
        onCancel={handleCancelTotp}
        onSubmit={(e) => void handleTotpSubmit(e)}
      />
    );
  } else if (phase === "locked" && loginOpen) {
    formSlot = (
      <LoginChallengeModal
        displayName={displayName}
        nodeName={nodeName}
        avatarSrc={avatarSrc}
        username={username}
        password={password}
        showPassword={showPassword}
        remember={remember}
        submitting={submitting}
        lockedOut={lockedOut}
        retryAfterSeconds={retryAfterSeconds}
        activeError={activeError}
        shaking={shaking}
        onUsernameChange={(v) => {
          setUsername(v);
          if (error) useWebAuthStore.getState().clearError();
        }}
        onPasswordChange={(v) => {
          setPassword(v);
          if (error) useWebAuthStore.getState().clearError();
        }}
        onToggleShowPassword={() => setShowPassword((v) => !v)}
        onRememberChange={setRemember}
        onClose={closeLoginModal}
        onSubmit={(e) => void handleLoginSubmit(e)}
      />
    );
  }

  const lockscreenModel: LockscreenModel = {
    phase,
    status: statusSnapshot,
    nodeName,
    displayName,
    avatarUrl: avatarSrc,
    clockLabel,
    hasWallpaper: backdropState.hasWallpaper,
    isDark: resolvedMode === "dark",
    isBusy: submitting,
    lockedOut,
    retryAfterSeconds,
    loginOpen,
    errorMessage: activeError,
    onToggleColorMode: () => setColorMode(resolvedMode === "dark" ? "light" : "dark"),
    onOpenLogin: () => {
      if (!status || submitting) return;
      clearAllErrors();
      setLoginOpen(true);
    },
    onCloseLogin: closeLoginModal,
    onClearError: clearAllErrors,
    onRetryBootstrap: () => {
      void useWebAuthStore.getState().bootstrap();
    },
    onUnlock: performUnlock,
    onSetup: performSetup,
    onVerifyTotp: performVerifyTotp,
    onCancelTotp: handleCancelTotp,
    icons: LOCKSCREEN_ICONS,
    backgroundSlot,
    brandSlot,
    formSlot,
  };

  const LockscreenShell = activePack.chrome?.LockscreenShell ?? DefaultLockscreenShell;
  return <LockscreenShell {...lockscreenModel} />;
}
