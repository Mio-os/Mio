import { useEffect, useState, type ReactNode } from "react";
import { AppIcons } from "@/designsystem/icons/AppIcons";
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
  leftSubtitle?: string;
  children: ReactNode;
}

/**
 * 全应用统一的「双凸耳 + 中间凹槽」桌面窗口外壳（接管 Windows 无边框自定义标题栏）：
 * - 左侧凸起耳标：当前页标题 / 品牌身份 + 有机 S 曲线平滑下探；
 * - 中间下沉凹槽：对称 5 枚大圆角导航胶囊（工作 / 伙伴 / 主页居中 / 创作库 / 设置），留白处支持拖窗与双击最大化；
 * - 右侧凸起耳标：镜像 S 曲线平滑上扬，散开式 34×34 自定义窗口三键（最小化 / 缩放 / 关闭），背景与内容区无缝同色。
 */
export function DesktopFolderFrame({
  activePage,
  onSelectPage,
  leftSubtitle,
  children,
}: DesktopFolderFrameProps) {
  const [maximized, setMaximized] = useState(false);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);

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
    if ((e.target as HTMLElement).closest("button, input, select, a")) return;
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().startDragging().catch(() => {});
  }

  return (
    <div
      className={`flex h-full w-full flex-col overflow-hidden bg-[var(--mio-folder-trough)] ${
        maximized ? "p-0" : "px-2.5 pb-2.5 pt-2"
      }`}
    >
      {/* 顶部双凸耳 + 中间凹槽栏（全程支持 Windows 原生拖窗与双击缩放） */}
      <header
        data-tauri-drag-region
        onMouseDown={(e) => void handleDragStart(e)}
        onDoubleClick={(e) => {
          if ((e.target as HTMLElement).closest("button")) return;
          void handleToggleMaximize();
        }}
        className="relative z-30 flex h-[54px] shrink-0 select-none items-end justify-between"
      >
        {/* 左侧凸起耳标 + 右下顺滑 S 曲线 */}
        <div className="flex h-[54px] shrink-0 items-stretch">
          <div
            data-tauri-drag-region
            className={`-mb-[1px] flex h-[55px] min-w-[144px] items-center gap-2.5 bg-[var(--mio-folder-sheet)] pl-5 pr-3 ${
              maximized ? "" : "rounded-tl-[20px]"
            }`}
          >
            <span className="h-2.5 w-2.5 shrink-0 rounded-full bg-[var(--mio-accent)]" />
            <span className="whitespace-nowrap text-[17px] font-semibold tracking-tight text-[var(--mio-text)]">
              {PAGE_TITLES[activePage]}
            </span>
            {leftSubtitle && activePage === "chat" && (
              <span className="hidden max-w-[116px] truncate text-[12px] text-[var(--mio-text-muted)] xl:inline">
                {leftSubtitle}
              </span>
            )}
          </div>
          <svg
            aria-hidden="true"
            width="54"
            height="55"
            viewBox="0 0 54 55"
            className="-mb-[1px] -ml-[1px] shrink-0"
          >
            <path
              d="M 0 0 C 24 0, 24 54, 54 54 L 54 55 L 0 55 Z"
              fill="var(--mio-folder-sheet)"
            />
          </svg>
        </div>

        {/* 中间凹槽：5 大一级页面胶囊（工作 / 伙伴 / 主页居中 / 创作库 / 设置） */}
        <nav
          data-tauri-drag-region
          aria-label="主功能导航"
          className="flex min-w-0 flex-1 items-center justify-center gap-2 overflow-x-auto px-2 pb-[8px]"
        >
          {CENTER_NAV_ITEMS.map(({ id, label, Icon }) => {
            const active = activePage === id;
            const isCenterHome = id === "home";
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
                title={id === "pets" ? "左键打开伙伴页 · 右键一键启停伙伴" : label}
                style={
                  active
                    ? {
                        boxShadow:
                          "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 65%, transparent)",
                      }
                    : undefined
                }
                className={`mio-tactile relative inline-flex h-[38px] shrink-0 cursor-pointer items-center gap-2 rounded-full transition-colors ${
                  isCenterHome ? "px-4.5" : "px-4"
                } text-[13px] ${
                  active
                    ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)]"
                    : "bg-[color-mix(in_srgb,var(--mio-folder-sheet)_82%,transparent)] text-[var(--mio-text-muted)]"
                }`}
              >
                <Icon className="h-[19px] w-[19px] shrink-0" />
                <span className="whitespace-nowrap">{label}</span>
                {id === "pets" && petRunning && (
                  <span
                    aria-label="伙伴运行中"
                    className={`h-1.5 w-1.5 rounded-full ${
                      active ? "bg-current" : "bg-[var(--mio-success)]"
                    }`}
                  />
                )}
              </button>
            );
          })}
        </nav>

        {/* 右侧镜像 S 曲线 + 右侧凸起耳标（无外框散开 34×34 窗口三键，背景与主画布无缝融合） */}
        <div className="flex h-[54px] shrink-0 items-stretch">
          <svg
            aria-hidden="true"
            width="54"
            height="55"
            viewBox="0 0 54 55"
            className="-mb-[1px] -mr-[1px] shrink-0"
          >
            <path
              d="M 54 0 C 30 0, 30 54, 0 54 L 0 55 L 54 55 Z"
              fill="var(--mio-folder-sheet)"
            />
          </svg>

          <div
            data-tauri-drag-region
            className={`-mb-[1px] flex h-[55px] min-w-[144px] items-center justify-end gap-1.5 bg-[var(--mio-folder-sheet)] pl-2 pr-4 ${
              maximized ? "" : "rounded-tr-[20px]"
            }`}
          >
            <button
              type="button"
              onClick={() => void handleMinimize()}
              aria-label="最小化"
              title={isTauriDesktop() ? "最小化" : "最小化（桌面客户端生效）"}
              className="mio-tactile inline-flex h-[34px] w-[34px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]"
            >
              <AppIcons.Minus className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={() => void handleToggleMaximize()}
              aria-label={maximized ? "还原窗口" : "最大化窗口"}
              title={maximized ? "还原" : "最大化 / 全屏"}
              className="mio-tactile inline-flex h-[34px] w-[34px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]"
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
              className="mio-tactile inline-flex h-[34px] w-[34px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-danger-soft)]/82 text-[var(--mio-danger)]"
            >
              <AppIcons.Close className="h-4 w-4" />
            </button>
          </div>
        </div>
      </header>

      {/* 主体卡纸容器（无缝承接左右双凸耳与中间凹槽） */}
      <div
        style={{ boxShadow: "var(--mio-shadow-card)" }}
        className={`relative flex min-h-0 flex-1 overflow-hidden bg-[var(--mio-folder-sheet)] ${
          maximized ? "" : "rounded-b-[20px]"
        }`}
      >
        {children}
      </div>
    </div>
  );
}
