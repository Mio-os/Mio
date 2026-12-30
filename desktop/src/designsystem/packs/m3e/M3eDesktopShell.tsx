import type { CSSProperties } from "react";
import { NativeButton } from "../../components/buttonBase";
import { ImageWithFallback } from "../../components/ImageWithFallback";
import { Surface } from "../../components/Surface";
import { WindowControlsCluster } from "../../core/defaults/WindowControlsCluster";
import { resolveGradientPreset } from "../../core/gradients";
import { Z_CLASS } from "../../core/layers";
import type { ShellFrameModel } from "../../core/shellContracts";

/**
 * Material 3 Expressive（`mio_m3e`）桌面专属壳体（纯 Props，零 store / Tauri / context 依赖）：
 * - 顶栏中枢呈 `HorizontalFloatingToolbar` 浮动胶囊导航轨，选中项切换 `primary` 高亮胶囊；
 * - 主舞台包裹于柔和圆角 tonal 卡片画布（`Surface slot="card"`）之内，完整透传全部导航与窗口控制插槽。
 */
export function M3eDesktopShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  onSchedulePrefetchNav,
  onCancelPrefetchNav,
  chromeMeta,
  fluid,
  background,
  windowControls,
  WindowControlsComponent,
  leftSubtitle,
  showLeftSubtitle,
  leftSlot,
  rightSlot,
  topBarSlot,
  sidebarSlot,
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

  const mainStageVars = {
    "--mio-top-bar-inset": "0px",
  } as CSSProperties;

  const WindowControls = WindowControlsComponent ?? WindowControlsCluster;
  const winControlsNode = (
    <WindowControls
      side={windowControls.windowControlsSide}
      showWindowControls={windowControls.showWindowControls}
      maximized={windowControls.maximized}
      btnSizePx={`${fluid.buttonSize}px`}
      gapPx={fluid.navGap}
      buttonStyle="surface-pill"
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
      data-testid="desktop-m3e-frame"
      data-shell-frame="m3e"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]"
    >
      {backgroundSlot ?? (
        <div
          aria-hidden="true"
          data-wallpaper-suspended={background.suspendsWallpaper ? "true" : undefined}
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
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{ minHeight: `${chromeMeta.topBarHeightPx}px` }}
          className={`relative ${Z_CLASS.header} flex shrink-0 select-none items-center justify-between gap-mio-md px-mio-base py-mio-sm`}
        >
          <div className="flex min-w-0 items-center gap-mio-sm">
            {windowControls.windowControlsSide === "left" && winControlsNode}
            {leftSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {leftSlot}
              </div>
            )}
            <div className="min-w-0">
              <div className="truncate text-mio-lg font-bold tracking-tight text-[var(--mio-text)]">
                {title}
              </div>
              {showLeftSubtitle && leftSubtitle && (
                <div className="truncate text-mio-xs leading-tight text-[var(--mio-text-muted)]">
                  {leftSubtitle}
                </div>
              )}
            </div>
          </div>

          <Surface
            as="nav"
            aria-label="主功能导航"
            slot="float"
            radius="pill"
            data-no-drag
            className="flex min-w-0 items-center gap-mio-2xs p-mio-xs"
          >
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              return (
                <NativeButton
                  key={item.id}
                  aria-label={item.navLabel}
                  aria-current={active ? "page" : undefined}
                  title={item.tooltip ?? item.title}
                  onMouseEnter={() => {
                    onPrefetchNav?.(item.id);
                    onSchedulePrefetchNav?.(item.id);
                  }}
                  onMouseLeave={onCancelPrefetchNav}
                  onFocus={() => onPrefetchNav?.(item.id)}
                  onContextMenu={item.onContextMenu}
                  onClick={() => onSelectNav(item.id)}
                  className={`mio-tactile relative inline-flex h-[var(--mio-control-h-sm)] shrink-0 cursor-pointer items-center justify-center gap-mio-sm rounded-mio-pill px-mio-base text-mio-sm transition-[background-color,color,border-radius,transform] duration-mio-fast active:rounded-mio-sm ${
                    active
                      ? "bg-[var(--mio-accent)] font-semibold text-[var(--mio-accent-fg)]"
                      : "bg-transparent font-medium text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                  }`}
                >
                  <Icon className="h-mio-icon-sm w-mio-icon-sm shrink-0" />
                  <span className="truncate">{item.navLabel}</span>
                  {item.showStatusDot && (
                    <span
                      aria-label={item.statusDotLabel ?? "运行中"}
                      className={`pointer-events-none h-1.5 w-1.5 shrink-0 rounded-mio-pill ${
                        active ? "bg-current" : "bg-[var(--mio-success)]"
                      }`}
                    />
                  )}
                </NativeButton>
              );
            })}
          </Surface>

          <div data-no-drag className="flex shrink-0 items-center gap-mio-sm">
            {rightSlot && <div className="flex shrink-0 items-center gap-mio-xs">{rightSlot}</div>}
            {windowControls.windowControlsSide === "right" && winControlsNode}
          </div>
        </header>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      <div
        className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 gap-mio-md overflow-hidden px-mio-base pb-mio-base`}
      >
        {sidebarSlot}
        <div
          data-testid="m3e-main-stage"
          className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden rounded-mio-xl border-mio-hairline border-[var(--mio-border)] bg-[var(--mio-bg)]"
        >
          <main style={mainStageVars} className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
            {stageContent}
          </main>
        </div>
      </div>
    </div>
  );
}
