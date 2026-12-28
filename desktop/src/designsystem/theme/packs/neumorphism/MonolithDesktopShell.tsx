import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../gradients";
import { Z_CLASS } from "../../layers";
import type { ShellFrameModel } from "../../shellContracts";
import { WindowControlsCluster } from "../shared/WindowControlsCluster";

/**
 * 纯新拟态（`mio_neumorphism`）专属纯 Props 平顶一体母板桌面外壳（归属 `packs/neumorphism/`，零 store / Tauri 依赖）：
 * - 全部表面与按钮消费 `<Surface slot="inset" | "pill">` 及标准化 `--mio-*` 引脚，零 `.mio-neu-*` 硬编码类；
 * - 窗口控制三键位置由 `windowControls.windowControlsSide` 声明式驱动，零 `data-tauri-drag-region`。
 */
export function MonolithDesktopShell({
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

  const btnPx = `${fluid.buttonSize}px`;
  const winGap = Math.round(6 + fluid.fluidT * 2);
  const WindowControls = WindowControlsComponent ?? WindowControlsCluster;
  const windowControlsNode = (
    <WindowControls
      side={windowControls.windowControlsSide}
      showWindowControls={windowControls.showWindowControls}
      maximized={windowControls.maximized}
      btnSizePx={btnPx}
      gapPx={winGap}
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
      data-testid="desktop-monolith-frame"
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden text-[var(--mio-text)]"
    >
      {/* Layer 1：画布背景层 */}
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

      {/* 主内容舞台：从 y=0 铺满全窗，业务页通过 --mio-top-bar-inset 自动留出顶栏高度 */}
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

      {/* 平顶一体硬件顶栏：消费语义顶栏分隔引脚 + 居中内凹导航槽 */}
      {topBarSlot ?? (
        <header
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{
            height: `${chromeMeta.topBarHeightPx}px`,
            borderBottom: "var(--mio-shell-header-border)",
            borderImage: "var(--mio-shell-header-border-image)",
          }}
          className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md bg-[var(--mio-bg)] px-mio-lg`}
        >
          {/* 左侧：macOS 窗口控制簇（可选）+ 标题与页面快捷插槽 */}
          <div className="flex min-w-0 flex-1 items-center gap-mio-compact">
            {windowControls.windowControlsSide === "left" && windowControlsNode}
            <div className="flex min-w-0 items-center gap-mio-md">
              <span
                aria-hidden="true"
                className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
              />
              <span className="truncate text-mio-lg font-semibold tracking-tight text-[var(--mio-text)]">
                {title}
              </span>
              {fluid.labelT > 0.85 && leftSubtitle && !leftSlot && showLeftSubtitle && (
                <span className="hidden max-w-[140px] truncate text-mio-sm text-[var(--mio-text-muted)] 2xl:inline">
                  {leftSubtitle}
                </span>
              )}
            </div>
            {leftSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {leftSlot}
              </div>
            )}
          </div>

          {/* 居中内凹导航槽：认领 inset 表面槽，选中项走次级控件外凸/按压内凹引脚 */}
          <Surface
            as="nav"
            slot="inset"
            radius="pill"
            aria-label="主功能导航"
            data-no-drag
            className="flex shrink-0 items-center gap-mio-xs p-mio-xs"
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
                    height: `${Math.max(28, fluid.navHeight - 4)}px`,
                    paddingLeft: `${padX}px`,
                    paddingRight: `${padX}px`,
                  }}
                  className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill text-mio-base transition-colors ${
                    active
                      ? "mio-btn-secondary font-medium text-[var(--mio-accent)]"
                      : "border-mio-hairline border-transparent text-[var(--mio-text-muted)]"
                  }`}
                >
                  {active && fluid.labelT > 0.45 && (
                    <span
                      aria-hidden="true"
                      className="mr-mio-sm inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-mio-pill bg-[var(--mio-accent)]"
                    />
                  )}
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
                      className="pointer-events-none absolute right-1.5 top-1.5 h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-success)]"
                    />
                  )}
                </button>
              );
            })}
          </Surface>

          {/* 右侧操作插槽 + Windows/Linux 窗口控制三键 */}
          <div className="flex min-w-0 flex-1 items-center justify-end gap-mio-md">
            {rightSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {rightSlot}
              </div>
            )}
            {windowControls.windowControlsSide === "right" && windowControlsNode}
          </div>
        </header>
      )}
    </div>
  );
}
