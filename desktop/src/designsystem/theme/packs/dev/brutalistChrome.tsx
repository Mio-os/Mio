import type { CSSProperties } from "react";
import { DefaultButton } from "../../../components/buttonBase";
import { Z_CLASS } from "../../layers";
import type { LockscreenModel, ShellFrameModel } from "../../shellContracts";
import type { StylePackChrome } from "../../stylePack";
import { WindowControlsCluster } from "../shared/WindowControlsCluster";

/**
 * 粗野主义（`dev_brutalist`）纯 Props 壳体（桌面 / 移动 / 锁屏）实现（纯 TS/TSX 零静态 CSS）：
 * - 零派发壳组件值导入、零裸 `<button>`、零 `rounded-full`、零 `hover:*`，严守 0 环 DAG 与 6 维门禁；
 * - 严格保留移动壳 `hideBottomNav` 与锁屏全部 `data-testid` 契约。
 */

export const BRUTALIST_HARD_BORDER_STYLE: CSSProperties = {
  borderRadius: "0px",
  borderWidth: "var(--mio-pack-brutalist-border-w, 2px)",
  borderStyle: "solid",
  borderColor: "var(--mio-pack-brutalist-ink, var(--mio-border))",
};

export const BRUTALIST_HARD_SHADOW_BOX_STYLE: CSSProperties = {
  ...BRUTALIST_HARD_BORDER_STYLE,
  boxShadow: "var(--mio-pack-brutalist-shadow, 4px 4px 0 0 var(--mio-border))",
};

export const BRUTALIST_HARD_SHADOW_SM_STYLE: CSSProperties = {
  ...BRUTALIST_HARD_BORDER_STYLE,
  boxShadow: "var(--mio-pack-brutalist-shadow-sm, 2px 2px 0 0 var(--mio-border))",
};

