import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { resolveProviderBrandAsset } from "@/designsystem/icons/providerBrandAssets";
import { useThemeStore } from "@/store/themeStore";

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
 * 优先级：图片头像 → 提供商/模型品牌 SVG → 圆形首字底盘。默认圆形（`rounded-full`）。
 */
export function EntityIcon({
  name,
  image,
  brandType,
  modelWireId,
  size = 40,
  shape = "circle",
  accent = false,
  className = "",
}: EntityIconProps) {
  // 订阅明暗模式变化，确保单色剪影 SVG 在切换深/浅色时实时反色
  useThemeStore((s) => s.colorMode);
  const isDark =
    typeof document !== "undefined" && document.documentElement.dataset.mode === "dark";

  const radiusClass = shape === "circle" ? "rounded-full" : "rounded-[12px]";
  const fontSize = Math.round(size * 0.42);
  const imgSrc = image?.trim() || "";
  const isImageUrl = /^(https?:\/\/|data:image\/|\/)/i.test(imgSrc);
  const providerAsset =
    !isImageUrl && brandType === "provider" ? resolveProviderBrandAsset(name) : null;

  return (
    <span
      style={{
        width: size,
        height: size,
        fontSize,
        boxShadow: "var(--mio-highlight-top), 0 1px 4px rgba(0,0,0,0.08)",
      }}
      className={`inline-flex shrink-0 select-none items-center justify-center overflow-hidden font-semibold ${radiusClass} ${
        accent
          ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
          : "border border-[var(--mio-border)]/75 bg-[var(--mio-surface)] text-[var(--mio-text)]"
      } ${className}`}
    >
      {isImageUrl ? (
        <img src={imgSrc} alt={name} draggable={false} className="h-full w-full object-cover" />
      ) : providerAsset ? (
        <img
          src={`/icons/provider/${providerAsset.file}`}
          alt={name}
          draggable={false}
          className={`h-[62%] w-[62%] select-none object-contain ${
            providerAsset.monochrome && isDark ? "invert" : ""
          }`}
        />
      ) : modelWireId || brandType === "model" ? (
        <ModelBrandIcon wireId={modelWireId} name={name} className="h-[60%] w-[60%]" />
      ) : (
        <span>{fallbackInitial(name)}</span>
      )}
    </span>
  );
}
