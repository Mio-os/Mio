import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import {
  geminiSearchAllowsTools,
  lookupAdvisoryModelCapability,
  OFFICIAL_VIDEO_CHANNELS,
} from "@/api/generated/providerCatalog.generated";
import type { ModelInfo, Provider, ProviderType } from "@/api/types";
import {
  availableVideoInputFormat,
  isAutoVideoSupported,
  resolveNativeWebSearchLabel,
} from "@/features/provider/providerModelHelpers";
import {
  DEFAULT_BASE_URL_BY_TYPE,
  initialProtocolConfigForTemplate,
  PROVIDER_TEMPLATES,
} from "@/features/provider/providerTemplates";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..", "..");
const PROVIDER_MODEL_HELPERS_PATH = path.join(
  REPO_ROOT,
  "desktop",
  "src",
  "features",
  "provider",
  "providerModelHelpers.ts",
);
const PROVIDERS_SECTION_PATH = path.join(
  REPO_ROOT,
  "desktop",
  "src",
  "features",
  "provider",
  "ProvidersSection.tsx",
);

function makeProvider(type: ProviderType, overrides: Partial<Provider> = {}): Provider {
  return {
    id: `prov-${type}`,
    name: type,
    type,
    baseUrl: "",
    apiKey: "",
    path: "",
    enabled: true,
    kind: "MODEL",
    thinkingPassback: true,
    protocolConfig: "",
    ...overrides,
  };
}

function makeModel(wireId: string, providerId = "prov-1"): ModelInfo {
  return {
    id: `${providerId}::${wireId}`,
    wireId,
    name: wireId,
    providerId,
    providerName: "Test",
    type: "CHAT",
    inputModalities: ["TEXT"],
    outputModalities: ["TEXT"],
    contextTokens: 0,
    capabilityConfig: "",
  };
}

