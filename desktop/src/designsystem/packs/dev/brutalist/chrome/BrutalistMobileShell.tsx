import type { CSSProperties } from "react";
import { Z_CLASS } from "../../../../core/layers";
import type { ShellFrameModel } from "../../../../core/shellContracts";
import { BRUTALIST_HARD_BORDER_STYLE } from "../brutalistStyles";
import { BrutalistButton } from "../controls/BrutalistActionControls";
import { BRUTALIST_ICON_PACK } from "../icons";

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
  const LockIcon = windowControls.icons.lock ?? BRUTALIST_ICON_PACK.Lock;
  const stageContent = contentSlot ?? children;
  const mobileStageVars = {
    "--mio-top-bar-inset": "0px",
  } as CSSProperties;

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
            borderBottomWidth: "var(--mio-pack-brutalist-border-w)",
            borderBottomStyle: "solid",
            borderBottomColor: "var(--mio-pack-brutalist-ink)",
            backgroundColor: "var(--mio-pack-brutalist-surface)",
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
              <BrutalistButton
                size="xs"
                variant="secondary"
                pressFeedback="none"
                aria-label="锁屏"
                onClick={windowControls.onLockSession}
                style={BRUTALIST_HARD_BORDER_STYLE}
                className="rounded-none"
              >
                <LockIcon className="h-3.5 w-3.5" />
              </BrutalistButton>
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
          aria-label="粗野主义移动导航"
          style={{
            paddingBottom: "max(var(--mio-space-sm), env(safe-area-inset-bottom))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
            borderTopWidth: "var(--mio-pack-brutalist-border-w)",
            borderTopStyle: "solid",
            borderTopColor: "var(--mio-pack-brutalist-ink)",
            backgroundColor: "var(--mio-pack-brutalist-surface)",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-around gap-1 pt-2`}
        >
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = activeNavId === item.id;
            return (
              <BrutalistButton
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
                {item.showStatusDot && (
                  <span
                    aria-hidden="true"
                    className="inline-block h-1.5 w-1.5 shrink-0 bg-current"
                  />
                )}
              </BrutalistButton>
            );
          })}
        </nav>
      )}
    </div>
  );
}
