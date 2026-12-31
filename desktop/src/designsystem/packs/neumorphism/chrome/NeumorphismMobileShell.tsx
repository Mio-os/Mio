import type { CSSProperties } from "react";
import { NativeButton } from "../../../components/buttonBase";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../../core/gradients";
import { Z_CLASS } from "../../../core/layers";
import type { ShellFrameModel } from "../../../core/shellContracts";
import { NeumorphismIconButton } from "../controls/NeumorphismActionControls";
import { NEUMORPHISM_ICON_PACK } from "../icons";

/**
 * 纯新拟态（`mio_neumorphism`）移动端原生母板外壳（纯 Props，100% 独立原生实现）：
 * - 顶部采用 2px 物理蚀刻底缝母板顶栏，底部采用凹槽压模导轨 + 外凸选中胶囊与 5px 物理指示灯；
 * - 严格保留 `hideBottomNav` 软键盘避让与主舞台 `--mio-top-bar-inset: 0px`。
 */
export function NeumorphismMobileShell({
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

  const LockIcon = windowControls.icons.lock ?? NEUMORPHISM_ICON_PACK.Lock;
  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="mobile-monolith-frame"
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden text-[var(--mio-text)]"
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
            borderBottom: "var(--mio-shell-header-border)",
            borderImage: "var(--mio-shell-header-border-image)",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-mio-md bg-[var(--mio-bg)] pb-mio-md`}
        >
          <div className="flex min-w-0 items-center gap-mio-md">
            {leftSlot && <div className="flex shrink-0 items-center gap-mio-xs">{leftSlot}</div>}
            <div className="min-w-0">
              <div className="flex items-center gap-mio-sm">
                <span
                  aria-hidden="true"
                  className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
                />
                <span className="truncate text-mio-lg font-semibold leading-tight tracking-tight text-[var(--mio-text)]">
                  {title}
                </span>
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
              <NeumorphismIconButton
                surfaceSlot="pill"
                shape="circle"
                size="md"
                label="锁屏"
                title="立即锁屏 / 退出登录"
                onClick={windowControls.onLockSession}
                className="h-8 w-8"
              >
                <LockIcon className="h-mio-icon-xs w-mio-icon-xs" />
              </NeumorphismIconButton>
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
                  className={`mio-tactile relative flex min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-mio-2xs rounded-mio-pill px-mio-xs py-mio-sm text-mio-2xs transition-[color,box-shadow] duration-mio-fast ${
                    active
                      ? "mio-mobile-nav-active font-semibold"
                      : "bg-transparent font-medium text-[var(--mio-text-muted)]"
                  }`}
                >
                  <Icon className="h-mio-icon-md w-mio-icon-md shrink-0" />
                  <span className="flex items-center gap-mio-2xs truncate leading-none">
                    {active && (
                      <span
                        aria-hidden="true"
                        className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
                      />
                    )}
                    <span className="truncate">{item.navLabel}</span>
                  </span>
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
