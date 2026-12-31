/**
 * 桌面端静态资源唯一路径派发器（归属 `designsystem/assets/`）：
 * 所有 `public/` 下的模型品牌 SVG、提供商品牌 SVG、内置伙伴精灵图与图标统一经此解析，
 * 严禁业务组件散写 `/icons/...` 或 `/pet_packs/...` 路径前缀。
 */

function normalizedBaseUrl(): string {
  const raw =
    typeof import.meta !== "undefined" &&
    import.meta.env &&
    typeof import.meta.env.BASE_URL === "string"
      ? import.meta.env.BASE_URL
      : "/";
  return raw.endsWith("/") ? raw : `${raw}/`;
}

export function resolveModelIconUrl(fileName: string): string {
  return `${normalizedBaseUrl()}icons/model/${fileName}`;
}

export function resolveProviderIconUrl(fileName: string): string {
  return `${normalizedBaseUrl()}icons/provider/${fileName}`;
}

export function resolvePetPackSpriteUrl(fileName: string): string {
  return `${normalizedBaseUrl()}pet_packs/${fileName}`;
}

export function resolveFaviconUrl(): string {
  return `${normalizedBaseUrl()}favicon.svg`;
}
