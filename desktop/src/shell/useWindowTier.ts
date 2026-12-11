import { useEffect, useState } from "react";

/**
 * 桌面端连续流体响应式度量引擎（借鉴 Vercel Geist & Apple Fluid Navigation）：
 * 摒弃生硬的离散阶梯跳变——所有几何尺寸（S 曲线坡度、双凸耳伸展、导航文字宽度与不透明度、
 * 胶囊高宽与间距、按钮与图标尺寸、品牌字淡入淡出）均随窗口像素宽度连续线性/缓动插值。
 */
export const SIDEBAR_UNLOCK_MIN_WIDTH = 900;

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
  /** 全局流体进度 0 (560px) -> 1 (1260px) */
  fluidT: number;
  /** 中间 5 枚导航胶囊文字的连续展开进度 0 (940px) -> 1 (1180px) */
  labelT: number;
  /** 文字透明度（略晚显现、略早淡出，避免缩窄时文字被裁切） */
  labelOpacity: number;
  /** 左侧品牌标题字连续展开进度 0 (595px) -> 1 (725px) */
  titleT: number;
  titleOpacity: number;
  /** 顶部 S 曲线连续宽度 24px -> 68px */
  curveWidth: number;
  /** 双凸耳对称延伸留白（窄窗 0px，宽窗平滑伸展至 20% 宽耳比例） */
  earSpacerPx: number;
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

export function computeWindowFluid(width: number): WindowFluidMetrics {
  const w = Math.max(480, width);
  const fluidT = progress(w, 560, 1260);
  const labelT = progress(w, 940, 1180);
  const labelOpacity = smoothstep(progress(w, 975, 1155));
  const titleT = progress(w, 595, 725);
  const titleOpacity = smoothstep(progress(w, 620, 710));
  const earExpandT = smoothstep(progress(w, 960, 1320));
  const targetWideEar = Math.min(312, Math.max(256, w * 0.2));
  const earSpacerPx = round1(lerp(0, Math.max(0, targetWideEar - 196), earExpandT));

  return {
    width: w,
    fluidT,
    labelT,
    labelOpacity,
    titleT,
    titleOpacity,
    curveWidth: round1(lerp(24, 68, fluidT)),
    earSpacerPx,
    framePadX: round1(lerp(7, 10, fluidT)),
    framePadTop: round1(lerp(6, 8, fluidT)),
    navHeight: round1(lerp(32, 38, fluidT)),
    navGap: round1(lerp(4, 8, fluidT)),
    buttonSize: round1(lerp(30, 34, fluidT)),
    iconSize: round1(lerp(17, 19, fluidT)),
    sidebarAllowed: w >= SIDEBAR_UNLOCK_MIN_WIDTH,
  };
}

export function useWindowFluid(): WindowFluidMetrics {
  const [metrics, setMetrics] = useState<WindowFluidMetrics>(() =>
    computeWindowFluid(typeof window !== "undefined" ? window.innerWidth : 1200),
  );

  useEffect(() => {
    let rafId = 0;
    function schedule() {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        const nextWidth = window.innerWidth;
        setMetrics((prev) => (prev.width === nextWidth ? prev : computeWindowFluid(nextWidth)));
      });
    }
    window.addEventListener("resize", schedule, { passive: true });
    schedule();
    return () => {
      window.removeEventListener("resize", schedule);
      if (rafId) window.cancelAnimationFrame(rafId);
    };
  }, []);

  return metrics;
}
