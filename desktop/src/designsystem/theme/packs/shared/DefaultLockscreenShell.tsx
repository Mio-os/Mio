import { Surface } from "../../../components/Surface";
import { Z_CLASS } from "../../layers";
import type { LockscreenModel } from "../../shellContracts";

/**
 * 默认锁屏纯 Props 视觉外壳（归属 `designsystem/theme/packs/shared/`，零 store / api / context 依赖）：
 * - 承接 `idle`/`checking` 静默背景态、`setup_required` OOBE 态、`totp_required` 二步验证态与 `locked` 竖向胶囊态；
 * - 完整保留全部 `data-testid`、键盘焦点与无障碍语义，所有业务状态机与 401 清理留守 `shell/AuthLockGate.tsx`。
 */
export function DefaultLockscreenShell({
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

  const LightIcon = icons.lightMode;
  const DarkIcon = icons.darkMode;
  const RefreshIcon = icons.refresh;
  const LoadingIcon = icons.loading;
  const LockIcon = icons.lock;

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
        <Surface
          as="button"
          type="button"
          slot="pill"
          radius="pill"
          aria-label={isDark ? "切换浅色外观" : "切换深色外观"}
          onClick={onToggleColorMode}
          className="mio-tactile inline-flex h-9 w-9 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
        >
          {isDark ? <LightIcon className="h-4 w-4" /> : <DarkIcon className="h-4 w-4" />}
        </Surface>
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
                  <button
                    type="button"
                    data-testid="lock-retry-bootstrap-btn"
                    onClick={onRetryBootstrap}
                    className="mio-lock-cta"
                  >
                    <RefreshIcon className="h-3.5 w-3.5" />
                    <span>重新连接</span>
                  </button>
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
                  <button
                    type="button"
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
                  </button>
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
