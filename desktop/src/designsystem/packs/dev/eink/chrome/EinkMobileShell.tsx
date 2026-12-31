import type { CSSProperties } from "react";
import { NativeButton } from "../../../../components/buttonBase";
import { Z_CLASS } from "../../../../core/layers";
import type { ShellFrameModel } from "../../../../core/shellContracts";
import { EinkIconButton } from "../controls/EinkActionControls";
import { EINK_INVERTED_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

/**
 * 电子墨水屏（`dev_eink`）移动端外壳：
 * 1px 墨线顶栏与底部导航条，严格响应 `hideBottomNav` 并置零 `--mio-top-bar-inset: 0px`。
 */
export function EinkMobileShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  hideBottomNav,
  windowControls,
  leftSubtitle,
  showLeftSubtitle,
  leftSlot,
  rightSlot,
  topBarSlot,
  bannerSlot,
  contentSlot,
  children,
}: ShellFrameModel) {
  const LockIcon = windowControls.icons.lock ?? EINK_ICON_PACK.Lock;
  const stageContent = contentSlot ?? children;
  const mobileStageVars = {
    "--mio-top-bar-inset": "0px",
  } as CSSProperties;

  return (
    <div
      data-testid="mobile-shell-frame"
      data-hide-bottom-nav={String(hideBottomNav)}
      style={{ backgroundColor: "var(--mio-pack-eink-paper)" }}
      className="relative flex h-full w-full flex-col overflow-hidden text-[var(--mio-text)]"
    >
      {topBarSlot ?? (
        <header
          style={{
            paddingTop: "max(var(--mio-space-sm), env(safe-area-inset-top))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
            borderBottomWidth: "1px",
            borderBottomStyle: "solid",
            borderBottomColor: "var(--mio-pack-eink-border)",
            backgroundColor: "var(--mio-pack-eink-surface)",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-2 pb-2`}
        >
          <div className="flex min-w-0 items-center gap-2">
            {leftSlot}
            <div className="min-w-0">
              <div className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
                {title}
              </div>
              {showLeftSubtitle && leftSubtitle && (
                <div className="truncate text-mio-xs text-[var(--mio-text-muted)]">
                  {leftSubtitle}
                </div>
              )}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            {rightSlot}
            {windowControls.onLockSession && (
              <EinkIconButton
                size="sm"
                label="锁屏"
                title="立即锁屏 / 退出登录"
                onClick={windowControls.onLockSession}
              >
                <LockIcon className="h-3.5 w-3.5" />
              </EinkIconButton>
            )}
          </div>
        </header>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      <main
        style={mobileStageVars}
        className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}
      >
        {stageContent}
      </main>

      {!hideBottomNav && (
        <nav
          aria-label="电子墨水屏移动导航"
          style={{
            paddingBottom: "max(var(--mio-space-sm), env(safe-area-inset-bottom))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
            borderTopWidth: "1px",
            borderTopStyle: "solid",
            borderTopColor: "var(--mio-pack-eink-border)",
            backgroundColor: "var(--mio-pack-eink-surface)",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-around gap-1 pt-2`}
        >
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeNavId === item.id;
            return (
              <NativeButton
                key={item.id}
                aria-current={active ? "page" : undefined}
                onMouseEnter={() => onPrefetchNav?.(item.id)}
                onClick={() => onSelectNav(item.id)}
                style={active ? EINK_INVERTED_BOX_STYLE : { transition: "none" }}
                className={`relative flex min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-0.5 rounded-mio-xs px-1 py-1.5 text-mio-2xs ${
                  active ? "font-semibold" : "font-normal text-[var(--mio-text-muted)]"
                }`}
              >
                <Icon className="h-mio-icon-md w-mio-icon-md shrink-0" />
                <span className="truncate leading-none">{item.navLabel}</span>
                {item.showStatusDot && (
                  <span
                    aria-hidden="true"
                    className="absolute right-2 top-1.5 h-1.5 w-1.5 rounded-mio-pill bg-current"
                  />
                )}
              </NativeButton>
            );
          })}
        </nav>
      )}
    </div>
  );
}
