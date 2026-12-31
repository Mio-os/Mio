import type { AppIconComponent, AppIconSlotProps } from "../../../icons/AppIcons";

export interface FluidIconCircle {
  readonly cx: number;
  readonly cy: number;
  readonly r: number;
  readonly fill?: "currentColor" | "none";
}

export interface FluidIconRect {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
  readonly rx?: number;
  readonly ry?: number;
}

export type FluidIconSpec =
  | string
  | {
      readonly paths?: readonly string[];
      readonly circles?: readonly FluidIconCircle[];
      readonly rects?: readonly FluidIconRect[];
    };

/**
 * Mio 流体画框（`mio_fluid`）纯内联 SVG 图标工厂（1.8px 人文圆端柔线图标语言）：
 * - 统一 `viewBox="0 0 24 24"`、`fill="none"`、`stroke="currentColor"`、`strokeLinecap="round"`、`strokeLinejoin="round"`；
 * - 严格剥离 Lucide 专属 `absoluteStrokeWidth` 防止 React 非法 DOM 属性告警；
 * - 统一映射 `size` 至 `width` / `height`，默认回退 `"1em"` 以无缝承接 `h-* w-*` 尺寸类。
 */
export function createFluidIcon(name: string, spec: FluidIconSpec): AppIconComponent {
  const paths = typeof spec === "string" ? [spec] : spec.paths;
  const circles = typeof spec === "string" ? undefined : spec.circles;
  const rects = typeof spec === "string" ? undefined : spec.rects;

  function FluidIcon({
    size,
    width,
    height,
    strokeWidth,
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
        strokeWidth={strokeWidth ?? 1.8}
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
        focusable="false"
        {...rest}
      >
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
        {circles?.map((c, idx) => (
          <circle
            key={`c-${idx}`}
            cx={c.cx}
            cy={c.cy}
            r={c.r}
            fill={c.fill === "currentColor" ? "currentColor" : "none"}
            stroke={c.fill === "currentColor" ? "none" : "currentColor"}
          />
        ))}
        {paths?.map((d, idx) => (
          <path key={`p-${idx}`} d={d} />
        ))}
      </svg>
    );
  }

  FluidIcon.displayName = `FluidIcons.${name}`;
  return FluidIcon;
}
