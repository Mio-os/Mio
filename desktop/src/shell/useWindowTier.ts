import { useEffect, useState } from "react";
import { getShellCapabilities, type ShellCapabilities } from "@/api/capabilities";

type WindowControlsSide = ShellCapabilities["windowControlsSide"];

/**
 * 桌面端连续流体响应式度量引擎（借鉴 Vercel Geist & Apple Fluid Navigation）：
 * - 顶部左右双凸耳宽度严格只由当前窗口总宽度决定，与页面标题字数或插槽图标数彻底解耦：
 *   - 常规窗口与全屏（>= 1030px）：左耳 === 右耳 === 舞台总宽的 25%（25% / 50% / 25% 绝对几何对称）；
 *   - 窄窗段（560px ~ 1030px）：统一以「工作页」满载容量为全站唯一几何底线平滑收紧，切页 0px 晃动。
 */
export const SIDEBAR_UNLOCK_MIN_WIDTH = 900;
export const MOBILE_BREAKPOINT_PX = 768;
export const INSPECTOR_DOCK_MIN_WIDTH = 1120;

export type WindowInspectorTier = "docked" | "floating" | "sheet";

export function resolveInspectorTier(viewportWidth: number): WindowInspectorTier {
  if (viewportWidth < MOBILE_BREAKPOINT_PX) return "sheet";
  if (viewportWidth < INSPECTOR_DOCK_MIN_WIDTH) return "floating";
  return "docked";
}

function clamp01(v: number): number {
  return v < 0 ? 0 : v > 1 ? 1 : v;
}

function progress(value: number, start: number, end: number): number {
  if (end <= start) return value >= end ? 1 : 0;
  return clamp01((value - start) / (end - start));
}

function smoothstep(t: number): number {
  const c = clamp01(t);
  return c * c * (3 - 2 * c);
}

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * clamp01(t);
}

function round1(v: number): number {
  return Math.round(v * 10) / 10;
}

export interface WindowFluidMetrics {
  width: number;
  /** 真实视口宽度（不经桌面最小 480px 钳位，用于移动/桌面外壳精确分流） */
  viewportWidth: number;
  /** 是否命中移动窄屏壳（< 768px） */
  isMobile: boolean;
  /** 执行过程检查器响应层级（< 768 sheet / 768..1119 floating / >= 1120 docked） */
  inspectorTier: WindowInspectorTier;
  /** 全局流体进度 0 (560px) -> 1 (1260px) */
  fluidT: number;
  /** 中间 5 枚导航胶囊文字的连续展开进度 0 (1060px) -> 1 (1320px)，确保 25% 双耳下零碰撞 */
  labelT: number;
  /** 文字透明度（略晚显现、略早淡出，避免缩窄时文字被裁切） */
  labelOpacity: number;
  /** 左侧品牌标题字连续展开进度 0 (595px) -> 1 (725px) */
  titleT: number;
  titleOpacity: number;
  /** 顶部 S 曲线连续宽度 24px -> 68px */
  curveWidth: number;
  /** 顶部左凸耳锁定宽度（全站 5 页统一，常规/全屏严格等于舞台总宽 25%） */
  leftEarWidth: number;
  /** 顶部右凸耳锁定宽度（全站 5 页统一，常规/全屏严格等于舞台总宽 25%） */
  rightEarWidth: number;
  /** 外框槽边距 7px -> 10px */
  framePadX: number;
  framePadTop: number;
  /** 导航胶囊尺寸（从正圆无缝揉成图文胶囊） */
  navHeight: number;
  navGap: number;
  /** 顶栏操作与窗口按钮尺寸 30px -> 34px */
  buttonSize: number;
  iconSize: number;
  /** 侧栏允许展开开关（< 900px 时弹性收起并锁定，拉宽后自动平滑展开） */
  sidebarAllowed: boolean;
}

