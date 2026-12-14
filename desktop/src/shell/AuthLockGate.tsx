import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { useShallow } from "zustand/react/shallow";
import { setTransportUnauthorizedListener } from "@/api/httpTransport";
import {
  AppIcons,
  Button,
  Checkbox,
  resolveGradientPreset,
  Surface,
  TextInput,
} from "@/designsystem";
import { useCreationStore } from "@/features/creation/creationStore";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { resolveEffectiveBgImage, usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWebAuthStore } from "@/store/webAuthStore";

function formatLockClock(date: Date): string {
  const month = date.getMonth() + 1;
  const day = date.getDate();
  const hh = String(date.getHours()).padStart(2, "0");
  const mm = String(date.getMinutes()).padStart(2, "0");
  return `${month}月${day}日 · ${hh}:${mm}`;
}

/**
 * 复用当前端的真实主题背景（纯色 / 氛围渐变 / 用户壁纸 / 默认景深画布），
 * 让锁屏竖胶囊无论在 PC Web 还是移动 Web 上都与当前端主题浑然一体。
 */
function LockScreenThemeBackdrop() {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      bgMode: s.bgMode,
      bgSolidColor: s.bgSolidColor,
      bgGradientId: s.bgGradientId,
      bgImageSource: s.bgImageSource,
      bgLocalObjectUrl: s.bgLocalObjectUrl,
      bgImageUrl: s.bgImageUrl,
      bgOpacity: s.bgOpacity,
    })),
  );
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const activeGradient = resolveGradientPreset(prefs.bgGradientId);
  const activeImageUrl = prefs.bgMode === "image" ? resolveEffectiveBgImage(prefs) : "";

  const customFillStyle =
    prefs.bgMode === "solid"
      ? { background: prefs.bgSolidColor }
      : prefs.bgMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  return (
    <div
      aria-hidden="true"
      style={customFillStyle}
      className={`pointer-events-none absolute inset-0 select-none overflow-hidden ${
        prefs.bgMode === "default" || prefs.bgMode === "image" ? "mio-bg-canvas" : ""
      }`}
    >
      {activeImageUrl ? (
        <img
          src={activeImageUrl}
          alt=""
          draggable={false}
          style={{ opacity: prefs.bgOpacity }}
          className="h-full w-full select-none object-cover"
        />
      ) : (
        <div className="mio-lock-ambient-orbs">
          <div className="mio-lock-orb mio-lock-orb-a" />
          <div className="mio-lock-orb mio-lock-orb-b" />
        </div>
      )}
    </div>
  );
}

/**
 * 满幅默认用户头像（未上传真实头像时使用：人像剪影贴合圆形底弧铺满，绝不用小图标留大片空白）。
 */
function DefaultUserPortraitAvatar({ className = "h-full w-full" }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 200 200"
      aria-hidden="true"
      className={`${className} block select-none`}
    >
      <circle
        cx="100"
        cy="78"
        r="37"
        style={{ fill: "color-mix(in srgb, var(--mio-text) 24%, var(--mio-accent-soft) 76%)" }}
      />
      <path
        d="M18 212 C24 146, 58 122, 100 122 C142 122, 176 146, 182 212 Z"
        style={{ fill: "color-mix(in srgb, var(--mio-text) 20%, var(--mio-accent-soft) 80%)" }}
      />
    </svg>
  );
}

interface AuthLockGateProps {
  children: ReactNode;
}

