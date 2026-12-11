import { useId } from "react";
import {
  GRADIENT_PRESETS,
  resolveEffectiveBgImage,
  usePreferencesStore,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

export interface CanvasClipGeometry {
  width: number;
  height: number;
  leftEarRight: number;
  rightEarLeft: number;
  curveWidth: number;
}

const OUTER_RADIUS = 20;
const NOTCH_DEPTH = 54;

/**
 * 计算整幅剪裁画布的唯一闭合 SVG 轮廓路径（含左右双凸耳、动态连续 S 曲线凹槽与四角 20px 圆角）。
 */
export function buildClippedCanvasPath(g: CanvasClipGeometry): string {
  const { width: w, height: h, curveWidth: cw } = g;
  if (w < 120 || h < 120) return "";

  const r = Math.min(OUTER_RADIUS, w / 4, h / 4);
  // 确保左右 S 曲线在任意极端窄窗下都不会互相交叉
  const maxEarSpan = Math.max(r + 8, w / 2 - cw - 8);
  const xL = Math.max(r + 4, Math.min(g.leftEarRight, maxEarSpan));
  const xR = Math.min(w - r - 4, Math.max(g.rightEarLeft, w - maxEarSpan));
  const cp = cw * 0.47;

  return [
    `M ${r} 0`,
    `L ${xL.toFixed(1)} 0`,
    `C ${(xL + cp).toFixed(1)} 0, ${(xL + cp).toFixed(1)} ${NOTCH_DEPTH}, ${(xL + cw).toFixed(1)} ${NOTCH_DEPTH}`,
    `L ${(xR - cw).toFixed(1)} ${NOTCH_DEPTH}`,
    `C ${(xR - cp).toFixed(1)} ${NOTCH_DEPTH}, ${(xR - cp).toFixed(1)} 0, ${xR.toFixed(1)} 0`,
    `L ${(w - r).toFixed(1)} 0`,
    `A ${r} ${r} 0 0 1 ${w.toFixed(1)} ${r}`,
    `L ${w.toFixed(1)} ${(h - r).toFixed(1)}`,
    `A ${r} ${r} 0 0 1 ${(w - r).toFixed(1)} ${h.toFixed(1)}`,
    `L ${r} ${h.toFixed(1)}`,
    `A ${r} ${r} 0 0 1 0 ${(h - r).toFixed(1)}`,
    `L 0 ${r}`,
    `A ${r} ${r} 0 0 1 ${r} 0`,
    "Z",
  ].join(" ");
}

interface ClippedCanvasBackdropProps {
  geometry: CanvasClipGeometry;
}

/**
 * 全应用唯一底层整幅背景画布（Layer 0）：
 * 无论默认主题、纯色、渐变或本地高清壁纸，均作为一整张完整画面铺满整个窗口，
 * 再由单一 SVG clipPath 剪裁出顶部双凸耳与凹槽轮廓，彻底消除双凸耳与正文区的拼接色差。
 */
export function ClippedCanvasBackdrop({ geometry }: ClippedCanvasBackdropProps) {
  const clipId = useId().replace(/:/g, "");
  const prefs = usePreferencesStore();
  const colorMode = useThemeStore((s) => s.colorMode);

  const isDark =
    colorMode === "dark" ||
    (colorMode === "system" &&
      typeof window !== "undefined" &&
      window.matchMedia("(prefers-color-scheme: dark)").matches);

  const activeGradient =
    GRADIENT_PRESETS.find((g) => g.id === prefs.bgGradientId) ?? GRADIENT_PRESETS[0];
  const activeImageUrl = prefs.bgMode === "image" ? resolveEffectiveBgImage(prefs) : "";

  const clipPathD = buildClippedCanvasPath(geometry);
  const hasClip = Boolean(clipPathD);

  const customFillStyle =
    prefs.bgMode === "solid"
      ? { background: prefs.bgSolidColor }
      : prefs.bgMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  return (
    <>
      {/* Layer 0：被统一剪裁的整幅底层背景（双凸耳 + 主内容区同源一体） */}
      <div
        aria-hidden="true"
        data-bg-mode={prefs.bgMode}
        style={{
          ...(customFillStyle ?? {}),
          clipPath: hasClip ? `url(#${clipId})` : undefined,
        }}
        className={`pointer-events-none absolute inset-0 z-0 overflow-hidden ${
          hasClip ? "" : "rounded-[20px]"
        } ${prefs.bgMode === "default" || prefs.bgMode === "image" ? "mio-bg-canvas" : ""}`}
      >
        {activeImageUrl && (
          <img
            src={activeImageUrl}
            alt=""
            style={{ opacity: prefs.bgOpacity }}
            className="h-full w-full object-cover"
          />
        )}
      </div>

      {/* 单一非零尺寸 SVG 同时承载 clipPath 定义与 1px 雕刻边缘描边，规避 0x0 SVG 裁剪隐患 */}
      {hasClip && (
        <svg
          aria-hidden="true"
          width={geometry.width}
          height={geometry.height}
          viewBox={`0 0 ${geometry.width} ${geometry.height}`}
          className="pointer-events-none absolute inset-0 z-30"
        >
          <defs>
            <clipPath id={clipId} clipPathUnits="userSpaceOnUse">
              <path d={clipPathD} />
            </clipPath>
          </defs>
          <path
            d={clipPathD}
            fill="none"
            stroke={isDark ? "rgba(255, 255, 255, 0.085)" : "rgba(38, 34, 28, 0.08)"}
            strokeWidth="1"
          />
        </svg>
      )}
    </>
  );
}
