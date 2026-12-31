import { Z_CLASS } from "../../../../core/layers";
import type { LockscreenModel } from "../../../../core/shellContracts";
import { EinkButton, EinkIconButton } from "../controls/EinkActionControls";
import { EINK_FLAT_SURFACE_STYLE, EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

/**
 * 电子墨水屏（`dev_eink`）原生锁屏外壳：
 * 完整承接 5 态（`idle`/`checking`/`setup_required`/`totp_required`/`locked`）、
 * `auth-lock-screen`、全部 `lock-*` testIds 与 `data-recessed`，0 阴影、0 模糊、0ms 直切。
 */
export function EinkLockscreenShell({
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
      <div
        data-lock-phase={phase}
        className="mio-lock-stage"
        aria-busy="true"
        aria-label="正在校验访问会话"
      >
        {backgroundSlot}
      </div>
    );
  }

  const LightIcon = icons.lightMode ?? EINK_ICON_PACK.Light;
  const DarkIcon = icons.darkMode ?? EINK_ICON_PACK.Dark;
  const RefreshIcon = icons.refresh ?? EINK_ICON_PACK.Refresh;
  const LoadingIcon = icons.loading ?? EINK_ICON_PACK.Loading;
  const LockIcon = icons.lock ?? EINK_ICON_PACK.Lock;

  return (
    <div
      data-testid="auth-lock-screen"
      data-lock-phase={phase}
      style={{ backgroundColor: "var(--mio-pack-eink-paper)" }}
      className="mio-lock-stage"
    >
      {backgroundSlot}

      <div
        style={{ top: "var(--mio-safe-top)", right: "var(--mio-safe-right)" }}
        className={`fixed ${Z_CLASS.floating} flex items-center gap-2`}
      >
        <EinkIconButton
          size="md"
          data-testid="lock-theme-toggle"
          label={isDark ? "切换浅色外观" : "切换深色外观"}
          onClick={onToggleColorMode}
        >
          {isDark ? <LightIcon className="h-4 w-4" /> : <DarkIcon className="h-4 w-4" />}
        </EinkIconButton>
      </div>

      {(phase === "setup_required" || phase === "totp_required") && formSlot}

      {phase === "locked" && (
        <>
          <section
            aria-label="Mio 电子墨水屏锁屏"
            data-recessed={loginOpen ? "true" : "false"}
            style={EINK_FLAT_SURFACE_STYLE}
            className={`relative ${Z_CLASS.content} my-auto flex w-full max-w-[var(--mio-dialog-w-sm)] shrink-0 flex-col items-center gap-4 rounded-mio-sm p-6 text-center`}
          >
            <div
              style={EINK_HAIRLINE_BOX_STYLE}
              className="h-20 w-20 overflow-hidden rounded-mio-xs"
            >
              {brandSlot}
            </div>
            <div className="flex flex-col items-center gap-1">
              <span className="text-mio-2xs font-medium tracking-widest text-[var(--mio-text-muted)]">
                {nodeName}
              </span>
              <h1 className="text-mio-xl font-semibold text-[var(--mio-text)]">
                {displayName}
              </h1>
              <p className="font-mono text-mio-xs text-[var(--mio-text-muted)]">{clockLabel}</p>
            </div>

            {!status ? (
              <div className="flex flex-col items-center gap-2">
                <div
                  role="alert"
                  data-testid="lock-bootstrap-error"
                  style={EINK_HAIRLINE_BOX_STYLE}
                  className="px-3 py-1.5 text-mio-xs text-[var(--mio-danger)]"
                >
                  {errorMessage || "无法连接认证服务，请重试"}
                </div>
                <EinkButton
                  variant="primary"
                  data-testid="lock-retry-bootstrap-btn"
                  onClick={onRetryBootstrap}
                >
                  <RefreshIcon className="h-3.5 w-3.5" />
                  <span>重新连接</span>
                </EinkButton>
              </div>
            ) : (
              <div className="flex flex-col items-center gap-2">
                {errorMessage && !loginOpen && (
                  <div
                    role="alert"
                    data-testid="lock-status-error"
                    style={EINK_HAIRLINE_BOX_STYLE}
                    className="px-3 py-1.5 text-mio-xs text-[var(--mio-danger)]"
                  >
                    {errorMessage}
                  </div>
                )}
                <EinkButton
                  variant="primary"
                  data-testid="lock-open-login-btn"
                  disabled={isBusy}
                  onClick={onOpenLogin}
                >
                  {isBusy ? (
                    <LoadingIcon className="h-3.5 w-3.5" />
                  ) : (
                    <LockIcon className="h-3.5 w-3.5" />
                  )}
                  <span>{isBusy ? "正在退出…" : "登录"}</span>
                </EinkButton>
              </div>
            )}
          </section>

          {loginOpen && formSlot}
        </>
      )}
    </div>
  );
}
