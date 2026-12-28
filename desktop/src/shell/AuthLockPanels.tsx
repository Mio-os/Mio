import { useState, type FormEvent } from "react";
import { buildLockWallpaperUrl, isBrowserWebRuntime, type WebAuthStatus } from "@/api/webAuth";
import {
  AppIcons,
  Button,
  Checkbox,
  ImageWithFallback,
  resolveGradientPreset,
  Surface,
  TextInput,
  Z_CLASS,
} from "@/designsystem";
import { useEffectiveBackground, usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { readCachedLockWallpaper } from "@/store/wallpaperStorage";

export interface LockscreenBackdropState {
  readonly activeImageUrl: string;
  readonly hasWallpaper: boolean;
  readonly effectiveOpacity: number;
  readonly effectiveMode: "default" | "solid" | "gradient" | "image";
  readonly customFillStyle?: { background: string };
  readonly markServerLockFailed: () => void;
}

/**
 * 锁屏壁纸状态解析 Hook（单一真相源）：
 * - 仅在首屏 status 尚未返回（checking 态 `status === null`）时使用同源上次缓存的锁屏壁纸提示防纯色闪烁；
 * - `status` 一旦返回（含 `--hide-lock-profile` 或关闭锁屏展示时 `lockWallpaper === null`）严格以服务端为准；
 * - 当前激活风格声明 `suspendsWallpaper` 时统一暂挂锁屏壁纸展示。
 */
export function useLockscreenBackdropState(status: WebAuthStatus | null): LockscreenBackdropState {
  const bg = useEffectiveBackground();
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const suspendsWallpaper = useThemeStore((s) => s.suspendsWallpaper);
  const activeGradient = resolveGradientPreset(bg.bgGradientId);
  const [failedLockKey, setFailedLockKey] = useState("");

  const lockMeta = status === null ? readCachedLockWallpaper() : status.lockWallpaper;
  const viewportSlot = usePreferencesStore((s) => s.viewportSlot);
  const isPortrait = viewportSlot === "portrait";
  const serverLockSlot =
    !suspendsWallpaper && lockMeta && (lockMeta.hasLandscape || lockMeta.hasPortrait)
      ? isPortrait
        ? lockMeta.hasPortrait
          ? { slot: "portrait" as const, ver: lockMeta.portraitVersion }
          : { slot: "landscape" as const, ver: lockMeta.landscapeVersion }
        : lockMeta.hasLandscape
          ? { slot: "landscape" as const, ver: lockMeta.landscapeVersion }
          : { slot: "portrait" as const, ver: lockMeta.portraitVersion }
      : null;

  const lockSlotKey = serverLockSlot ? `${serverLockSlot.slot}:${serverLockSlot.ver}` : "";
  const serverLockUrl =
    serverLockSlot && failedLockKey !== lockSlotKey
      ? buildLockWallpaperUrl(serverLockSlot.slot, serverLockSlot.ver)
      : "";

  const inWeb = isBrowserWebRuntime();
  const activeImageUrl =
    serverLockUrl || (!inWeb && bg.bgMode === "image" ? bg.activeImageUrl : "");
  const effectiveOpacity = serverLockUrl ? (lockMeta?.imageOpacity ?? 0.32) : bg.bgOpacity;
  const effectiveMode = serverLockUrl ? "image" : inWeb ? "default" : bg.bgMode;

  const customFillStyle =
    effectiveMode === "solid"
      ? { background: bg.bgSolidColor }
      : effectiveMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  return {
    activeImageUrl,
    hasWallpaper: Boolean(activeImageUrl),
    effectiveOpacity,
    effectiveMode,
    customFillStyle,
    markServerLockFailed: () => {
      if (serverLockUrl && lockSlotKey) setFailedLockKey(lockSlotKey);
    },
  };
}

export function LockScreenBackdropView({ state }: { state: LockscreenBackdropState }) {
  const ambientOrbs = (
    <div className="mio-lock-ambient-orbs">
      <div className="mio-lock-orb mio-lock-orb-a" />
      <div className="mio-lock-orb mio-lock-orb-b" />
    </div>
  );

  return (
    <div
      aria-hidden="true"
      style={state.customFillStyle}
      className={`pointer-events-none fixed inset-0 select-none overflow-hidden ${
        state.effectiveMode === "default" || state.effectiveMode === "image" ? "mio-bg-canvas" : ""
      }`}
    >
      <ImageWithFallback
        src={state.activeImageUrl}
        alt=""
        draggable={false}
        onError={state.markServerLockFailed}
        style={{ opacity: state.effectiveOpacity }}
        className="h-full w-full select-none object-cover"
        fallback={ambientOrbs}
      />
    </div>
  );
}

export function LockScreenThemeBackdrop({ status }: { status: WebAuthStatus | null }) {
  const state = useLockscreenBackdropState(status);
  return <LockScreenBackdropView state={state} />;
}

export function DefaultUserPortraitAvatar({ className = "h-full w-full" }: { className?: string }) {
  return (
    <svg viewBox="0 0 200 200" aria-hidden="true" className={`${className} block select-none`}>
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

export interface LoginChallengeModalProps {
  displayName: string;
  nodeName: string;
  avatarSrc: string | null;
  username: string;
  password: string;
  showPassword: boolean;
  remember: boolean;
  submitting: boolean;
  lockedOut: boolean;
  retryAfterSeconds: number;
  activeError: string | null;
  shaking: boolean;
  onUsernameChange: (v: string) => void;
  onPasswordChange: (v: string) => void;
  onToggleShowPassword: () => void;
  onRememberChange: (v: boolean) => void;
  onClose: () => void;
  onSubmit: (e: FormEvent) => void;
}

export function LoginChallengeModal({
  displayName,
  nodeName,
  avatarSrc,
  username,
  password,
  showPassword,
  remember,
  submitting,
  lockedOut,
  retryAfterSeconds,
  activeError,
  shaking,
  onUsernameChange,
  onPasswordChange,
  onToggleShowPassword,
  onRememberChange,
  onClose,
  onSubmit,
}: LoginChallengeModalProps) {
  const preferAutoFocus =
    typeof window === "undefined" ||
    typeof window.matchMedia !== "function" ||
    !window.matchMedia("(pointer: coarse)").matches;

  return (
    <div className="mio-lock-modal-backdrop" onClick={onClose}>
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
              <ImageWithFallback
                src={avatarSrc}
                alt={displayName}
                className="h-full w-full object-cover"
                fallback={<DefaultUserPortraitAvatar />}
              />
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
            onClick={onClose}
            className="mio-tactile inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
          >
            <AppIcons.Close className="h-4 w-4" />
          </Surface>
        </div>

        <form onSubmit={onSubmit} className="mt-5 flex flex-col gap-3.5">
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
              onChange={(e) => onUsernameChange(e.target.value)}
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
                onChange={(e) => onPasswordChange(e.target.value)}
                placeholder="输入管理员登录密码"
                className="h-10 rounded-mio-md pl-3.5 pr-10 text-mio-base"
              />
              <button
                type="button"
                tabIndex={-1}
                aria-label={showPassword ? "隐藏密码" : "显示密码"}
                onClick={onToggleShowPassword}
                className="mio-tactile absolute right-2 inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
              >
                {showPassword ? <AppIcons.EyeOff className="h-4 w-4" /> : <AppIcons.Eye className="h-4 w-4" />}
              </button>
            </div>
          </div>

          <label className="flex cursor-pointer items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
            <Checkbox checked={remember} onChange={onRememberChange} />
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
            <Button type="button" variant="ghost" disabled={submitting} onClick={onClose}>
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
  );
}

export interface OobeSetupModalProps {
  nodeName: string;
  requiresSetupCode: boolean;
  username: string;
  password: string;
  confirmPassword: string;
  setupCode: string;
  showPassword: boolean;
  remember: boolean;
  submitting: boolean;
  lockedOut: boolean;
  retryAfterSeconds: number;
  activeError: string | null;
  shaking: boolean;
  onUsernameChange: (v: string) => void;
  onPasswordChange: (v: string) => void;
  onConfirmPasswordChange: (v: string) => void;
  onSetupCodeChange: (v: string) => void;
  onToggleShowPassword: () => void;
  onRememberChange: (v: boolean) => void;
  onSubmit: (e: FormEvent) => void;
}

export function OobeSetupModal({
  nodeName,
  requiresSetupCode,
  username,
  password,
  confirmPassword,
  setupCode,
  showPassword,
  remember,
  submitting,
  lockedOut,
  retryAfterSeconds,
  activeError,
  shaking,
  onUsernameChange,
  onPasswordChange,
  onConfirmPasswordChange,
  onSetupCodeChange,
  onToggleShowPassword,
  onRememberChange,
  onSubmit,
}: OobeSetupModalProps) {
  const preferAutoFocus =
    typeof window === "undefined" ||
    typeof window.matchMedia !== "function" ||
    !window.matchMedia("(pointer: coarse)").matches;
  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="mio-oobe-title"
      data-testid="auth-oobe-modal"
      className={`mio-lock-modal relative ${Z_CLASS.content} ${shaking ? "mio-lock-shake" : ""}`}
    >
      <div className="min-w-0">
        <span className="text-mio-2xs font-medium uppercase tracking-[0.14em] text-[var(--mio-text-muted)]">
          {nodeName}
        </span>
        <h1 id="mio-oobe-title" className="mt-1 text-mio-xl font-semibold text-[var(--mio-text)]">
          首次部署 · 创建管理员账号
        </h1>
        <p className="mt-1 text-mio-sm text-[var(--mio-text-muted)]">
          设置网页端独立登录账号与密码（与客户端 API 连接令牌分离）
        </p>
      </div>

      <form onSubmit={onSubmit} className="mt-4 flex flex-col gap-3">
        <div className="flex flex-col gap-1">
          <label htmlFor="mio-oobe-username" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            管理员用户名
          </label>
          <TextInput
            id="mio-oobe-username"
            autoFocus={preferAutoFocus}
            autoComplete="username"
            value={username}
            disabled={submitting || lockedOut}
            onChange={(e) => onUsernameChange(e.target.value)}
            placeholder="2~32 位字母/数字/下划线，例如 mine"
            className="h-10 rounded-mio-md px-3 text-mio-base"
          />
        </div>

        <div className="flex flex-col gap-1">
          <label htmlFor="mio-oobe-password" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            管理员密码（至少 8 位）
          </label>
          <div className="relative flex items-center">
            <TextInput
              id="mio-oobe-password"
              type={showPassword ? "text" : "password"}
              autoComplete="new-password"
              value={password}
              disabled={submitting || lockedOut}
              onChange={(e) => onPasswordChange(e.target.value)}
              placeholder="建议使用大小写字母 + 数字 + 符号"
              className="h-10 rounded-mio-md pl-3 pr-10 text-mio-base"
            />
            <button
              type="button"
              tabIndex={-1}
              aria-label={showPassword ? "隐藏密码" : "显示密码"}
              onClick={onToggleShowPassword}
              className="mio-tactile absolute right-2 inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
            >
              {showPassword ? <AppIcons.EyeOff className="h-4 w-4" /> : <AppIcons.Eye className="h-4 w-4" />}
            </button>
          </div>
        </div>

        <div className="flex flex-col gap-1">
          <label htmlFor="mio-oobe-confirm" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            确认密码
          </label>
          <TextInput
            id="mio-oobe-confirm"
            type={showPassword ? "text" : "password"}
            autoComplete="new-password"
            value={confirmPassword}
            disabled={submitting || lockedOut}
            onChange={(e) => onConfirmPasswordChange(e.target.value)}
            placeholder="再次输入管理员密码"
            className="h-10 rounded-mio-md px-3 text-mio-base"
          />
        </div>

        {requiresSetupCode && (
          <div className="flex flex-col gap-1">
            <label htmlFor="mio-oobe-code" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
              一次性初始化引导码（防公网抢注）
            </label>
            <TextInput
              id="mio-oobe-code"
              mono
              value={setupCode}
              disabled={submitting || lockedOut}
              onChange={(e) => onSetupCodeChange(e.target.value)}
              placeholder="查看服务端启动终端中的 MIO-XXXX-XXXX"
              className="h-10 rounded-mio-md px-3 text-mio-base uppercase"
            />
          </div>
        )}

        <label className="flex cursor-pointer items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
          <Checkbox checked={remember} onChange={onRememberChange} />
          <span>在此浏览器保持登录 30 天（服务重启免重登）</span>
        </label>

        {(activeError || lockedOut) && (
          <div
            role="alert"
            className="rounded-mio-md border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-mio-sm text-[var(--mio-danger)]"
          >
            {lockedOut ? `尝试次数过多，请 ${retryAfterSeconds} 秒后再试` : activeError}
          </div>
        )}

        <div className="mt-1 flex justify-end">
          <Button
            type="submit"
            variant="primary"
            disabled={
              submitting ||
              lockedOut ||
              !username.trim() ||
              !password ||
              !confirmPassword ||
              (requiresSetupCode && !setupCode.trim())
            }
            className="h-10 rounded-full px-5"
          >
            {submitting ? (
              <AppIcons.Loading className="h-4 w-4 animate-spin" />
            ) : (
              <AppIcons.Unlock className="h-3.5 w-3.5" />
            )}
            <span>{submitting ? "正在初始化…" : "创建并进入"}</span>
          </Button>
        </div>
      </form>
    </div>
  );
}

export interface TotpChallengeModalProps {
  nodeName: string;
  code: string;
  submitting: boolean;
  lockedOut: boolean;
  retryAfterSeconds: number;
  activeError: string | null;
  shaking: boolean;
  onCodeChange: (v: string) => void;
  onCancel: () => void;
  onSubmit: (e: FormEvent) => void;
}

export function TotpChallengeModal({
  nodeName,
  code,
  submitting,
  lockedOut,
  retryAfterSeconds,
  activeError,
  shaking,
  onCodeChange,
  onCancel,
  onSubmit,
}: TotpChallengeModalProps) {
  const preferAutoFocus =
    typeof window === "undefined" ||
    typeof window.matchMedia !== "function" ||
    !window.matchMedia("(pointer: coarse)").matches;
  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="mio-totp-title"
      data-testid="auth-totp-modal"
      className={`mio-lock-modal relative ${Z_CLASS.content} ${shaking ? "mio-lock-shake" : ""}`}
    >
      <div className="min-w-0">
        <span className="text-mio-2xs font-medium uppercase tracking-[0.14em] text-[var(--mio-text-muted)]">
          {nodeName}
        </span>
        <h1 id="mio-totp-title" className="mt-1 text-mio-xl font-semibold text-[var(--mio-text)]">
          二步验证 · 身份验证器
        </h1>
        <p className="mt-1 text-mio-sm text-[var(--mio-text-muted)]">
          请输入验证器 App 显示的 6 位动态码，或输入一枚一次性应急恢复码
        </p>
      </div>

      <form onSubmit={onSubmit} className="mt-4 flex flex-col gap-3">
        <div className="flex flex-col gap-1.5">
          <label htmlFor="mio-totp-code" className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            6 位动态码 / 应急恢复码
          </label>
          <TextInput
            id="mio-totp-code"
            autoFocus={preferAutoFocus}
            mono
            autoComplete="one-time-code"
            value={code}
            disabled={submitting || lockedOut}
            onChange={(e) => onCodeChange(e.target.value)}
            placeholder="例如 123456 或 XXXX-XXXX-XX"
            className="h-10 rounded-mio-md px-3.5 text-mio-md tracking-wider"
          />
        </div>

        {(activeError || lockedOut) && (
          <div
            role="alert"
            className="rounded-mio-md border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-mio-sm text-[var(--mio-danger)]"
          >
            {lockedOut ? `尝试次数过多，请 ${retryAfterSeconds} 秒后再试` : activeError}
          </div>
        )}

        <div className="mt-1 flex items-center justify-end gap-2">
          <Button type="button" variant="ghost" disabled={submitting} onClick={onCancel}>
            返回重新登录
          </Button>
          <Button
            type="submit"
            variant="primary"
            disabled={submitting || lockedOut || !code.trim()}
            className="h-10 rounded-full px-5"
          >
            {submitting ? (
              <AppIcons.Loading className="h-4 w-4 animate-spin" />
            ) : (
              <AppIcons.Unlock className="h-3.5 w-3.5" />
            )}
            <span>{submitting ? "验证中…" : "确认进入"}</span>
          </Button>
        </div>
      </form>
    </div>
  );
}