export function computeWindowFluid(
  width: number,
  windowControlsSide: WindowControlsSide = getShellCapabilities().windowControlsSide,
): WindowFluidMetrics {
  const viewportWidth = Math.max(0, Math.round(width));
  const isMobile = viewportWidth < MOBILE_BREAKPOINT_PX;
  const inspectorTier = resolveInspectorTier(viewportWidth);
  const w = Math.max(480, width);
  const fluidT = progress(w, 560, 1260);
  const labelT = progress(w, 1060, 1320);
  const labelOpacity = smoothstep(progress(w, 1095, 1295));
  const titleT = progress(w, 595, 725);
  const titleOpacity = smoothstep(progress(w, 620, 710));
  const framePadX = round1(lerp(7, 10, fluidT));
  const framePadTop = round1(lerp(6, 8, fluidT));

  const stageW = Math.max(480, w - framePadX * 2);
  const quarter = stageW * 0.25;

  let leftEarWidth: number;
  let rightEarWidth: number;
  if (windowControlsSide === "left") {
    // 窗口按钮位于左耳（macOS）时将重容量底线分配给左耳（3-4 枚窗口钮 + 标题 + leftSlot），右耳仅承托 3 枚操作钮
    const leftFloor = lerp(262, 316, progress(w, 560, 1050));
    leftEarWidth = round1(Math.max(quarter, leftFloor));
    const rightSymmetricT = smoothstep(progress(w, 560, 1120));
    rightEarWidth = round1(w >= 1120 ? quarter : lerp(116, quarter, rightSymmetricT));
  } else {
    // 右耳：全屏与常规宽窗严格 25%，窄窗按「工作页」满载 6 钮底线平滑承托（不随页面变化）
    const rightFloor = lerp(222, 252, progress(w, 560, 1028));
    rightEarWidth = round1(Math.max(quarter, rightFloor));

    // 左耳：常规/全屏严格 25% 与右耳对称，窄窗平滑让渡空间给中间 5 胶囊（不随字数/图标数变化）
    const leftSymmetricT = smoothstep(progress(w, 560, 1028));
    leftEarWidth = round1(w >= 1028 ? quarter : lerp(84, quarter, leftSymmetricT));
  }

  return {
    width: w,
    viewportWidth,
    isMobile,
    inspectorTier,
    fluidT,
    labelT,
    labelOpacity,
    titleT,
    titleOpacity,
    curveWidth: round1(lerp(24, 68, fluidT)),
    leftEarWidth,
    rightEarWidth,
    framePadX,
    framePadTop,
    navHeight: round1(lerp(32, 38, fluidT)),
    navGap: round1(lerp(4, 8, fluidT)),
    buttonSize: round1(lerp(30, 34, fluidT)),
    iconSize: round1(lerp(17, 19, fluidT)),
    sidebarAllowed: w >= SIDEBAR_UNLOCK_MIN_WIDTH,
  };
}

export function useWindowFluid(
  windowControlsSide: WindowControlsSide = getShellCapabilities().windowControlsSide,
): WindowFluidMetrics {
  const [metrics, setMetrics] = useState<WindowFluidMetrics>(() =>
    computeWindowFluid(typeof window !== "undefined" ? window.innerWidth : 1200, windowControlsSide),
  );

  useEffect(() => {
    let rafId = 0;
    function schedule() {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        const nextWidth = window.innerWidth;
        setMetrics((prev) => {
          const next = computeWindowFluid(nextWidth, windowControlsSide);
          return prev.viewportWidth === next.viewportWidth &&
            prev.inspectorTier === next.inspectorTier &&
            prev.leftEarWidth === next.leftEarWidth &&
            prev.rightEarWidth === next.rightEarWidth
            ? prev
            : next;
        });
      });
    }
    window.addEventListener("resize", schedule, { passive: true });
    window.addEventListener("orientationchange", schedule);
    schedule();
    return () => {
      window.removeEventListener("resize", schedule);
      window.removeEventListener("orientationchange", schedule);
      if (rafId) window.cancelAnimationFrame(rafId);
    };
  }, [windowControlsSide]);

  return metrics;
}