/**
 * 全站唯一部署门禁与两段式锁屏外壳：
 * - 第一态（锁屏态）：主题背景 + 居中竖向同心圆毛玻璃胶囊（顶部用户头像、昵称、实时时间、底部「登录」主胶囊）；
 * - 第二态（登录态）：点击「登录」后锁屏胶囊轻退微虚，居中弹出磨砂玻璃口令面板，校验通过由服务端签发 `HttpOnly` Cookie；
 * - 未解锁前严禁挂载 `AppShell` 与任何业务请求；收到 401 或主动锁屏时立即清空内存态退回锁屏。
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
  const [passphrase, setPassphrase] = useState("");
  const [showPassphrase, setShowPassphrase] = useState(false);
  const [remember, setRemember] = useState(true);
  const [avatarFailed, setAvatarFailed] = useState(false);
  const [shaking, setShaking] = useState(false);
  const [clockLabel, setClockLabel] = useState(() => formatLockClock(new Date()));

  useEffect(() => {
    void useWebAuthStore.getState().bootstrap();
  }, []);

  useEffect(() => {
    setTransportUnauthorizedListener(() => {
      useNodeStore.getState().disconnect();
      useChatStore.getState().resetForNodeSwitch();
      useCreationStore.getState().resetForNodeSwitch();
      usePageCacheStore.getState().switchNode("");
      useWebAuthStore.getState().handleSessionExpired();
    });
    return () => setTransportUnauthorizedListener(null);
  }, []);

  useEffect(() => {
    if (phase !== "locked") {
      setLoginOpen(false);
      setPassphrase("");
      return;
    }
    setClockLabel(formatLockClock(new Date()));
    const timer = window.setInterval(() => {
      setClockLabel(formatLockClock(new Date()));
    }, 15_000);
    return () => window.clearInterval(timer);
  }, [phase]);

  useEffect(() => {
    if (retryAfterSeconds <= 0) return;
    const timer = window.setInterval(() => {
      useWebAuthStore.getState().tickRetryCountdown();
    }, 1000);
    return () => window.clearInterval(timer);
  }, [retryAfterSeconds > 0]);

  useEffect(() => {
    if (phase !== "locked") return;
    function onKeyDown(e: KeyboardEvent) {
      if (!loginOpen && (e.key === "Enter" || e.key === " ")) {
        const tag = (e.target as HTMLElement | null)?.tagName;
        if (tag !== "BUTTON" && tag !== "INPUT") {
          e.preventDefault();
          setLoginOpen(true);
        }
      } else if (loginOpen && e.key === "Escape") {
        e.preventDefault();
        setLoginOpen(false);
        useWebAuthStore.getState().clearError();
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [phase, loginOpen]);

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
        <LockScreenThemeBackdrop />
      </div>
    );
  }

  const displayName = status?.displayName || "Mio";
  const nodeName = status?.nodeName || "Mio Server";
  const avatarSrc = status?.hasAvatar && status.avatarUrl && !avatarFailed ? status.avatarUrl : null;
  const lockedOut = retryAfterSeconds > 0;

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!passphrase.trim() || submitting || lockedOut) return;
    const ok = await useWebAuthStore.getState().unlock(passphrase, remember);
    if (!ok) {
      setShaking(false);
      window.requestAnimationFrame(() => setShaking(true));
    } else {
      setPassphrase("");
      setLoginOpen(false);
    }
  }

  return (
    <div className="mio-lock-stage" data-testid="auth-lock-screen">
      <LockScreenThemeBackdrop />

      {/* 右上角轻量明暗快切，方便锁屏态直接验证浅/深色观感 */}
      <div className="fixed right-4 top-4 z-20 flex items-center gap-2">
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

      {/* 第一态：居中竖向毛玻璃胶囊（顶部同心圆用户头像 + 排版 + 底部登录主按钮） */}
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
          <span className="max-w-full truncate text-[10px] font-medium uppercase tracking-[0.15em] text-[var(--mio-text-muted)]">
            {nodeName}
          </span>
          <h1 className="mt-1.5 max-w-full truncate text-[26px] font-light leading-tight tracking-[-0.025em] text-[var(--mio-text)]">
            {displayName}
          </h1>
          <p className="mt-2 font-mono text-[11.5px] text-[var(--mio-text-muted)]">{clockLabel}</p>
        </div>

        <div className="mt-5 flex flex-col items-center gap-2">
          <button
            type="button"
            data-testid="lock-open-login-btn"
            onClick={() => {
              useWebAuthStore.getState().clearError();
              setLoginOpen(true);
            }}
            className="mio-lock-cta"
          >
            <AppIcons.Lock className="h-3.5 w-3.5" />
            <span>登录</span>
          </button>
          <span className="text-[10.5px] text-[var(--mio-text-muted)]/75">
            安全锁屏
          </span>
        </div>
      </section>

      {/* 第二态：点击「登录」后弹出的真正口令验证层 */}
      {loginOpen && (
        <div
          className="mio-lock-modal-backdrop"
          onClick={() => {
            setLoginOpen(false);
            useWebAuthStore.getState().clearError();
          }}
        >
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
                    <img
                      src={avatarSrc}
                      alt={displayName}
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <DefaultUserPortraitAvatar />
                  )}
                </div>
                <div className="min-w-0">
                  <h2
                    id="mio-login-title"
                    className="truncate text-[16px] font-semibold text-[var(--mio-text)]"
                  >
                    登录 {displayName}
                  </h2>
                  <p className="truncate text-[12px] text-[var(--mio-text-muted)]">{nodeName}</p>
                </div>
              </div>

              <Surface
                as="button"
                type="button"
                slot="pill"
                radius="pill"
                aria-label="返回锁屏"
                onClick={() => {
                  setLoginOpen(false);
                  useWebAuthStore.getState().clearError();
                }}
                className="mio-tactile inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
              >
                <AppIcons.Close className="h-4 w-4" />
              </Surface>
            </div>

            <form onSubmit={(e) => void handleSubmit(e)} className="mt-5 flex flex-col gap-4">
              <div className="flex flex-col gap-1.5">
                <label
                  htmlFor="mio-lock-passphrase"
                  className="text-[12px] font-medium text-[var(--mio-text-muted)]"
                >
                  访问口令
                </label>
                <div className="relative flex items-center">
                  <TextInput
                    id="mio-lock-passphrase"
                    type={showPassphrase ? "text" : "password"}
                    autoFocus
                    autoComplete="current-password"
                    value={passphrase}
                    disabled={submitting || lockedOut}
                    onChange={(e) => {
                      setPassphrase(e.target.value);
                      if (error) useWebAuthStore.getState().clearError();
                    }}
                    placeholder={
                      status?.hasCustomPassword
                        ? "输入 Web 登录密码或节点 Token"
                        : "输入服务端访问口令 (Token)"
                    }
                    className="h-11 rounded-[14px] pl-3.5 pr-10 text-[13.5px]"
                  />
                  <button
                    type="button"
                    tabIndex={-1}
                    aria-label={showPassphrase ? "隐藏口令" : "显示口令"}
                    onClick={() => setShowPassphrase((v) => !v)}
                    className="mio-tactile absolute right-2 inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                  >
                    {showPassphrase ? (
                      <AppIcons.EyeOff className="h-4 w-4" />
                    ) : (
                      <AppIcons.Eye className="h-4 w-4" />
                    )}
                  </button>
                </div>
              </div>

              <label className="flex cursor-pointer items-center gap-2 text-[12.5px] text-[var(--mio-text-muted)]">
                <Checkbox checked={remember} onChange={setRemember} />
                <span>在此浏览器保持登录 7 天</span>
              </label>

              {(error || lockedOut) && (
                <div
                  role="alert"
                  className="rounded-[12px] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-[12px] text-[var(--mio-danger)]"
                >
                  {lockedOut ? `口令错误次数过多，请 ${retryAfterSeconds} 秒后再试` : error}
                </div>
              )}

              <div className="mt-1 flex items-center justify-end gap-2">
                <Button
                  type="button"
                  variant="ghost"
                  onClick={() => {
                    setLoginOpen(false);
                    useWebAuthStore.getState().clearError();
                  }}
                >
                  返回锁屏
                </Button>
                <Button
                  type="submit"
                  variant="primary"
                  disabled={!passphrase.trim() || submitting || lockedOut}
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
    </div>
  );
}
