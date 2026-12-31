/**
 * 1:1 对齐安卓 `BrandIconResolver.kt` 的提供商品牌 SVG 解析表（59 枚 `public/icons/provider/*.svg`）：
 * 仅认精确 slug + 确定性人工别名；未命中返回 `null`，由 `EntityIcon` 自动兜底圆形首字头像（绝不模糊瞎猜）。
 */
export interface ProviderBrandAsset {
  file: string;
  monochrome?: boolean;
}

const PROVIDER_ASSETS: Record<string, ProviderBrandAsset> = {
  agnes: { file: "agnes.svg", monochrome: true },
  ai21: { file: "ai21.svg" },
  ai302: { file: "ai302-color.svg" },
  ai360: { file: "ai360-color.svg" },
  aihubmix: { file: "aihubmix-color.svg" },
  akashchat: { file: "akashchat-color.svg" },
  alibabacloud: { file: "alibabacloud-color.svg" },
  anthropic: { file: "anthropic.svg", monochrome: true },
  antigravity: { file: "antigravity-color.svg" },
  aws: { file: "aws-color.svg" },
  azure: { file: "azure-color.svg" },
  baichuan: { file: "baichuan-color.svg" },
  baiducloud: { file: "baiducloud-color.svg" },
  bailian: { file: "bailian-color.svg" },
  baseten: { file: "baseten.svg", monochrome: true },
  cerebras: { file: "cerebras-color.svg" },
  claudecode: { file: "claudecode-color.svg" },
  codex: { file: "codex-color.svg" },
  cohere: { file: "cohere-color.svg" },
  comfyui: { file: "comfyui-color.svg" },
  deepseek: { file: "deepseek-color.svg" },
  doubao: { file: "doubao-color.svg" },
  elevenlabs: { file: "elevenlabs.svg", monochrome: true },
  fishaudio: { file: "fishaudio.svg", monochrome: true },
  gemini: { file: "gemini-color.svg" },
  gemma: { file: "gemma-color.svg" },
  google: { file: "google-color.svg" },
  googlecloud: { file: "googlecloud-color.svg" },
  grok: { file: "grok.svg", monochrome: true },
  groq: { file: "groq.svg", monochrome: true },
  huaweicloud: { file: "huaweicloud-color.svg" },
  huggingface: { file: "huggingface-color.svg" },
  hunyuan: { file: "hunyuan-color.svg" },
  ibm: { file: "ibm.svg", monochrome: true },
  meta: { file: "meta-color.svg" },
  minimax: { file: "minimax-color.svg" },
  mistral: { file: "mistral-color.svg" },
  modelscope: { file: "modelscope-color.svg" },
  moonshot: { file: "moonshot.svg", monochrome: true },
  morph: { file: "morph-color.svg" },
  nvidia: { file: "nvidia-color.svg" },
  ollama: { file: "ollama.svg", monochrome: true },
  openai: { file: "openai.svg", monochrome: true },
  opencode: { file: "opencode.svg", monochrome: true },
  openrouter: { file: "openrouter-color.svg" },
  siliconcloud: { file: "siliconcloud-color.svg" },
  spark: { file: "spark-color.svg" },
  stepfun: { file: "stepfun-color.svg" },
  tencentcloud: { file: "tencentcloud-color.svg" },
  tiangong: { file: "tiangong-color.svg" },
  together: { file: "together-color.svg" },
  vercel: { file: "vercel.svg", monochrome: true },
  xai: { file: "xai.svg", monochrome: true },
  xiaomimimo: { file: "xiaomimimo.svg", monochrome: true },
  yi: { file: "yi-color.svg" },
  yuanbao: { file: "yuanbao-color.svg" },
  zai: { file: "zai.svg", monochrome: true },
  zenmux: { file: "zenmux.svg", monochrome: true },
  zhipu: { file: "zhipu-color.svg" },
};

/** 1:1 对齐安卓 `BrandIconResolver.aliases`（纯确定性映射，无子串猜测）。 */
const PROVIDER_ALIASES: Record<string, string> = {
  claude: "anthropic",
  anthropicclaude: "anthropic",
  googlegemini: "gemini",
  tencent: "tencentcloud",
  tencenthunyuan: "hunyuan",
  openaicompatible: "openai",
  "openai兼容": "openai",
  openaiimages: "openai",
  openairesponses: "openai",
  aliyun: "alibabacloud",
  "阿里云": "alibabacloud",
  "阿里云百炼": "bailian",
  "百炼": "bailian",
  "火山方舟": "doubao",
  "火山引擎": "doubao",
  "豆包": "doubao",
  "豆包语音": "doubao",
  "小米": "xiaomimimo",
  "小米mimo": "xiaomimimo",
  mimo: "xiaomimimo",
  "阶跃星辰": "stepfun",
  "腾讯云": "tencentcloud",
  "腾讯": "tencentcloud",
  "混元": "hunyuan",
  baidu: "baiducloud",
  "百度": "baiducloud",
  wenxin: "baiducloud",
  ernie: "baiducloud",
  huawei: "huaweicloud",
  "华为云": "huaweicloud",
  "硅基流动": "siliconcloud",
  "月之暗面": "moonshot",
  kimi: "moonshot",
  "智谱": "zhipu",
  "智谱ai": "zhipu",
  "英伟达": "nvidia",
  nv: "nvidia",
  nim: "nvidia",
  nvidianim: "nvidia",
  nvidiabuild: "nvidia",
};

function normalizeProviderKey(raw: string): string {
  return raw
    .trim()
    .toLowerCase()
    .replace(/[\s\-_./]+/g, "");
}

/** 按精确 slug + 确定性别名解析提供商品牌 SVG；未命中返回 `null`（交 `EntityIcon` 兜底首字头像）。 */
export function resolveProviderBrandAsset(name?: string): ProviderBrandAsset | null {
  if (!name) return null;
  const key = normalizeProviderKey(name);
  if (!key) return null;
  if (PROVIDER_ASSETS[key]) return PROVIDER_ASSETS[key];
  const aliased = PROVIDER_ALIASES[key];
  return aliased ? (PROVIDER_ASSETS[aliased] ?? null) : null;
}
