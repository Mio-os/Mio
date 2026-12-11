import { useEffect, useState, type ReactNode } from "react";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { computeWindowFluid, type WindowFluidMetrics } from "@/shell/useWindowTier";
import type { AppPage } from "@/store/navStore";
import { isTauriDesktop, usePetStore } from "@/store/petStore";

interface TopNavItem {
  id: AppPage;
  label: string;
  /** 13px 字体下完整中文标签预估像素宽，用于连续无裁切宽度插值 */
  labelWidthPx: number;
  Icon: typeof AppIcons.Home;
}

/**
 * 顶部中间凹槽 5 项对称导航（工作 / 伙伴 / 主页居中 / 创作库 / 设置）。
 */
const CENTER_NAV_ITEMS: readonly TopNavItem[] = [
  { id: "chat", label: "工作", labelWidthPx: 30, Icon: AppIcons.Work },
  { id: "pets", label: "伙伴", labelWidthPx: 30, Icon: AppIcons.Pets },
  { id: "home", label: "主页", labelWidthPx: 30, Icon: AppIcons.Home },
  { id: "creation", label: "创作库", labelWidthPx: 44, Icon: AppIcons.Creation },
  { id: "settings", label: "设置", labelWidthPx: 30, Icon: AppIcons.Settings },
];

const PAGE_TITLES: Record<AppPage, string> = {
  chat: "Mio",
  pets: "伙伴",
  home: "主页",
  creation: "创作库",
  settings: "设置",
};

interface DesktopFolderFrameProps {
  activePage: AppPage;
  onSelectPage: (page: AppPage) => void;
  fluid?: WindowFluidMetrics;
  leftSubtitle?: string;
  leftSlot?: ReactNode;
  rightSlot?: ReactNode;
  children: ReactNode;
}

const DEFAULT_FLUID = computeWindowFluid(1200);

/**
 * 全应用统一的「像素级连续流体双凸耳 + 零截断凹槽」桌面窗口外壳：
 * - 拖拽窗口任意 1px，S 曲线坡度、双凸耳宽度、按钮与图标尺寸、5 枚胶囊文字宽/透明度均连续变形；
 * - 绝不阶梯跳变、绝不硬切卸载、绝不出现横向滚动条。
 */
