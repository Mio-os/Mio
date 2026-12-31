import type { AppIconComponent, AppIconSlotProps } from "../../../../icons/AppIcons";

export interface EinkIconCircle {
  readonly cx: number;
  readonly cy: number;
  readonly r: number;
  readonly fill?: "currentColor" | "none";
}

export interface EinkIconRect {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
  readonly rx?: number;
}

export interface EinkIconSpec {
  readonly paths?: readonly string[];
  readonly circles?: readonly EinkIconCircle[];
  readonly rects?: readonly EinkIconRect[];
}

/**
 * 电子墨水屏（`dev_eink`）纯内联 SVG 图标工厂（1.35px 锐利墨水笔尖细线语言）：
 * - 统一 `viewBox="0 0 24 24"`、`fill="none"`、`stroke="currentColor"`、`strokeLinecap="butt"`、`strokeLinejoin="miter"`、`strokeWidth={1.35}`；
 * - 严格剥离 `absoluteStrokeWidth`、映射 `size` -> `width`/`height`，低墨量高清晰电子纸几何。
 */
export function createEinkIcon(name: string, spec: EinkIconSpec): AppIconComponent {
  const { paths, circles, rects } = spec;

  function EinkIcon({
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
        strokeWidth={strokeWidth ?? 1.35}
        strokeLinecap="butt"
        strokeLinejoin="miter"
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

  EinkIcon.displayName = `EinkIcons.${name}`;
  return EinkIcon;
}
