/* eslint-disable */
// AUTO-GENERATED FROM `docs/specs/provider_catalog.json` — DO NOT EDIT MANUALLY.
// Regenerate with: `python tools/codegen/generate_provider_catalog.py`

import type { ProtocolDialectPatch, ProviderType } from "./mioModel.generated";

export const PROVIDER_CATALOG_SCHEMA_VERSION = 1 as const;

export interface ProtocolMetaSpec {
  readonly type: ProviderType;
  readonly label: string;
  readonly defaultBaseUrl: string;
  readonly defaultPath: string;
  readonly defaultPresetId: string;
}

export interface DialectPresetSpec {
  readonly id: string;
  readonly label: string;
  readonly description: string;
  readonly protocol: ProviderType;
  readonly patch: Readonly<ProtocolDialectPatch>;
}

export interface ProviderCatalogTemplate {
  readonly id: string;
  readonly label: string;
  readonly name: string;
  readonly type: ProviderType;
  readonly baseUrl: string;
  readonly path: string;
  readonly iconName: string;
  readonly presetId: string;
  readonly videoChannel: string | null;
  readonly bootstrapSeed: boolean;
}

export interface AdvisoryModelCapabilitySpec {
  readonly matchKind: "exact" | "prefix";
  readonly pattern: string;
  readonly protocols: readonly ProviderType[];
  readonly geminiGeneration: "2.5" | "3+" | null;
  readonly claudeThinkingClass: "legacy_budget_only" | "adaptive_and_budget" | "adaptive_only" | null;
  readonly supportsInMemoryCacheRetention: boolean;
  readonly recommendedPresetId: string | null;
}

export interface AdvisoryModelCapability {
  readonly matchedPattern: string | null;
  readonly geminiGeneration: "2.5" | "3+" | null;
  readonly claudeThinkingClass: "legacy_budget_only" | "adaptive_and_budget" | "adaptive_only" | null;
  readonly supportsInMemoryCacheRetention: boolean;
  readonly recommendedPresetId: string;
}

export interface VideoChannelSpec {
  readonly title: string;
  readonly baseUrl: string;
  readonly chatCompletionsPath: string;
  readonly hosts: readonly string[];
  readonly workspaceHostSuffixes: readonly string[];
}

export interface OfficialVideoChannelsSpec {
  readonly dashscope: VideoChannelSpec;
  readonly ark: VideoChannelSpec;
  readonly openaiExcludedHosts: readonly string[];
}

export interface VideoModelRuleSpec {
  readonly exact: readonly string[];
  readonly prefixes: readonly string[];
  readonly excludeContains: readonly string[];
}

export type VideoModelChannel = "dashscope" | "ark" | "gemini";

export interface OpenAiSearchRulesSpec {
  readonly exact: readonly string[];
  readonly excludeExact: readonly string[];
  readonly codenamePrefixes: readonly string[];
  readonly codenames: readonly string[];
  readonly versionedPrefix: string;
  readonly exactVersions: readonly string[];
  readonly minorVersionPrefixes: readonly string[];
  readonly tierSuffixes: readonly string[];
}

export interface GeminiFixedFamilyRuleSpec {
  readonly prefix: string;
  readonly variants: readonly string[];
  readonly allowOptionalPreviewSuffix: boolean;
}

export interface GeminiMinorFamilyRuleSpec {
  readonly majorPrefix: string;
  readonly variants: readonly string[];
  readonly allowOptionalPreviewSuffix: boolean;
}

export interface GeminiSearchRulesSpec {
  readonly stripPrefix: string;
  readonly fixedFamilies: readonly GeminiFixedFamilyRuleSpec[];
  readonly minorVersionedFamilies: readonly GeminiMinorFamilyRuleSpec[];
  readonly searchAllowsToolsPrefixes: readonly string[];
}

export interface ClaudeSearchRulesSpec {
  readonly exact: readonly string[];
  readonly familyPrefix: string;
  readonly families: readonly string[];
  readonly majorVersions: readonly string[];
}

export interface NativeSearchRulesSpec {
  readonly openaiResponses: OpenAiSearchRulesSpec;
  readonly gemini: GeminiSearchRulesSpec;
  readonly claude: ClaudeSearchRulesSpec;
}

export interface EmbeddingAsymmetricRulesSpec {
  readonly hostContains: readonly string[];
  readonly modelPrefixes: readonly string[];
  readonly modelContains: readonly string[];
}