export function DesktopFolderFrame({
  activePage,
  onSelectPage,
  fluid = DEFAULT_FLUID,
  leftSubtitle,
  leftSlot,
  rightSlot,
  children,
}: DesktopFolderFrameProps) {
  const [maximized, setMaximized] = useState(false);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);

  // 连续动态三次贝塞尔 S 曲线（24px ↔ 68px 任意像素实时平滑过渡）
  const cw = fluid.curveWidth;
  const cp = (cw * 0.47).toFixed(2);
  const leftCurvePath = `M 0 0 C ${cp} 0, ${cp} 54, ${cw} 54 L ${cw} 55 L 0 55 Z`;
  const rightCurvePath = `M ${cw} 0 C ${(cw - cw * 0.47).toFixed(2)} 0, ${(cw - cw * 0.47).toFixed(2)} 54, 0 54 L 0 55 L ${cw} 55 Z`;

  const earOuterPad = Math.round(13 + fluid.fluidT * 7);
  const earInnerPad = Math.round(4 + fluid.fluidT * 4);
  const winGap = Math.round(4 + fluid.fluidT * 2);
  const btnPx = `${fluid.buttonSize}px`;

  useEffect(() => {
    if (!isTauriDesktop()) {
      const onFs = () => setMaximized(Boolean(document.fullscreenElement));
      document.addEventListener("fullscreenchange", onFs);
      return () => document.removeEventListener("fullscreenchange", onFs);
    }
    let unlisten: (() => void) | null = null;
    void import("@tauri-apps/api/window")
      .then(async ({ getCurrentWindow }) => {
        const win = getCurrentWindow();
        setMaximized(await win.isMaximized());
        unlisten = await win.onResized(async () => {
          setMaximized(await win.isMaximized());
        });
      })
      .catch(() => {});
    return () => {
      unlisten?.();
    };
  }, []);

  async function handleMinimize() {
    if (!isTauriDesktop()) return;
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().minimize();
  }

  async function handleToggleMaximize() {
    if (isTauriDesktop()) {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      const win = getCurrentWindow();
      await win.toggleMaximize();
      setMaximized(await win.isMaximized());
      return;
    }
    if (!document.fullscreenElement) {
      await document.documentElement.requestFullscreen().catch(() => {});
    } else {
      await document.exitFullscreen().catch(() => {});
    }
  }

  async function handleClose() {
    if (!isTauriDesktop()) return;
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().close();
  }

  async function handleDragStart(e: React.MouseEvent) {
    if (e.button !== 0 || !isTauriDesktop()) return;
    if ((e.target as HTMLElement).closest("button, input, select, a, [data-no-drag]")) return;
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().startDragging().catch(() => {});
  }

  return (
    <div
      style={{
        paddingLeft: `${fluid.framePadX}px`,
        paddingRight: `${fluid.framePadX}px`,
        paddingBottom: `${fluid.framePadX}px`,
        paddingTop: `${fluid.framePadTop}px`,
      }}
      className="flex h-full w-full flex-col overflow-hidden bg-[var(--mio-folder-trough)]"
    >
      {/* 顶部连续流体双凸耳 + 实时平滑 S 曲线凹槽栏 */}
      <header
        data-tauri-drag-region
        onMouseDown={(e) => void handleDragStart(e)}
        onDoubleClick={(e) => {
          if ((e.target as HTMLElement).closest("button, input, select, a, [data-no-drag]")) return;
          void handleToggleMaximize();
        }}
        className="relative z-40 flex h-[54px] w-full shrink-0 select-none items-end"
      >
        {/* 左侧凸耳（品牌标题字连续淡入淡出 + 弹性延伸留白，全程零跳变） */}
        <div
          data-tauri-drag-region
          style={{
            paddingLeft: `${earOuterPad}px`,
            paddingRight: `${earInnerPad}px`,
            gap: `${Math.round(6 + fluid.fluidT * 6)}px`,
          }}
          className="-mb-[1px] flex h-[55px] shrink-0 items-center rounded-tl-[20px] bg-[var(--mio-folder-sheet)]"
        >
          <div className="flex min-w-0 items-center">
            <span className="h-2.5 w-2.5 shrink-0 rounded-full bg-[var(--mio-accent)]" />
            <span
              style={{
                maxWidth: `${fluid.titleT * 58}px`,
                marginLeft: `${fluid.titleT * 10}px`,
                opacity: fluid.titleOpacity,
                transform: `translateX(${(1 - fluid.titleT) * -4}px)`,
              }}
              className="overflow-hidden whitespace-nowrap text-[17px] font-semibold tracking-tight text-[var(--mio-text)]"
            >
              {PAGE_TITLES[activePage]}
            </span>
            {fluid.labelT > 0.85 && leftSubtitle && !leftSlot && activePage === "chat" && (
              <span className="ml-2 hidden max-w-[116px] truncate text-[12px] text-[var(--mio-text-muted)] 2xl:inline">
                {leftSubtitle}
              </span>
            )}
          </div>

          {leftSlot && (
            <>
              <span
                aria-hidden="true"
                className="h-4 w-px shrink-0 bg-[var(--mio-border)]/75"
              />
              <div data-no-drag className="flex shrink-0 items-center gap-1">
                {leftSlot}
              </div>
            </>
          )}

          {/* 对称延伸留白：宽屏平滑展开贴齐侧栏，窄屏线性归零 */}
          <span
            aria-hidden="true"
            data-tauri-drag-region
            style={{ width: `${fluid.earSpacerPx}px` }}
            className="block h-full shrink-0"
          />
        </div>

        {/* 左侧动态连续 S 曲线 */}
        <svg
          aria-hidden="true"
          width={cw}
          height="55"
          viewBox={`0 0 ${cw} 55`}
          className="-mb-[1px] -ml-[1px] shrink-0"
        >
          <path d={leftCurvePath} fill="var(--mio-folder-sheet)" />
        </svg>

        {/* 中间凹槽：5 枚胶囊文字与内边距随窗口宽度连续流动变形，永不硬切、永无滚动条 */}
        <nav
          data-tauri-drag-region
          aria-label="主功能导航"
          className="flex min-w-0 flex-1 items-center justify-center px-1 pb-[8px]"
        >
          <div
            data-no-drag
            style={{ gap: `${fluid.navGap}px` }}
            className="flex items-center justify-center"
          >
            {CENTER_NAV_ITEMS.map(({ id, label, labelWidthPx, Icon }) => {
              const active = activePage === id;
              const isCenterHome = id === "home";
              const titleText =
                id === "pets" ? "伙伴（左键打开 · 右键一键启停）" : label;
              const padX = (isCenterHome ? 18 : 16) * fluid.labelT;
              const textMargin = 7 * fluid.labelT;
              const textMaxW = labelWidthPx * fluid.labelT;

              return (
                <button
                  key={id}
                  type="button"
                  onClick={() => onSelectPage(id)}
                  onContextMenu={
                    id === "pets"
                      ? (e) => {
                          e.preventDefault();
                          togglePetRunning();
                        }
                      : undefined
                  }
                  aria-label={label}
                  title={titleText}
                  style={{
                    height: `${fluid.navHeight}px`,
                    minWidth: `${fluid.navHeight}px`,
                    paddingLeft: `${padX}px`,
                    paddingRight: `${padX}px`,
                    boxShadow: active
                      ? "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 65%, transparent)"
                      : undefined,
                  }}
                  className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-full text-[13px] transition-colors ${
                    active
                      ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)]"
                      : "bg-[color-mix(in_srgb,var(--mio-folder-sheet)_82%,transparent)] text-[var(--mio-text-muted)]"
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
                      transform: `translateX(${(1 - fluid.labelT) * -4}px)`,
                    }}
                    className="overflow-hidden whitespace-nowrap"
                  >
                    {label}
                  </span>
                  {id === "pets" && petRunning && (
                    <span
                      aria-label="伙伴运行中"
                      style={{
                        right: fluid.labelT < 0.35 ? "5px" : "8px",
                        top: fluid.labelT < 0.35 ? "5px" : "8px",
                      }}
                      className={`pointer-events-none absolute h-1.5 w-1.5 rounded-full ${
                        active ? "bg-current" : "bg-[var(--mio-success)]"
                      }`}
                    />
                  )}
                </button>
              );
            })}
          </div>
        </nav>

        {/* 右侧镜像动态连续 S 曲线 */}
        <svg
          aria-hidden="true"
          width={cw}
          height="55"
          viewBox={`0 0 ${cw} 55`}
          className="-mb-[1px] -mr-[1px] shrink-0"
        >
          <path d={rightCurvePath} fill="var(--mio-folder-sheet)" />
        </svg>

        {/* 右侧凸耳（保留右上角全部功能 + 窗口三键，镜像同步伸缩） */}
        <div
          data-tauri-drag-region
          style={{
            paddingLeft: `${earInnerPad}px`,
            paddingRight: `${Math.max(10, earOuterPad - 4)}px`,
            gap: `${Math.round(6 + fluid.fluidT * 4)}px`,
          }}
          className="-mb-[1px] flex h-[55px] shrink-0 items-center justify-end rounded-tr-[20px] bg-[var(--mio-folder-sheet)]"
        >
          <span
            aria-hidden="true"
            data-tauri-drag-region
            style={{ width: `${fluid.earSpacerPx}px` }}
            className="block h-full shrink-0"
          />

          {rightSlot && (
            <>
              <div
                data-no-drag
                style={{ gap: `${Math.round(2 + fluid.fluidT * 2)}px` }}
                className="flex shrink-0 items-center"
              >
                {rightSlot}
              </div>
              <span
                aria-hidden="true"
                className="h-4 w-px shrink-0 bg-[var(--mio-border)]/75"
              />
            </>
          )}

          <div
            data-no-drag
            style={{ gap: `${winGap}px` }}
            className="flex shrink-0 items-center"
          >
            <button
              type="button"
              onClick={() => void handleMinimize()}
              aria-label="最小化"
              title={isTauriDesktop() ? "最小化" : "最小化（桌面客户端生效）"}
              style={{ width: btnPx, height: btnPx }}
              className="mio-tactile inline-flex cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]"
            >
              <AppIcons.Minus className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={() => void handleToggleMaximize()}
              aria-label={maximized ? "还原窗口" : "最大化窗口"}
              title={maximized ? "还原" : "最大化 / 全屏"}
              style={{ width: btnPx, height: btnPx }}
              className="mio-tactile inline-flex cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]"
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
              title={isTauriDesktop() ? "关闭" : "关闭（桌面客户端生效）"}
              style={{ width: btnPx, height: btnPx }}
              className="mio-tactile inline-flex cursor-pointer items-center justify-center rounded-full bg-[var(--mio-danger-soft)]/82 text-[var(--mio-danger)]"
            >
              <AppIcons.Close className="h-4 w-4" />
            </button>
          </div>
        </div>
      </header>

      {/* 主体卡纸容器（全屏与窗口态均保留圆角立体外框，无缝承接双凸耳） */}
      <div
        style={{ boxShadow: "var(--mio-shadow-card)" }}
        className="relative flex min-h-0 flex-1 overflow-hidden rounded-b-[20px] bg-[var(--mio-folder-sheet)]"
      >
        {children}
      </div>
    </div>
  );
}
