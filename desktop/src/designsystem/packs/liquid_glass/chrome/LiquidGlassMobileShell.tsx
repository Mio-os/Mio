import type { CSSProperties } from "react";
import { NativeButton } from "../../../components/buttonBase";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../../core/gradients";
import { Z_CLASS } from "../../../core/layers";
import type { ShellFrameModel } from "../../../core/shellContracts";
import { LiquidGlassIconButton } from "../controls/LiquidGlassActionControls";
import { LIQUID_GLASS_ICON_PACK } from "../icons";

/**
 * 液态玻璃（`mio_liquid_glass`）移动端原生外壳（纯 Props，100% 独立原生实现）：
 * - 顶部悬浮水晶胶囊头 + 底部高光折射悬浮药丸导航条（`--mio-lg-knob` 选中指示器）；
 * - 严格遵从 `hideBottomNav` 软键盘避让与主舞台 `--mio-top-bar-inset: 0px`。
 */
export function LiquidGlassMobileShell({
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

  const LockIcon = windowControls.icons.lock ?? LIQUID_GLASS_ICON_PACK.Lock;
  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="mobile-liquid-glass-frame"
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
        <header
          style={{
            paddingTop: "max(var(--mio-space-sm), env(safe-area-inset-top))",
            paddingLeft: "max(var(--mio-page-side-inset), env(safe-area-inset-left))",
            paddingRight: "max(var(--mio-page-side-inset), env(safe-area-inset-right))",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-mio-md pb-mio-sm`}
        >
          <Surface
            slot="pill"
            radius="pill"
            className="flex min-w-0 items-center gap-mio-md px-mio-base py-mio-xs"
          >
            {leftSlot && <div className="flex shrink-0 items-center gap-mio-xs">{leftSlot}</div>}
            <div className="min-w-0">
              <div className="truncate text-mio-md font-semibold leading-tight tracking-tight text-[var(--mio-text)]">
                {title}
              </div>
              {showLeftSubtitle && leftSubtitle && (
                <div className="truncate text-mio-xs leading-tight text-[var(--mio-text-muted)]">
                  {leftSubtitle}
                </div>
              )}
            </div>
          </Surface>

          <div className="flex shrink-0 items-center gap-mio-sm">
            {rightSlot && (
              <Surface
                slot="pill"
                radius="pill"
                className="flex shrink-0 items-center gap-mio-xs px-mio-sm py-mio-2xs"
              >
                {rightSlot}
              </Surface>
            )}
            {windowControls.onLockSession && (
              <LiquidGlassIconButton
                surfaceSlot="pill"
                shape="circle"
                size="md"
                label="锁屏"
                title="立即锁屏 / 退出登录"
                onClick={windowControls.onLockSession}
                className="h-8 w-8"
              >
                <LockIcon className="h-mio-icon-xs w-mio-icon-xs" />
              </LiquidGlassIconButton>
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
                  className={`mio-tactile relative flex min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-mio-2xs rounded-mio-pill px-mio-xs py-mio-sm text-mio-2xs transition-colors duration-mio-fast ${
                    active
                      ? "mio-mobile-nav-active font-semibold"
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