export const PROVIDER_PROTOCOL_ORDER: readonly ProviderType[] = [
  "OpenAI",
  "OpenAIResponses",
  "Google",
  "GeminiInteractions",
  "Claude"
];

export const PROVIDER_PROTOCOL_META: Readonly<Record<ProviderType, ProtocolMetaSpec>> = {
  "OpenAI": {
    "type": "OpenAI",
    "label": "OpenAI Chat Completions",
    "defaultBaseUrl": "https://api.openai.com/v1",
    "defaultPath": "/chat/completions",
    "defaultPresetId": "openai_chat_default"
  },
  "OpenAIResponses": {
    "type": "OpenAIResponses",
    "label": "OpenAI Responses",
    "defaultBaseUrl": "https://api.openai.com/v1",
    "defaultPath": "/responses",
    "defaultPresetId": "openai_responses_default"
  },
  "Google": {
    "type": "Google",
    "label": "Google Gemini",
    "defaultBaseUrl": "https://generativelanguage.googleapis.com/v1beta",
    "defaultPath": "/models",
    "defaultPresetId": "gemini_generate_default"
  },
  "GeminiInteractions": {
    "type": "GeminiInteractions",
    "label": "Google Gemini (Interactions)",
    "defaultBaseUrl": "https://generativelanguage.googleapis.com/v1",
    "defaultPath": "/interactions",
    "defaultPresetId": "gemini_interactions_ga"
  },
  "Claude": {
    "type": "Claude",
    "label": "Anthropic Claude",
    "defaultBaseUrl": "https://api.anthropic.com/v1",
    "defaultPath": "/messages",
    "defaultPresetId": "claude_2023_06"
  }
};

export const DEFAULT_BASE_URL_BY_TYPE_GENERATED: Readonly<Record<ProviderType, string>> = {
  "OpenAI": "https://api.openai.com/v1",
  "OpenAIResponses": "https://api.openai.com/v1",
  "Google": "https://generativelanguage.googleapis.com/v1beta",
  "GeminiInteractions": "https://generativelanguage.googleapis.com/v1",
  "Claude": "https://api.anthropic.com/v1"
};

export const DEFAULT_PATH_BY_TYPE_GENERATED: Readonly<Record<ProviderType, string>> = {
  "OpenAI": "/chat/completions",
  "OpenAIResponses": "/responses",
  "Google": "/models",
  "GeminiInteractions": "/interactions",
  "Claude": "/messages"
};

export const PROVIDER_TYPE_LABELS_GENERATED: Readonly<Record<ProviderType, string>> = {
  "OpenAI": "OpenAI Chat Completions",
  "OpenAIResponses": "OpenAI Responses",
  "Google": "Google Gemini",
  "GeminiInteractions": "Google Gemini (Interactions)",
  "Claude": "Anthropic Claude"
};

