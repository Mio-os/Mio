import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import {
  AppIcons,
  FRAME_OUTER_RADIUS_PX,
  Surface,
  TOP_BAR_HEIGHT_PX,
  Z_CLASS,
  type StyleKitChrome,
} from "@/designsystem";
import { getShellCapabilities } from "@/api/capabilities";
import { getAppPageTitle, getVisibleAppRoutes } from "@/shell/routeRegistry";
import { computeWindowFluid, type WindowFluidMetrics } from "@/shell/useWindowTier";
import type { AppPage } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import { resolveEffectiveBgImage, usePreferencesStore } from "@/store/preferencesStore";
import {
  ClippedCanvasStage,
  TroughAmbientBackdrop,
  type CanvasClipGeometry,
  type ClipPillRect,
} from "./ClippedCanvasBackdrop";

export interface ShellFrameProps {
  activePage: AppPage;
  onSelectPage: (page: AppPage) => void;
  onPrefetchPage?: (page: AppPage) => void;
  fluid?: WindowFluidMetrics;
  chrome?: StyleKitChrome;
  leftSubtitle?: string;
  leftSlot?: ReactNode;
  rightSlot?: ReactNode;
  onLockSession?: () => void;
  children: ReactNode;
}

const DEFAULT_CHROME: StyleKitChrome = {
  topBarHeightPx: TOP_BAR_HEIGHT_PX,
  frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
};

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
 * 全应用统一的「整幅剪裁画布 + 万物悬浮」桌面窗口外壳（画框五层结构）：
 * - Layer 1（TroughAmbientBackdrop）：外框与顶部凹槽槽底（纯色走色板，渐变/壁纸自动切换氛围柔光底）；
 * - Layer 2 + 3（ClippedCanvasStage，z-10）：整幅壁纸与全画布内容区同属一套异形剪裁（双凸耳 + S 曲线）与同一 Backdrop Root，
 *   内容从 y=0 铺满全窗，向上滚动丝滑滑入左右双凸耳并贴着 S 曲线裁切，且毛玻璃 100% 有效；
 * - Layer 4（FrameOutline，z-30）：画框外壳专属 1px 异形外框描边（由 SurfaceEngine 派发，不替导航按钮画线）；
 * - Layer 5（Header，z-40）：悬浮顶栏交互层（标题、自带描边的 5 枚导航胶囊、操作组与窗口三键，弹窗经 Portal 绝不被裁）。
 */