describe("Wave 3 / M11: providerModelHelpers 单源目录驱动视频与联网搜索能力（对齐 Rust/Kotlin 1:1）", () => {
  it("isAutoVideoSupported 与 availableVideoInputFormat 精确覆盖 Gemini/DashScope/Ark 规则与排除项", () => {
    const google = makeProvider("Google");
    const interactions = makeProvider("GeminiInteractions");
    const dashScope = makeProvider("OpenAI", {
      baseUrl: OFFICIAL_VIDEO_CHANNELS.dashscope.baseUrl,
    });
    const dashScopeWorkspace = makeProvider("OpenAI", {
      baseUrl: "https://ws-1.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
    });
    const ark = makeProvider("OpenAI", {
      baseUrl: OFFICIAL_VIDEO_CHANNELS.ark.baseUrl,
    });
    const openAiOfficial = makeProvider("OpenAI");

    // 正例：Gemini（含 models/ 前缀、3/4 系列与 Interactions）
    expect(availableVideoInputFormat(google)).toBe("GeminiInline");
    expect(availableVideoInputFormat(interactions)).toBe("GeminiInline");
    expect(isAutoVideoSupported(google, makeModel("gemini-3-pro"))).toBe(true);
    expect(isAutoVideoSupported(interactions, makeModel("gemini-3-pro"))).toBe(true);
    expect(isAutoVideoSupported(google, makeModel("gemini-4-carbon"))).toBe(true);
    expect(isAutoVideoSupported(interactions, makeModel("gemini-4-carbon"))).toBe(true);
    expect(isAutoVideoSupported(google, makeModel("models/gemini-2.5-flash"))).toBe(true);

    // 正例：DashScope 前缀族与工作空间域名 + Ark 精确模型
    expect(availableVideoInputFormat(dashScope)).toBe("ChatVideoUrl");
    expect(isAutoVideoSupported(dashScope, makeModel("qwen2.5-vl-72b-instruct"))).toBe(true);
    expect(isAutoVideoSupported(dashScope, makeModel("qwen3-vl-32b"))).toBe(true);
    expect(isAutoVideoSupported(dashScopeWorkspace, makeModel("qwen2.5-vl-72b-instruct"))).toBe(true);
    expect(isAutoVideoSupported(ark, makeModel("doubao-seed-2-1-pro-260915"))).toBe(true);

    // 反例：排除项（-image）、官方 api.openai.com 物理禁发、越界版本号 gemini-30-pro、伪造域名与 Day-0 未登记模型
    expect(isAutoVideoSupported(google, makeModel("gemini-3-pro-image-preview"))).toBe(false);
    expect(isAutoVideoSupported(google, makeModel("gemini-30-pro"))).toBe(false);
    expect(availableVideoInputFormat(openAiOfficial)).toBeNull();
    expect(isAutoVideoSupported(openAiOfficial, makeModel("qwen3-vl-32b"))).toBe(false);
    expect(
      isAutoVideoSupported(
        makeProvider("OpenAI", { baseUrl: "https://ark.cn-beijing.volces.com.example/api/v3" }),
        makeModel("doubao-seed-2-1-pro-260915"),
      ),
    ).toBe(false);
    expect(isAutoVideoSupported(google, makeModel("gemini-5-pro"))).toBe(false);
    expect(isAutoVideoSupported(makeProvider("Claude"), makeModel("claude-6-opus"))).toBe(false);

    // Day-0 未知模型建议能力查询安全兜底且绝不抛异常
    expect(lookupAdvisoryModelCapability("GeminiInteractions", "gemini-5-pro")).toEqual({
      matchedPattern: null,
      geminiGeneration: null,
      claudeThinkingClass: null,
      supportsInMemoryCacheRetention: false,
      recommendedPresetId: "gemini_interactions_ga",
    });
    expect(lookupAdvisoryModelCapability("Claude", "claude-6-opus")).toEqual({
      matchedPattern: null,
      geminiGeneration: null,
      claudeThinkingClass: null,
      supportsInMemoryCacheRetention: false,
      recommendedPresetId: "claude_2023_06",
    });
  });

  it("resolveNativeWebSearchLabel 与 geminiSearchAllowsTools 对齐 Rust/Kotlin 1:1（含排除项与 Day-0 未知模型）", () => {
    const responses = makeProvider("OpenAIResponses");
    const google = makeProvider("Google");
    const interactions = makeProvider("GeminiInteractions");
    const claude = makeProvider("Claude");

    // 正例
    expect(resolveNativeWebSearchLabel(responses, "gpt-5")).toBe("OpenAI");
    expect(resolveNativeWebSearchLabel(google, "gemini-2.5-flash")).toBe("Gemini");
    expect(resolveNativeWebSearchLabel(google, "models/gemini-2.5-flash-preview-04-17")).toBe("Gemini");
    expect(resolveNativeWebSearchLabel(interactions, "gemini-4-carbon")).toBe("Gemini");
    expect(resolveNativeWebSearchLabel(claude, "claude-sonnet-4-6")).toBe("Claude");
    expect(geminiSearchAllowsTools("gemini-3-flash-preview")).toBe(true);
    expect(geminiSearchAllowsTools("gemini-4-hydrogen")).toBe(true);
    expect(geminiSearchAllowsTools("gemini-2.5-flash")).toBe(false);
    expect(geminiSearchAllowsTools("gemini-30-pro")).toBe(false);

    // 反例：排除 gpt-5-nano、非官方代理端点、图像模型、越界数字与 Day-0 未知模型
    expect(resolveNativeWebSearchLabel(responses, "gpt-5-nano")).toBeNull();
    expect(resolveNativeWebSearchLabel(responses, "gpt-7-turbo")).toBeNull();
    expect(resolveNativeWebSearchLabel(google, "gemini-3-pro-image-preview")).toBeNull();
    expect(resolveNativeWebSearchLabel(google, "gemini-30-pro")).toBeNull();
    expect(resolveNativeWebSearchLabel(google, "gemini-5-pro")).toBeNull();
    expect(resolveNativeWebSearchLabel(claude, "claude-6-opus")).toBeNull();
    expect(
      resolveNativeWebSearchLabel(
        makeProvider("OpenAIResponses", { baseUrl: "https://proxy.example.com/v1" }),
        "gpt-5",
      ),
    ).toBeNull();
  });

  it("initialProtocolConfigForTemplate 对空白/含首尾空格的 presetId 执行 trim 归一化（对齐 Kotlin ProviderTemplate）", () => {
    const baseTpl = PROVIDER_TEMPLATES.find((t) => t.id === "claude")!;
    expect(initialProtocolConfigForTemplate({ ...baseTpl, presetId: "   " })).toBe("");
    expect(initialProtocolConfigForTemplate({ ...baseTpl, presetId: undefined })).toBe("");
    expect(initialProtocolConfigForTemplate({ ...baseTpl, presetId: " claude_2023_06 " })).toBe("");
    expect(initialProtocolConfigForTemplate({ ...baseTpl, presetId: " claude_2026_10 " })).toBe(
      '{"presetId":"claude_2026_10"}',
    );
    expect(DEFAULT_BASE_URL_BY_TYPE.Claude.endsWith("/v1")).toBe(true);
  });

  it("源码反回潮护栏：providerModelHelpers.ts 与 ProvidersSection.tsx 零硬编码 URL、域名、模型名与旧正则", () => {
    const helpersSource = fs.readFileSync(PROVIDER_MODEL_HELPERS_PATH, "utf8");
    const sectionSource = fs.readFileSync(PROVIDERS_SECTION_PATH, "utf8");

    const forbiddenPatterns: ReadonlyArray<RegExp> = [
      /https?:\/\//i,
      /dashscope\.aliyuncs\.com/i,
      /ark\.cn-beijing\.volces\.com/i,
      /api\.openai\.com/i,
      /gpt-5-nano/i,
      /\bOPENAI_SEARCH_RE\b/,
      /\bGEMINI_VIDEO_MODELS\b/,
      /\bDASHSCOPE_HOSTS\b/,
      /\bDASHSCOPE_VIDEO_MODELS\b/,
      /\bARK_VIDEO_MODELS\b/,
    ];

    for (const pattern of forbiddenPatterns) {
      expect(helpersSource).not.toMatch(pattern);
      expect(sectionSource).not.toMatch(pattern);
    }
  });
});
