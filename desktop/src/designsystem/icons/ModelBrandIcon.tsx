import { resolveModelIconUrl } from "../assets/assetRegistry";
import { ImageWithFallback } from "../components/ImageWithFallback";
import { BRAND_SPRITE_IDS, brandSymbolId } from "./BrandSpriteHost";

interface ModelAssetInfo {
  light: string;
  dark?: string;
  monochrome?: boolean;
}

/** 1:1 映射安卓 `assets/icons/model/*.svg` 品牌图标表 */
const MODEL_ASSETS: Record<string, ModelAssetInfo> = {
  agnesai: { light: "agnesai.svg", monochrome: true },
  ai360: { light: "ai360-color.svg" },
  claude: { light: "claude-color.svg" },
  deepseek: { light: "deepseek-color.svg" },
  doubao: { light: "doubao-color.svg" },
  gemini: { light: "gemini-color.svg" },
  gemma: { light: "gemma-color.svg" },
  glm: { light: "glm-color.svg" },
  grok: { light: "grok.svg", monochrome: true },
  hunyuan: { light: "hunyuan-color.svg" },
  kimi: { light: "kimi-on-light.svg", dark: "kimi-on-dark.svg" },
  ling: { light: "ling-color.svg" },
  llama: { light: "llama-color.svg" },
  longcat: { light: "longcat-color.svg" },
  mimo: { light: "mimo.svg", monochrome: true },
  minimax: { light: "minimax-color.svg" },
  mistral: { light: "mistral-color.svg" },
  muse: { light: "muse-color.svg" },
  nemotron: { light: "nemotron-color.svg" },
  openai: { light: "openai.svg", monochrome: true },
  qwen: { light: "qwen-color.svg" },
  stepfun: { light: "stepfun-color.svg" },
};

/** 1:1 对齐安卓 `BrandIconResolver.MODEL_ICON_ALIASES` */
const MODEL_ICON_ALIASES: Record<string, string> = {
  hy3: "hunyuan",
  hy4: "hunyuan",
  tencent: "hunyuan",
  gpt: "openai",
  agnes: "agnesai",
  qwen3: "qwen",
  qwen4: "qwen",
  xiaomimimo: "mimo",
};

function modelKeyOf(raw: string): string {
  const tail = raw.includes("/") ? raw.slice(raw.lastIndexOf("/") + 1) : raw;
  const match = /^[a-zA-Z0-9]+/.exec(tail.trim());
  return match ? match[0].toLowerCase() : "";
}

/** 1:1 对齐安卓 `BrandIconResolver.resolve(BrandIconType.Model, ...)`。 */
export function resolveModelBrandAsset(wireId?: string, name?: string): ModelAssetInfo | null {
  for (const candidate of [wireId, name]) {
    if (!candidate) continue;
    const key = modelKeyOf(candidate);
    if (!key) continue;
    const mapped = MODEL_ICON_ALIASES[key] ?? key;
    if (MODEL_ASSETS[mapped]) return MODEL_ASSETS[mapped];
  }
  return null;
}

/** 1:1 对齐安卓 `BrandIconResolver.fallbackLetter(BrandIconType.Model, ...)`：剥离 `/` 前缀后取首字母/数字/汉字。 */
export function modelFallbackLetter(wireId?: string, name?: string): string {
  for (const candidate of [name, wireId]) {
    if (!candidate?.trim()) continue;
    const tail = candidate.includes("/") ? candidate.slice(candidate.lastIndexOf("/") + 1) : candidate;
    const clean = tail.trim();
    const hit = /[\p{L}\p{N}]/u.exec(clean);
    if (hit) return hit[0].toUpperCase();
    if (clean) return clean.slice(0, 1).toUpperCase();
  }
  return "M";
}

interface ModelBrandIconProps {
  wireId?: string;
  name?: string;
  className?: string;
  /** 为 true 时无品牌图标回落仅渲染纯首字，避免外层按钮自带圆形底盘时形成两层叠加。 */
  bareFallback?: boolean;
}

/**
 * 模型品牌图标（1:1 对齐安卓 `BrandIcon.kt`）：
 * 优先加载原版 `public/icons/model/*.svg`；未命中时回落模型名首字徽标（绝不用通用方块占位）。
 * 明暗反色与双变体（如 Kimi）全部通过纯 CSS 响应 `data-mode="dark"`，在 `React.memo` 内部亦实时同步。
 */
export function ModelBrandIcon({
  wireId,
  name,
  className = "h-mio-icon-md w-mio-icon-md",
  bareFallback = false,
}: ModelBrandIconProps) {
  const asset = resolveModelBrandAsset(wireId, name);
  const letter = modelFallbackLetter(wireId, name);
  const renderFallback = (extraClass = "") =>
    bareFallback ? (
      <span
        aria-hidden="true"
        data-model-icon-fallback="bare"
        className={`inline-flex shrink-0 select-none items-center justify-center text-mio-base font-semibold leading-none text-current ${extraClass} ${className}`}
      >
        {letter}
      </span>
    ) : (
      <span
        aria-hidden="true"
        data-model-icon-fallback="badge"
        className={`inline-flex shrink-0 select-none items-center justify-center rounded-mio-pill bg-[var(--mio-accent-soft)] text-mio-2xs font-semibold leading-none text-[var(--mio-accent-soft-fg)] ${extraClass} ${className}`}
      >
        {letter}
      </span>
    );

  if (!asset) {
    return renderFallback();
  }

  if (asset.dark) {
    const lightId = brandSymbolId("model", asset.light);
    const darkId = brandSymbolId("model", asset.dark);
    return (
      <>
        {BRAND_SPRITE_IDS.has(lightId) ? (
          <svg
            aria-hidden="true"
            focusable="false"
            className={`mio-light-only shrink-0 select-none ${className}`}
          >
            <use href={`#${lightId}`} />
          </svg>
        ) : (
          <ImageWithFallback
            src={resolveModelIconUrl(asset.light)}
            alt=""
            draggable={false}
            className={`mio-light-only select-none object-contain ${className}`}
            fallback={renderFallback("mio-light-only")}
          />
        )}
        {BRAND_SPRITE_IDS.has(darkId) ? (
          <svg
            aria-hidden="true"
            focusable="false"
            className={`mio-dark-only shrink-0 select-none ${className}`}
          >
            <use href={`#${darkId}`} />
          </svg>
        ) : (
          <ImageWithFallback
            src={resolveModelIconUrl(asset.dark)}
            alt=""
            draggable={false}
            className={`mio-dark-only select-none object-contain ${className}`}
            fallback={renderFallback("mio-dark-only")}
          />
        )}
      </>
    );
  }

  const symbolId = brandSymbolId("model", asset.light);
  if (BRAND_SPRITE_IDS.has(symbolId)) {
    return (
      <svg
        aria-hidden="true"
        focusable="false"
        className={`shrink-0 select-none ${asset.monochrome ? "mio-monochrome-icon" : ""} ${className}`}
      >
        <use href={`#${symbolId}`} />
      </svg>
    );
  }

  return (
    <ImageWithFallback
      src={resolveModelIconUrl(asset.light)}
      alt=""
      draggable={false}
      className={`select-none object-contain ${asset.monochrome ? "mio-monochrome-icon" : ""} ${className}`}
      fallback={renderFallback()}
    />
  );
}
