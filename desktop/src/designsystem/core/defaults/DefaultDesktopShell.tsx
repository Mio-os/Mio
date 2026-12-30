import type { CSSProperties } from "react";
import { DefaultButton } from "../../components/buttonBase";
import { ImageWithFallback } from "../../components/ImageWithFallback";
import { Surface } from "../../components/Surface";
import { resolveGradientPreset } from "../gradients";
import { Z_CLASS } from "../layers";
import type { ShellFrameModel } from "../shellContracts";
import { WindowControlsCluster } from "./WindowControlsCluster";

/**
 * 中立默认桌面外壳（归属 `designsystem/core/defaults/`，零具体风格依赖、零异形画框/SVG 裁剪）：
 * - 当第三方或外挂 `StylePack` 未提供自定义 `chrome.DesktopShell` 时由 `ShellFrameHost` 装配；
 * - 全量消费标准 `--mio-*` 语义槽位与 `<Surface>` / `<DefaultButton>` 原语，零魔法像素与硬编码色值。
 */
export function DefaultDesktopShell({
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
  WindowControlsComponent = WindowControlsCluster,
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

  const winControlsNode = (
    <WindowControlsComponent
      side={windowControls.windowControlsSide}
      showWindowControls={windowControls.showWindowControls}
      maximized={windowControls.maximized}
      btnSizePx={`${fluid.buttonSize}px`}
      gapPx={fluid.navGap}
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
      data-testid="default-desktop-shell"
      data-shell-frame="default"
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
        <Surface
          as="header"
          slot="panel"
          radius="none"
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{
            minHeight: `${chromeMeta.topBarHeightPx}px`,
            borderBottom: "var(--mio-shell-header-border)",
            borderImage: "var(--mio-shell-header-border-image)",
          }}
          className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-mio-md border-x-0 border-t-0 px-mio-base py-mio-xs`}
        >
          <div className="flex min-w-0 items-center gap-mio-sm">
            {windowControls.windowControlsSide === "left" && winControlsNode}
            {leftSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {leftSlot}
              </div>
            )}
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

          <nav
            aria-label="主导航"
            data-no-drag
            className="flex min-w-0 items-center gap-mio-xs"
          >
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              return (
                <DefaultButton
                  key={item.id}
                  variant={active ? "primary" : "ghost"}
                  size="sm"
                  aria-current={active ? "page" : undefined}
                  title={item.tooltip ?? item.title}
                  onMouseEnter={() => {
                    onPrefetchNav?.(item.id);
                    onSchedulePrefetchNav?.(item.id);
                  }}
                  onMouseLeave={onCancelPrefetchNav}
                  onContextMenu={item.onContextMenu}
                  onClick={() => onSelectNav(item.id)}
                  className="relative"
                >
                  <Icon className="h-mio-icon-sm w-mio-icon-sm shrink-0" />
                  <span className="truncate">{item.navLabel}</span>
                  {item.showStatusDot && (
                    <span
                      aria-label={item.statusDotLabel ?? "运行中"}
                      className="pointer-events-none h-1.5 w-1.5 shrink-0 rounded-mio-pill bg-[var(--mio-success)]"
                    />
                  )}
                </DefaultButton>
              );
            })}
          </nav>

          <div data-no-drag className="flex shrink-0 items-center gap-mio-sm">
            {rightSlot && <div className="flex shrink-0 items-center gap-mio-xs">{rightSlot}</div>}
            {windowControls.windowControlsSide === "right" && winControlsNode}
          </div>
        </Surface>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      <div className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}>
        {sidebarSlot}
        <main
          style={mainStageVars}
          className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden"
        >
          {stageContent}
        </main>
      </div>
    </div>
  );
}
