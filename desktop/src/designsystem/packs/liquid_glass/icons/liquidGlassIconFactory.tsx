import type { AppIconComponent, AppIconSlotProps } from "../../../icons/AppIcons";

export type LiquidGlassIconSpec =
  | string
  | {
      readonly paths?: readonly string[];
      readonly circles?: readonly {
        readonly cx: number;
        readonly cy: number;
        readonly r: number;
      }[];
      readonly rects?: readonly {
        readonly x: number;
        readonly y: number;
        readonly width: number;
        readonly height: number;
        readonly rx?: number;
        readonly ry?: number;
      }[];
    };

/**
 * 液态玻璃（`mio_liquid_glass`）纯内联 SVG 光学细线图标工厂（1.6px SF 风格精密光学线）：
 * - 严格剥离 `absoluteStrokeWidth` 与外部 `strokeWidth`，维持全包统一的 1.6px 光学细线与零 React DOM 告警；
 * - 统一映射 `width={width ?? size ?? "1em"}` / `height={height ?? size ?? "1em"}`、`viewBox="0 0 24 24"`、`fill="none"`。
 */
export function createLiquidGlassIcon(
  name: string,
  spec: LiquidGlassIconSpec,
): AppIconComponent {
  const paths = typeof spec === "string" ? [spec] : (spec.paths ?? []);
  const circles = typeof spec === "string" ? undefined : spec.circles;
  const rects = typeof spec === "string" ? undefined : spec.rects;

  function LiquidGlassIcon({
    size,
    width,
    height,
    strokeWidth: _strokeWidth,
    absoluteStrokeWidth: _absoluteStrokeWidth,
    ...rest
  }: AppIconSlotProps) {
    return (
      <svg
        viewBox="0 0 24 24"
        width={width ?? size ?? "1em"}
        height={height ?? size ?? "1em"}
        fill="none"
        stroke="currentColor"
        strokeWidth={1.6}
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
        focusable="false"
        {...rest}
      >
        {paths.map((d, idx) => (
          <path key={idx} d={d} />
        ))}
        {circles?.map((c, idx) => (
          <circle key={`c-${idx}`} cx={c.cx} cy={c.cy} r={c.r} />
        ))}
        {rects?.map((r, idx) => (
          <rect
            key={`r-${idx}`}
            x={r.x}
            y={r.y}
            width={r.width}
            height={r.height}
            rx={r.rx}
            ry={r.ry}
          />
        ))}
      </svg>
    );
  }

  LiquidGlassIcon.displayName = `LiquidGlassIcons.${name}`;
  return LiquidGlassIcon;
}
