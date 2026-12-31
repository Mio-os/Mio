import { resolveProviderIconUrl } from "../../../../assets/assetRegistry";
import { NativeButton } from "../../../../components/buttonBase";
import type { DetailPanelHeaderProps } from "../../../../components/DetailPanelHeader";
import type { EntityIconProps } from "../../../../components/EntityIcon";
import { ImageWithFallback } from "../../../../components/ImageWithFallback";
import type { InteractiveSurfaceCardProps } from "../../../../components/InteractiveSurfaceCard";
import type { ShimmerBoxProps } from "../../../../components/ShimmerBox";
import { surfaceSlotClass, type SurfaceRadius } from "../../../../components/Surface";
import { BRAND_SPRITE_IDS, brandSymbolId } from "../../../../icons/BrandSpriteHost";
import {
  ModelBrandIcon,
  modelFallbackLetter,
  resolveModelBrandAsset,
} from "../../../../icons/ModelBrandIcon";
import { resolveProviderBrandAsset } from "../../../../icons/providerBrandAssets";
import { EinkIconButton } from "../controls/EinkActionControls";
import { EINK_HAIRLINE_BOX_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

const EinkBackIcon = EINK_ICON_PACK.Back;

const EINK_CARD_RADIUS_MAP: Record<SurfaceRadius, string> = {
  none: "",
  xs: "rounded-mio-xs",
  sm: "rounded-mio-sm",
  md: "rounded-mio-md",
  lg: "rounded-mio-lg",
  xl: "rounded-mio-xl",
  pill: "rounded-mio-pill",
};

function fallbackInitial(name: string): string {
  const clean = name.trim();
  if (!clean) return "M";
  const hit = /[\p{L}\p{N}]/u.exec(clean);
  return (hit ? hit[0] : clean.slice(0, 1)).toUpperCase();
}

/** 电子墨水屏原生详情面板顶栏：1px 发丝墨线底栏 + 出版物标题排版。 */
export function EinkDetailPanelHeader({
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
        borderBottomWidth: "1px",
        borderBottomStyle: "solid",
        borderBottomColor: "var(--mio-pack-eink-border)",
      }}
      className={`flex flex-wrap items-center justify-between gap-3 pb-3.5 ${className ?? ""}`.trim()}
    >
      <div className="flex min-w-0 items-center gap-2.5">
        {onBack && (
          <EinkIconButton label={backLabel} size="sm" onClick={onBack}>
            <EinkBackIcon className="h-4 w-4" />
          </EinkIconButton>
        )}
        {leading && <div className="shrink-0">{leading}</div>}
        <div className="min-w-0">
          <div className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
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

/** 电子墨水屏原生交互表面卡片：1px 墨线扁平按钮、0 阴影、0ms 直切。 */
export function EinkInteractiveSurfaceCard({
  slot = "card",
  radius = "sm",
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
      style={{ ...EINK_HAIRLINE_BOX_STYLE, ...style }}
      className={[
        surfaceSlotClass(slot),
        opaque ? "mio-surface-opaque" : "",
        noBackdrop ? "mio-no-backdrop" : "",
        EINK_CARD_RADIUS_MAP[radius],
        "cursor-pointer",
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

/** 电子墨水屏原生实体图标：单色灰阶 1px 墨线框、0 阴影，完整保留全部 `data-entity-icon-mode` 契约。 */
export function EinkEntityIcon({
  name,
  image,
  brandType,
  modelWireId,
  size,
  shape = "rounded",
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
  const radiusClass = shape === "circle" ? "rounded-mio-pill" : "rounded-mio-xs";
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
        style={{ width: sizeDim, height: sizeDim, filter: "grayscale(1)" }}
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
        style={{ width: sizeDim, height: sizeDim, filter: "grayscale(1)" }}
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
        filter: "grayscale(1)",
        ...(bareBrand || (isFlat && !isImageUrl) ? { boxShadow: "none" } : EINK_HAIRLINE_BOX_STYLE),
      }}
      className={`inline-flex shrink-0 select-none items-center justify-center overflow-hidden font-semibold leading-none ${radiusClass} ${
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

/** 电子墨水屏原生静态占位块（无闪烁微光，1px 墨线静态纸块）。 */
export function EinkShimmerBox({ className = "h-4 w-full rounded-mio-xs" }: ShimmerBoxProps) {
  return (
    <div
      aria-hidden="true"
      style={{
        ...EINK_HAIRLINE_BOX_STYLE,
        backgroundColor: "var(--mio-surface-container)",
      }}
      className={className}
    />
  );
}
