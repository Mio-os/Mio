import { resolveProviderIconUrl } from "../../../assets/assetRegistry";
import { NativeButton, type ButtonPressFeedback } from "../../../components/buttonBase";
import type { DetailPanelHeaderProps } from "../../../components/DetailPanelHeader";
import type { EntityIconProps } from "../../../components/EntityIcon";
import { ImageWithFallback } from "../../../components/ImageWithFallback";
import type { InteractiveSurfaceCardProps } from "../../../components/InteractiveSurfaceCard";
import type { ShimmerBoxProps } from "../../../components/ShimmerBox";
import { surfaceSlotClass, type SurfaceRadius } from "../../../components/Surface";
import { BRAND_SPRITE_IDS, brandSymbolId } from "../../../icons/BrandSpriteHost";
import {
  ModelBrandIcon,
  modelFallbackLetter,
  resolveModelBrandAsset,
} from "../../../icons/ModelBrandIcon";
import { resolveProviderBrandAsset } from "../../../icons/providerBrandAssets";
import { NeumorphismIconButton } from "../controls/NeumorphismActionControls";
import { NEUMORPHISM_ICON_PACK } from "../icons";

const NeuBackIcon = NEUMORPHISM_ICON_PACK.Back;

const NEU_CARD_RADIUS_MAP: Record<SurfaceRadius, string> = {
  none: "",
  xs: "rounded-mio-xs",
  sm: "rounded-mio-sm",
  md: "rounded-mio-md",
  lg: "rounded-mio-lg",
  xl: "rounded-mio-xl",
  pill: "rounded-mio-pill",
};

const NEU_CARD_PRESS_MAP: Record<ButtonPressFeedback, string> = {
  tactile: "mio-tactile",
  pressable: "mio-pressable",
  none: "",
};

function fallbackInitial(name: string): string {
  const clean = name.trim();
  if (!clean) return "M";
  const hit = /[\p{L}\p{N}]/u.exec(clean);
  return (hit ? hit[0] : clean.slice(0, 1)).toUpperCase();
}

/** 纯新拟态原生详情面板顶栏（2px 物理蚀刻底缝 + 外凸圆形返回键）。 */
export function NeumorphismDetailPanelHeader({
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
        borderBottom: "var(--mio-shell-header-border)",
        borderImage: "var(--mio-shell-header-border-image)",
      }}
      className={`flex flex-wrap items-center justify-between gap-mio-base pb-mio-base ${className ?? ""}`.trim()}
    >
      <div className="flex min-w-0 items-center gap-mio-compact">
        {onBack && (
          <NeumorphismIconButton
            surfaceSlot="pill"
            label={backLabel}
            size="sm"
            shape="circle"
            onClick={onBack}
          >
            <NeuBackIcon className="h-mio-icon-sm w-mio-icon-sm" />
          </NeumorphismIconButton>
        )}
        {leading && <div className="shrink-0">{leading}</div>}
        <div className="min-w-0">
          <div className="truncate text-mio-md font-semibold tracking-tight text-[var(--mio-text)]">
            {title}
          </div>
          {subtitle && (
            <div className="mt-mio-2xs truncate text-mio-xs text-[var(--mio-text-muted)]">
              {subtitle}
            </div>
          )}
        </div>
      </div>
      {actions && (
        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-mio-md">{actions}</div>
      )}
    </div>
  );
}

/** 纯新拟态原生交互表面卡片（双影外凸压模 + `flip_inset`/`pressable` 触感，零弹簧形变）。 */
export function NeumorphismInteractiveSurfaceCard({
  slot = "card",
  radius = "lg",
  opaque = false,
  noBackdrop = false,
  pressFeedback = "pressable",
  type = "button",
  className = "",
  children,
  ...rest
}: InteractiveSurfaceCardProps) {
  return (
    <NativeButton
      type={type}
      data-surface-opaque={opaque ? "true" : undefined}
      data-press-feedback={pressFeedback === "none" ? "none" : undefined}
      className={[
        surfaceSlotClass(slot),
        opaque ? "mio-surface-opaque" : "",
        noBackdrop ? "mio-no-backdrop" : "",
        NEU_CARD_RADIUS_MAP[radius],
        NEU_CARD_PRESS_MAP[pressFeedback],
        "cursor-pointer transition-[box-shadow,border-color,opacity] duration-mio-fast",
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

/** 纯新拟态原生实体图标（外凸压模徽章底座，完整保留 `data-entity-icon-mode` 与品牌解析契约）。 */
export function NeumorphismEntityIcon({
  name,
  image,
  brandType,
  modelWireId,
  size,
  shape = "circle",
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
  const radiusClass = shape === "circle" ? "rounded-mio-pill" : "rounded-mio-md";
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

  if (bareBrand && modelAsset) {
    return (
      <span
        data-entity-icon-mode="bare-brand"
        style={{ width: sizeDim, height: sizeDim }}
        className={`inline-flex shrink-0 select-none items-center justify-center ${className}`.trim()}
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
      }}
      className={`inline-flex shrink-0 select-none items-center justify-center overflow-hidden font-semibold leading-none ${radiusClass} ${
        accent
          ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
          : isFlat && !isImageUrl
            ? "bg-[var(--mio-neu-base)] text-[var(--mio-text)]"
            : bareBrand
              ? `${surfaceSlotClass("controlInset")} text-[var(--mio-accent)]`
              : `${surfaceSlotClass("controlRaised")} text-[var(--mio-text)]`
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

/** 纯新拟态原生骨架屏凹槽（内凹母板压痕微光）。 */
export function NeumorphismShimmerBox({
  className = "h-4 w-full rounded-mio-md",
}: ShimmerBoxProps) {
  return (
    <div
      aria-hidden="true"
      style={{ boxShadow: "var(--mio-neu-shadow-inset-sm)" }}
      className={`mio-shimmer ${className}`.trim()}
    />
  );
}
