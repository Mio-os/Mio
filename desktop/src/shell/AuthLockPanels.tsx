import type { FormEvent } from "react";
import {
  AppIcons,
  Button,
  Checkbox,
  IconButton,
  ImageWithFallback,
  ModalDialog,
  TextInput,
} from "@/designsystem";

export {
  LockScreenBackdropView,
  LockScreenThemeBackdrop,
  useLockscreenBackdropState,
  type LockscreenBackdropState,
} from "./AuthLockBackdrop";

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
    <ModalDialog
      open
      inline={false}
      dismissible={!submitting}
      onClose={onClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
      dialogTestId="auth-login-modal"
      ariaLabelledBy="mio-login-title"
      panelClassName={shaking ? "mio-lock-shake" : undefined}
    >
      <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-mio-lg sm:p-mio-2xl">
        <div className="flex items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-3">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center overflow-hidden rounded-mio-pill border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-surface-container)]">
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

          <IconButton
            surfaceSlot="pill"
            shape="circle"
            size="md"
            label="返回锁屏"
            disabled={submitting}
            onClick={onClose}
            className="h-8 w-8"
          >
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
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
              <IconButton
                tabIndex={-1}
                shape="circle"
                label={showPassword ? "隐藏密码" : "显示密码"}
                onClick={onToggleShowPassword}
                className="absolute right-2 h-7 w-7"
              >
                {showPassword ? <AppIcons.EyeOff className="h-4 w-4" /> : <AppIcons.Eye className="h-4 w-4" />}
              </IconButton>
            </div>
          </div>

          <label className="flex cursor-pointer items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
            <Checkbox checked={remember} onChange={onRememberChange} />
            <span>在此浏览器保持登录 30 天</span>
          </label>

          {(activeError || lockedOut) && (
            <div
              role="alert"
              className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-mio-sm text-[var(--mio-danger)]"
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
              className="h-10 rounded-mio-pill px-5"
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
    </ModalDialog>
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
    <ModalDialog
      open
      inline
      dismissible={false}
      onClose={() => {}}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
      dialogTestId="auth-oobe-modal"
      ariaLabelledBy="mio-oobe-title"
      panelClassName={shaking ? "mio-lock-shake" : undefined}
    >
      <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-mio-lg sm:p-mio-2xl">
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
            <IconButton
              tabIndex={-1}
              shape="circle"
              label={showPassword ? "隐藏密码" : "显示密码"}
              onClick={onToggleShowPassword}
              className="absolute right-2 h-7 w-7"
            >
              {showPassword ? <AppIcons.EyeOff className="h-4 w-4" /> : <AppIcons.Eye className="h-4 w-4" />}
            </IconButton>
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
            className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-mio-sm text-[var(--mio-danger)]"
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
            className="h-10 rounded-mio-pill px-5"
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
    </ModalDialog>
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
    <ModalDialog
      open
      inline
      dismissible={!submitting}
      onClose={onCancel}
      maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
      dialogTestId="auth-totp-modal"
      ariaLabelledBy="mio-totp-title"
      panelClassName={shaking ? "mio-lock-shake" : undefined}
    >
      <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-mio-lg sm:p-mio-2xl">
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
            className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-2 text-mio-sm text-[var(--mio-danger)]"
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
            className="h-10 rounded-mio-pill px-5"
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
    </ModalDialog>
  );
}
