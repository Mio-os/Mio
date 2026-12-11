import { useEffect, useState, type ReactNode } from "react";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { WindowTier } from "@/shell/useWindowTier";
import type { AppPage } from "@/store/navStore";
import { isTauriDesktop, usePetStore } from "@/store/petStore";

interface TopNavItem {
  id: AppPage;
  label: string;
  Icon: typeof AppIcons.Home;
}

/**
 * 顶部中间凹槽 5 项对称导航（工作 / 伙伴 / 主页居中 / 创作库 / 设置）。
 */
const CENTER_NAV_ITEMS: readonly TopNavItem[] = [
  { id: "chat", label: "工作", Icon: AppIcons.Work },
  { id: "pets", label: "伙伴", Icon: AppIcons.Pets },
  { id: "home", label: "主页", Icon: AppIcons.Home },
  { id: "creation", label: "创作库", Icon: AppIcons.Creation },
  { id: "settings", label: "设置", Icon: AppIcons.Settings },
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
  tier?: WindowTier;
  isUltraNarrow?: boolean;
  leftSubtitle?: string;
  leftSlot?: ReactNode;
  rightSlot?: ReactNode;
  children: ReactNode;
}

/**
 * 全应用统一的「三档响应式双凸耳 + 零截断凹槽」桌面窗口外壳：
 * - `wide` (>=1180px)：双宽凸耳（20%/20%）+ 68px 舒展 S 曲线 + 完整图文 5 枚胶囊；
 * - `compact` (900~1179px)：内容自适应双凸耳 + 40px 优雅曲线 + 36px 全图标 5 枚胶囊（绝不硬切）；
 * - `narrow` (<900px，最小至 560px)：紧凑双凸耳 + 24px 曲线 + 32px 紧凑全图标 5 枚胶囊，全程零横向滚动条、零拖拽冲突。
 */
