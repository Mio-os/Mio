import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { computeWindowFluid, type WindowFluidMetrics } from "@/shell/useWindowTier";
import type { AppPage } from "@/store/navStore";
import { isTauriDesktop, usePetStore } from "@/store/petStore";
import { resolveEffectiveBgImage, usePreferencesStore } from "@/store/preferencesStore";
import {
  ClippedCanvasBackdrop,
  TroughAmbientBackdrop,
  type CanvasClipGeometry,
  type ClipPillRect,
} from "./ClippedCanvasBackdrop";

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
  onPrefetchPage?: (page: AppPage) => void;
  fluid?: WindowFluidMetrics;
  leftSubtitle?: string;
  leftSlot?: ReactNode;
  rightSlot?: ReactNode;
  children: ReactNode;
}

const DEFAULT_FLUID = computeWindowFluid(1200);

function pillRectsEqual(a: readonly ClipPillRect[], b: readonly ClipPillRect[]): boolean {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) {
    if (
      a[i].x !== b[i].x ||
      a[i].y !== b[i].y ||
      a[i].width !== b[i].width ||
      a[i].height !== b[i].height
    ) {
      return false;
    }
  }
  return true;
}

/**
 * 全应用统一的「整幅剪裁画布 + 万物悬浮」桌面窗口外壳：
 * - Layer -1（TroughAmbientBackdrop）：纯色/默认走主题色板，渐变/壁纸自动切换为重度柔光氛围槽底；
 * - Layer 0（ClippedCanvasBackdrop）：整张完整背景一次性按动态 S 曲线剪裁出「主体双凸耳 + 顶部 5 枚导航胶囊」；
 * - Layer 1（Header，z-40）：透明悬浮在双凸耳与 5 胶囊上的标题、流体导航交互、操作组与窗口三键（弹窗绝不被剪裁）；
 * - Layer 2（Main，z-10）：透明内容舞台，悬浮侧边栏、聊天流、悬浮输入框与各子页全部浮于整幅画布之上。
 */
