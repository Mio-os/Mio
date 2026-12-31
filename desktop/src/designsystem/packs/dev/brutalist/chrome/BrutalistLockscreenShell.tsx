import { Z_CLASS } from "../../../../core/layers";
import type { LockscreenModel } from "../../../../core/shellContracts";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_BOX_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BrutalistButton } from "../controls/BrutalistActionControls";
import { BRUTALIST_ICON_PACK } from "../icons";

/** 粗野主义锁屏外壳：0px 硬框卡片与粗黑描边，完整保留全部 `data-testid` 与 `data-lock-phase` 契约。 */
export function BrutalistLockscreenShell({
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
        data-testid="dev-brutalist-lockscreen"
        data-lock-phase={phase}
        className="mio-lock-stage"
        aria-busy="true"
        aria-label="正在校验访问会话"
      >
        {backgroundSlot}
      </div>
    );
  }

  const LightIcon = icons.lightMode ?? BRUTALIST_ICON_PACK.Light;
  const DarkIcon = icons.darkMode ?? BRUTALIST_ICON_PACK.Dark;
  const RefreshIcon = icons.refresh ?? BRUTALIST_ICON_PACK.Refresh;
  const LoadingIcon = icons.loading ?? BRUTALIST_ICON_PACK.Loading;
  const LockIcon = icons.lock ?? BRUTALIST_ICON_PACK.Lock;

  return (
    <div
      data-testid="dev-brutalist-lockscreen"
      data-lock-phase={phase}
      className="mio-lock-stage"
    >
      {backgroundSlot}

      <div
        style={{ top: "var(--mio-safe-top)", right: "var(--mio-safe-right)" }}
        className={`fixed ${Z_CLASS.floating} flex items-center gap-2`}
      >
        <BrutalistButton
          size="sm"
          variant="secondary"
          pressFeedback="none"
          data-testid="lock-theme-toggle"
          aria-label={isDark ? "切换浅色外观" : "切换深色外观"}
          onClick={onToggleColorMode}
          style={BRUTALIST_HARD_SHADOW_SM_STYLE}
          className="rounded-none"
        >
          {isDark ? <LightIcon className="h-4 w-4" /> : <DarkIcon className="h-4 w-4" />}
        </BrutalistButton>
      </div>

      {(phase === "setup_required" || phase === "totp_required") && formSlot}

      {phase === "locked" && (
        <>
          <section
            aria-label="Mio 粗野主义锁屏"
            data-recessed={loginOpen ? "true" : "false"}
            style={{
              ...BRUTALIST_HARD_SHADOW_BOX_STYLE,
              backgroundColor: "var(--mio-pack-brutalist-surface)",
            }}
            className={`relative ${Z_CLASS.content} my-auto flex w-full max-w-[var(--mio-dialog-w-sm)] shrink-0 flex-col items-center gap-4 rounded-none p-6 text-center`}
          >
            <div
              style={BRUTALIST_HARD_BORDER_STYLE}
              className="h-20 w-20 overflow-hidden rounded-none"
            >
              {brandSlot}
            </div>
            <div className="flex flex-col items-center gap-1">
              <span className="text-mio-2xs font-bold uppercase tracking-widest text-[var(--mio-text-muted)]">
                [{nodeName}]
              </span>
              <h1 className="text-mio-xl font-extrabold uppercase tracking-tight text-[var(--mio-text)]">
                {displayName}
              </h1>
              <p className="font-mono text-mio-xs text-[var(--mio-text-muted)]">{clockLabel}</p>
            </div>

            {!status ? (
              <div className="flex flex-col items-center gap-2">
                <div
                  role="alert"
                  data-testid="lock-bootstrap-error"
                  style={BRUTALIST_HARD_BORDER_STYLE}
                  className="px-3 py-1.5 text-mio-xs font-bold text-[var(--mio-danger)]"
                >
                  {errorMessage || "无法连接认证服务，请重试"}
                </div>
                <BrutalistButton
                  variant="primary"
                  pressFeedback="none"
                  data-testid="lock-retry-bootstrap-btn"
                  onClick={onRetryBootstrap}
                  style={BRUTALIST_HARD_SHADOW_SM_STYLE}
                  className="rounded-none font-bold uppercase"
                >
                  <RefreshIcon className="h-3.5 w-3.5" />
                  <span>重新连接</span>
                </BrutalistButton>
              </div>
            ) : (
              <div className="flex flex-col items-center gap-2">
                {errorMessage && !loginOpen && (
                  <div
                    role="alert"
                    data-testid="lock-status-error"
                    style={BRUTALIST_HARD_BORDER_STYLE}
                    className="px-3 py-1.5 text-mio-xs font-bold text-[var(--mio-danger)]"
                  >
                    {errorMessage}
                  </div>
                )}
                <BrutalistButton
                  variant="primary"
                  pressFeedback="none"
                  data-testid="lock-open-login-btn"
                  disabled={isBusy}
                  onClick={onOpenLogin}
                  style={BRUTALIST_HARD_SHADOW_SM_STYLE}
                  className="rounded-none font-bold uppercase"
                >
                  {isBusy ? (
                    <LoadingIcon className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <LockIcon className="h-3.5 w-3.5" />
                  )}
                  <span>{isBusy ? "正在退出…" : "登录"}</span>
                </BrutalistButton>
              </div>
            )}
          </section>

          {loginOpen && formSlot}
        </>
      )}
    </div>
  );
}
