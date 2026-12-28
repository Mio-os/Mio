import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../gradients";
import { Z_CLASS } from "../../layers";
import type { ShellFrameModel } from "../../shellContracts";
import { WindowControlsCluster } from "../shared/WindowControlsCluster";

/**
 * 液态玻璃（`mio_liquid_glass`）专属纯 Props 分离式悬浮岛桌面外壳（归属 `packs/liquid_glass/`，零 store / Tauri 依赖）：
 * - 三枚顶栏悬浮岛统一认领 `<Surface slot="pill">`，模糊半径、不透明度与描边由风格包光学编译驱动（零 `.mio-lg-*` 硬编码）；
 * - 支持内容穿透至顶栏悬浮岛下方（`bleedsLiveContent: true`），零 `data-tauri-drag-region`。
 */
export function FloatingIslandsDesktopShell({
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

  const btnPx = `${Math.max(26, fluid.buttonSize - 2)}px`;
  const hasWindowIsland = Boolean(
    windowControls.onLockSession || windowControls.showWindowControls,
  );
  const WindowControls = WindowControlsComponent ?? WindowControlsCluster;
  const windowIsland = hasWindowIsland ? (
    <Surface
      slot="pill"
      radius="pill"
      data-no-drag
      className="flex shrink-0 items-center p-mio-xs"
    >
      <WindowControls
        side={windowControls.windowControlsSide}
        showWindowControls={windowControls.showWindowControls}
        maximized={windowControls.maximized}
        btnSizePx={btnPx}
        buttonStyle="bare"
        icons={windowControls.icons}
        onLockSession={windowControls.onLockSession}
        onMinimize={windowControls.onMinimize}
        onToggleMaximize={windowControls.onToggleMaximize}
        onClose={windowControls.onClose}
      />
    </Surface>
  ) : null;

  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="desktop-floating-islands-frame"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]"
    >
      {/* Layer 1：全出血画布与壁纸底图 */}
      {backgroundSlot ?? (
        <div
          aria-hidden="true"
          data-bg-mode={background.bgMode}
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

      {/* Layer 2：全出血主内容舞台 */}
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

      {/* Layer 3：分离式悬浮胶囊顶栏 */}
      {topBarSlot ?? (
        <header
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{ height: `${chromeMeta.topBarHeightPx}px` }}
          className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md px-mio-base pt-mio-xs`}
        >
          {/* 左悬浮岛：macOS 窗口控制岛（可选）+ 标题与快捷插槽 */}
          <div className="flex min-w-0 flex-1 items-center gap-mio-sm">
            {windowControls.windowControlsSide === "left" && windowIsland}
            <Surface
              slot="pill"
              radius="pill"
              className="flex min-w-0 items-center gap-mio-md px-mio-base py-mio-xs"
            >
              <span className="truncate text-mio-md font-semibold tracking-tight text-[var(--mio-text)]">
                {title}
              </span>
              {fluid.labelT > 0.85 && leftSubtitle && !leftSlot && showLeftSubtitle && (
                <span className="hidden max-w-[128px] truncate text-mio-xs text-[var(--mio-text-muted)] 2xl:inline">
                  {leftSubtitle}
                </span>
              )}
              {leftSlot && (
                <>
                  <span
                    aria-hidden="true"
                    className="h-3.5 w-px shrink-0 bg-[var(--mio-hairline)]"
                  />
                  <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                    {leftSlot}
                  </div>
                </>
              )}
            </Surface>
          </div>

          {/* 中悬浮导航岛 */}
          <Surface
            as="nav"
            slot="pill"
            radius="pill"
            aria-label="主功能导航"
            data-no-drag
            className="flex shrink-0 items-center gap-mio-2xs p-mio-xs"
          >
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              const padX = Math.round(8 + 6 * fluid.labelT);
              const textMaxW = item.labelWidthPx * fluid.labelT;
              const textMargin = 6 * fluid.labelT;

              return (
                <button
                  key={item.id}
                  type="button"
                  aria-current={active ? "page" : undefined}
                  aria-label={item.navLabel}
                  title={item.tooltip ?? item.navLabel}
                  onClick={() => onSelectNav(item.id)}
                  onMouseEnter={() => onSchedulePrefetchNav?.(item.id)}
                  onMouseLeave={() => onCancelPrefetchNav?.()}
                  onFocus={() => onPrefetchNav?.(item.id)}
                  onContextMenu={item.onContextMenu}
                  style={{
                    height: `${Math.max(26, fluid.navHeight - 6)}px`,
                    paddingLeft: `${padX}px`,
                    paddingRight: `${padX}px`,
                  }}
                  className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill text-mio-base transition-colors ${
                    active
                      ? "bg-[var(--mio-nav-active-bg)] font-semibold text-[var(--mio-text)] shadow-[var(--mio-shadow-control)]"
                      : "font-medium text-[var(--mio-text-muted)]"
                  }`}
                >
                  <Icon
                    style={{ width: `${fluid.iconSize}px`, height: `${fluid.iconSize}px` }}
                    className="shrink-0"
                  />
                  <span
                    style={{
                      maxWidth: `${textMaxW}px`,
                      marginLeft: `${textMargin}px`,
                      opacity: fluid.labelOpacity,
                    }}
                    className="overflow-hidden whitespace-nowrap"
                  >
                    {item.navLabel}
                  </span>
                  {item.showStatusDot && (
                    <span
                      aria-label={item.statusDotLabel ?? "运行中"}
                      className="pointer-events-none absolute right-1.5 top-1 h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-success)]"
                    />
                  )}
                </button>
              );
            })}
          </Surface>

          {/* 右悬浮岛：快捷操作 + Windows/Linux 窗口控制岛 */}
          <div className="flex min-w-0 flex-1 items-center justify-end gap-mio-sm">
            {rightSlot && (
              <Surface
                slot="pill"
                radius="pill"
                data-no-drag
                className="flex shrink-0 items-center gap-mio-xs px-mio-sm py-mio-2xs"
              >
                {rightSlot}
              </Surface>
            )}
            {windowControls.windowControlsSide === "right" && windowIsland}
          </div>
        </header>
      )}
    </div>
  );
}
