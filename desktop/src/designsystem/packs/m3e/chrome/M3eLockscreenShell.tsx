import { NativeButton } from "../../../components/buttonBase";
import { Z_CLASS } from "../../../core/layers";
import type { LockscreenModel } from "../../../core/shellContracts";
import { M3eIconButton } from "../controls/M3eActionControls";
import { M3E_ICON_PACK } from "../icons";

/**
 * Material 3 Expressive（`mio_m3e`）原生锁屏外壳（纯 Props，100% 独立原生实现）：
 * - 完整承接 5 态（`idle` / `checking` / `setup_required` / `totp_required` / `locked`）；
 * - 完整保留全部 `lock-*` testIds、`data-recessed`、无障碍属性与纯色调 M3E 表达性胶囊交互。
 */
export function M3eLockscreenShell({
  phase,
  status,
  nodeName,
  displayName,
  clockLabel,
  isDark,
  isBusy,
  loginOpen,
  errorMessage,
  onToggleColorMode,
  onOpenLogin,
  onRetryBootstrap,
  icons,
  backgroundSlot,
  brandSlot,
  formSlot,
}: LockscreenModel) {
  if (phase === "idle" || phase === "checking") {
    return (
      <div className="mio-lock-stage" aria-busy="true" aria-label="正在校验访问会话">
        {backgroundSlot}
      </div>
    );
  }

  const LightIcon = icons.lightMode ?? M3E_ICON_PACK.Light;
  const DarkIcon = icons.darkMode ?? M3E_ICON_PACK.Dark;
  const RefreshIcon = icons.refresh ?? M3E_ICON_PACK.Refresh;
  const LoadingIcon = icons.loading ?? M3E_ICON_PACK.Loading;
  const LockIcon = icons.lock ?? M3E_ICON_PACK.Lock;

  return (
    <div className="mio-lock-stage" data-testid="auth-lock-screen">
      {backgroundSlot}

      <div
        style={{
          top: "var(--mio-safe-top)",
          right: "var(--mio-safe-right)",
        }}
        className={`fixed ${Z_CLASS.floating} flex items-center gap-mio-md`}
      >
        <M3eIconButton
          surfaceSlot="pill"
          shape="circle"
          size="lg"
          data-testid="lock-theme-toggle"
          label={isDark ? "切换浅色外观" : "切换深色外观"}
          onClick={onToggleColorMode}
          className="h-9 w-9"
        >
          {isDark ? (
            <LightIcon className="h-mio-icon-sm w-mio-icon-sm" />
          ) : (
            <DarkIcon className="h-mio-icon-sm w-mio-icon-sm" />
          )}
        </M3eIconButton>
      </div>

      {(phase === "setup_required" || phase === "totp_required") && formSlot}

      {phase === "locked" && (
        <>
          <section
            aria-label="Mio 锁屏"
            data-recessed={loginOpen ? "true" : "false"}
            className="mio-lock-capsule"
          >
            <div className="mio-lock-avatar-window">{brandSlot}</div>

            <div className="mt-mio-xl flex w-full flex-1 flex-col items-center px-mio-md text-center">
              <span className="max-w-full truncate text-mio-2xs font-semibold uppercase tracking-widest text-[var(--mio-accent)]">
                {nodeName}
              </span>
              <h1 className="mt-mio-sm max-w-full truncate text-mio-2xl font-bold leading-tight tracking-tight text-[var(--mio-text)]">
                {displayName}
              </h1>
              <p className="mt-mio-md font-mono text-mio-xs text-[var(--mio-text-muted)]">
                {clockLabel}
              </p>
            </div>

            <div className="mt-mio-xl flex flex-col items-center gap-mio-md">
              {!status ? (
                <>
                  <div
                    role="alert"
                    data-testid="lock-bootstrap-error"
                    className="max-w-full rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-mio-base py-mio-sm text-center text-mio-xs text-[var(--mio-danger)]"
                  >
                    {errorMessage || "无法连接认证服务，请重试"}
                  </div>
                  <NativeButton
                    data-testid="lock-retry-bootstrap-btn"
                    onClick={onRetryBootstrap}
                    className="mio-lock-cta"
                  >
                    <RefreshIcon className="h-mio-icon-xs w-mio-icon-xs" />
                    <span>重新连接</span>
                  </NativeButton>
                </>
              ) : (
                <>
                  {errorMessage && !loginOpen && (
                    <div
                      role="alert"
                      data-testid="lock-status-error"
                      className="max-w-full rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-mio-base py-mio-sm text-center text-mio-xs text-[var(--mio-danger)]"
                    >
                      {errorMessage}
                    </div>
                  )}
                  <NativeButton
                    data-testid="lock-open-login-btn"
                    disabled={isBusy}
                    onClick={onOpenLogin}
                    className="mio-lock-cta"
                  >
                    {isBusy ? (
                      <LoadingIcon className="h-mio-icon-xs w-mio-icon-xs animate-spin" />
                    ) : (
                      <LockIcon className="h-mio-icon-xs w-mio-icon-xs" />
                    )}
                    <span>{isBusy ? "正在退出…" : "登录"}</span>
                  </NativeButton>
                </>
              )}
              <span className="text-mio-2xs text-[var(--mio-text-muted)]/75">安全锁屏</span>
            </div>
          </section>

          {loginOpen && formSlot}
        </>
      )}
    </div>
  );
}
