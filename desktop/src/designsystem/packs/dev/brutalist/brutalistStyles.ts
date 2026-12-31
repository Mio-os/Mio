import type { CSSProperties } from "react";

/**
 * 粗野主义（`dev_brutalist`）纯 TS 样式常量（0px 直角、可调 2–4px 粗黑硬边框、0 模糊硬偏移阴影）。
 */

export const BRUTALIST_HARD_BORDER_STYLE: CSSProperties = {
  borderRadius: "0px",
  borderWidth: "var(--mio-pack-brutalist-border-w)",
  borderStyle: "solid",
  borderColor: "var(--mio-pack-brutalist-ink)",
};

export const BRUTALIST_HARD_SHADOW_BOX_STYLE: CSSProperties = {
  ...BRUTALIST_HARD_BORDER_STYLE,
  boxShadow: "var(--mio-pack-brutalist-shadow)",
};

export const BRUTALIST_HARD_SHADOW_SM_STYLE: CSSProperties = {
  ...BRUTALIST_HARD_BORDER_STYLE,
  boxShadow: "var(--mio-pack-brutalist-shadow-sm)",
};
