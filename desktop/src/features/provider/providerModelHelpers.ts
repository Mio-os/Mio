import { DEFAULT_CONTEXT_WINDOW_TOKENS } from "@/api/capabilities";
import type { Modality, ModelInfo, ModelType, Provider, ThinkingConfig } from "@/api/types";

export const GENERAL_MODEL_TYPES: readonly ModelType[] = ["CHAT", "EMBEDDING", "IMAGE", "RERANK"];

export const MODEL_TYPE_LABELS: Record<ModelType, string> = {
  CHAT: "聊天",
  EMBEDDING: "嵌入",
  IMAGE: "图像",
  RERANK: "重排",
  TTS: "语音合成",
  ASR: "语音识别",
};

export const INPUT_MODALITY_OPTIONS: readonly { value: Modality; label: string }[] = [
  { value: "TEXT", label: "文本" },
  { value: "IMAGE", label: "图像" },
];

export const DEFAULT_CONTEXT_TOKENS = DEFAULT_CONTEXT_WINDOW_TOKENS;
export const SAMPLING_TEMPERATURE_MIN = 0;
export const SAMPLING_TEMPERATURE_MAX = 2;
export const SAMPLING_TOP_P_MIN = 0;
export const SAMPLING_TOP_P_MAX = 1;

export type VideoInputMode = "Auto" | "Disabled" | "Enabled";
export type VideoInputFormat = "ChatVideoUrl" | "GeminiInline";

const DEFAULT_BASE_URLS: Record<string, string> = {
  OpenAI: "https://api.openai.com/v1",
  OpenAIResponses: "https://api.openai.com/v1",
  Google: "https://generativelanguage.googleapis.com/v1beta",
  Claude: "https://api.anthropic.com/v1",
};

const DEFAULT_PATHS: Record<string, string> = {
  OpenAI: "/chat/completions",
  OpenAIResponses: "/responses",
  Google: "/models",
  Claude: "/messages",
};

const DASHSCOPE_HOSTS = new Set([
  "dashscope.aliyuncs.com",
  "dashscope-intl.aliyuncs.com",
  "dashscope-us.aliyuncs.com",
  "cn-hongkong.dashscope.aliyuncs.com",
]);
const WORKSPACE_HOST_RE =
  /^[a-z0-9][a-z0-9-]*\.(cn-beijing|cn-hongkong|ap-southeast-1|us-east-1|ap-northeast-1)\.maas\.aliyuncs\.com$/i;
const DASHSCOPE_VIDEO_MODELS = new Set(["qwen3.8-max", "qwen3-vl-plus"]);
const ARK_VIDEO_MODELS = new Set(["doubao-seed-2-1-pro-260915"]);
const GEMINI_VIDEO_MODELS = new Set(["gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-pro"]);

const OPENAI_SEARCH_RE =
  /^(?:gpt-(?:4\.1|5(?:\.[0-9]+)?)(?:-(?:mini|nano|pro))?|gpt-(?:5\.6|6(?:\.1)?)-(?:astra|sol|terra|luna)|o3(?:-pro)?)(?:-20\d\d-\d\d-\d\d)?$/;
const GEMINI_SEARCH_RE =
  /^gemini-(?:2\.5-(?:pro|flash(?:-lite)?)|3(?:\.[0-9]+)?-(?:pro|flash(?:-lite)?)(?:-preview)?|4-(?:carbon|argon|hydrogen))(?:-preview-\d{2}-\d{2})?$/;
const CLAUDE_SEARCH_RE =
  /^claude-(?:(?:opus|sonnet|haiku)-[45](?:-[0-9]+)?|3-7-sonnet|3-5-haiku)(?:-(?:20\d{6}|latest))?$/;

/** 对齐 `core/model/Provider.kt#requestEndpoint()`。 */
export function providerRequestEndpoint(provider: Provider): string {
  const base = (provider.baseUrl?.trim() || DEFAULT_BASE_URLS[provider.type] || "").replace(/\/+$/, "");
  const rawPath = provider.path?.trim() || DEFAULT_PATHS[provider.type] || "";
  const path = rawPath && !rawPath.startsWith("/") ? `/${rawPath}` : rawPath;
  return `${base}${path}`;
}

function parseCapabilities(raw?: string): Record<string, unknown> {
  if (!raw || !raw.trim()) return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : {};
  } catch {
    return {};
  }
}

/** 对齐 `core/model/ChatVideoInput.kt#availableVideoInputFormat()`。 */
export function availableVideoInputFormat(provider: Provider): VideoInputFormat | null {
  if (provider.type === "Google") return "GeminiInline";
  if (provider.type !== "OpenAI") return null;
  try {
    const url = new URL(providerRequestEndpoint(provider));
    if (url.hostname.toLowerCase() === "api.openai.com") return null;
    return "ChatVideoUrl";
  } catch {
    return "ChatVideoUrl";
  }
}

