import { useLayoutEffect, useRef, useState } from "react";
import { Z_CLASS } from "../../layers";
import type { ShellFrameModel } from "../../shellContracts";
import { WindowControlsCluster } from "../shared/WindowControlsCluster";
import {
  ClippedCanvasStage,
  TroughAmbientBackdrop,
  type CanvasClipGeometry,
  type ClipPillRect,
} from "./ClippedCanvasBackdrop";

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
 * Mio 流体画框（`mio_fluid`）专属纯 Props 桌面外壳（归属 `packs/fluid/`，零 store / Tauri / context 依赖）：
 * - Layer 1（TroughAmbientBackdrop）：外框与顶部凹槽槽底；
 * - Layer 2 + 3（ClippedCanvasStage）：整幅壁纸与全画布内容区同属一套异形剪裁（双凸耳 + S 曲线）；
 * - Layer 4（FrameOutline）：1px 异形外框描边；
 * - Layer 5（Header）：悬浮顶栏交互层（单一 `onMouseDown` 托管拖拽/双击，零 `data-tauri-drag-region`）。
 */
export function FluidDesktopShell({
  activeNavId,
  title,
  navItems,
  onSelectNav,
  onPrefetchNav,
  onSchedulePrefetchNav,
  onCancelPrefetchNav,
  chromeMeta,
  fluid,
  background,
  windowControls,
  WindowControlsComponent,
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
  const navCountRef = useRef(navItems.length);
  navCountRef.current = navItems.length;
  const hasActiveWallpaper =
    background.bgMode === "image" && Boolean(background.activeImageUrl);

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
    outerRadius: chromeMeta.frameOuterRadiusPx,
    notchDepth: chromeMeta.topBarHeightPx,
    navPills: [],
  });

  const chromeRef = useRef(chromeMeta);
  chromeRef.current = chromeMeta;
  const cw = fluid.curveWidth;
  const cwRef = useRef(cw);
  cwRef.current = cw;
  const earOuterPad = Math.round(13 + fluid.fluidT * 7);
  const earInnerPad = Math.round(4 + fluid.fluidT * 4);
  const winGap = Math.round(4 + fluid.fluidT * 2);
  const btnPx = `${fluid.buttonSize}px`;
  const hasWindowCluster = Boolean(
    windowControls.onLockSession || windowControls.showWindowControls,
  );
  const WindowControls = WindowControlsComponent ?? WindowControlsCluster;
  const windowControlsNode = (
    <WindowControls
      side={windowControls.windowControlsSide}
      showWindowControls={windowControls.showWindowControls}
      maximized={windowControls.maximized}
      btnSizePx={btnPx}
      gapPx={winGap}
      buttonStyle="surface-pill"
      icons={windowControls.icons}
      onLockSession={windowControls.onLockSession}
      onMinimize={windowControls.onMinimize}
      onToggleMaximize={windowControls.onToggleMaximize}
      onClose={windowControls.onClose}
    />
  );

  const measureClipGeo = useRef(() => {
    const stage = stageRef.current;
    const leftEar = leftEarRef.current;
    const rightEar = rightEarRef.current;
    if (!stage || !leftEar || !rightEar) return;
    const sr = stage.getBoundingClientRect();
    const lr = leftEar.getBoundingClientRect();
    const rr = rightEar.getBoundingClientRect();
    const navPills: ClipPillRect[] = [];
    for (let i = 0; i < navCountRef.current; i++) {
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

  useLayoutEffect(() => {
    measureClipGeo.current();
  }, [
    cw,
    activeNavId,
    navItems.length,
    fluid.width,
    fluid.leftEarWidth,
    fluid.rightEarWidth,
    fluid.sidebarAllowed,
    fluid.navHeight,
    fluid.labelT,
    chromeMeta.frameOuterRadiusPx,
    chromeMeta.topBarHeightPx,
  ]);

  const stageContent = contentSlot ?? children;

  return (
    <div
      data-testid="desktop-folder-frame"
      style={{
        paddingLeft: `${fluid.framePadX}px`,
        paddingRight: `${fluid.framePadX}px`,
        paddingBottom: `${fluid.framePadX}px`,
        paddingTop: `${fluid.framePadTop}px`,
      }}
      className="relative flex h-full w-full flex-col overflow-hidden bg-[var(--mio-folder-trough)]"
    >
      {/* Layer -1：外框与顶部凹槽槽底 */}
      {backgroundSlot ?? <TroughAmbientBackdrop background={background} />}

      {/* 整幅剪裁画框舞台 */}
      <div ref={stageRef} className={`relative ${Z_CLASS.content} min-h-0 flex-1`}>
        <ClippedCanvasStage geometry={clipGeo} background={background}>
          {bannerSlot ? (
            <div className="flex h-full w-full min-h-0 min-w-0 flex-col">
              {bannerSlot}
              <div className="flex min-h-0 min-w-0 flex-1">{stageContent}</div>
            </div>
          ) : (
            stageContent
          )}
        </ClippedCanvasStage>

        {/* Layer 5：透明悬浮顶栏（单一 onMouseDown 托管拖拽阈值与双击还原，零 data-tauri-drag-region） */}
        {topBarSlot ?? (
          <header
            onMouseDown={windowControls.onHeaderMouseDown}
            style={{ height: `${chromeMeta.topBarHeightPx}px` }}
            className={`absolute inset-x-0 top-0 ${Z_CLASS.header} flex w-full select-none items-end`}
          >
            {/* 左侧凸耳交互区 */}
            <div
              ref={leftEarRef}
              style={{
                height: `${chromeMeta.topBarHeightPx}px`,
                width: `${fluid.leftEarWidth}px`,
                paddingLeft: `${earOuterPad}px`,
                paddingRight: `${earInnerPad}px`,
                gap: `${Math.round(6 + fluid.fluidT * 6)}px`,
              }}
              className="flex shrink-0 items-center overflow-hidden"
            >
              <div className="flex min-w-0 items-center">
                {windowControls.windowControlsSide === "left" && hasWindowCluster && (
                  <div className="mr-2 flex shrink-0 items-center">{windowControlsNode}</div>
                )}
                <span className="h-2.5 w-2.5 shrink-0 rounded-mio-pill bg-[var(--mio-accent)]" />
                <span
                  style={{
                    maxWidth: `${fluid.titleT * 64}px`,
                    marginLeft: `${fluid.titleT * 10}px`,
                    opacity: fluid.titleOpacity,
                    transform: `translateX(${(1 - fluid.titleT) * -4}px)`,
                  }}
                  className={`overflow-hidden whitespace-nowrap text-mio-lg font-semibold tracking-tight text-[var(--mio-text)] ${
                    hasActiveWallpaper ? "drop-shadow-[0_1px_4px_rgba(0,0,0,0.35)]" : ""
                  }`}
                >
                  {title}
                </span>
                {fluid.labelT > 0.85 && leftSubtitle && !leftSlot && showLeftSubtitle && (
                  <span className="ml-2 hidden max-w-[116px] truncate text-mio-sm text-[var(--mio-text-muted)] 2xl:inline">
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

            {/* 左侧动态 S 曲线占位宽度 */}
            <span
              aria-hidden="true"
              style={{ width: `${cw}px` }}
              className="block h-full shrink-0"
            />

            {/* 中间凹槽：流体导航胶囊 */}
            <nav
              aria-label="主功能导航"
              className="flex min-w-0 flex-1 items-center justify-center px-1 pb-mio-md"
            >
              <div
                ref={navGroupRef}
                data-no-drag
                style={{ gap: `${fluid.navGap}px` }}
                className="flex items-center justify-center"
              >
                {navItems.map((item, idx) => {
                  const Icon = item.icon;
                  const active = activeNavId === item.id;
                  const titleText = item.tooltip ?? item.navLabel;
                  const padX = (item.isCenterHome ? 18 : 16) * fluid.labelT;
                  const textMargin = 7 * fluid.labelT;
                  const textMaxW = item.labelWidthPx * fluid.labelT;

                  return (
                    <button
                      key={item.id}
                      ref={(el) => {
                        navPillRefs.current[idx] = el;
                      }}
                      type="button"
                      onClick={() => onSelectNav(item.id)}
                      onMouseEnter={() => onSchedulePrefetchNav?.(item.id)}
                      onMouseLeave={() => onCancelPrefetchNav?.()}
                      onFocus={() => onPrefetchNav?.(item.id)}
                      onContextMenu={item.onContextMenu}
                      aria-label={item.navLabel}
                      aria-current={active ? "page" : undefined}
                      title={titleText}
                      style={{
                        height: `${fluid.navHeight}px`,
                        minWidth: `${fluid.navHeight}px`,
                        paddingLeft: `${padX}px`,
                        paddingRight: `${padX}px`,
                        boxShadow: active
                          ? "var(--mio-nav-active-shadow, 0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 65%, transparent))"
                          : undefined,
                      }}
                      className={`mio-tactile relative inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill border-mio-hairline text-mio-base transition-colors ${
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
                        {item.navLabel}
                      </span>
                      {item.showStatusDot && (
                        <span
                          aria-label={item.statusDotLabel ?? "运行中"}
                          style={{
                            right: fluid.labelT < 0.35 ? "5px" : "8px",
                            top: fluid.labelT < 0.35 ? "5px" : "8px",
                          }}
                          className={`pointer-events-none absolute h-1.5 w-1.5 rounded-mio-pill ${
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
              style={{ width: `${cw}px` }}
              className="block h-full shrink-0"
            />

            {/* 右侧凸耳交互区 */}
            <div
              ref={rightEarRef}
              style={{
                height: `${chromeMeta.topBarHeightPx}px`,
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
                  {windowControls.windowControlsSide === "right" && hasWindowCluster && (
                    <span
                      aria-hidden="true"
                      className="h-4 w-px shrink-0 bg-[var(--mio-border)]/75"
                    />
                  )}
                </>
              )}

              {windowControls.windowControlsSide === "right" && windowControlsNode}
            </div>
          </header>
        )}
      </div>
    </div>
  );
}
