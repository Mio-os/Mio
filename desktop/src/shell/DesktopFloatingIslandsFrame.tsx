import {
  AppIcons,
  ImageWithFallback,
  resolveGradientPreset,
  Surface,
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
  topBarHeightPx: 52,
  frameOuterRadiusPx: 18,
};

const DEFAULT_FLUID = computeWindowFluid(1200);

/**
 * 分离式悬浮岛桌面外壳（`shellVariant: "floating_islands"`）：
 * - 三枚顶栏悬浮岛统一认领 `<Surface slot="pill">`，模糊半径、不透明度与描边实时联动 `SurfacePackRecipe`（零 `.mio-lg-*` 硬编码）；
 * - 画布背景消费语义 `--mio-bg`，支持 `suspendsWallpaper` 与 `shellCapabilities.windowControlsSide`。
 */
export function DesktopFloatingIslandsFrame({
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

  const btnPx = `${Math.max(26, fluid.buttonSize - 2)}px`;
  const hasWindowIsland = Boolean(onLockSession || showWindowControls);
  const windowIsland = hasWindowIsland ? (
    <Surface
      slot="pill"
      radius="pill"
      data-no-drag
      className="flex shrink-0 items-center p-mio-xs"
    >
      <WindowControlsCluster
        side={windowControlsSide}
        showWindowControls={showWindowControls}
        maximized={maximized}
        btnSizePx={btnPx}
        buttonStyle="bare"
        onLockSession={onLockSession}
        onMinimize={() => void handleMinimize()}
        onToggleMaximize={() => void handleToggleMaximize()}
        onClose={() => void handleClose()}
      />
    </Surface>
  ) : null;

  return (
    <div
      data-testid="desktop-floating-islands-frame"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]"
    >
      {/* Layer 1：全出血画布与壁纸底图 */}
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

      {/* Layer 2：全出血主内容舞台 */}
      <div className={`relative ${Z_CLASS.content} flex h-full w-full min-h-0 min-w-0 flex-1`}>
        {children}
      </div>

      {/* Layer 3：分离式悬浮胶囊顶栏（完全由 Surface slot="pill" 光学参数驱动） */}
      <header
        onMouseDown={handleHeaderMouseDown}
        style={{ height: `${chrome.topBarHeightPx}px` }}
        className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md px-mio-base pt-mio-xs`}
      >
        {/* 左悬浮岛：macOS 窗口控制岛（可选）+ 标题与快捷插槽 */}
        <div className="flex min-w-0 flex-1 items-center gap-mio-sm">
          {windowControlsSide === "left" && windowIsland}
          <Surface
            slot="pill"
            radius="pill"
            className="flex min-w-0 items-center gap-mio-md px-mio-base py-mio-xs"
          >
            <span className="truncate text-mio-md font-semibold tracking-tight text-[var(--mio-text)]">
              {getAppPageTitle(activePage)}
            </span>
            {fluid.labelT > 0.85 && leftSubtitle && !leftSlot && activePage === "chat" && (
              <span className="hidden max-w-[128px] truncate text-mio-xs text-[var(--mio-text-muted)] 2xl:inline">
                {leftSubtitle}
              </span>
            )}
            {leftSlot && (
              <>
                <span aria-hidden="true" className="h-3.5 w-px shrink-0 bg-[var(--mio-hairline)]" />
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
                  {label}
                </span>
                {id === "pets" && petRunning && (
                  <span
                    aria-label="伙伴运行中"
                    className="pointer-events-none absolute right-1.5 top-1 h-1.5 w-1.5 rounded-full bg-[var(--mio-success)]"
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
          {windowControlsSide === "right" && windowIsland}
        </div>
      </header>
    </div>
  );
}