export const DIALECT_PRESET_SPECS: readonly DialectPresetSpec[] = [
  {
    "id": "openai_chat_default",
    "label": "OpenAI Chat 默认",
    "description": "现代 OpenAI Chat Completions（max_completion_tokens + stream_options）",
    "protocol": "OpenAI",
    "patch": {
      "presetId": "openai_chat_default",
      "maxTokensField": "max_completion_tokens",
      "systemRoleMode": "system",
      "authStyle": "bearer",
      "sendStreamOptions": true,
      "transport": "http_sse"
    }
  },
  {
    "id": "openai_chat_legacy_compat",
    "label": "OpenAI 兼容旧代理",
    "description": "兼容不支持 stream_options 或推理参数的老旧 OpenAI 兼容网关",
    "protocol": "OpenAI",
    "patch": {
      "presetId": "openai_chat_legacy_compat",
      "maxTokensField": "max_tokens",
      "systemRoleMode": "system",
      "authStyle": "bearer",
      "thinkingWireMode": {
        "mode": "omit"
      },
      "sendStreamOptions": false,
      "transport": "http_sse"
    }
  },
  {
    "id": "openai_chat_modern",
    "label": "OpenAI Chat 现代",
    "description": "现代 OpenAI Chat（max_completion_tokens + developer + reasoning_effort）",
    "protocol": "OpenAI",
    "patch": {
      "presetId": "openai_chat_modern",
      "maxTokensField": "max_completion_tokens",
      "systemRoleMode": "developer",
      "authStyle": "bearer",
      "thinkingWireMode": {
        "mode": "open_ai_effort"
      },
      "sendStreamOptions": true,
      "transport": "http_sse"
    }
  },
  {
    "id": "deepseek_chat",
    "label": "DeepSeek Chat",
    "description": "DeepSeek Chat/Reasoner（max_completion_tokens + 透传 reasoning_content）",
    "protocol": "OpenAI",
    "patch": {
      "presetId": "deepseek_chat",
      "maxTokensField": "max_completion_tokens",
      "systemRoleMode": "system",
      "authStyle": "bearer",
      "thinkingWireMode": {
        "mode": "deep_seek_reasoning_content"
      },
      "sendStreamOptions": true,
      "transport": "http_sse"
    }
  },
  {
    "id": "openai_responses_default",
    "label": "OpenAI Responses 默认",
    "description": "OpenAI Responses API（max_output_tokens + developer + 加密推理回传）",
    "protocol": "OpenAIResponses",
    "patch": {
      "presetId": "openai_responses_default",
      "maxTokensField": "max_output_tokens",
      "systemRoleMode": "developer",
      "authStyle": "bearer",
      "thinkingWireMode": {
        "mode": "open_ai_effort"
      },
      "includeEncryptedReasoning": true,
      "promptCacheRetention": "default",
      "truncationMode": "disabled",
      "serverStateMode": "stateless",
      "supportsServerState": true,
      "serverStateMaxAgeDays": 29,
      "transport": "http_sse"
    }
  },
  {
    "id": "gemini_generate_default",
    "label": "Gemini GenerateContent 默认",
    "description": "Google Gemini v1beta generateContent（x-goog-api-key + system_instruction）",
    "protocol": "Google",
    "patch": {
      "presetId": "gemini_generate_default",
      "maxTokensField": "max_output_tokens",
      "systemRoleMode": "system_instruction",
      "authStyle": "goog_api_key",
      "thinkingWireMode": {
        "mode": "omit"
      },
      "thinkingSummaries": "auto",
      "transport": "http_sse"
    }
  },
  {
    "id": "gemini_interactions_ga",
    "label": "Gemini Interactions GA",
    "description": "Google Gemini v1 Interactions GA（可续传 SSE + system_input）",
    "protocol": "GeminiInteractions",
    "patch": {
      "presetId": "gemini_interactions_ga",
      "maxTokensField": "max_output_tokens",
      "systemRoleMode": "interactions_system_input",
      "authStyle": "goog_api_key",
      "thinkingWireMode": {
        "mode": "omit"
      },
      "thinkingSummaries": "auto",
      "serverStateMode": "stateless",
      "supportsServerState": true,
      "serverStateMaxAgeDays": 6,
      "transport": "http_sse_resumable"
    }
  },
  {
    "id": "gemini_interactions_beta",
    "label": "Gemini Interactions Beta",
    "description": "Google Gemini v1beta Interactions 预览方言（system_instruction）",
    "protocol": "GeminiInteractions",
    "patch": {
      "presetId": "gemini_interactions_beta",
      "maxTokensField": "max_output_tokens",
      "systemRoleMode": "system_instruction",
      "authStyle": "goog_api_key",
      "thinkingWireMode": {
        "mode": "omit"
      },
      "thinkingSummaries": "auto",
      "serverStateMode": "stateless",
      "supportsServerState": true,
      "serverStateMaxAgeDays": 6,
      "transport": "http_sse_resumable"
    }
  },
  {
    "id": "claude_2023_06",
    "label": "Claude 2023-06-01",
    "description": "Anthropic Messages 经典 2023-06-01 协议与 5m 缓存",
    "protocol": "Claude",
    "patch": {
      "presetId": "claude_2023_06",
      "maxTokensField": "max_tokens",
      "systemRoleMode": "top_level_system",
      "authStyle": "x_api_key",
      "promptCacheTtl": "ephemeral5m",
      "promptCacheBlockFallback": false,
      "anthropicVersion": "2023-06-01",
      "strictClaude202610": false,
      "claudeWebSearchVersion": "web_search20250305",
      "transport": "http_sse"
    }
  },
  {
    "id": "claude_2026_10",
    "label": "Claude 2026-10-21",
    "description": "Anthropic Messages 2026-10-21 严格模式（Adaptive 思考 + web_search_20260318）",
    "protocol": "Claude",
    "patch": {
      "presetId": "claude_2026_10",
      "maxTokensField": "max_tokens",
      "systemRoleMode": "top_level_system",
      "authStyle": "x_api_key",
      "thinkingWireMode": {
        "mode": "adaptive",
        "display": "summarized"
      },
      "promptCacheTtl": "ephemeral5m",
      "promptCacheBlockFallback": false,
      "anthropicVersion": "2026-10-21",
      "strictClaude202610": true,
      "claudeWebSearchVersion": "web_search20260318",
      "transport": "http_sse"
    }
  },
  {
    "id": "claude_bedrock_proxy",
    "label": "Claude Bedrock / 代理兼容",
    "description": "面向 Bedrock 与转发代理启用块级 cache_control 回退",
    "protocol": "Claude",
    "patch": {
      "presetId": "claude_bedrock_proxy",
      "maxTokensField": "max_tokens",
      "systemRoleMode": "top_level_system",
      "authStyle": "x_api_key",
      "promptCacheTtl": "ephemeral5m",
      "promptCacheBlockFallback": true,
      "anthropicVersion": "2023-06-01",
      "strictClaude202610": false,
      "claudeWebSearchVersion": "web_search20250305",
      "transport": "http_sse"
    }
  }
];

