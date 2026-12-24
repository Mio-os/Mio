import {
  AppIcons,
  FRAME_OUTER_RADIUS_PX,
  ImageWithFallback,
  resolveGradientPreset,
  Surface,
  TOP_BAR_HEIGHT_PX,
  Z_CLASS,
  type StyleKitChrome,
} from "@/designsystem";
import { getShellCapabilities } from "@/api/capabilities";
import { getAppPageTitle, getVisibleAppRoutes } from "@/shell/routeRegistry";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import { useEffectiveBackground } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import type { ShellFrameProps } from "./DesktopFolderFrame";
import { useDesktopWindowChrome } from "./useDesktopWindowChrome";
import { WindowControlsCluster } from "./WindowControlsCluster";

const DEFAULT_CHROME: StyleKitChrome = {
  topBarHeightPx: TOP_BAR_HEIGHT_PX,
  frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
};

const DEFAULT_FLUID = computeWindowFluid(1200);

/**
 * 平顶一体面板外壳（`shellVariant: "monolith_slab"`）：
 * - 全部表面与按钮消费 `<Surface slot="inset" | "pill">` 及标准化 `--mio-*` 引脚，零 `.mio-neu-*` 硬编码类；
 * - 窗口控制三键位置由 `shellCapabilities.windowControlsSide` 声明式驱动（macOS 居左、Windows/Linux 居右）。
 */
export function DesktopMonolithFrame({
  activePage,
  onSelectPage,
  onPrefetchPage,
  fluid = DEFAULT_FLUID,
  chrome = DEFAULT_CHROME,
  leftSubtitle,
  leftSlot,
  rightSlot,
  onLockSession,
  children,
}: ShellFrameProps) {
  const { framelessWindow: showWindowControls, windowControlsSide } = getShellCapabilities();
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const visibleRoutes = getVisibleAppRoutes(serverInfo);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);
  const bg = useEffectiveBackground();
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const activeGradient = resolveGradientPreset(bg.bgGradientId);
  const activeImageUrl = bg.activeImageUrl;

  const {
    maximized,
    schedulePrefetch,
    cancelPrefetch,
    handleMinimize,
    handleToggleMaximize,
    handleClose,
    handleHeaderMouseDown,
  } = useDesktopWindowChrome(activePage, onPrefetchPage);

  const customFillStyle =
    bg.bgMode === "solid"
      ? { background: bg.bgSolidColor }
      : bg.bgMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  const btnPx = `${fluid.buttonSize}px`;
  const winGap = Math.round(6 + fluid.fluidT * 2);

  const windowControls = (
    <WindowControlsCluster
      side={windowControlsSide}
      showWindowControls={showWindowControls}
      maximized={maximized}
      btnSizePx={btnPx}
      gapPx={winGap}
      buttonStyle="control-socket"
      onLockSession={onLockSession}
      onMinimize={() => void handleMinimize()}
      onToggleMaximize={() => void handleToggleMaximize()}
      onClose={() => void handleClose()}
    />
  );

  return (
    <div
      data-testid="desktop-monolith-frame"
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden text-[var(--mio-text)]"
    >
      {/* Layer 1：画布背景层（纯新拟态等 suspendsWallpaper 材质下自动收敛为纯母板色，混搭透光材质时渲染壁纸/渐变） */}
      <div
        aria-hidden="true"
        data-bg-mode={bg.bgMode}
        style={customFillStyle}
        className={`pointer-events-none absolute inset-0 ${Z_CLASS.canvas} select-none overflow-hidden ${
          bg.bgMode === "default" || bg.bgMode === "image" ? "mio-bg-canvas" : ""
        }`}
      >
        {activeImageUrl && (
          <ImageWithFallback
            src={activeImageUrl}
            alt=""
            draggable={false}
            style={{ opacity: bg.bgOpacity }}
            className="h-full w-full select-none object-cover"
            fallback={null}
          />
        )}
      </div>

      {/* 主内容舞台：从 y=0 铺满全窗，业务页通过 --mio-top-bar-inset 自动留出顶栏高度 */}
      <div className={`relative ${Z_CLASS.content} flex h-full w-full min-h-0 min-w-0 flex-1`}>
        {children}
      </div>

      {/* 平顶一体硬件顶栏：消费语义顶栏分隔引脚 + 居中内凹导航槽 */}
      <header
        onMouseDown={handleHeaderMouseDown}
        style={{
          height: `${chrome.topBarHeightPx}px`,
          borderBottom: "var(--mio-shell-header-border)",
          borderImage: "var(--mio-shell-header-border-image)",
        }}
        className={` absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md bg-[var(--mio-bg)] px-mio-lg`}
      >
        {/* 左侧：macOS 窗口控制簇（可选）+ 标题与页面快捷插槽 */}
        <div className="flex min-w-0 flex-1 items-center gap-mio-compact">
          {windowControlsSide === "left" && windowControls}
          <div className="flex min-w-0 items-center gap-mio-md">
            <span
              aria-hidden="true"
              className="inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-full bg-[var(--mio-accent)]"
            />
            <span className="truncate text-mio-lg font-semibold tracking-tight text-[var(--mio-text)]">
              {getAppPageTitle(activePage)}
            </span>
            {fluid.labelT > 0.85 && leftSubtitle && !leftSlot && activePage === "chat" && (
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
          {visibleRoutes.map((route) => {
            const { id, navLabel: label, labelWidthPx, icon, tooltip } = route;
            const Icon = AppIcons[icon];
            const active = activePage === id;
            const padX = Math.round(8 + 6 * fluid.labelT);
            const textMaxW = labelWidthPx * fluid.labelT;
            const textMargin = 6 * fluid.labelT;

            return (
              <button
                key={id}
                type="button"
                aria-current={active ? "page" : undefined}
                aria-label={label}
                title={tooltip ?? label}
                onClick={() => onSelectPage(id)}
                onMouseEnter={() => schedulePrefetch(id)}
                onMouseLeave={cancelPrefetch}
                onFocus={() => onPrefetchPage?.(id)}
                onContextMenu={
                  id === "pets"
                    ? (e) => {
                        e.preventDefault();
                        togglePetRunning();
                      }
                    : undefined
                }
                style={{
                  height: `${Math.max(28, fluid.navHeight - 4)}px`,
                  paddingLeft: `${padX}px`,
                  paddingRight: `${padX}px`,
                }}
                className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill text-mio-base transition-colors ${
                  active
                    ? "mio-btn-secondary font-medium text-[var(--mio-accent)]"
                    : "border border-transparent text-[var(--mio-text-muted)]"
                }`}
              >
                {active && fluid.labelT > 0.45 && (
                  <span
                    aria-hidden="true"
                    className="mr-mio-sm inline-block h-[var(--mio-indicator-dot-size)] w-[var(--mio-indicator-dot-size)] shrink-0 rounded-full bg-[var(--mio-accent)]"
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
                  {label}
                </span>
                {id === "pets" && petRunning && (
                  <span
                    aria-label="伙伴运行中"
                    className="pointer-events-none absolute right-1.5 top-1.5 h-1.5 w-1.5 rounded-full bg-[var(--mio-success)]"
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
          {windowControlsSide === "right" && windowControls}
        </div>
      </header>
    </div>
  );
}
