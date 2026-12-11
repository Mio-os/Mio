import { useEffect, useState } from "react";

/**
 * 桌面端窗口三档响应式断点（对齐 Codex / Antigravity / Linear 窄窗交互惯例）：
 * - `wide`    (>= 1180px): 宽窗完整态 — 宽双凸耳 + 图文 5 页签 + 侧栏自由开关
 * - `compact` (900..1179px): 中窗紧凑态 — 紧贴双凸耳 + 全图标 5 页签（零截断）+ 侧栏可展开
 * - `narrow`  (< 900px): 窄窗极简态 — 侧栏强制收起且锁定（须拉宽后展开）+ 紧凑 5 图标 + 纯净聊天与右上角功能
 */
export type WindowTier = "wide" | "compact" | "narrow";

export const WINDOW_NARROW_MAX = 899;
export const WINDOW_WIDE_MIN = 1180;
export const WINDOW_ULTRA_NARROW_MAX = 659;

export interface WindowLayoutMetrics {
  width: number;
  tier: WindowTier;
  isNarrow: boolean;
  isUltraNarrow: boolean;
  isWide: boolean;
}

function computeMetrics(width: number): WindowLayoutMetrics {
  const tier: WindowTier =
    width >= WINDOW_WIDE_MIN ? "wide" : width <= WINDOW_NARROW_MAX ? "narrow" : "compact";
  return {
    width,
    tier,
    isNarrow: tier === "narrow",
    isUltraNarrow: width <= WINDOW_ULTRA_NARROW_MAX,
    isWide: tier === "wide",
  };
}

export function useWindowTier(): WindowLayoutMetrics {
  const [metrics, setMetrics] = useState<WindowLayoutMetrics>(() =>
    computeMetrics(typeof window !== "undefined" ? window.innerWidth : 1200),
  );

  useEffect(() => {
    function handleResize() {
      const next = computeMetrics(window.innerWidth);
      setMetrics((prev) =>
        prev.tier === next.tier &&
        prev.isUltraNarrow === next.isUltraNarrow &&
        Math.abs(prev.width - next.width) < 4
          ? prev
          : next,
      );
    }
    window.addEventListener("resize", handleResize);
    handleResize();
    return () => window.removeEventListener("resize", handleResize);
  }, []);

  return metrics;
}
