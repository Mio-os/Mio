import type { ProviderType } from "@/api/types";

export interface ProviderTemplate {
  id: string;
  label: string;
  name: string;
  type: ProviderType;
  baseUrl: string;
  path: string;
}

/** 6 套快捷提供商模板（对齐安卓 `ProviderTemplate.kt`）。 */
export const PROVIDER_TEMPLATES: readonly ProviderTemplate[] = [
  {
    id: "dashscope",
    label: "阿里云百炼",
    name: "阿里云百炼",
    type: "OpenAI",
    baseUrl: "https://dashscope.aliyuncs.com/compatible-mode/v1",
    path: "",
  },
  {
    id: "volcengine",
    label: "火山方舟",
    name: "火山方舟",
    type: "OpenAI",
    baseUrl: "https://ark.cn-beijing.volces.com/api/v3",
    path: "",
  },
  {
    id: "openai_chat",
    label: "OpenAI Chat",
    name: "OpenAI",
    type: "OpenAI",
    baseUrl: "https://api.openai.com/v1",
    path: "",
  },
  {
    id: "openai_responses",
    label: "OpenAI Responses",
    name: "OpenAI Responses",
    type: "OpenAIResponses",
    baseUrl: "https://api.openai.com/v1",
    path: "",
  },
  {
    id: "google",
    label: "Gemini",
    name: "Google Gemini",
    type: "Google",
    baseUrl: "https://generativelanguage.googleapis.com/v1beta",
    path: "",
  },
  {
    id: "claude",
    label: "Anthropic",
    name: "Anthropic Claude",
    type: "Claude",
    baseUrl: "https://api.anthropic.com/v1",
    path: "",
  },
];

export const DEFAULT_BASE_URL_BY_TYPE: Record<ProviderType, string> = {
  OpenAI: "https://api.openai.com/v1",
  OpenAIResponses: "https://api.openai.com/v1",
  Google: "https://generativelanguage.googleapis.com/v1beta",
  GeminiInteractions: "https://generativelanguage.googleapis.com/v1",
  Claude: "https://api.anthropic.com/v1",
};
