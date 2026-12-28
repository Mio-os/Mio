import { resolveProviderIconUrl } from "../assets/assetRegistry";
import { ImageWithFallback } from "./ImageWithFallback";
import { BRAND_SPRITE_IDS, brandSymbolId } from "../icons/BrandSpriteHost";
import {
  ModelBrandIcon,
  modelFallbackLetter,
  resolveModelBrandAsset,
} from "../icons/ModelBrandIcon";
import { resolveProviderBrandAsset } from "../icons/providerBrandAssets";

export type EntityIconShape = "circle" | "rounded";
export type EntityBrandType = "provider" | "model";

interface EntityIconProps {
  name: string;
  image?: string | null;
  brandType?: EntityBrandType;
  modelWireId?: string;
  size?: number;
  shape?: EntityIconShape;
  accent?: boolean;
  /** 为 true 且命中彩色品牌 SVG 时去除外层圆形底座与阴影，避免品牌色与底座叠加；无图标回落时只渲染单层浅色圆形首字。 */
  bareBrand?: boolean;
  /** 为 true（或 brandType === "provider" 且 size <= 18）时采用平铺无边框无阴影模式。 */
  flat?: boolean;
  className?: string;
}

/** 对齐安卓 `BrandIconResolver.fallbackLetter`：取首个字母/数字/汉字作为默认圆形首字头像。 */
function fallbackInitial(name: string): string {
  const clean = name.trim();
  if (!clean) return "M";
  const hit = /[\p{L}\p{N}]/u.exec(clean);
  return (hit ? hit[0] : clean.slice(0, 1)).toUpperCase();
}

/**
 * 全站唯一实体图标派发器（1:1 对齐安卓 `client/designsystem/.../EntityIcon.kt`）：
 * 优先级：图片头像 → 提供商/模型品牌 SVG（纯 CSS 暗色反色，零 store 依赖）→ 模型/实体首字底盘。
 */
export function EntityIcon({
  name,
  image,
  brandType,
  modelWireId,
  size = 40,
  shape = "circle",
  accent = false,
  bareBrand = false,
  flat = false,
  className = "",
}: EntityIconProps) {
  const radiusClass = shape === "circle" ? "rounded-mio-pill" : "rounded-[var(--mio-radius-md)]";
  const fontSize = Math.round(size * 0.44);
  const imgSrc = image?.trim() || "";
  const isImageUrl = /^(https?:\/\/|data:image\/|blob:|\/)/i.test(imgSrc);
  const isModel = Boolean(modelWireId || brandType === "model");
  const isFlat = flat || (brandType === "provider" && size <= 18);
  const providerAsset =
    !isImageUrl && brandType === "provider" ? resolveProviderBrandAsset(name) : null;
  const providerSymbolId = providerAsset ? brandSymbolId("provider", providerAsset.file) : null;
  const modelAsset =
    !isImageUrl && !providerAsset && isModel ? resolveModelBrandAsset(modelWireId, name) : null;

  const initialNode = (
    <span>{isModel ? modelFallbackLetter(modelWireId, name) : fallbackInitial(name)}</span>
  );

  // 平铺提供商图标模式：命中品牌 SVG 时直出裸图标，无边框与阴影底座
  if (isFlat && !isImageUrl && providerAsset) {
    return (
      <span
        data-entity-icon-mode="flat-provider"
        style={{ width: size, height: size }}
        className={`inline-flex shrink-0 select-none items-center justify-center ${className}`.trim()}
      >
        {providerSymbolId && BRAND_SPRITE_IDS.has(providerSymbolId) ? (
          <svg
            aria-hidden="true"
            focusable="false"
            className={`h-full w-full shrink-0 select-none ${
              providerAsset.monochrome ? "mio-monochrome-icon" : ""
            }`}
          >
            <use href={`#${providerSymbolId}`} />
          </svg>
        ) : (
          <ImageWithFallback
            src={resolveProviderIconUrl(providerAsset.file)}
            alt={name}
            draggable={false}
            className={`h-full w-full select-none object-contain ${
              providerAsset.monochrome ? "mio-monochrome-icon" : ""
            }`}
            fallback={initialNode}
          />
        )}
      </span>
    );
  }

  // 裸品牌图标模式（如主聊天消息头模型图标）：命中品牌 SVG 时直出干净图标，不加外框底座
  if (bareBrand && modelAsset) {
    return (
      <span
        data-entity-icon-mode="bare-brand"
        style={{ width: size, height: size }}
        className={`inline-flex shrink-0 select-none items-center justify-center ${className}`.trim()}
      >
        <ModelBrandIcon wireId={modelWireId} name={name} className="h-[88%] w-[88%]" />
      </span>
    );
  }

  const iconMode = isFlat && !isImageUrl ? "flat-provider" : bareBrand ? "single-fallback" : "framed";

  return (
    <span
      data-entity-icon-mode={iconMode}
      style={{
        width: size,
        height: size,
        fontSize,
        boxShadow: bareBrand || (isFlat && !isImageUrl) ? undefined : "var(--mio-shadow-icon)",
      }}
      className={`inline-flex shrink-0 select-none items-center justify-center overflow-hidden font-semibold leading-none ${radiusClass} ${
        accent
          ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
          : isFlat && !isImageUrl
            ? "bg-[var(--mio-surface-elevated)] text-[var(--mio-text)]"
            : bareBrand
              ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
              : "border-mio-hairline border-[var(--mio-border)]/75 bg-[var(--mio-surface)] text-[var(--mio-text)]"
      } ${className}`}
    >
      {isImageUrl ? (
        <ImageWithFallback
          src={imgSrc}
          alt={name}
          draggable={false}
          className="h-full w-full object-cover"
          fallback={initialNode}
        />
      ) : providerAsset && providerSymbolId && BRAND_SPRITE_IDS.has(providerSymbolId) ? (
        <svg
          aria-hidden="true"
          focusable="false"
          className={`h-[62%] w-[62%] shrink-0 select-none ${
            providerAsset.monochrome ? "mio-monochrome-icon" : ""
          }`}
        >
          <use href={`#${providerSymbolId}`} />
        </svg>
      ) : providerAsset ? (
        <ImageWithFallback
          src={resolveProviderIconUrl(providerAsset.file)}
          alt={name}
          draggable={false}
          className={`h-[62%] w-[62%] select-none object-contain ${
            providerAsset.monochrome ? "mio-monochrome-icon" : ""
          }`}
          fallback={initialNode}
        />
      ) : modelAsset ? (
        <ModelBrandIcon wireId={modelWireId} name={name} className="h-[60%] w-[60%]" />
      ) : (
        initialNode
      )}
    </span>
  );
}