/** 对齐 `core/model/ChatVideoInput.kt#videoInputMode(provider)`。 */
export function getVideoInputMode(model: ModelInfo, provider: Provider): VideoInputMode {
  const caps = parseCapabilities(model.capabilityConfig);
  const setting = caps.chatVideoInput as Record<string, unknown> | undefined;
  if (!setting || typeof setting !== "object") return "Auto";
  if (setting.endpoint !== providerRequestEndpoint(provider)) return "Auto";
  if (setting.mode === "Enabled") return "Enabled";
  if (setting.mode === "Disabled") return "Disabled";
  return "Auto";
}

/** 对齐 `core/model/ChatVideoInput.kt#withVideoInputMode(provider, mode)`。 */
export function withVideoInputMode(
  model: ModelInfo,
  provider: Provider,
  mode: VideoInputMode,
): ModelInfo {
  const caps = { ...parseCapabilities(model.capabilityConfig) };
  if (mode === "Auto") {
    delete caps.chatVideoInput;
  } else {
    caps.chatVideoInput = {
      endpoint: providerRequestEndpoint(provider),
      mode,
    };
  }
  return { ...model, capabilityConfig: JSON.stringify(caps) };
}

/** 对齐 `core/model/ChatVideoInput.kt#resolveVideoInput(model)`，用于在「自动」时给出支持状态提示。 */
export function isAutoVideoSupported(provider: Provider, model: ModelInfo): boolean {
  const fmt = availableVideoInputFormat(provider);
  if (!fmt) return false;
  try {
    const endpoint = providerRequestEndpoint(provider);
    const url = new URL(endpoint);
    const host = url.hostname.toLowerCase();
    if (provider.type === "OpenAI" && url.protocol === "https:") {
      const afterScheme = endpoint.slice("https://".length);
      const authority = afterScheme.split("/", 1)[0] ?? "";
      const hasUserInfo = url.username !== "" || url.password !== "" || authority.includes("@");
      const validPort = url.port === "" || url.port === "443";
      if (hasUserInfo || !validPort) return false;
      if (
        url.pathname === "/compatible-mode/v1/chat/completions" &&
        (DASHSCOPE_HOSTS.has(host) || WORKSPACE_HOST_RE.test(host))
      ) {
        return DASHSCOPE_VIDEO_MODELS.has(model.wireId);
      }
      if (host === "ark.cn-beijing.volces.com" && url.pathname === "/api/v3/chat/completions") {
        return ARK_VIDEO_MODELS.has(model.wireId);
      }
      return false;
    }
    if (provider.type === "Google") {
      const def = `${DEFAULT_BASE_URLS.Google}${DEFAULT_PATHS.Google}`;
      return endpoint === def && GEMINI_VIDEO_MODELS.has(model.wireId);
    }
  } catch {
    return false;
  }
  return false;
}

/** 对齐 `core/model/NativeWebSearch.kt`：判定该模型是否提供原生联网搜索能力。 */
export function resolveNativeWebSearchLabel(provider: Provider, wireId: string): string | null {
  const def = `${DEFAULT_BASE_URLS[provider.type] ?? ""}${DEFAULT_PATHS[provider.type] ?? ""}`;
  if (!def || providerRequestEndpoint(provider) !== def) return null;
  if (provider.type === "OpenAIResponses") {
    return OPENAI_SEARCH_RE.test(wireId) && wireId !== "gpt-5-nano" ? "OpenAI" : null;
  }
  if (provider.type === "Google") {
    return GEMINI_SEARCH_RE.test(wireId.replace(/^models\//, "")) ? "Gemini" : null;
  }
  if (provider.type === "Claude") {
    return CLAUDE_SEARCH_RE.test(wireId) ? "Claude" : null;
  }
  return null;
}

export function getNativeWebSearchEnabled(model: ModelInfo): boolean {
  return parseCapabilities(model.capabilityConfig).nativeWebSearch === true;
}

export function withNativeWebSearchEnabled(model: ModelInfo, enabled: boolean): ModelInfo {
  const caps = { ...parseCapabilities(model.capabilityConfig) };
  if (enabled) caps.nativeWebSearch = true;
  else delete caps.nativeWebSearch;
  return { ...model, capabilityConfig: JSON.stringify(caps) };
}

/** 对齐 `core/model/ThinkingConfig.kt#renderBody()`：把 `$名称` 占位符替换为当前档位 JSON 字面量。 */
export function renderThinkingBody(config: ThinkingConfig): string {
  const level = config.levels[config.selectedIndex];
  if (!level) return config.template;
  const trimmed = level.value.trim();
  const replacement = trimmed.length === 0 ? "null" : JSON.stringify(trimmed);
  return config.template.replace(/\$[A-Za-z_]\w*/g, replacement);
}