export function DesktopFolderFrame({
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
  const visibleCountRef = useRef(visibleRoutes.length);
  visibleCountRef.current = visibleRoutes.length;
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
    outerRadius: chrome.frameOuterRadiusPx,
    notchDepth: chrome.topBarHeightPx,
    navPills: [],
  });

  const chromeRef = useRef(chrome);
  chromeRef.current = chrome;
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
    for (let i = 0; i < visibleCountRef.current; i++) {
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
      outerRadius: chromeRef.current.frameOuterRadiusPx,
      notchDepth: chromeRef.current.topBarHeightPx,
      navPills,
    };
    setClipGeo((prev) =>
      prev.width === next.width &&
      prev.height === next.height &&
      prev.leftEarRight === next.leftEarRight &&
      prev.rightEarLeft === next.rightEarLeft &&
      prev.curveWidth === next.curveWidth &&
      prev.outerRadius === next.outerRadius &&
      prev.notchDepth === next.notchDepth &&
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
    let rafId = 0;
    const ro = new ResizeObserver(() => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        measureClipGeo.current();
      });
    });
    ro.observe(stage);
    ro.observe(leftEar);
    ro.observe(rightEar);
    if (navGroup) ro.observe(navGroup);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, []);

  // 流体参数、页面、胶囊形态或双耳锁定宽度变化时同帧同步裁剪路径，杜绝一帧拖影
  useLayoutEffect(() => {
    measureClipGeo.current();
  }, [
    cw,
    activePage,
    visibleRoutes.length,
    fluid.width,
    fluid.leftEarWidth,
    fluid.rightEarWidth,
    fluid.sidebarAllowed,
    fluid.navHeight,
    fluid.labelT,
  ]);

  useEffect(() => {
    if (!getShellCapabilities().isTauri) {
      const onFs = () => setMaximized(Boolean(document.fullscreenElement));
      document.addEventListener("fullscreenchange", onFs);
      return () => document.removeEventListener("fullscreenchange", onFs);
    }
    let disposed = false;
    let unlisten: (() => void) | null = null;
    void import("@tauri-apps/api/window")
      .then(async ({ getCurrentWindow }) => {
        const win = getCurrentWindow();
        const initialMax = await win.isMaximized();
        if (disposed) return;
        setMaximized(initialMax);
        const fn = await win.onResized(async () => {
          if (disposed) return;
          setMaximized(await win.isMaximized());
        });
        if (disposed) {
          fn();
          return;
        }
        unlisten = fn;
      })
      .catch(() => {});
    return () => {
      disposed = true;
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
    if (!getShellCapabilities().isTauri) return;
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().minimize();
  }

  async function handleToggleMaximize() {
    if (getShellCapabilities().isTauri) {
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
    if (!getShellCapabilities().isTauri) return;
    const { getCurrentWindow } = await import("@tauri-apps/api/window");
    await getCurrentWindow().close();
  }

  async function handleDragStart(e: React.MouseEvent) {
    if (e.button !== 0 || !getShellCapabilities().isTauri) return;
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

      {/* 整幅剪裁画框舞台：Layer 2 壁纸与 Layer 3 内容区共用主体剪裁从 y=0 铺满双凸耳，Layer 5 顶栏悬浮其上 */}
      <div ref={stageRef} className={`relative ${Z_CLASS.content} min-h-0 flex-1`}>
        <ClippedCanvasStage geometry={clipGeo}>{children}</ClippedCanvasStage>

        {/* Layer 5：透明悬浮顶栏（绝对定位浮于双凸耳与凹槽正上方，不截断下方内容区的双凸耳显示范围） */}
        <header
          data-tauri-drag-region
          onMouseDown={(e) => void handleDragStart(e)}
          onDoubleClick={(e) => {
            if ((e.target as HTMLElement).closest("button, input, select, a, [data-no-drag]")) return;
            void handleToggleMaximize();
          }}
          style={{ height: `${chrome.topBarHeightPx}px` }}
          className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-end`}
        >
          {/* 左侧凸耳交互区（宽度按窗口总宽锁死，常规/全屏严格 25%，切换页面与字数变化 0px 晃动） */}
          <div
            ref={leftEarRef}
            data-tauri-drag-region
            style={{
              height: `${chrome.topBarHeightPx}px`,
              width: `${fluid.leftEarWidth}px`,
              paddingLeft: `${earOuterPad}px`,
              paddingRight: `${earInnerPad}px`,
              gap: `${Math.round(6 + fluid.fluidT * 6)}px`,
            }}
            className="flex shrink-0 items-center overflow-hidden"
          >
            <div className="flex min-w-0 items-center">
              <span className="h-2.5 w-2.5 shrink-0 rounded-full bg-[var(--mio-accent)]" />
              <span
                style={{
                  maxWidth: `${fluid.titleT * 64}px`,
                  marginLeft: `${fluid.titleT * 10}px`,
                  opacity: fluid.titleOpacity,
                  transform: `translateX(${(1 - fluid.titleT) * -4}px)`,
                }}
                className={`overflow-hidden whitespace-nowrap text-[17px] font-semibold tracking-tight text-[var(--mio-text)] ${
                  hasActiveWallpaper ? "drop-shadow-[0_1px_4px_rgba(0,0,0,0.35)]" : ""
                }`}
              >
                {getAppPageTitle(activePage)}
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
              {visibleRoutes.map((route, idx) => {
                const { id, navLabel: label, labelWidthPx, icon, isCenterHome, tooltip } = route;
                const Icon = AppIcons[icon];
                const active = activePage === id;
                const titleText = tooltip ?? label;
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
                    className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-full border text-[13px] transition-colors ${
                      active
                        ? "border-transparent bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)]"
                        : hasActiveWallpaper
                          ? "border-[var(--mio-slot-pill-border)] bg-[color-mix(in_srgb,var(--mio-bg)_26%,transparent)] text-[var(--mio-text)]/88"
                          : "border-[var(--mio-slot-pill-border)] bg-transparent text-[var(--mio-text-muted)]"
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

          {/* 右侧凸耳交互区（宽度按窗口总宽锁死，常规/全屏严格 25% 与左耳完全对称，切页 0px 晃动） */}
          <div
            ref={rightEarRef}
            data-tauri-drag-region
            style={{
              height: `${chrome.topBarHeightPx}px`,
              width: `${fluid.rightEarWidth}px`,
              paddingLeft: `${earInnerPad}px`,
              paddingRight: `${Math.max(10, earOuterPad - 4)}px`,
              gap: `${Math.round(6 + fluid.fluidT * 4)}px`,
            }}
            className="flex shrink-0 items-center justify-end overflow-hidden"
          >
            {rightSlot && (
              <>
                <div
                  data-no-drag
                  style={{ gap: `${Math.round(2 + fluid.fluidT * 2)}px` }}
                  className="flex shrink-0 items-center"
                >
                  {rightSlot}
                </div>
                {(showWindowControls || onLockSession) && (
                  <span
                    aria-hidden="true"
                    className="h-4 w-px shrink-0 bg-[var(--mio-border)]/75"
                  />
                )}
              </>
            )}

            {(onLockSession || showWindowControls) && (
              <div
                data-no-drag
                style={{ gap: `${winGap}px` }}
                className="flex shrink-0 items-center"
              >
                {onLockSession && (
                  <Surface
                    as="button"
                    type="button"
                    slot="pill"
                    onClick={onLockSession}
                    aria-label="锁屏"
                    title="立即锁屏 / 退出登录"
                    style={{ width: btnPx, height: btnPx }}
                    className="mio-tactile mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                  >
                    <AppIcons.Lock className="h-3.5 w-3.5" />
                  </Surface>
                )}
                {showWindowControls && (
                  <>
                    <Surface
                      as="button"
                      type="button"
                      slot="pill"
                      onClick={() => void handleMinimize()}
                      aria-label="最小化"
                      title="最小化"
                      style={{ width: btnPx, height: btnPx }}
                      className="mio-tactile mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                    >
                      <AppIcons.Minus className="h-4 w-4" />
                    </Surface>
                    <Surface
                      as="button"
                      type="button"
                      slot="pill"
                      onClick={() => void handleToggleMaximize()}
                      aria-label={maximized ? "还原窗口" : "最大化窗口"}
                      title={maximized ? "还原" : "最大化 / 全屏"}
                      style={{ width: btnPx, height: btnPx }}
                      className="mio-tactile mio-win-btn inline-flex cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                    >
                      {maximized ? (
                        <AppIcons.WindowRestore className="h-3.5 w-3.5" />
                      ) : (
                        <AppIcons.WindowMaximize className="h-3.5 w-3.5" />
                      )}
                    </Surface>
                    <Surface
                      as="button"
                      type="button"
                      slot="pill"
                      onClick={() => void handleClose()}
                      aria-label="关闭窗口"
                      title="关闭"
                      style={{ width: btnPx, height: btnPx }}
                      className="mio-tactile mio-win-close inline-flex cursor-pointer items-center justify-center rounded-full"
                    >
                      <AppIcons.Close className="h-4 w-4" />
                    </Surface>
                  </>
                )}
              </div>
            )}
          </div>
        </header>
      </div>
    </div>
  );
}
