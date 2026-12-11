import { useId } from "react";
import {
  GRADIENT_PRESETS,
  resolveEffectiveBgImage,
  usePreferencesStore,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

export interface ClipPillRect {
  x: number;
  y: number;
  width: number;
  height: number;
  rx: number;
}

export interface CanvasClipGeometry {
  width: number;
  height: number;
  leftEarRight: number;
  rightEarLeft: number;
  curveWidth: number;
  navPills: readonly ClipPillRect[];
}

const OUTER_RADIUS = 20;
const NOTCH_DEPTH = 54;

function useIsDarkMode(): boolean {
  const colorMode = useThemeStore((s) => s.colorMode);
  return (
    colorMode === "dark" ||
    (colorMode === "system" &&
      typeof window !== "undefined" &&
      window.matchMedia("(prefers-color-scheme: dark)").matches)
  );
}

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

/**
 * 外框与顶部凹槽槽底（Layer -1）：
 * - 主题默认 / 纯色模式：严格走当前主题色板 `--mio-folder-trough`；
 * - 渐变 / 本地或网络壁纸模式：拿同一份渐变或壁纸做重度柔光模糊 + 柔和压暗，作为沉浸氛围槽底。
 */
export function TroughAmbientBackdrop() {
  const prefs = usePreferencesStore();
  const isDark = useIsDarkMode();
  const activeGradient =
    GRADIENT_PRESETS.find((g) => g.id === prefs.bgGradientId) ?? GRADIENT_PRESETS[0];
  const activeImageUrl = prefs.bgMode === "image" ? resolveEffectiveBgImage(prefs) : "";

  const isAmbientGradient = prefs.bgMode === "gradient";
  const isAmbientImage = prefs.bgMode === "image" && Boolean(activeImageUrl);

  return (
    <div
      aria-hidden="true"
      className="pointer-events-none absolute inset-0 z-0 overflow-hidden bg-[var(--mio-folder-trough)]"
    >
      {isAmbientGradient && (
        <>
          <div
            style={{
              background: isDark ? activeGradient.darkCss : activeGradient.lightCss,
              filter: "blur(24px) saturate(130%)",
            }}
            className="absolute inset-0 scale-[1.12]"
          />
          <div
            style={{
              background: isDark ? "rgba(0, 0, 0, 0.34)" : "rgba(24, 20, 16, 0.14)",
            }}
            className="absolute inset-0"
          />
        </>
      )}

      {isAmbientImage && (
        <>
          <img
            src={activeImageUrl}
            alt=""
            style={{
              opacity: Math.min(1, Math.max(0.28, prefs.bgOpacity * 0.92)),
              filter: "blur(28px) saturate(138%)",
            }}
            className="h-full w-full scale-[1.15] object-cover"
          />
          <div
            style={{
              background: isDark ? "rgba(0, 0, 0, 0.42)" : "rgba(24, 20, 16, 0.18)",
            }}
            className="absolute inset-0"
          />
        </>
      )}
    </div>
  );
}

interface ClippedCanvasBackdropProps {
  geometry: CanvasClipGeometry;
}

/**
 * 全应用唯一底层整幅背景画布（Layer 0）：
 * 无论默认主题、纯色、渐变或本地高清壁纸，均作为一整张完整画面铺满整个窗口，
 * 再由单一 SVG clipPath 同时剪裁出「主体双凸耳画布 + 顶部 5 枚导航胶囊」：
 * 只有 5 枚胶囊外围与凹槽空余处才会露出外框槽底，实现同源无痕穿透。
 */
export function ClippedCanvasBackdrop({ geometry }: ClippedCanvasBackdropProps) {
  const clipId = useId().replace(/:/g, "");
  const prefs = usePreferencesStore();
  const isDark = useIsDarkMode();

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

  const hairlineStroke = isDark
    ? "color-mix(in srgb, var(--mio-border) 88%, rgba(255, 255, 255, 0.12))"
    : "color-mix(in srgb, var(--mio-border) 92%, rgba(20, 18, 15, 0.08))";

  return (
    <>
      {/* Layer 0：被统一剪裁的整幅底层背景（双凸耳 + 顶部 5 胶囊 + 主内容区同源一体） */}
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

      {/* 单一非零尺寸 SVG 同时承载整幅 clipPath 定义（主体 + 5 胶囊）与走色板的 1px 雕刻描边 */}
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
              {geometry.navPills.map((p, idx) => (
                <rect
                  key={idx}
                  x={p.x}
                  y={p.y}
                  width={p.width}
                  height={p.height}
                  rx={p.rx}
                  ry={p.rx}
                />
              ))}
            </clipPath>
          </defs>
          <path
            d={clipPathD}
            fill="none"
            style={{ stroke: hairlineStroke }}
            strokeWidth="1"
          />
          {geometry.navPills.map((p, idx) => (
            <rect
              key={idx}
              x={p.x + 0.5}
              y={p.y + 0.5}
              width={Math.max(0, p.width - 1)}
              height={Math.max(0, p.height - 1)}
              rx={Math.max(0, p.rx - 0.5)}
              ry={Math.max(0, p.rx - 0.5)}
              fill="none"
              style={{ stroke: hairlineStroke }}
              strokeWidth="1"
            />
          ))}
        </svg>
      )}
    </>
  );
}
