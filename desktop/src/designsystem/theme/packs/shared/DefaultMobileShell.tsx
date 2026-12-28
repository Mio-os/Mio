import type { CSSProperties } from "react";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { Surface } from "../../../components/Surface";
import { resolveGradientPreset } from "../../gradients";
import { Z_CLASS } from "../../layers";
import type { ShellFrameModel } from "../../shellContracts";

/**
 * 默认移动端纯 Props 视觉外壳（归属 `designsystem/theme/packs/shared/`，零 store / Tauri / context 依赖）：
 * - 全屏主题背景铺底（无桌面双凸耳/窗口三键），响应 `background.suspendsWallpaper`；
 * - 顶部精简导航栏（含安全区留白、标题、会话抽屉/快捷操作与锁屏按钮）；
 * - 主舞台显式置零 `--mio-top-bar-inset: 0px`，无缝承接 5 大主页面与 `100dvh` 键盘收缩；
 * - 底部悬浮毛玻璃胶囊导航栏由 Headless 控制器通过 `hideBottomNav` 驱动软键盘避让。
 */
export function DefaultMobileShell({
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

  const LockIcon = windowControls.icons.lock;
  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="mobile-shell-frame"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]"
    >
      {/* 全屏主题背景层（母板风格自动暂挂自定义壁纸展示，不清空已保存壁纸配置） */}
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

      {/* 顶部紧凑移动顶栏（含顶部刘海与横屏左右安全区 + 全局 panel 光学表面槽） */}
      {topBarSlot ?? (
        <Surface
          as="header"
          slot="panel"
          radius="none"
          style={{
            paddingTop: "max(var(--mio-space-sm), env(safe-area-inset-top))",
            paddingLeft: "var(--mio-safe-left)",
            paddingRight: "var(--mio-safe-right)",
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
              <Surface
                as="button"
                type="button"
                slot="pill"
                radius="pill"
                onClick={windowControls.onLockSession}
                aria-label="锁屏"
                title="立即锁屏 / 退出登录"
                className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
              >
                <LockIcon className="h-3.5 w-3.5" />
              </Surface>
            )}
          </div>
        </Surface>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      {/* 移动端主内容舞台（--mio-top-bar-inset 归零，杜绝桌面顶栏 54px 空白） */}
      <main
        style={mobileStageVars}
        className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}
      >
        {stageContent}
      </main>

      {/* 底部悬浮毛玻璃胶囊导航栏（聊天聚焦输入时收起让位软键盘，杜绝挤占输入区与误触切页） */}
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
            slot="float"
            radius="pill"
            className="flex w-full max-w-[var(--mio-dialog-w-md)] items-center justify-around gap-1 px-1.5 py-1.5"
          >
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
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
                </button>
              );
            })}
          </Surface>
        </div>
      )}
    </div>
  );
}
