import {
  AppIcons,
  FRAME_OUTER_RADIUS_PX,
  TOP_BAR_HEIGHT_PX,
  Z_CLASS,
  type StyleKitChrome,
} from "@/designsystem";
import { getShellCapabilities } from "@/api/capabilities";
import { getAppPageTitle, getVisibleAppRoutes } from "@/shell/routeRegistry";
import { computeWindowFluid } from "@/shell/useWindowTier";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import type { ShellFrameProps } from "./DesktopFolderFrame";
import { useDesktopWindowChrome } from "./useDesktopWindowChrome";

const DEFAULT_CHROME: StyleKitChrome = {
  topBarHeightPx: TOP_BAR_HEIGHT_PX,
  frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
};

const DEFAULT_FLUID = computeWindowFluid(1200);

/**
 * 纯新拟态桌面平顶一体面板外壳（`shellVariant: "monolith_slab"` · 博朗工业克制版）：
 * - 整窗单一哑光同色母板（自动暂挂自定义壁纸展示，绝不清空或修改用户已保存壁纸配置）；
 * - 无 S 曲线凸耳裁切，顶部以 2px 物理蚀刻底缝分隔，居中内凹胶囊槽承接导航，选中项同色外凸 + 5px 指示灯；
 * - 复用 `useDesktopWindowChrome` 托管无边框拖拽阈值、双击还原与窗口控制三键。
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
  const showWindowControls = getShellCapabilities().framelessWindow;
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const visibleRoutes = getVisibleAppRoutes(serverInfo);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);

  const {
    maximized,
    schedulePrefetch,
    cancelPrefetch,
    handleMinimize,
    handleToggleMaximize,
    handleClose,
    handleHeaderMouseDown,
  } = useDesktopWindowChrome(activePage, onPrefetchPage);

  const btnPx = `${fluid.buttonSize}px`;
  const winGap = Math.round(6 + fluid.fluidT * 2);

  return (
    <div
      data-testid="desktop-monolith-frame"
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden text-[var(--mio-text)]"
    >
      {/* 主内容舞台：从 y=0 铺满全窗，业务页通过 --mio-top-bar-inset 自动留出顶栏高度 */}
      <div className={`relative ${Z_CLASS.content} flex h-full w-full min-h-0 min-w-0 flex-1`}>
        {children}
      </div>

      {/* 平顶一体硬件顶栏：2px 底部蚀刻缝 + 居中内凹导航槽 */}
      <header
        onMouseDown={handleHeaderMouseDown}
        style={{ height: `${chrome.topBarHeightPx}px` }}
        className={`mio-neu-header-bar absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md px-mio-lg`}
      >
        {/* 左侧标题与页面快捷插槽 */}
        <div className="flex min-w-0 flex-1 items-center gap-mio-compact">
          <div className="flex min-w-0 items-center gap-mio-md">
            <span aria-hidden="true" className="mio-neu-dot" />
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

        {/* 居中内凹导航槽：选中项同色外凸 + 5px 实体指示灯 */}
        <nav
          aria-label="主功能导航"
          data-no-drag
          className="mio-neu-well flex shrink-0 items-center gap-mio-xs rounded-mio-pill p-mio-xs"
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
                className={`relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill text-mio-base transition-colors ${
                  active
                    ? "mio-neu-ctrl font-medium text-[var(--mio-accent)]"
                    : "mio-tactile border border-transparent text-[var(--mio-text-muted)]"
                }`}
              >
                {active && fluid.labelT > 0.45 && (
                  <span aria-hidden="true" className="mio-neu-dot mr-mio-sm" />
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
        </nav>

        {/* 右侧操作插槽 + 同色外凸窗口控制三键 */}
        <div className="flex min-w-0 flex-1 items-center justify-end gap-mio-md">
          {rightSlot && (
            <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
              {rightSlot}
            </div>
          )}

          {(onLockSession || showWindowControls) && (
            <div
              data-no-drag
              style={{ gap: `${winGap}px` }}
              className="flex shrink-0 items-center"
            >
              {onLockSession && (
                <button
                  type="button"
                  onClick={onLockSession}
                  aria-label="锁屏"
                  title="立即锁屏 / 退出登录"
                  style={{ width: btnPx, height: btnPx }}
                  className="mio-neu-ctrl mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full"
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
                    className="mio-neu-ctrl mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full"
                  >
                    <AppIcons.Minus className="h-4 w-4" />
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleToggleMaximize()}
                    aria-label={maximized ? "还原窗口" : "最大化窗口"}
                    title={maximized ? "还原" : "最大化 / 全屏"}
                    style={{ width: btnPx, height: btnPx }}
                    className="mio-neu-ctrl mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full"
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
                    className="mio-neu-ctrl inline-flex cursor-pointer items-center justify-center rounded-full text-[var(--mio-danger)]"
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
