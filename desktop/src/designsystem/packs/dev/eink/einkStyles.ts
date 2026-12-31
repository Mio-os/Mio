import type { CSSProperties } from "react";

/**
 * 电子墨水屏（`dev_eink`）纯 TS 样式常量：
 * 严格单色灰阶、平直 1px 墨线边框、0 阴影、0 模糊、0ms 瞬时直切。
 */

export const EINK_HAIRLINE_BOX_STYLE: CSSProperties = {
  borderWidth: "1px",
  borderStyle: "solid",
  borderColor: "var(--mio-pack-eink-border)",
  boxShadow: "none",
  transition: "none",
};

export const EINK_INVERTED_BOX_STYLE: CSSProperties = {
  borderWidth: "1px",
  borderStyle: "solid",
  borderColor: "var(--mio-pack-eink-accent)",
  backgroundColor: "var(--mio-pack-eink-accent)",
  color: "var(--mio-pack-eink-accent-fg)",
  boxShadow: "none",
  transition: "none",
};

export const EINK_FLAT_SURFACE_STYLE: CSSProperties = {
  ...EINK_HAIRLINE_BOX_STYLE,
  backgroundColor: "var(--mio-pack-eink-surface)",
};