export function DesktopFolderFrame({
  activePage,
  onSelectPage,
  onPrefetchPage,
  fluid = DEFAULT_FLUID,
  leftSubtitle,
  leftSlot,
  rightSlot,
  children,
}: DesktopFolderFrameProps) {
  const [maximized, setMaximized] = useState(false);
  const hoverPrefetchTimerRef = useRef<number | null>(null);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);
  const bgMode = usePreferencesStore((s) => s.bgMode);
  const bgImageSource = usePreferencesStore((s) => s.bgImageSource);
  const bgLocalObjectUrl = usePreferencesStore((s) => s.bgLocalObjectUrl);
  const bgImageUrl = usePreferencesStore((s) => s.bgImageUrl);
  const hasActiveWallpaper =
    bgMode === "image" &&
    Boolean(resolveEffectiveBgImage({ bgImageSource, bgLocalObjectUrl, bgImageUrl }));

  const stageRef = useRef<HTMLDivElement>(null);
  const leftEarRef = useRef<HTMLDivElement>(null);
  const rightEarRef = useRef<HTMLDivElement>(null);
  const navGroupRef = useRef<HTMLDivElement>(null);
  const navPillRefs = useRef<(HTMLButtonElement | null)[]>([]);
  const [clipGeo, setClipGeo] = useState<CanvasClipGeometry>({
    width: 0,
    height: 0,
    leftEarRight: 240,
    rightEarLeft: 960,
    curveWidth: fluid.curveWidth,
    navPills: [],
  });

  const cw = fluid.curveWidth;
  const cwRef = useRef(cw);
  cwRef.current = cw;
  const earOuterPad = Math.round(13 + fluid.fluidT * 7);
  const earInnerPad = Math.round(4 + fluid.fluidT * 4);
  const winGap = Math.round(4 + fluid.fluidT * 2);
  const btnPx = `${fluid.buttonSize}px`;

  const measureClipGeo = useRef(() => {
    const stage = stageRef.current;
    const leftEar = leftEarRef.current;
    const rightEar = rightEarRef.current;
    if (!stage || !leftEar || !rightEar) return;
    const sr = stage.getBoundingClientRect();
    const lr = leftEar.getBoundingClientRect();
    const rr = rightEar.getBoundingClientRect();
    const navPills: ClipPillRect[] = [];
    for (let i = 0; i < CENTER_NAV_ITEMS.length; i++) {
      const el = navPillRefs.current[i];
      if (!el) continue;
      const pr = el.getBoundingClientRect();
      if (pr.width > 0 && pr.height > 0) {
        navPills.push({
          x: Math.round((pr.left - sr.left) * 10) / 10,
          y: Math.round((pr.top - sr.top) * 10) / 10,
          width: Math.round(pr.width * 10) / 10,
          height: Math.round(pr.height * 10) / 10,
          rx: Math.round((pr.height / 2) * 10) / 10,
        });
      }
    }
    const next: CanvasClipGeometry = {
      width: Math.round(sr.width * 10) / 10,
      height: Math.round(sr.height * 10) / 10,
      leftEarRight: Math.round((lr.right - sr.left) * 10) / 10,
      rightEarLeft: Math.round((rr.left - sr.left) * 10) / 10,
      curveWidth: cwRef.current,
      navPills,
    };
    setClipGeo((prev) =>
      prev.width === next.width &&
      prev.height === next.height &&
      prev.leftEarRight === next.leftEarRight &&
      prev.rightEarLeft === next.rightEarLeft &&
      prev.curveWidth === next.curveWidth &&
      pillRectsEqual(prev.navPills, next.navPills)
        ? prev
        : next,
    );
  });

  // 持久监听容器、双凸耳与 5 导航胶囊组尺寸变动（零重复创建 ResizeObserver 开销）
  useLayoutEffect(() => {
    const stage = stageRef.current;
    const leftEar = leftEarRef.current;
    const rightEar = rightEarRef.current;
    const navGroup = navGroupRef.current;
    if (!stage || !leftEar || !rightEar) return;
    measureClipGeo.current();
    if (typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(() => measureClipGeo.current());
    ro.observe(stage);
    ro.observe(leftEar);
    ro.observe(rightEar);
    if (navGroup) ro.observe(navGroup);
    return () => ro.disconnect();
  }, []);

  // 流体参数、页面、胶囊形态或侧栏按钮变化时同帧同步裁剪路径，杜绝一帧拖影
  useLayoutEffect(() => {
    measureClipGeo.current();
  }, [cw, activePage, fluid.width, fluid.sidebarAllowed, fluid.navHeight, fluid.labelT]);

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

  useEffect(() => {
    return () => {
      if (hoverPrefetchTimerRef.current !== null) {
        window.clearTimeout(hoverPrefetchTimerRef.current);
      }
    };
  }, []);

  function schedulePrefetch(page: AppPage) {
    if (!onPrefetchPage || page === activePage) return;
    if (hoverPrefetchTimerRef.current !== null) {
      window.clearTimeout(hoverPrefetchTimerRef.current);
    }
    hoverPrefetchTimerRef.current = window.setTimeout(() => {
      hoverPrefetchTimerRef.current = null;
      onPrefetchPage(page);
    }, 55);
  }

  function cancelPrefetch() {
    if (hoverPrefetchTimerRef.current !== null) {
      window.clearTimeout(hoverPrefetchTimerRef.current);
      hoverPrefetchTimerRef.current = null;
    }
  }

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
    // React Portal 弹窗/浮层的合成事件会沿组件树冒泡至顶栏，必须排除不在顶栏真实 DOM 内的点击
    if (!e.currentTarget.contains(e.target as Node)) return;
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
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-folder-trough)]"
    >
      {/* Layer -1：外框与顶部凹槽槽底（纯色走色板，渐变/壁纸自动切换氛围柔光底） */}
      <TroughAmbientBackdrop />

      {/* 整幅剪裁画布舞台：Layer 0 同时剪裁主体双凸耳与顶部 5 胶囊，Layer 1 顶栏与 Layer 2 主内容全部悬浮于上 */}
      <div ref={stageRef} className="relative z-10 flex min-h-0 flex-1 flex-col">
        <ClippedCanvasBackdrop geometry={clipGeo} />

        {/* Layer 1：透明悬浮顶栏（左右凸耳直接透出底层整幅画布，中间凹槽悬停 5 枚流体导航胶囊） */}
        <header
          data-tauri-drag-region
          onMouseDown={(e) => void handleDragStart(e)}
          onDoubleClick={(e) => {
            if ((e.target as HTMLElement).closest("button, input, select, a, [data-no-drag]")) return;
            void handleToggleMaximize();
          }}
          className="relative z-40 flex h-[54px] w-full shrink-0 select-none items-end"
        >
          {/* 左侧凸耳交互区（透明底直接浮于被剪裁的左上画布角） */}
          <div
            ref={leftEarRef}
            data-tauri-drag-region
            style={{
              paddingLeft: `${earOuterPad}px`,
              paddingRight: `${earInnerPad}px`,
              gap: `${Math.round(6 + fluid.fluidT * 6)}px`,
            }}
            className="flex h-[54px] shrink-0 items-center"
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

            <span
              aria-hidden="true"
              data-tauri-drag-region
              style={{ width: `${fluid.earSpacerPx}px` }}
              className="block h-full shrink-0"
            />
          </div>

          {/* 左侧动态 S 曲线占位宽度（与 clipPath 严格一致） */}
          <span
            aria-hidden="true"
            data-tauri-drag-region
            style={{ width: `${cw}px` }}
            className="block h-full shrink-0"
          />

          {/* 中间凹槽：5 枚流体导航胶囊（与底层画布同源镂空剪裁，仅胶囊周围空余处露槽底） */}
          <nav
            data-tauri-drag-region
            aria-label="主功能导航"
            className="flex min-w-0 flex-1 items-center justify-center px-1 pb-[8px]"
          >
            <div
              ref={navGroupRef}
              data-no-drag
              style={{ gap: `${fluid.navGap}px` }}
              className="flex items-center justify-center"
            >
              {CENTER_NAV_ITEMS.map(({ id, label, labelWidthPx, Icon }, idx) => {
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
                    ref={(el) => {
                      navPillRefs.current[idx] = el;
                    }}
                    type="button"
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
                        : hasActiveWallpaper
                          ? "bg-[color-mix(in_srgb,var(--mio-bg)_26%,transparent)] text-[var(--mio-text)]/88"
                          : "bg-transparent text-[var(--mio-text-muted)]"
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

          {/* 右侧动态 S 曲线占位宽度 */}
          <span
            aria-hidden="true"
            data-tauri-drag-region
            style={{ width: `${cw}px` }}
            className="block h-full shrink-0"
          />

          {/* 右侧凸耳交互区（透明底直接浮于被剪裁的右上画布角） */}
          <div
            ref={rightEarRef}
            data-tauri-drag-region
            style={{
              paddingLeft: `${earInnerPad}px`,
              paddingRight: `${Math.max(10, earOuterPad - 4)}px`,
              gap: `${Math.round(6 + fluid.fluidT * 4)}px`,
            }}
            className="flex h-[54px] shrink-0 items-center justify-end"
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
                className="mio-tactile inline-flex cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/70 text-[var(--mio-text-muted)] backdrop-blur-md"
              >
                <AppIcons.Minus className="h-4 w-4" />
              </button>
              <button
                type="button"
                onClick={() => void handleToggleMaximize()}
                aria-label={maximized ? "还原窗口" : "最大化窗口"}
                title={maximized ? "还原" : "最大化 / 全屏"}
                style={{ width: btnPx, height: btnPx }}
                className="mio-tactile inline-flex cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-container)]/70 text-[var(--mio-text-muted)] backdrop-blur-md"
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
                className="mio-tactile inline-flex cursor-pointer items-center justify-center rounded-full bg-[var(--mio-danger-soft)]/82 text-[var(--mio-danger)] backdrop-blur-md"
              >
                <AppIcons.Close className="h-4 w-4" />
              </button>
            </div>
          </div>
        </header>

        {/* Layer 2：透明内容舞台（全部浮于 Layer 0 整幅剪裁画布之上） */}
        <div className="relative z-10 flex min-h-0 flex-1 overflow-hidden rounded-b-[20px]">
          {children}
        </div>
      </div>
    </div>
  );
}
