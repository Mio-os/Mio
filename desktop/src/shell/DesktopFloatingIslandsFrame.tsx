import {
  AppIcons,
  ImageWithFallback,
  resolveGradientPreset,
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

const DEFAULT_CHROME: StyleKitChrome = {
  topBarHeightPx: 52,
  frameOuterRadiusPx: 18,
};

const DEFAULT_FLUID = computeWindowFluid(1200);

/**
 * iOS 液态玻璃桌面无框悬浮岛外壳（`shellVariant: "floating_islands"` · Apple HIG 无色光学水晶）：
 * - 全出血清爽画布（默认浅 `#F2F2F7` / 深真 OLED `#000000`，支持壁纸与渐变无边界全窗铺底）；
 * - 顶部采用分离式三枚无色水晶悬浮岛（左标题操作岛 + 中导航胶囊岛 + 右窗口控制岛），内容向上滚动自然穿透玻璃底层；
 * - 零紫粉渐变、零霓虹发光框、零彩雾标题。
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
  const showWindowControls = getShellCapabilities().framelessWindow;
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const visibleRoutes = getVisibleAppRoutes(serverInfo);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);
  const bg = useEffectiveBackground();
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const suspendsWallpaper = useThemeStore((s) => s.suspendsWallpaper);
  const activeGradient = resolveGradientPreset(bg.bgGradientId);
  const activeImageUrl = suspendsWallpaper ? "" : bg.activeImageUrl;

  const {
    maximized,
    schedulePrefetch,
    cancelPrefetch,
    handleMinimize,
    handleToggleMaximize,
    handleClose,
    handleHeaderMouseDown,
  } = useDesktopWindowChrome(activePage, onPrefetchPage);

  const customFillStyle = suspendsWallpaper
    ? undefined
    : bg.bgMode === "solid"
      ? { background: bg.bgSolidColor }
      : bg.bgMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  const btnPx = `${Math.max(26, fluid.buttonSize - 2)}px`;

  return (
    <div
      data-testid="desktop-floating-islands-frame"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-lg-canvas)] text-[var(--mio-text)]"
    >
      {/* Layer 1：全出血画布与壁纸底图 */}
      <div
        aria-hidden="true"
        data-bg-mode={bg.bgMode}
        style={customFillStyle}
        className={`pointer-events-none absolute inset-0 ${Z_CLASS.canvas} select-none overflow-hidden ${
          suspendsWallpaper || bg.bgMode === "default" || bg.bgMode === "image"
            ? "mio-bg-canvas"
            : ""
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

      {/* Layer 2：全出血主内容舞台（向上滚动穿透顶部悬浮水晶岛形成真实液态玻璃采样） */}
      <div className={`relative ${Z_CLASS.content} flex h-full w-full min-h-0 min-w-0 flex-1`}>
        {children}
      </div>

      {/* Layer 3：分离式无色光学水晶悬浮顶栏 */}
      <header
        onMouseDown={handleHeaderMouseDown}
        style={{ height: `${chrome.topBarHeightPx}px` }}
        className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md px-mio-base pt-mio-xs`}
      >
        {/* 左悬浮水晶岛：标题 + 快捷插槽 */}
        <div className="flex min-w-0 flex-1 items-center">
          <div className="mio-lg-island flex min-w-0 items-center gap-mio-md rounded-mio-pill px-mio-base py-mio-xs">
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
                <span aria-hidden="true" className="h-3.5 w-px shrink-0 bg-[var(--mio-lg-sep)]" />
                <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                  {leftSlot}
                </div>
              </>
            )}
          </div>
        </div>

        {/* 中悬浮水晶导航岛：纯白/炭灰实心滑块标记当前页 */}
        <nav
          aria-label="主功能导航"
          data-no-drag
          className="mio-lg-island flex shrink-0 items-center gap-mio-2xs rounded-mio-pill p-mio-xs"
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
                    ? "mio-lg-active-pill font-semibold text-[var(--mio-text)]"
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
        </nav>

        {/* 右悬浮水晶岛：快捷操作 + 窗口控制 */}
        <div className="flex min-w-0 flex-1 items-center justify-end gap-mio-sm">
          {rightSlot && (
            <div
              data-no-drag
              className="mio-lg-island flex shrink-0 items-center gap-mio-xs rounded-mio-pill px-mio-sm py-mio-2xs"
            >
              {rightSlot}
            </div>
          )}

          {(onLockSession || showWindowControls) && (
            <div
              data-no-drag
              className="mio-lg-island flex shrink-0 items-center gap-mio-xs rounded-mio-pill p-mio-xs"
            >
              {onLockSession && (
                <button
                  type="button"
                  onClick={onLockSession}
                  aria-label="锁屏"
                  title="立即锁屏 / 退出登录"
                  style={{ width: btnPx, height: btnPx }}
                  className="mio-tactile mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full"
                >
                  <AppIcons.Lock className="h-3.5 w-3.5" />
                </button>
              )}
              {showWindowControls && (
                <>
                  <button
                    type="button"
                    onClick={() => void handleMinimize()}
                    aria-label="最小化"
                    title="最小化"
                    style={{ width: btnPx, height: btnPx }}
                    className="mio-tactile mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full"
                  >
                    <AppIcons.Minus className="h-4 w-4" />
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleToggleMaximize()}
                    aria-label={maximized ? "还原窗口" : "最大化窗口"}
                    title={maximized ? "还原" : "最大化 / 全屏"}
                    style={{ width: btnPx, height: btnPx }}
                    className="mio-tactile mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full"
                  >
                    {maximized ? (
                      <AppIcons.WindowRestore className="h-3.5 w-3.5" />
                    ) : (
                      <AppIcons.WindowMaximize className="h-3.5 w-3.5" />
                    )}
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleClose()}
                    aria-label="关闭窗口"
                    title="关闭"
                    style={{ width: btnPx, height: btnPx }}
                    className="mio-tactile mio-win-close inline-flex cursor-pointer items-center justify-center rounded-full"
                  >
                    <AppIcons.Close className="h-4 w-4" />
                  </button>
                </>
              )}
            </div>
          )}
        </div>
      </header>
    </div>
  );
}
