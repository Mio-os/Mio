import type { CSSProperties } from "react";
import { NativeButton } from "../../../components/buttonBase";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../../core/gradients";
import { Z_CLASS } from "../../../core/layers";
import type { ShellFrameModel } from "../../../core/shellContracts";
import { FluidIconButton } from "../controls/FluidActionControls";
import { FLUID_ICON_PACK } from "../icons";

/**
 * Mio 流体画框（`mio_fluid`）移动端原生纯 Props 视觉外壳（100% 独立原生实现）：
 * - 顶部透光 `controlRaised` 导航栏 + 安全区留白 + 锁屏胶囊按钮；
 * - 主舞台显式置零 `--mio-top-bar-inset: 0px`；
 * - 底部悬浮毛玻璃胶囊导航栏响应 `hideBottomNav` 软键盘避让。
 */
export function FluidMobileShell({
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

  const LockIcon = windowControls.icons.lock ?? FLUID_ICON_PACK.Lock;
  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="mobile-shell-frame"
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
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-2 border-x-0 border-t-0 pb-2`}
        >
          <div className="flex min-w-0 items-center gap-2">
            {leftSlot && <div className="flex shrink-0 items-center gap-1">{leftSlot}</div>}
            <div className="min-w-0">
              <div className="truncate text-mio-md font-semibold leading-tight text-[var(--mio-text)]">
                {title}
              </div>
              {showLeftSubtitle && leftSubtitle && (
                <div className="truncate text-mio-xs leading-tight text-[var(--mio-text-muted)]">
                  {leftSubtitle}
                </div>
              )}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            {rightSlot && <div className="flex shrink-0 items-center gap-1">{rightSlot}</div>}
            {windowControls.onLockSession && (
              <FluidIconButton
                surfaceSlot="pill"
                shape="circle"
                size="md"
                label="锁屏"
                title="立即锁屏 / 退出登录"
                onClick={windowControls.onLockSession}
                className="h-8 w-8"
              >
                <LockIcon className="h-3.5 w-3.5" />
              </FluidIconButton>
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
          className={`relative ${Z_CLASS.header} flex shrink-0 justify-center pt-1.5`}
        >
          <Surface
            as="nav"
            aria-label="移动端主导航"
            slot="bottomBar"
            radius="pill"
            className="flex w-full max-w-[var(--mio-dialog-w-md)] items-center justify-around gap-1 px-1.5 py-1.5"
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
                  className={`mio-tactile relative flex min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-0.5 rounded-mio-pill px-1 py-1.5 text-mio-2xs ${
                    active
                      ? "mio-mobile-nav-active font-semibold"
                      : "font-medium text-[var(--mio-text-muted)]"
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
