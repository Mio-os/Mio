import type { CSSProperties } from "react";
import { NativeButton } from "../../../components/buttonBase";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../../core/gradients";
import { Z_CLASS } from "../../../core/layers";
import type { ShellFrameModel } from "../../../core/shellContracts";
import { M3eIconButton } from "../controls/M3eActionControls";
import { M3E_ICON_PACK } from "../icons";

/**
 * Material 3 Expressive（`mio_m3e`）移动端原生外壳（纯 Props，100% 独立原生实现）：
 * - 底部采用 M3E `ShortNavigationBar` 吨位短导航条，选中项呈 `secondaryContainer` 表达性胶囊指示器；
 * - 严格遵从 `hideBottomNav` 软键盘避让与主舞台 `--mio-top-bar-inset: 0px`。
 */
export function M3eMobileShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  hideBottomNav,
  background,
  windowControls,
  leftSubtitle,
  showLeftSubtitle,
  leftSlot,
  rightSlot,
  topBarSlot,
  backgroundSlot,
  bannerSlot,
  contentSlot,
  children,
}: ShellFrameModel) {
  const activeGradient = resolveGradientPreset(background.bgGradientId);
  const customFillStyle =
    background.bgMode === "solid"
      ? { background: background.bgSolidColor }
      : background.bgMode === "gradient"
        ? { background: background.isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  const mobileStageVars = {
    "--mio-top-bar-inset": "0px",
  } as CSSProperties;

  const LockIcon = windowControls.icons.lock ?? M3E_ICON_PACK.Lock;
  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="mobile-m3e-frame"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]"
    >
      {backgroundSlot ?? (
        <div
          aria-hidden="true"
          style={customFillStyle}
          className={`pointer-events-none absolute inset-0 ${Z_CLASS.canvas} select-none overflow-hidden ${
            background.bgMode === "default" || background.bgMode === "image" ? "mio-bg-canvas" : ""
          }`}
        >
          {background.activeImageUrl && (
            <ImageWithFallback
              src={background.activeImageUrl}
              alt=""
              draggable={false}
              style={{ opacity: background.bgOpacity }}
              className="h-full w-full select-none object-cover"
              fallback={null}
            />
          )}
        </div>
      )}

      {topBarSlot ?? (
        <Surface
          as="header"
          slot="controlRaised"
          radius="none"
          style={{
            paddingTop: "max(var(--mio-space-sm), env(safe-area-inset-top))",
            paddingLeft: "max(var(--mio-page-side-inset), env(safe-area-inset-left))",
            paddingRight: "max(var(--mio-page-side-inset), env(safe-area-inset-right))",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-mio-md border-x-0 border-t-0 pb-mio-md`}
        >
          <div className="flex min-w-0 items-center gap-mio-md">
            {leftSlot && <div className="flex shrink-0 items-center gap-mio-xs">{leftSlot}</div>}
            <div className="min-w-0">
              <div className="truncate text-mio-lg font-bold leading-tight tracking-tight text-[var(--mio-text)]">
                {title}
              </div>
              {showLeftSubtitle && leftSubtitle && (
                <div className="truncate text-mio-xs leading-tight text-[var(--mio-text-muted)]">
                  {leftSubtitle}
                </div>
              )}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-mio-sm">
            {rightSlot && <div className="flex shrink-0 items-center gap-mio-xs">{rightSlot}</div>}
            {windowControls.onLockSession && (
              <M3eIconButton
                surfaceSlot="pill"
                shape="circle"
                size="md"
                label="锁屏"
                title="立即锁屏 / 退出登录"
                onClick={windowControls.onLockSession}
                className="h-8 w-8"
              >
                <LockIcon className="h-mio-icon-xs w-mio-icon-xs" />
              </M3eIconButton>
            )}
          </div>
        </Surface>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      <main
        style={mobileStageVars}
        className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}
      >
        {stageContent}
      </main>

      {!hideBottomNav && (
        <div
          style={{
            paddingBottom: "max(var(--mio-space-compact), env(safe-area-inset-bottom))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 justify-center pt-mio-sm`}
        >
          <Surface
            as="nav"
            aria-label="移动端主导航"
            slot="bottomBar"
            radius="pill"
            className="flex w-full max-w-[var(--mio-dialog-w-md)] items-center justify-around gap-mio-xs px-mio-sm py-mio-xs"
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
                  className={`mio-tactile relative flex min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-mio-2xs rounded-mio-pill px-mio-xs py-mio-sm text-mio-2xs transition-[background-color,color,border-radius,transform] duration-mio-fast active:rounded-mio-md ${
                    active
                      ? "bg-[var(--mio-accent-soft)] font-semibold text-[var(--mio-accent-soft-fg)]"
                      : "bg-transparent font-medium text-[var(--mio-text-muted)]"
                  }`}
                >
                  <Icon className="h-mio-icon-md w-mio-icon-md shrink-0" />
                  <span className="truncate leading-none">{item.navLabel}</span>
                  {item.showStatusDot && (
                    <span
                      aria-label={item.statusDotLabel ?? "运行中"}
                      className="pointer-events-none absolute right-2.5 top-1 h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-success)]"
                    />
                  )}
                </NativeButton>
              );
            })}
          </Surface>
        </div>
      )}
    </div>
  );
}
