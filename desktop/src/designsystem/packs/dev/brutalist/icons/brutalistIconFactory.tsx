import type { AppIconComponent, AppIconSlotProps } from "../../../../icons/AppIcons";

export interface BrutalistIconRect {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
  readonly fill?: "currentColor" | "none";
}

export interface BrutalistIconSpec {
  readonly paths?: readonly string[];
  readonly rects?: readonly BrutalistIconRect[];
  readonly dataIconAttr?: string;
}

/**
 * 粗野主义（`dev_brutalist`）纯内联 SVG 图标工厂（2.4px 工业粗几何硬角语言）：
 * - 统一 `viewBox="0 0 24 24"`、`strokeLinecap="square"`、`strokeLinejoin="miter"`、`strokeWidth={2.4}`；
 * - 严格剥离 `absoluteStrokeWidth`、映射 `size` -> `width`/`height`；
 * - `Send` 图标保留 `data-dev-brutalist-icon="Send"` 契约属性。
 */
export function createBrutalistIcon(name: string, spec: BrutalistIconSpec): AppIconComponent {
  const { paths, rects, dataIconAttr } = spec;

  function BrutalistIcon({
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
        strokeWidth={strokeWidth ?? 2.4}
        strokeLinecap="square"
        strokeLinejoin="miter"
        aria-hidden="true"
        focusable="false"
        data-dev-brutalist-icon={dataIconAttr}
        {...rest}
      >
        {rects?.map((r, idx) => (
          <rect
            key={`r-${idx}`}
            x={r.x}
            y={r.y}
            width={r.width}
            height={r.height}
            fill={r.fill === "currentColor" ? "currentColor" : "none"}
            stroke={r.fill === "currentColor" ? "none" : "currentColor"}
          />
        ))}
        {paths?.map((d, idx) => (
          <path key={`p-${idx}`} d={d} />
        ))}
      </svg>
    );
  }

  BrutalistIcon.displayName = `BrutalistIcons.${name}`;
  return BrutalistIcon;
}
