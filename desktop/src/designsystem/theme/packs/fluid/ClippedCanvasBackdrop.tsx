import { useId, type ReactNode } from "react";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import { resolveGradientPreset } from "../../gradients";
import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX, Z_CLASS } from "../../layers";
import type { ShellBackgroundState } from "../../shellContracts";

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
  outerRadius?: number;
  notchDepth?: number;
  navPills: readonly ClipPillRect[];
}

/**
 * 计算整幅剪裁画布的唯一闭合 SVG 轮廓路径（含左右双凸耳、动态连续 S 曲线凹槽与骨相外圆角）。
 */
export function buildClippedCanvasPath(g: CanvasClipGeometry): string {
  const { width: w, height: h, curveWidth: cw } = g;
  if (w < 120 || h < 120) return "";

  const outerRadius = g.outerRadius ?? FRAME_OUTER_RADIUS_PX;
  const notchDepth = g.notchDepth ?? TOP_BAR_HEIGHT_PX;
  const r = Math.min(outerRadius, w / 4, h / 4);
  // 确保左右 S 曲线在任意极端窄窗下都不会互相交叉
  const maxEarSpan = Math.max(r + 8, w / 2 - cw - 8);
  const xL = Math.max(r + 4, Math.min(g.leftEarRight, maxEarSpan));
  const xR = Math.min(w - r - 4, Math.max(g.rightEarLeft, w - maxEarSpan));
  const cp = cw * 0.47;

  return [
    `M ${r} 0`,
    `L ${xL.toFixed(1)} 0`,
    `C ${(xL + cp).toFixed(1)} 0, ${(xL + cp).toFixed(1)} ${notchDepth}, ${(xL + cw).toFixed(1)} ${notchDepth}`,
    `L ${(xR - cw).toFixed(1)} ${notchDepth}`,
    `C ${(xR - cp).toFixed(1)} ${notchDepth}, ${(xR - cp).toFixed(1)} 0, ${xR.toFixed(1)} 0`,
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
 * 外框与顶部凹槽槽底（Layer -1，纯 Props 视觉层）：
 * - 主题默认 / 纯色模式：严格走当前主题色板 `--mio-folder-trough`；
 * - 渐变 / 本地或网络壁纸模式：拿同一份渐变或壁纸做重度柔光模糊 + 柔和压暗，作为沉浸氛围槽底。
 */
export function TroughAmbientBackdrop({ background }: { background: ShellBackgroundState }) {
  const activeGradient = resolveGradientPreset(background.bgGradientId);
  const activeImageUrl = background.activeImageUrl;

  const isAmbientGradient = background.bgMode === "gradient";
  const isAmbientImage = background.bgMode === "image" && Boolean(activeImageUrl);

  return (
    <div
      aria-hidden="true"
      className={`pointer-events-none absolute inset-0 ${Z_CLASS.canvas} select-none overflow-hidden bg-[var(--mio-folder-trough)]`}
    >
      {isAmbientGradient && (
        <>
          <div
            style={{
              background: background.isDark ? activeGradient.darkCss : activeGradient.lightCss,
              filter: "blur(24px) saturate(130%)",
            }}
            className="absolute inset-0 scale-[1.12]"
          />
          <div
            style={{
              background: "var(--mio-ambient-gradient-scrim)",
            }}
            className="absolute inset-0"
          />
        </>
      )}

      {isAmbientImage && (
        <>
          <ImageWithFallback
            src={activeImageUrl}
            alt=""
            draggable={false}
            style={{
              opacity: Math.min(1, Math.max(0.28, background.bgOpacity * 0.92)),
              filter: "blur(28px) saturate(138%)",
            }}
            className="h-full w-full scale-[1.15] select-none object-cover"
            fallback={null}
          />
          <div
            style={{
              background: "var(--mio-ambient-image-scrim)",
            }}
            className="absolute inset-0"
          />
        </>
      )}
    </div>
  );
}

interface ClippedCanvasStageProps {
  geometry: CanvasClipGeometry;
  background: ShellBackgroundState;
  children: ReactNode;
}

interface CanvasFillLayerProps {
  bgMode: string;
  bgOpacity: number;
  customFillStyle?: { background: string };
  activeImageUrl: string;
  clipPath?: string;
  roundedFallback?: boolean;
  zClass?: string;
}

function CanvasFillLayer({
  bgMode,
  bgOpacity,
  customFillStyle,
  activeImageUrl,
  clipPath,
  roundedFallback = false,
  zClass = "z-0",
}: CanvasFillLayerProps) {
  return (
    <div
      aria-hidden="true"
      data-bg-mode={bgMode}
      style={{
        ...(customFillStyle ?? {}),
        clipPath,
      }}
      className={`pointer-events-none absolute inset-0 ${zClass} select-none overflow-hidden ${
        roundedFallback ? "rounded-[var(--mio-frame-outer-radius)]" : ""
      } ${bgMode === "default" || bgMode === "image" ? "mio-bg-canvas" : ""}`}
    >
      {activeImageUrl && (
        <ImageWithFallback
          src={activeImageUrl}
          alt=""
          draggable={false}
          style={{ opacity: bgOpacity }}
          className="h-full w-full select-none object-cover"
          fallback={null}
        />
      )}
    </div>
  );
}

/**
 * 全应用统一异形画布舞台（Layer 2 壁纸画布 + Layer 3 全画布内容显示区 + Layer 4 画框外轮廓描边）：
 * 纯 Props 视觉层，零 store / context 依赖。
 */
export function ClippedCanvasStage({
  geometry,
  background,
  children,
}: ClippedCanvasStageProps) {
  const uid = useId().replace(/:/g, "");
  const bodyClipId = `${uid}-body`;
  const pillsClipId = `${uid}-pills`;

  const activeGradient = resolveGradientPreset(background.bgGradientId);
  const activeImageUrl = background.activeImageUrl;

  const clipPathD = buildClippedCanvasPath(geometry);
  const hasClip = Boolean(clipPathD);

  const customFillStyle =
    background.bgMode === "solid"
      ? { background: background.bgSolidColor }
      : background.bgMode === "gradient"
        ? { background: background.isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;
  const effectiveBgMode = background.bgMode;

  return (
    <>
      {/* Layer 2A：顶部导航胶囊背后透出的同源壁纸剪裁层（纯底图、无描边） */}
      {hasClip && geometry.navPills.length > 0 && (
        <CanvasFillLayer
          bgMode={effectiveBgMode}
          bgOpacity={background.bgOpacity}
          customFillStyle={customFillStyle}
          activeImageUrl={activeImageUrl}
          clipPath={`url(#${pillsClipId})`}
          zClass="z-0"
        />
      )}

      {/* Layer 2B + Layer 3：共享主体剪刀与 Backdrop Root 的全画布显示舞台 */}
      <div
        style={{
          clipPath: hasClip ? `url(#${bodyClipId})` : undefined,
        }}
        className={`absolute inset-0 ${Z_CLASS.content} overflow-hidden ${hasClip ? "" : "rounded-[var(--mio-radius-xl)]"}`}
      >
        <CanvasFillLayer
          bgMode={effectiveBgMode}
          bgOpacity={background.bgOpacity}
          customFillStyle={customFillStyle}
          activeImageUrl={activeImageUrl}
          zClass={Z_CLASS.canvas}
        />
        <div className={`relative ${Z_CLASS.content} flex h-full w-full min-h-0 min-w-0`}>
          {children}
        </div>
      </div>

      {/* Layer 4：SVG 剪刀定义 + 画框外壳专属 1px 异形外框描边 */}
      {hasClip && (
        <svg
          aria-hidden="true"
          width={geometry.width}
          height={geometry.height}
          viewBox={`0 0 ${geometry.width} ${geometry.height}`}
          className={`pointer-events-none absolute inset-0 ${Z_CLASS.frame}`}
        >
          <defs>
            <clipPath id={bodyClipId} clipPathUnits="userSpaceOnUse">
              <path d={clipPathD} />
            </clipPath>
            <clipPath id={pillsClipId} clipPathUnits="userSpaceOnUse">
              {geometry.navPills.map((p, idx) => (
                <rect
                  key={idx}
                  x={p.x + 0.5}
                  y={p.y + 0.5}
                  width={Math.max(0, p.width - 1)}
                  height={Math.max(0, p.height - 1)}
                  rx={Math.max(0, p.rx - 0.5)}
                  ry={Math.max(0, p.rx - 0.5)}
                />
              ))}
            </clipPath>
          </defs>
          <path
            d={clipPathD}
            fill="none"
            style={{ stroke: "var(--mio-frame-border)" }}
            strokeWidth="1"
          />
        </svg>
      )}
    </>
  );
}
