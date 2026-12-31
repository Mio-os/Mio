import { memo } from "react";
import {
  BRAND_SPRITE_FINGERPRINT,
  BRAND_SPRITE_IDS,
  BRAND_SPRITE_SVG,
} from "virtual:mio-brand-sprite";

export { BRAND_SPRITE_FINGERPRINT, BRAND_SPRITE_IDS };

export function brandSymbolId(category: "model" | "provider", fileName: string): string {
  const stem = fileName.replace(/\.svg$/i, "");
  return `mio-brand-${category}-${stem}`;
}

/**
 * 隐藏式品牌 SVG Symbol Sprite 宿主：
 * 挂载一次即可让全站 `ModelBrandIcon` / `EntityIcon` 通过 `<svg><use href="#..." /></svg>`
 * 零网络 I/O 渲染全部 82 枚内置模型与提供商品牌图标；使用 0×0 绝对定位而非 `display: none`，
 * 确保 Chromium/WebView2 跨 `<use>` 正确解析 `<defs>` 中的渐变、滤镜与遮罩。
 */
export const BrandSpriteHost = memo(function BrandSpriteHost() {
  return (
    <svg
      data-mio-brand-sprite="true"
      aria-hidden="true"
      focusable="false"
      style={{
        position: "absolute",
        width: 0,
        height: 0,
        overflow: "hidden",
        pointerEvents: "none",
      }}
      dangerouslySetInnerHTML={{ __html: BRAND_SPRITE_SVG }}
    />
  );
});
