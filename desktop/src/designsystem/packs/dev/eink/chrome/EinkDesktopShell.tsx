import type { CSSProperties } from "react";
import { NativeButton } from "../../../../components/buttonBase";
import { Z_CLASS } from "../../../../core/layers";
import type { ShellFrameModel } from "../../../../core/shellContracts";
import { EINK_INVERTED_BOX_STYLE } from "../einkStyles";
import { EinkWindowControls } from "./EinkWindowControls";

/**
 * 电子墨水屏（`dev_eink`）桌面专属外壳：
 * 纸面纯灰阶底布、1px 发丝墨线顶栏、0 阴影、0 模糊、0 `data-tauri-drag-region`。
 */
export function EinkDesktopShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  onSchedulePrefetchNav,
  onCancelPrefetchNav,
  chromeMeta,
  fluid,
  windowControls,
  WindowControlsComponent,
  leftSubtitle,
  showLeftSubtitle,
  leftSlot,
  rightSlot,
  topBarSlot,
  sidebarSlot,
  bannerSlot,
  contentSlot,
  children,
}: ShellFrameModel) {
  const WindowControls = WindowControlsComponent ?? EinkWindowControls;
  const winControlsNode = (
    <WindowControls
      side={windowControls.windowControlsSide}
      showWindowControls={windowControls.showWindowControls}
      maximized={windowControls.maximized}
      btnSizePx={`${fluid.buttonSize}px`}
      gapPx={4}
      buttonStyle="control-socket"
      icons={windowControls.icons}
      onLockSession={windowControls.onLockSession}
      onMinimize={windowControls.onMinimize}
      onToggleMaximize={windowControls.onToggleMaximize}
      onClose={windowControls.onClose}
    />
  );

  const mainStageVars = {
    "--mio-top-bar-inset": "0px",
  } as CSSProperties;

  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="dev-eink-desktop-shell"
      style={{ backgroundColor: "var(--mio-pack-eink-paper)" }}
      className="relative flex h-full w-full flex-col overflow-hidden text-[var(--mio-text)]"
    >
      {topBarSlot ?? (
        <header
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{
            height: `${chromeMeta.topBarHeightPx}px`,
            borderBottomWidth: "1px",
            borderBottomStyle: "solid",
            borderBottomColor: "var(--mio-pack-eink-border)",
            backgroundColor: "var(--mio-pack-eink-surface)",
          }}
          className={`relative ${Z_CLASS.header} flex w-full shrink-0 select-none items-center justify-between gap-mio-md px-mio-base`}
        >
          <div className="flex min-w-0 flex-1 items-center gap-mio-sm">
            {windowControls.windowControlsSide === "left" && winControlsNode}
            {leftSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {leftSlot}
              </div>
            )}
            <div className="min-w-0">
              <div className="truncate text-mio-md font-semibold tracking-wide text-[var(--mio-text)]">
                {title}
              </div>
              {showLeftSubtitle && leftSubtitle && (
                <div className="truncate text-mio-xs text-[var(--mio-text-muted)]">
                  {leftSubtitle}
                </div>
              )}
            </div>
          </div>

          <nav aria-label="电子墨水屏主导航" data-no-drag className="flex shrink-0 items-center gap-mio-xs">
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              return (
                <NativeButton
                  key={item.id}
                  aria-current={active ? "page" : undefined}
                  aria-label={item.navLabel}
                  title={item.tooltip ?? item.title}
                  onMouseEnter={() => {
                    onPrefetchNav?.(item.id);
                    onSchedulePrefetchNav?.(item.id);
                  }}
                  onMouseLeave={onCancelPrefetchNav}
                  onFocus={() => onPrefetchNav?.(item.id)}
                  onContextMenu={item.onContextMenu}
                  onClick={() => onSelectNav(item.id)}
                  style={
                    active
                      ? EINK_INVERTED_BOX_STYLE
                      : {
                          borderWidth: "1px",
                          borderStyle: "solid",
                          borderColor: "transparent",
                          transition: "none",
                        }
                  }
                  className={`inline-flex h-[var(--mio-control-h-sm)] shrink-0 cursor-pointer items-center justify-center gap-1.5 rounded-mio-xs px-3 text-mio-sm ${
                    active ? "font-semibold" : "font-normal text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                  }`}
                >
                  <Icon className="h-3.5 w-3.5 shrink-0" />
                  <span>{item.navLabel}</span>
                  {item.showStatusDot && (
                    <span
                      aria-hidden="true"
                      className="inline-block h-1.5 w-1.5 shrink-0 rounded-mio-pill bg-current"
                    />
                  )}
                </NativeButton>
              );
            })}
          </nav>

          <div className="flex min-w-0 flex-1 items-center justify-end gap-mio-sm">
            {rightSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {rightSlot}
              </div>
            )}
            {windowControls.windowControlsSide === "right" && winControlsNode}
          </div>
        </header>
      )}

      {bannerSlot && <div className={`relative ${Z_CLASS.header} shrink-0`}>{bannerSlot}</div>}

      <div className={`relative ${Z_CLASS.content} flex min-h-0 min-w-0 flex-1 overflow-hidden`}>
        {sidebarSlot}
        <main style={mainStageVars} className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
          {stageContent}
        </main>
      </div>
    </div>
  );
}
