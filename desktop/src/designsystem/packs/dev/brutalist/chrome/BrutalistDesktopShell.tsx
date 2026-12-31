import { Z_CLASS } from "../../../../core/layers";
import type { ShellFrameModel } from "../../../../core/shellContracts";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BrutalistButton } from "../controls/BrutalistActionControls";
import { BrutalistWindowControls } from "./BrutalistWindowControls";

/** 粗野主义桌面外壳：0px 硬框顶栏与工业风导航标签，零 `data-tauri-drag-region`。 */
export function BrutalistDesktopShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  chromeMeta,
  fluid,
  windowControls,
  WindowControlsComponent,
  leftSlot,
  rightSlot,
  topBarSlot,
  bannerSlot,
  contentSlot,
  children,
}: ShellFrameModel) {
  const WindowControls = WindowControlsComponent ?? BrutalistWindowControls;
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

  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="dev-brutalist-desktop-shell"
      className="mio-bg-canvas relative flex h-full w-full flex-col overflow-hidden rounded-none text-[var(--mio-text)]"
    >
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

      {topBarSlot ?? (
        <header
          onMouseDown={windowControls.onHeaderMouseDown}
          style={{
            height: `${chromeMeta.topBarHeightPx}px`,
            borderBottomWidth: "var(--mio-pack-brutalist-border-w)",
            borderBottomStyle: "solid",
            borderBottomColor: "var(--mio-pack-brutalist-ink)",
            backgroundColor: "var(--mio-pack-brutalist-surface)",
          }}
          className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-center justify-between gap-mio-md px-mio-base`}
        >
          <div className="flex min-w-0 flex-1 items-center gap-mio-sm">
            {windowControls.windowControlsSide === "left" && winControlsNode}
            <span className="truncate text-mio-md font-extrabold uppercase tracking-widest text-[var(--mio-text)]">
              [{title}]
            </span>
            {leftSlot && (
              <div data-no-drag className="flex shrink-0 items-center gap-mio-xs">
                {leftSlot}
              </div>
            )}
          </div>

          <nav aria-label="粗野主义主导航" data-no-drag className="flex shrink-0 items-center gap-mio-xs">
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeNavId === item.id;
              return (
                <BrutalistButton
                  key={item.id}
                  size="sm"
                  variant={active ? "primary" : "secondary"}
                  pressFeedback="none"
                  aria-current={active ? "page" : undefined}
                  aria-label={item.navLabel}
                  onMouseEnter={() => onPrefetchNav?.(item.id)}
                  onClick={() => onSelectNav(item.id)}
                  style={active ? BRUTALIST_HARD_SHADOW_SM_STYLE : BRUTALIST_HARD_BORDER_STYLE}
                  className="rounded-none font-bold uppercase"
                >
                  <Icon className="h-3.5 w-3.5 shrink-0" />
                  <span>{item.navLabel}</span>
                  {item.showStatusDot && (
                    <span
                      aria-hidden="true"
                      className="inline-block h-1.5 w-1.5 shrink-0 bg-current"
                    />
                  )}
                </BrutalistButton>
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
    </div>
  );
}
