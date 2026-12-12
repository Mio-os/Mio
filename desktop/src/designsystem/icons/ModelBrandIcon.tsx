import { AppIcons } from "./AppIcons";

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

function resolveModelAsset(wireId?: string, name?: string): ModelAssetInfo | null {
  for (const candidate of [wireId, name]) {
    if (!candidate) continue;
    const key = modelKeyOf(candidate);
    if (!key) continue;
    const mapped = MODEL_ICON_ALIASES[key] ?? key;
    if (MODEL_ASSETS[mapped]) return MODEL_ASSETS[mapped];
  }
  return null;
}

interface ModelBrandIconProps {
  wireId?: string;
  name?: string;
  className?: string;
}

/**
 * 模型品牌图标（优先加载原版 `public/icons/model/*.svg`，未命中回退原版 `AppIcons.Model`）。
 * 明暗反色与双变体（如 Kimi）全部通过纯 CSS 响应 `data-mode="dark"`，在 `React.memo` 内部亦实时同步。
 */
export function ModelBrandIcon({
  wireId,
  name,
  className = "h-[18px] w-[18px]",
}: ModelBrandIconProps) {
  const asset = resolveModelAsset(wireId, name);
  if (!asset) {
    return <AppIcons.Model className={className} />;
  }

  if (asset.dark) {
    return (
      <>
        <img
          src={`/icons/model/${asset.light}`}
          alt=""
          draggable={false}
          className={`mio-light-only select-none object-contain ${className}`}
        />
        <img
          src={`/icons/model/${asset.dark}`}
          alt=""
          draggable={false}
          className={`mio-dark-only select-none object-contain ${className}`}
        />
      </>
    );
  }

  return (
    <img
      src={`/icons/model/${asset.light}`}
      alt=""
      draggable={false}
      className={`select-none object-contain ${asset.monochrome ? "mio-monochrome-icon" : ""} ${className}`}
    />
  );
}
