import type { CSSProperties } from "react";
import { AppIcons, ImageWithFallback, resolveGradientPreset, Surface, Z_CLASS } from "@/designsystem";
import { getAppPageTitle, getVisibleAppRoutes } from "@/shell/routeRegistry";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import { useEffectiveBackground } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import type { ShellFrameProps } from "./DesktopFolderFrame";

/**
 * 移动端 Web 适配外壳（视口宽度 < 768px 自动启用，复用同一套主题背景与全部业务页面）：
 * - 全屏主题背景铺底（无桌面双凸耳/窗口三键）；
 * - 顶部精简导航栏（含安全区留白、标题、会话抽屉/快捷操作与锁屏按钮）；
 * - 主舞台置零 `--mio-top-bar-inset`，无缝承接 5 大主页面与 `100dvh` 键盘收缩；
 * - 底部悬浮毛玻璃胶囊导航栏（对齐安卓悬浮底栏体验与 iOS 底部手势安全区）。
 */
export function MobileShellFrame({
  activePage,
  onSelectPage,
  onPrefetchPage,
  leftSubtitle,
  leftSlot,
  rightSlot,
  onLockSession,
  children,
}: ShellFrameProps) {
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const visibleRoutes = getVisibleAppRoutes(serverInfo);
  const petRunning = usePetStore((s) => s.running);
  const bg = useEffectiveBackground();
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const activeGradient = resolveGradientPreset(bg.bgGradientId);
  const activeImageUrl = bg.activeImageUrl;
  const pageTitle = getAppPageTitle(activePage);

  const customFillStyle =
    bg.bgMode === "solid"
      ? { background: bg.bgSolidColor }
      : bg.bgMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  const mobileStageVars = {
    "--mio-top-bar-inset": "0px",
  } as CSSProperties;

  return (
    <div
      data-testid="mobile-shell-frame"
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]"
    >
      {/* 全屏主题背景层 */}
      <div
        aria-hidden="true"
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

      {/* 顶部紧凑移动顶栏（含顶部刘海安全区） */}
      <header
        style={{ paddingTop: "max(var(--mio-space-sm), env(safe-area-inset-top))" }}
        className={`relative ${Z_CLASS.header} flex shrink-0 items-center justify-between gap-2 border-b border-[var(--mio-hairline)]/65 bg-[var(--mio-surface)]/72 px-3 pb-2`}
      >
        <div className="flex min-w-0 items-center gap-2">
          {leftSlot && <div className="flex shrink-0 items-center gap-1">{leftSlot}</div>}
          <div className="min-w-0">
            <div className="truncate text-mio-md font-semibold leading-tight text-[var(--mio-text)]">
              {pageTitle}
            </div>
            {leftSubtitle && activePage === "chat" && (
              <div className="truncate text-mio-xs leading-tight text-[var(--mio-text-muted)]">
                {leftSubtitle}
              </div>
            )}
          </div>
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          {rightSlot && <div className="flex shrink-0 items-center gap-1">{rightSlot}</div>}
          {onLockSession && (
            <Surface
              as="button"
              type="button"
              slot="pill"
              radius="pill"
              onClick={onLockSession}
              aria-label="锁屏"
              title="立即锁屏 / 退出登录"
              className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center text-[var(--mio-text-muted)]"
            >
              <AppIcons.Lock className="h-3.5 w-3.5" />
            </Surface>
          )}
        </div>
      </header>

      {/* 移动端主内容舞台（--mio-top-bar-inset 归零，杜绝桌面顶栏 54px 空白） */}
      <main
        style={mobileStageVars}
        className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}
      >
        {children}
      </main>

      {/* 底部悬浮毛玻璃胶囊导航栏（对齐安卓悬浮胶囊底栏 + iPhone 底部安全区） */}
      <div
        style={{ paddingBottom: "max(var(--mio-space-compact), env(safe-area-inset-bottom))" }}
        className={`relative ${Z_CLASS.header} flex shrink-0 justify-center px-3 pt-1.5`}
      >
        <Surface
          as="nav"
          aria-label="移动端主导航"
          slot="float"
          radius="pill"
          className="flex w-full max-w-[var(--mio-dialog-w-md)] items-center justify-around gap-1 px-1.5 py-1.5"
        >
          {visibleRoutes.map(({ id, navLabel, icon }) => {
            const Icon = AppIcons[icon];
            const active = activePage === id;
            return (
              <button
                key={id}
                type="button"
                aria-current={active ? "page" : undefined}
                onMouseEnter={() => onPrefetchPage?.(id)}
                onClick={() => onSelectPage(id)}
                className={`mio-tactile relative flex min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-0.5 rounded-full px-1 py-1.5 text-mio-2xs ${
                  active
                    ? "bg-[var(--mio-accent)] font-semibold text-[var(--mio-accent-fg)] shadow-sm"
                    : "font-medium text-[var(--mio-text-muted)]"
                }`}
              >
                <Icon className="h-mio-icon-md w-mio-icon-md shrink-0" />
                <span className="truncate leading-none">{navLabel}</span>
                {id === "pets" && petRunning && (
                  <span
                    aria-label="伙伴运行中"
                    className="pointer-events-none absolute right-2.5 top-1 h-1.5 w-1.5 rounded-full bg-[var(--mio-success)]"
                  />
                )}
              </button>
            );
          })}
        </Surface>
      </div>
    </div>
  );
}