export function DesktopFolderFrame({
  activePage,
  onSelectPage,
  tier = "wide",
  isUltraNarrow = false,
  leftSubtitle,
  leftSlot,
  rightSlot,
  children,
}: DesktopFolderFrameProps) {
  const [maximized, setMaximized] = useState(false);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);

  const isWide = tier === "wide";
  const isNarrow = tier === "narrow";

  // 三档 S 曲线几何参数：宽屏舒展 68px，中屏 40px，窄屏紧凑 24px
  const curveWidth = isWide ? 68 : isNarrow ? 24 : 40;
  const leftCurvePath = isWide
    ? "M 0 0 C 32 0, 32 54, 68 54 L 68 55 L 0 55 Z"
    : isNarrow
      ? "M 0 0 C 11 0, 11 54, 24 54 L 24 55 L 0 55 Z"
      : "M 0 0 C 19 0, 19 54, 40 54 L 40 55 L 0 55 Z";
  const rightCurvePath = isWide
    ? "M 68 0 C 36 0, 36 54, 0 54 L 0 55 L 68 55 Z"
    : isNarrow
      ? "M 24 0 C 13 0, 13 54, 0 54 L 0 55 L 24 55 Z"
      : "M 40 0 C 21 0, 21 54, 0 54 L 0 55 L 40 55 Z";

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

  const winBtnClass = isNarrow
    ? "h-[30px] w-[30px]"
    : isWide
      ? "h-[34px] w-[34px]"
      : "h-[32px] w-[32px]";

  return (
    <div
      className={`flex h-full w-full flex-col overflow-hidden bg-[var(--mio-folder-trough)] ${
        isNarrow ? "px-2 pb-2 pt-1.5" : "px-2.5 pb-2.5 pt-2"
      }`}
    >
      {/* 顶部三档响应式双凸耳 + 无硬切圆滑凹槽栏 */}
      <header
        data-tauri-drag-region
        onMouseDown={(e) => void handleDragStart(e)}
        onDoubleClick={(e) => {
          if ((e.target as HTMLElement).closest("button, input, select, a, [data-no-drag]")) return;
          void handleToggleMaximize();
        }}
        className="relative z-40 flex h-[54px] w-full shrink-0 select-none items-end"
      >
        {/* 左侧凸耳（宽窗占 20% 与侧栏对齐，中/窄窗紧贴内容自适应，超窄隐去标题字腾给中槽） */}
        <div
          data-tauri-drag-region
          className={`-mb-[1px] flex h-[55px] shrink-0 items-center rounded-tl-[20px] bg-[var(--mio-folder-sheet)] ${
            isWide
              ? "w-[20%] min-w-[260px] max-w-[320px] gap-3 pl-5 pr-2"
              : isNarrow
                ? "gap-2 pl-3.5 pr-1"
                : "gap-2.5 pl-4 pr-1.5"
          }`}
        >
          <div className="flex min-w-0 items-center gap-2.5">
            <span className="h-2.5 w-2.5 shrink-0 rounded-full bg-[var(--mio-accent)]" />
            {!isUltraNarrow && (
              <span className="whitespace-nowrap text-[17px] font-semibold tracking-tight text-[var(--mio-text)]">
                {PAGE_TITLES[activePage]}
              </span>
            )}
            {isWide && leftSubtitle && !leftSlot && activePage === "chat" && (
              <span className="hidden max-w-[116px] truncate text-[12px] text-[var(--mio-text-muted)] 2xl:inline">
                {leftSubtitle}
              </span>
            )}
          </div>

          {leftSlot && (
            <>
              <span
                aria-hidden="true"
                className="mx-0.5 h-4 w-px shrink-0 bg-[var(--mio-border)]/75"
              />
              <div data-no-drag className="flex shrink-0 items-center gap-1">
                {leftSlot}
              </div>
            </>
          )}
        </div>

        {/* 左侧 S 曲线 */}
        <svg
          aria-hidden="true"
          width={curveWidth}
          height="55"
          viewBox={`0 0 ${curveWidth} 55`}
          className="-mb-[1px] -ml-[1px] shrink-0"
        >
          <path d={leftCurvePath} fill="var(--mio-folder-sheet)" />
        </svg>

        {/* 中间凹槽：全程 5 枚入口 100% 完整展示，绝不硬切、绝不出现横向滚动条 */}
        <nav
          data-tauri-drag-region
          aria-label="主功能导航"
          className="flex min-w-0 flex-1 items-center justify-center px-1 pb-[8px]"
        >
          <div
            data-no-drag
            className={`flex items-center justify-center ${
              isWide ? "gap-2" : isNarrow ? "gap-1" : "gap-2"
            }`}
          >
            {CENTER_NAV_ITEMS.map(({ id, label, Icon }) => {
              const active = activePage === id;
              const isCenterHome = id === "home";
              const titleText =
                id === "pets" ? "伙伴（左键打开 · 右键一键启停）" : label;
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
                  style={
                    active
                      ? {
                          boxShadow:
                            "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 65%, transparent)",
                        }
                      : undefined
                  }
                  className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-full transition-colors ${
                    isWide
                      ? `h-[38px] gap-2 ${isCenterHome ? "px-4.5" : "px-4"} text-[13px]`
                      : isNarrow
                        ? "h-[32px] w-[32px]"
                        : "h-[36px] w-[36px]"
                  } ${
                    active
                      ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)]"
                      : "bg-[color-mix(in_srgb,var(--mio-folder-sheet)_82%,transparent)] text-[var(--mio-text-muted)]"
                  }`}
                >
                  <Icon
                    className={`shrink-0 ${
                      isNarrow ? "h-[17px] w-[17px]" : "h-[19px] w-[19px]"
                    }`}
                  />
                  {isWide && <span className="whitespace-nowrap">{label}</span>}
                  {id === "pets" && petRunning && (
                    <span
                      aria-label="伙伴运行中"
                      className={`${
                        isWide
                          ? "h-1.5 w-1.5"
                          : "absolute right-1.5 top-1.5 h-1.5 w-1.5"
                      } rounded-full ${
                        active ? "bg-current" : "bg-[var(--mio-success)]"
                      }`}
                    />
                  )}
                </button>
              );
            })}
          </div>
        </nav>

        {/* 右侧镜像 S 曲线 */}
        <svg
          aria-hidden="true"
          width={curveWidth}
          height="55"
          viewBox={`0 0 ${curveWidth} 55`}
          className="-mb-[1px] -mr-[1px] shrink-0"
        >
          <path d={rightCurvePath} fill="var(--mio-folder-sheet)" />
        </svg>

        {/* 右侧凸耳（保留右上角全部功能 + 窗口三键，中/窄窗自动收紧间距） */}
        <div
          data-tauri-drag-region
          className={`-mb-[1px] flex h-[55px] shrink-0 items-center justify-end rounded-tr-[20px] bg-[var(--mio-folder-sheet)] ${
            isWide
              ? "w-[20%] min-w-[260px] max-w-[320px] gap-2 pl-2 pr-4"
              : isNarrow
                ? "gap-1.5 pl-1 pr-2.5"
                : "gap-2 pl-1.5 pr-3.5"
          }`}
        >
          {rightSlot && (
            <>
              <div data-no-drag className={`flex shrink-0 items-center ${isNarrow ? "gap-0.5" : "gap-1"}`}>
                {rightSlot}
              </div>
              <span
                aria-hidden="true"
                className="mx-0.5 h-4 w-px shrink-0 bg-[var(--mio-border)]/75"
              />
            </>
          )}

          <div data-no-drag className={`flex shrink-0 items-center ${isNarrow ? "gap-1" : "gap-1.5"}`}>
            <button
              type="button"
              onClick={() => void handleMinimize()}
              aria-label="最小化"
              title={isTauriDesktop() ? "最小化" : "最小化（桌面客户端生效）"}
              className={`mio-tactile inline-flex ${winBtnClass} cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]`}
            >
              <AppIcons.Minus className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={() => void handleToggleMaximize()}
              aria-label={maximized ? "还原窗口" : "最大化窗口"}
              title={maximized ? "还原" : "最大化 / 全屏"}
              className={`mio-tactile inline-flex ${winBtnClass} cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]`}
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
              className={`mio-tactile inline-flex ${winBtnClass} cursor-pointer items-center justify-center rounded-full bg-[var(--mio-danger-soft)]/82 text-[var(--mio-danger)]`}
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