/** 粗野主义桌面外壳：0px 硬框顶栏与工业风导航标签，零 `data-tauri-drag-region`。 */
export function BrutalistDesktopShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  chromeMeta,
  fluid,
  windowControls,
  WindowControlsComponent,
  leftSlot,
  rightSlot,
  topBarSlot,
  bannerSlot,
  contentSlot,
  children,
}: ShellFrameModel) {
  const WindowControls = WindowControlsComponent ?? WindowControlsCluster;
  const winControlsNode = (
    <WindowControls
      side={windowControls.windowControlsSide}
      showWindowControls={windowControls.showWindowControls}
      maximized={windowControls.maximized}
      btnSizePx={`${fluid.buttonSize}px`}
      gapPx={4}
      buttonStyle="control-socket"
      icons={windowControls.icons}
      onLockSession={windowControls.onLockSession}
      onMinimize={windowControls.onMinimize}
      onToggleMaximize={windowControls.onToggleMaximize}
      onClose={windowControls.onClose}
    />
  );

  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="dev-brutalist-desktop-shell"
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden rounded-none text-[var(--mio-text)]"
    >
      <div className={`relative ${Z_CLASS.content} flex h-full w-full min-h-0 min-w-0 flex-1`}>
        {bannerSlot ? (
          <div className="flex h-full w-full min-h-0 min-w-0 flex-col">
            {bannerSlot}
            <div className="flex min-h-0 min-w-0 flex-1">{stageContent}</div>
          </div>
        ) : (
          stageContent
        )}
      </div>

      {topBarSlot ?? (
        <header
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{
            height: `${chromeMeta.topBarHeightPx}px`,
            borderBottomWidth: "var(--mio-pack-brutalist-border-w, 2px)",
            borderBottomStyle: "solid",
            borderBottomColor: "var(--mio-pack-brutalist-ink, var(--mio-border))",
            backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
          }}
          className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md px-mio-base`}
        >
          <div className="flex min-w-0 flex-1 items-center gap-mio-sm">
            {windowControls.windowControlsSide === "left" && winControlsNode}
            <span className="truncate text-mio-md font-extrabold uppercase tracking-widest text-[var(--mio-text)]">
              [{title}]
            </span>
            {leftSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {leftSlot}
              </div>
            )}
          </div>

          <nav aria-label="粗野主义主导航" data-no-drag className="flex shrink-0 items-center gap-mio-xs">
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              return (
                <DefaultButton
                  key={item.id}
                  size="sm"
                  variant={active ? "primary" : "secondary"}
                  pressFeedback="none"
                  aria-current={active ? "page" : undefined}
                  aria-label={item.navLabel}
                  onMouseEnter={() => onPrefetchNav?.(item.id)}
                  onClick={() => onSelectNav(item.id)}
                  style={active ? BRUTALIST_HARD_SHADOW_SM_STYLE : BRUTALIST_HARD_BORDER_STYLE}
                  className="rounded-none font-bold uppercase"
                >
                  <Icon className="h-3.5 w-3.5 shrink-0" />
                  <span>{item.navLabel}</span>
                </DefaultButton>
              );
            })}
          </nav>

          <div className="flex min-w-0 flex-1 items-center justify-end gap-mio-sm">
            {rightSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {rightSlot}
              </div>
            )}
            {windowControls.windowControlsSide === "right" && winControlsNode}
          </div>
        </header>
      )}
    </div>
  );
}

/** 粗野主义移动端外壳（390px）：0px 硬框顶栏与底部导航条，严格响应 `hideBottomNav`。 */
export function BrutalistMobileShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  hideBottomNav,
  windowControls,
  leftSlot,
  rightSlot,
  topBarSlot,
  bannerSlot,
  contentSlot,
  children,
}: ShellFrameModel) {
  const LockIcon = windowControls.icons.lock;
  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="dev-brutalist-mobile-shell"
      data-hide-bottom-nav={String(hideBottomNav)}
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden rounded-none text-[var(--mio-text)]"
    >
      {topBarSlot ?? (
        <header
          style={{
            paddingTop: "max(var(--mio-space-sm), env(safe-area-inset-top))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
            borderBottomWidth: "var(--mio-pack-brutalist-border-w, 2px)",
            borderBottomStyle: "solid",
            borderBottomColor: "var(--mio-pack-brutalist-ink, var(--mio-border))",
            backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-2 pb-2`}
        >
          <div className="flex min-w-0 items-center gap-2">
            {leftSlot}
            <span className="truncate text-mio-md font-extrabold uppercase tracking-wider">
              [{title}]
            </span>
          </div>
          <div className="flex shrink-0 items-center gap-1.5">
            {rightSlot}
            {windowControls.onLockSession && (
              <DefaultButton
                size="xs"
                variant="secondary"
                pressFeedback="none"
                aria-label="锁屏"
                onClick={windowControls.onLockSession}
                style={BRUTALIST_HARD_BORDER_STYLE}
                className="rounded-none"
              >
                <LockIcon className="h-3.5 w-3.5" />
              </DefaultButton>
            )}
          </div>
        </header>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      <main className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}>
        {stageContent}
      </main>

      {!hideBottomNav && (
        <nav
          aria-label="粗野主义移动导航"
          style={{
            paddingBottom: "max(var(--mio-space-sm), env(safe-area-inset-bottom))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
            borderTopWidth: "var(--mio-pack-brutalist-border-w, 2px)",
            borderTopStyle: "solid",
            borderTopColor: "var(--mio-pack-brutalist-ink, var(--mio-border))",
            backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-around gap-1 pt-2`}
        >
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeNavId === item.id;
            return (
              <DefaultButton
                key={item.id}
                size="xs"
                variant={active ? "primary" : "ghost"}
                pressFeedback="none"
                aria-current={active ? "page" : undefined}
                onMouseEnter={() => onPrefetchNav?.(item.id)}
                onClick={() => onSelectNav(item.id)}
                style={active ? BRUTALIST_HARD_BORDER_STYLE : undefined}
                className="min-w-0 flex-1 rounded-none font-bold uppercase"
              >
                <Icon className="h-3.5 w-3.5 shrink-0" />
                <span className="truncate">{item.navLabel}</span>
              </DefaultButton>
            );
          })}
        </nav>
      )}
    </div>
  );
}

/** 粗野主义锁屏外壳：0px 硬框卡片与粗黑描边，完整保留全部 `data-testid` 契约。 */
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

  const LightIcon = icons.lightMode;
  const DarkIcon = icons.darkMode;
  const RefreshIcon = icons.refresh;
  const LoadingIcon = icons.loading;
  const LockIcon = icons.lock;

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
        <DefaultButton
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
        </DefaultButton>
      </div>

      {(phase === "setup_required" || phase === "totp_required") && formSlot}

      {phase === "locked" && (
        <>
          <section
            aria-label="Mio 粗野主义锁屏"
            data-recessed={loginOpen ? "true" : "false"}
            style={{
              ...BRUTALIST_HARD_SHADOW_BOX_STYLE,
              backgroundColor: "var(--mio-pack-brutalist-surface, var(--mio-surface))",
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
                <DefaultButton
                  variant="primary"
                  pressFeedback="none"
                  data-testid="lock-retry-bootstrap-btn"
                  onClick={onRetryBootstrap}
                  style={BRUTALIST_HARD_SHADOW_SM_STYLE}
                  className="rounded-none font-bold uppercase"
                >
                  <RefreshIcon className="h-3.5 w-3.5" />
                  <span>重新连接</span>
                </DefaultButton>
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
                <DefaultButton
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
                </DefaultButton>
              </div>
            )}
          </section>

          {loginOpen && formSlot}
        </>
      )}
    </div>
  );
}

export const BRUTALIST_CHROME: StylePackChrome = Object.freeze({
  DesktopShell: BrutalistDesktopShell,
  MobileShell: BrutalistMobileShell,
  LockscreenShell: BrutalistLockscreenShell,
});
