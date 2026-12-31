import { resolveProviderIconUrl } from "../../../../assets/assetRegistry";
import { NativeButton } from "../../../../components/buttonBase";
import type { DetailPanelHeaderProps } from "../../../../components/DetailPanelHeader";
import type { EntityIconProps } from "../../../../components/EntityIcon";
import { ImageWithFallback } from "../../../../components/ImageWithFallback";
import type { InteractiveSurfaceCardProps } from "../../../../components/InteractiveSurfaceCard";
import type { ShimmerBoxProps } from "../../../../components/ShimmerBox";
import { surfaceSlotClass } from "../../../../components/Surface";
import { BRAND_SPRITE_IDS, brandSymbolId } from "../../../../icons/BrandSpriteHost";
import {
  ModelBrandIcon,
  modelFallbackLetter,
  resolveModelBrandAsset,
} from "../../../../icons/ModelBrandIcon";
import { resolveProviderBrandAsset } from "../../../../icons/providerBrandAssets";
import {
  BRUTALIST_HARD_BORDER_STYLE,
  BRUTALIST_HARD_SHADOW_SM_STYLE,
} from "../brutalistStyles";
import { BrutalistIconButton } from "../controls/BrutalistActionControls";
import { BRUTALIST_ICON_PACK } from "../icons";

const BrutalistBackIcon = BRUTALIST_ICON_PACK.Back;

function fallbackInitial(name: string): string {
  const clean = name.trim();
  if (!clean) return "M";
  const hit = /[\p{L}\p{N}]/u.exec(clean);
  return (hit ? hit[0] : clean.slice(0, 1)).toUpperCase();
}

/** 粗野主义原生详情面板顶栏：粗黑底边线 + 等宽大写标题 + 硬框返回键。 */
export function BrutalistDetailPanelHeader({
  leading,
  title,
  subtitle,
  onBack,
  backLabel = "返回",
  actions,
  className,
}: DetailPanelHeaderProps) {
  return (
    <div
      style={{
        borderBottomWidth: "var(--mio-pack-brutalist-border-w)",
        borderBottomStyle: "solid",
        borderBottomColor: "var(--mio-pack-brutalist-ink)",
      }}
      className={`flex flex-wrap items-center justify-between gap-3 pb-3.5 ${className ?? ""}`.trim()}
    >
      <div className="flex min-w-0 items-center gap-2.5">
        {onBack && (
          <BrutalistIconButton label={backLabel} size="sm" onClick={onBack}>
            <BrutalistBackIcon className="h-4 w-4" />
          </BrutalistIconButton>
        )}
        {leading && <div className="shrink-0">{leading}</div>}
        <div className="min-w-0">
          <div className="truncate text-mio-md font-extrabold uppercase tracking-wider text-[var(--mio-text)]">
            {title}
          </div>
          {subtitle && (
            <div className="mt-0.5 truncate text-mio-xs text-[var(--mio-text-muted)]">
              {subtitle}
            </div>
          )}
        </div>
      </div>
      {actions && (
        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2">{actions}</div>
      )}
    </div>
  );
}

/** 粗野主义原生交互表面卡片：0px 硬框与硬偏移阴影。 */
export function BrutalistInteractiveSurfaceCard({
  slot = "card",
  radius: _radius = "none",
  opaque = false,
  noBackdrop = false,
  pressFeedback: _pressFeedback = "none",
  type = "button",
  className = "",
  style,
  children,
  ...rest
}: InteractiveSurfaceCardProps) {
  return (
    <NativeButton
      type={type}
      data-surface-opaque={opaque ? "true" : undefined}
      data-press-feedback="none"
      style={{ ...BRUTALIST_HARD_SHADOW_SM_STYLE, ...style }}
      className={[
        surfaceSlotClass(slot),
        opaque ? "mio-surface-opaque" : "",
        noBackdrop ? "mio-no-backdrop" : "",
        "cursor-pointer rounded-none",
        className,
      ]
        .filter(Boolean)
        .join(" ")}
      {...rest}
    >
      {children}
    </NativeButton>
  );
}

/** 粗野主义原生实体图标：0px 方框硬描边，完整保留全部 `data-entity-icon-mode` 契约。 */
export function BrutalistEntityIcon({
  name,
  image,
  brandType,
  modelWireId,
  size,
  shape: _shape,
  accent = false,
  bareBrand = false,
  flat = false,
  className = "",
}: EntityIconProps) {
  const numericSize = typeof size === "number" ? size : undefined;
  const sizeDim =
    numericSize !== undefined
      ? numericSize
      : size === "chat"
        ? "var(--mio-chat-avatar-size)"
        : "var(--mio-avatar-size)";
  const fontSize =
    numericSize !== undefined
      ? Math.round(numericSize * 0.44)
      : size === "chat"
        ? "calc(var(--mio-chat-avatar-size) * 0.44)"
        : "calc(var(--mio-avatar-size) * 0.44)";
  const imgSrc = image?.trim() || "";
  const isImageUrl = /^(https?:\/\/|data:image\/|blob:|\/)/i.test(imgSrc);
  const isModel = Boolean(modelWireId || brandType === "model");
  const isFlat =
    flat || (brandType === "provider" && numericSize !== undefined && numericSize <= 18);
  const providerAsset =
    !isImageUrl && brandType === "provider" ? resolveProviderBrandAsset(name) : null;
  const providerSymbolId = providerAsset ? brandSymbolId("provider", providerAsset.file) : null;
  const modelAsset =
    !isImageUrl && !providerAsset && isModel ? resolveModelBrandAsset(modelWireId, name) : null;

  const initialNode = (
    <span>{isModel ? modelFallbackLetter(modelWireId, name) : fallbackInitial(name)}</span>
  );

  if (isFlat && !isImageUrl && providerAsset) {
    return (
      <span
        data-entity-icon-mode="flat-provider"
        style={{ width: sizeDim, height: sizeDim }}
        className={`inline-flex shrink-0 select-none items-center justify-center rounded-none ${className}`.trim()}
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

  if (bareBrand && modelAsset) {
    return (
      <span
        data-entity-icon-mode="bare-brand"
        style={{ width: sizeDim, height: sizeDim }}
        className={`inline-flex shrink-0 select-none items-center justify-center rounded-none ${className}`.trim()}
      >
        <ModelBrandIcon wireId={modelWireId} name={name} className="h-[88%] w-[88%]" />
      </span>
    );
  }

  const iconMode =
    isFlat && !isImageUrl ? "flat-provider" : bareBrand ? "single-fallback" : "framed";

  return (
    <span
      data-entity-icon-mode={iconMode}
      style={{
        width: sizeDim,
        height: sizeDim,
        fontSize,
        ...(bareBrand || (isFlat && !isImageUrl)
          ? { borderRadius: "0px" }
          : BRUTALIST_HARD_SHADOW_SM_STYLE),
      }}
      className={`inline-flex shrink-0 select-none items-center justify-center overflow-hidden rounded-none font-extrabold leading-none ${
        accent
          ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
          : isFlat && !isImageUrl
            ? "bg-[var(--mio-surface-elevated)] text-[var(--mio-text)]"
            : bareBrand
              ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
              : "bg-[var(--mio-surface)] text-[var(--mio-text)]"
      } ${className}`.trim()}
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

/** 粗野主义原生占位骨架块：0px 硬框工业色块。 */
export function BrutalistShimmerBox({ className = "h-4 w-full" }: ShimmerBoxProps) {
  return (
    <div
      aria-hidden="true"
      style={BRUTALIST_HARD_BORDER_STYLE}
      className={`mio-shimmer rounded-none ${className}`.trim()}
    />
  );
}