export const PROVIDER_CATALOG_TEMPLATES: readonly ProviderCatalogTemplate[] = [
  {
    "id": "dashscope",
    "label": "阿里云百炼",
    "name": "阿里云百炼",
    "type": "OpenAI",
    "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
    "path": "",
    "iconName": "alibabacloud",
    "presetId": "openai_chat_default",
    "videoChannel": "dashscope",
    "bootstrapSeed": false
  },
  {
    "id": "volcengine",
    "label": "火山方舟",
    "name": "火山方舟",
    "type": "OpenAI",
    "baseUrl": "https://ark.cn-beijing.volces.com/api/v3",
    "path": "",
    "iconName": "doubao",
    "presetId": "openai_chat_default",
    "videoChannel": "ark",
    "bootstrapSeed": false
  },
  {
    "id": "deepseek",
    "label": "DeepSeek",
    "name": "DeepSeek",
    "type": "OpenAI",
    "baseUrl": "https://api.deepseek.com",
    "path": "",
    "iconName": "deepseek",
    "presetId": "deepseek_chat",
    "videoChannel": null,
    "bootstrapSeed": true
  },
  {
    "id": "openai_chat",
    "label": "OpenAI Chat",
    "name": "OpenAI",
    "type": "OpenAI",
    "baseUrl": "https://api.openai.com/v1",
    "path": "",
    "iconName": "openai",
    "presetId": "openai_chat_modern",
    "videoChannel": null,
    "bootstrapSeed": true
  },
  {
    "id": "openai_responses",
    "label": "OpenAI Responses",
    "name": "OpenAI Responses",
    "type": "OpenAIResponses",
    "baseUrl": "https://api.openai.com/v1",
    "path": "",
    "iconName": "openai",
    "presetId": "openai_responses_default",
    "videoChannel": null,
    "bootstrapSeed": false
  },
  {
    "id": "google",
    "label": "Gemini",
    "name": "Google Gemini",
    "type": "Google",
    "baseUrl": "https://generativelanguage.googleapis.com/v1beta",
    "path": "",
    "iconName": "gemini",
    "presetId": "gemini_generate_default",
    "videoChannel": null,
    "bootstrapSeed": true
  },
  {
    "id": "gemini_interactions",
    "label": "Gemini Interactions",
    "name": "Google Gemini Interactions",
    "type": "GeminiInteractions",
    "baseUrl": "https://generativelanguage.googleapis.com/v1",
    "path": "",
    "iconName": "gemini",
    "presetId": "gemini_interactions_ga",
    "videoChannel": null,
    "bootstrapSeed": false
  },
  {
    "id": "claude",
    "label": "Anthropic",
    "name": "Anthropic Claude",
    "type": "Claude",
    "baseUrl": "https://api.anthropic.com/v1",
    "path": "",
    "iconName": "anthropic",
    "presetId": "claude_2023_06",
    "videoChannel": null,
    "bootstrapSeed": true
  },
  {
    "id": "claude_2026_10",
    "label": "Claude 2026-10",
    "name": "Anthropic Claude (2026-10)",
    "type": "Claude",
    "baseUrl": "https://api.anthropic.com/v1",
    "path": "",
    "iconName": "anthropic",
    "presetId": "claude_2026_10",
    "videoChannel": null,
    "bootstrapSeed": false
  }
];

