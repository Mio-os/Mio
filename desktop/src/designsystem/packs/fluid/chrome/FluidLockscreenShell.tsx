import { NativeButton } from "../../../components/buttonBase";
import { Z_CLASS } from "../../../core/layers";
import type { LockscreenModel } from "../../../core/shellContracts";
import { FluidIconButton } from "../controls/FluidActionControls";
import { FLUID_ICON_PACK } from "../icons";

/**
 * Mio 流体画框（`mio_fluid`）原生锁屏纯 Props 视觉外壳（100% 独立原生实现）：
 * - 完整承接 5 态（`idle` / `checking` / `setup_required` / `totp_required` / `locked`）；
 * - 完整保真 `auth-lock-screen`、全部 `lock-*` testIds、`data-recessed` 与悬浮毛玻璃竖向胶囊。
 */
export function FluidLockscreenShell({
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

  const LightIcon = icons.lightMode ?? FLUID_ICON_PACK.Light;
  const DarkIcon = icons.darkMode ?? FLUID_ICON_PACK.Dark;
  const RefreshIcon = icons.refresh ?? FLUID_ICON_PACK.Refresh;
  const LoadingIcon = icons.loading ?? FLUID_ICON_PACK.Loading;
  const LockIcon = icons.lock ?? FLUID_ICON_PACK.Lock;

  return (
    <div className="mio-lock-stage" data-testid="auth-lock-screen">
      {backgroundSlot}

      <div
        style={{
          top: "var(--mio-safe-top)",
          right: "var(--mio-safe-right)",
        }}
        className={`fixed ${Z_CLASS.floating} flex items-center gap-2`}
      >
        <FluidIconButton
          surfaceSlot="pill"
          shape="circle"
          size="lg"
          data-testid="lock-theme-toggle"
          label={isDark ? "切换浅色外观" : "切换深色外观"}
          onClick={onToggleColorMode}
          className="h-9 w-9"
        >
          {isDark ? <LightIcon className="h-4 w-4" /> : <DarkIcon className="h-4 w-4" />}
        </FluidIconButton>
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

            <div className="mt-5 flex w-full flex-1 flex-col items-center px-2 text-center">
              <span className="max-w-full truncate text-mio-2xs font-medium uppercase tracking-[0.15em] text-[var(--mio-text-muted)]">
                {nodeName}
              </span>
              <h1 className="mt-1.5 max-w-full truncate text-mio-2xl font-light leading-tight tracking-[-0.025em] text-[var(--mio-text)]">
                {displayName}
              </h1>
              <p className="mt-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                {clockLabel}
              </p>
            </div>

            <div className="mt-5 flex flex-col items-center gap-2">
              {!status ? (
                <>
                  <div
                    role="alert"
                    data-testid="lock-bootstrap-error"
                    className="max-w-full rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-1.5 text-center text-mio-xs text-[var(--mio-danger)]"
                  >
                    {errorMessage || "无法连接认证服务，请重试"}
                  </div>
                  <NativeButton
                    data-testid="lock-retry-bootstrap-btn"
                    onClick={onRetryBootstrap}
                    className="mio-lock-cta"
                  >
                    <RefreshIcon className="h-3.5 w-3.5" />
                    <span>重新连接</span>
                  </NativeButton>
                </>
              ) : (
                <>
                  {errorMessage && !loginOpen && (
                    <div
                      role="alert"
                      data-testid="lock-status-error"
                      className="max-w-full rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)]/70 px-3 py-1.5 text-center text-mio-xs text-[var(--mio-danger)]"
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
                      <LoadingIcon className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <LockIcon className="h-3.5 w-3.5" />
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
