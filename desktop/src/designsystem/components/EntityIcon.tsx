import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";

export type EntityIconShape = "circle" | "rounded";

interface EntityIconProps {
  name: string;
  image?: string | null;
  modelWireId?: string;
  size?: number;
  shape?: EntityIconShape;
  accent?: boolean;
  className?: string;
}

function fallbackInitial(name: string): string {
  const clean = name.trim();
  if (!clean) return "W";
  return clean.slice(0, 1).toUpperCase();
}

/**
 * 全站唯一实体图标派发器（1:1 对齐安卓 `client/designsystem/.../EntityIcon.kt`）：
 * 优先级：图片头像 → 模型品牌 SVG → 圆形首字底盘。默认圆形（`rounded-full`）。
 */
export function EntityIcon({
  name,
  image,
  modelWireId,
  size = 40,
  shape = "circle",
  accent = false,
  className = "",
}: EntityIconProps) {
  const radiusClass = shape === "circle" ? "rounded-full" : "rounded-[12px]";
  const fontSize = Math.round(size * 0.42);
  const imgSrc = image?.trim() || "";
  const isImageUrl = /^(https?:\/\/|data:image\/|\/)/i.test(imgSrc);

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
      ) : modelWireId ? (
        <ModelBrandIcon wireId={modelWireId} name={name} className="h-[58%] w-[58%]" />
      ) : (
        <span>{fallbackInitial(name)}</span>
      )}
    </span>
  );
}