export const OFFICIAL_VIDEO_CHANNELS: OfficialVideoChannelsSpec = {
  "dashscope": {
    "title": "阿里云",
    "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
    "chatCompletionsPath": "/compatible-mode/v1/chat/completions",
    "hosts": [
      "dashscope.aliyuncs.com",
      "dashscope-intl.aliyuncs.com",
      "dashscope-us.aliyuncs.com",
      "cn-hongkong.dashscope.aliyuncs.com"
    ],
    "workspaceHostSuffixes": [
      ".cn-beijing.maas.aliyuncs.com",
      ".cn-hongkong.maas.aliyuncs.com",
      ".ap-southeast-1.maas.aliyuncs.com",
      ".us-east-1.maas.aliyuncs.com",
      ".ap-northeast-1.maas.aliyuncs.com"
    ]
  },
  "ark": {
    "title": "火山方舟",
    "baseUrl": "https://ark.cn-beijing.volces.com/api/v3",
    "chatCompletionsPath": "/api/v3/chat/completions",
    "hosts": [
      "ark.cn-beijing.volces.com"
    ],
    "workspaceHostSuffixes": []
  },
  "openaiExcludedHosts": [
    "api.openai.com"
  ]
};

export const VIDEO_MODEL_RULES: Readonly<Record<VideoModelChannel, VideoModelRuleSpec>> = {
  "dashscope": {
    "exact": [
      "qwen3.8-max",
      "qwen3-vl-plus"
    ],
    "prefixes": [
      "qwen-vl-",
      "qwen2.5-vl-",
      "qwen3-vl-"
    ],
    "excludeContains": []
  },
  "ark": {
    "exact": [
      "doubao-seed-2-1-pro-260915"
    ],
    "prefixes": [],
    "excludeContains": []
  },
  "gemini": {
    "exact": [
      "gemini-3.8-flash",
      "gemini-2.5-flash",
      "gemini-2.5-pro"
    ],
    "prefixes": [
      "gemini-1.5-",
      "gemini-2.",
      "gemini-3.",
      "gemini-3-",
      "gemini-4.",
      "gemini-4-"
    ],
    "excludeContains": [
      "-image",
      "embedding",
      "imagen"
    ]
  }
};

export const NATIVE_SEARCH_RULES: NativeSearchRulesSpec = {
  "openaiResponses": {
    "exact": [
      "o3",
      "o3-pro"
    ],
    "excludeExact": [
      "gpt-5-nano"
    ],
    "codenamePrefixes": [
      "gpt-5.6-",
      "gpt-6-",
      "gpt-6.1-"
    ],
    "codenames": [
      "astra",
      "sol",
      "terra",
      "luna"
    ],
    "versionedPrefix": "gpt-",
    "exactVersions": [
      "4.1",
      "5"
    ],
    "minorVersionPrefixes": [
      "5."
    ],
    "tierSuffixes": [
      "-mini",
      "-nano",
      "-pro"
    ]
  },
  "gemini": {
    "stripPrefix": "models/",
    "fixedFamilies": [
      {
        "prefix": "gemini-2.5-",
        "variants": [
          "pro",
          "flash",
          "flash-lite"
        ],
        "allowOptionalPreviewSuffix": false
      },
      {
        "prefix": "gemini-4-",
        "variants": [
          "carbon",
          "argon",
          "hydrogen"
        ],
        "allowOptionalPreviewSuffix": false
      }
    ],
    "minorVersionedFamilies": [
      {
        "majorPrefix": "gemini-3",
        "variants": [
          "pro",
          "flash",
          "flash-lite"
        ],
        "allowOptionalPreviewSuffix": true
      }
    ],
    "searchAllowsToolsPrefixes": [
      "gemini-3.",
      "gemini-3-",
      "gemini-4.",
      "gemini-4-"
    ]
  },
  "claude": {
    "exact": [
      "claude-3-7-sonnet",
      "claude-3-5-haiku"
    ],
    "familyPrefix": "claude-",
    "families": [
      "opus-",
      "sonnet-",
      "haiku-"
    ],
    "majorVersions": [
      "4",
      "5"
    ]
  }
};

