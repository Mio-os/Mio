import type { AppIconComponent, AppIconSlotProps } from "../../../icons/AppIcons";

export type M3eIconSpec =
  | string
  | {
      readonly paths: readonly string[];
      readonly circles?: readonly { readonly cx: number; readonly cy: number; readonly r: number }[];
      readonly fillRule?: "nonzero" | "evenodd";
    };

/**
 * Material 3 Expressive（`mio_m3e`）纯内联 SVG 图标工厂（Material Symbols Rounded 24×24）：
 * - 严格解构剥离 Lucide 专属 `absoluteStrokeWidth` 与 `strokeWidth`，确保 React 零 DOM 非法属性告警；
 * - 统一映射 `width={width ?? size ?? "1em"}` / `height={height ?? size ?? "1em"}`、`viewBox="0 0 24 24"`、`fill="currentColor"`。
 */
export function createM3eIcon(name: string, spec: M3eIconSpec): AppIconComponent {
  const paths = typeof spec === "string" ? [spec] : spec.paths;
  const circles = typeof spec === "string" ? undefined : spec.circles;
  const fillRule = typeof spec === "string" ? undefined : spec.fillRule;

  function M3eIcon({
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
        fill="currentColor"
        aria-hidden="true"
        focusable="false"
        {...rest}
      >
        {paths.map((d, idx) => (
          <path key={idx} d={d} fillRule={fillRule} />
        ))}
        {circles?.map((c, idx) => (
          <circle key={`c-${idx}`} cx={c.cx} cy={c.cy} r={c.r} />
        ))}
      </svg>
    );
  }

  M3eIcon.displayName = `M3eIcons.${name}`;
  return M3eIcon;
}
