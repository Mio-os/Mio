import type { AppIconComponent, AppIconSlotProps } from "../../../icons/AppIcons";

export interface NeumorphismCircleSpec {
  readonly cx: number;
  readonly cy: number;
  readonly r: number;
  readonly filled?: boolean;
}

export interface NeumorphismRectSpec {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
  readonly rx?: number;
}

export type NeumorphismIconSpec =
  | string
  | {
      readonly paths: readonly string[];
      readonly circles?: readonly NeumorphismCircleSpec[];
      readonly rects?: readonly NeumorphismRectSpec[];
    };

/**
 * 纯新拟态（`mio_neumorphism`）2.0px 柔厚浮雕线条图标工厂（24×24，圆润端点与转角）：
 * - 统一采用 `strokeWidth={2}`、`strokeLinecap="round"`、`strokeLinejoin="round"` 匹配哑光压模母板体量；
 * - 严格剥离 `absoluteStrokeWidth` 防止非法 DOM 属性告警，并统一将 `size` 映射为 `width`/`height`。
 */
export function createNeumorphismIcon(
  name: string,
  spec: NeumorphismIconSpec,
): AppIconComponent {
  const paths = typeof spec === "string" ? [spec] : spec.paths;
  const circles = typeof spec === "string" ? undefined : spec.circles;
  const rects = typeof spec === "string" ? undefined : spec.rects;

  function NeumorphismIcon({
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
        strokeWidth={strokeWidth ?? 2}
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
          />
        ))}
        {paths.map((d, idx) => (
          <path key={`p-${idx}`} d={d} />
        ))}
        {circles?.map((c, idx) => (
          <circle
            key={`c-${idx}`}
            cx={c.cx}
            cy={c.cy}
            r={c.r}
            fill={c.filled ? "currentColor" : "none"}
            stroke={c.filled ? "none" : "currentColor"}
          />
        ))}
      </svg>
    );
  }

  NeumorphismIcon.displayName = `NeumorphismIcons.${name}`;
  return NeumorphismIcon;
}