export const MODEL_CAPABILITY_RULES: readonly AdvisoryModelCapabilitySpec[] = [
  {
    "matchKind": "exact",
    "pattern": "gpt-5-nano",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-5",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_chat_modern"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-5",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-5.5",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "openai_chat_modern"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-5.5",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-5.6",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "openai_chat_modern"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-5.6",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-6",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "openai_chat_modern"
  },
  {
    "matchKind": "prefix",
    "pattern": "gpt-6",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "o3",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_chat_modern"
  },
  {
    "matchKind": "prefix",
    "pattern": "o3",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "o4-mini",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_chat_modern"
  },
  {
    "matchKind": "prefix",
    "pattern": "o4-mini",
    "protocols": [
      "OpenAIResponses"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": true,
    "recommendedPresetId": "openai_responses_default"
  },
  {
    "matchKind": "prefix",
    "pattern": "deepseek-reasoner",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "deepseek_chat"
  },
  {
    "matchKind": "prefix",
    "pattern": "deepseek-chat",
    "protocols": [
      "OpenAI"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "deepseek_chat"
  },
  {
    "matchKind": "prefix",
    "pattern": "gemini-2.5",
    "protocols": [
      "Google",
      "GeminiInteractions"
    ],
    "geminiGeneration": "2.5",
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": null
  },
  {
    "matchKind": "prefix",
    "pattern": "gemini-3",
    "protocols": [
      "Google",
      "GeminiInteractions"
    ],
    "geminiGeneration": "3+",
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": null
  },
  {
    "matchKind": "prefix",
    "pattern": "gemini-4",
    "protocols": [
      "Google",
      "GeminiInteractions"
    ],
    "geminiGeneration": "3+",
    "claudeThinkingClass": null,
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": null
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-3-7",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "legacy_budget_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-opus-4",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "legacy_budget_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-sonnet-4",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "legacy_budget_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-haiku-4-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "legacy_budget_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-sonnet-4-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "legacy_budget_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-opus-4-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "legacy_budget_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-sonnet-4-6",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_and_budget",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-opus-4-6",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_and_budget",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2023_06"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-sonnet-4-7",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2026_10"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-opus-4-7",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2026_10"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2026_10"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-sonnet-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2026_10"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-opus-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2026_10"
  },
  {
    "matchKind": "prefix",
    "pattern": "claude-haiku-5",
    "protocols": [
      "Claude"
    ],
    "geminiGeneration": null,
    "claudeThinkingClass": "adaptive_only",
    "supportsInMemoryCacheRetention": false,
    "recommendedPresetId": "claude_2026_10"
  }
];

export const ADVISORY_MODEL_CAPABILITIES: readonly AdvisoryModelCapabilitySpec[] = MODEL_CAPABILITY_RULES;

export const EMBEDDING_ASYMMETRIC_RULES: EmbeddingAsymmetricRulesSpec = {
  "hostContains": [
    "nvidia.com"
  ],
  "modelPrefixes": [
    "nvidia/"
  ],
  "modelContains": [
    "nv-embed",
    "nemotron"
  ]
};

const WORKSPACE_PREFIX_RE = /^[a-z0-9][a-z0-9-]*$/;
const ASCII_DIGITS_RE = /^[0-9]+$/;
const ISO_DATE_SUFFIX_RE = /^(.+)-20[0-9]{2}-[0-9]{2}-[0-9]{2}$/;
const CLAUDE_DATE_SUFFIX_RE = /^(.+)-20[0-9]{6}$/;
const GEMINI_PREVIEW_DATE_SUFFIX_RE = /^(.+)-preview-[0-9]{2}-[0-9]{2}$/;

export function isDashScopeHost(host: string): boolean {
  return OFFICIAL_VIDEO_CHANNELS.dashscope.hosts.includes(host.toLowerCase());
}

export function isDashScopeWorkspaceHost(host: string): boolean {
  const lower = host.toLowerCase();
  return OFFICIAL_VIDEO_CHANNELS.dashscope.workspaceHostSuffixes.some((suffix) => {
    if (!lower.endsWith(suffix)) return false;
    const prefix = lower.slice(0, lower.length - suffix.length);
    return WORKSPACE_PREFIX_RE.test(prefix);
  });
}

export function isArkHost(host: string): boolean {
  return OFFICIAL_VIDEO_CHANNELS.ark.hosts.includes(host.toLowerCase());
}

export function isOpenAiVideoExcludedHost(host: string): boolean {
  return OFFICIAL_VIDEO_CHANNELS.openaiExcludedHosts.includes(host.toLowerCase());
}

export function matchesVideoModel(channel: VideoModelChannel, modelWireId: string): boolean {
  const rule = VIDEO_MODEL_RULES[channel];
  if (!rule) return false;
  const trimmedLower = modelWireId.trim().toLowerCase();
  const stripPrefix = NATIVE_SEARCH_RULES.gemini.stripPrefix;
  const lower = channel === "gemini" && trimmedLower.startsWith(stripPrefix) ? trimmedLower.slice(stripPrefix.length) : trimmedLower;
  if (!lower || rule.excludeContains.some((needle) => lower.includes(needle))) return false;
  return rule.exact.includes(lower) || rule.prefixes.some((p) => lower.startsWith(p));
}

function stripIsoDateSuffix(s: string): string {
  const m = ISO_DATE_SUFFIX_RE.exec(s);
  return m ? m[1] : s;
}

function stripClaudeVersionSuffix(s: string): string {
  if (s.endsWith("-latest")) return s.slice(0, -7);
  const m = CLAUDE_DATE_SUFFIX_RE.exec(s);
  return m ? m[1] : s;
}

function stripGeminiPreviewDateSuffix(s: string): string {
  const m = GEMINI_PREVIEW_DATE_SUFFIX_RE.exec(s);
  return m ? m[1] : s;
}

function isOpenAiSearchModel(id: string): boolean {
  const rules = NATIVE_SEARCH_RULES.openaiResponses;
  const base = stripIsoDateSuffix(id);
  if (rules.exact.includes(base)) return true;
  if (!base.startsWith(rules.versionedPrefix)) return false;
  if (rules.codenamePrefixes.some((p) => base.startsWith(p) && rules.codenames.includes(base.slice(p.length)))) {
    return true;
  }
  const rest = base.slice(rules.versionedPrefix.length);
  const tier = rules.tierSuffixes.find((suffix) => rest.endsWith(suffix));
  const ver = tier ? rest.slice(0, rest.length - tier.length) : rest;
  return (
    rules.exactVersions.includes(ver) ||
    rules.minorVersionPrefixes.some((p) => ver.startsWith(p) && ASCII_DIGITS_RE.test(ver.slice(p.length)))
  );
}

function extractGeminiMinorTail(afterMajor: string): string | null {
  if (afterMajor.startsWith("-")) return afterMajor.slice(1);
  if (!afterMajor.startsWith(".")) return null;
  const dashIdx = afterMajor.indexOf("-", 1);
  if (dashIdx <= 1) return null;
  const minor = afterMajor.slice(1, dashIdx);
  return ASCII_DIGITS_RE.test(minor) ? afterMajor.slice(dashIdx + 1) : null;
}

function matchesGeminiVariant(raw: string, variants: readonly string[], allowOptionalPreview: boolean): boolean {
  const variant = allowOptionalPreview && raw.endsWith("-preview") ? raw.slice(0, -8) : raw;
  return variants.includes(variant);
}

function isGeminiSearchModel(id: string): boolean {
  const rules = NATIVE_SEARCH_RULES.gemini;
  const base = stripGeminiPreviewDateSuffix(id);
  for (const fam of rules.fixedFamilies) {
    if (!base.startsWith(fam.prefix)) continue;
    if (matchesGeminiVariant(base.slice(fam.prefix.length), fam.variants, fam.allowOptionalPreviewSuffix)) {
      return true;
    }
  }
  for (const fam of rules.minorVersionedFamilies) {
    if (!base.startsWith(fam.majorPrefix)) continue;
    const tail = extractGeminiMinorTail(base.slice(fam.majorPrefix.length));
    if (tail !== null && matchesGeminiVariant(tail, fam.variants, fam.allowOptionalPreviewSuffix)) {
      return true;
    }
  }
  return false;
}

function isClaudeSearchModel(id: string): boolean {
  const rules = NATIVE_SEARCH_RULES.claude;
  const base = stripClaudeVersionSuffix(id);
  if (rules.exact.includes(base)) return true;
  if (!base.startsWith(rules.familyPrefix)) return false;
  const rest = base.slice(rules.familyPrefix.length);
  const fam = rules.families.find((f) => rest.startsWith(f));
  if (!fam) return false;
  const ver = rest.slice(fam.length);
  return rules.majorVersions.some(
    (major) => ver === major || (ver.startsWith(`${major}-`) && ASCII_DIGITS_RE.test(ver.slice(major.length + 1))),
  );
}

export function matchesNativeSearchModel(providerType: ProviderType, modelWireId: string): boolean {
  const stripPrefix = NATIVE_SEARCH_RULES.gemini.stripPrefix;
  const cleanId = modelWireId.startsWith(stripPrefix) ? modelWireId.slice(stripPrefix.length) : modelWireId;
  switch (providerType) {
    case "OpenAIResponses":
      return !NATIVE_SEARCH_RULES.openaiResponses.excludeExact.includes(cleanId) && isOpenAiSearchModel(cleanId);
    case "Google":
    case "GeminiInteractions":
      return isGeminiSearchModel(cleanId);
    case "Claude":
      return isClaudeSearchModel(cleanId);
    case "OpenAI":
      return false;
  }
}

export function geminiSearchAllowsTools(modelWireId: string): boolean {
  const rules = NATIVE_SEARCH_RULES.gemini;
  const clean = modelWireId.startsWith(rules.stripPrefix) ? modelWireId.slice(rules.stripPrefix.length) : modelWireId;
  const lower = clean.toLowerCase();
  return rules.searchAllowsToolsPrefixes.some((p) => lower.startsWith(p));
}

function normalizeModelId(raw: string): string {
  const stripPrefix = NATIVE_SEARCH_RULES.gemini.stripPrefix;
  const lower = raw.trim().toLowerCase();
  return lower.startsWith(stripPrefix) ? lower.slice(stripPrefix.length) : lower;
}

function matchesBoundaryPrefix(model: string, prefix: string): boolean {
  if (!model.startsWith(prefix)) return false;
  if (model.length === prefix.length) return true;
  const ch = model[prefix.length];
  return ch === "-" || ch === "." || ch === "_" || ch === "/" || ch === ":";
}

export function lookupAdvisoryModelCapability(
  providerType: ProviderType,
  modelWireId: string,
): AdvisoryModelCapability {
  const defaultPreset = PROVIDER_PROTOCOL_META[providerType].defaultPresetId;
  const norm = normalizeModelId(modelWireId);
  if (!norm) {
    return {
      matchedPattern: null,
      geminiGeneration: null,
      claudeThinkingClass: null,
      supportsInMemoryCacheRetention: false,
      recommendedPresetId: defaultPreset,
    };
  }
  const exact = MODEL_CAPABILITY_RULES.find(
    (e) => e.matchKind === "exact" && e.protocols.includes(providerType) && e.pattern === norm,
  );
  let matched: AdvisoryModelCapabilitySpec | undefined = exact;
  if (!matched) {
    for (const rule of MODEL_CAPABILITY_RULES) {
      if (rule.matchKind !== "prefix" || !rule.protocols.includes(providerType)) continue;
      if (!matchesBoundaryPrefix(norm, rule.pattern)) continue;
      if (!matched || rule.pattern.length > matched.pattern.length) {
        matched = rule;
      }
    }
  }
  if (!matched) {
    return {
      matchedPattern: null,
      geminiGeneration: null,
      claudeThinkingClass: null,
      supportsInMemoryCacheRetention: false,
      recommendedPresetId: defaultPreset,
    };
  }
  return {
    matchedPattern: matched.pattern,
    geminiGeneration: matched.geminiGeneration,
    claudeThinkingClass: matched.claudeThinkingClass,
    supportsInMemoryCacheRetention: matched.supportsInMemoryCacheRetention,
    recommendedPresetId: matched.recommendedPresetId ?? defaultPreset,
  };
}

export function needsAsymmetricEmbeddingInputType(baseUrl: string, modelWireId: string): boolean {
  const urlLower = baseUrl.toLowerCase();
  const modelLower = modelWireId.toLowerCase();
  return (
    EMBEDDING_ASYMMETRIC_RULES.hostContains.some((h) => urlLower.includes(h)) ||
    EMBEDDING_ASYMMETRIC_RULES.modelPrefixes.some((p) => modelLower.startsWith(p)) ||
    EMBEDDING_ASYMMETRIC_RULES.modelContains.some((c) => modelLower.includes(c))
  );
}
