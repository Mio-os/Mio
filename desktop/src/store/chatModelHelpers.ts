import type {
  ChatSession,
  ModelInfo,
  Provider,
  SessionConfig,
  ThinkingConfig,
  ThinkingLevelItem,
  Workspace,
} from "@/api/types";

const OPENAI_THINKING_TEMPLATE = '{\n  "reasoning_effort": $think\n}';
const OPENAI_RESPONSES_THINKING_TEMPLATE = '{\n  "reasoning": {\n    "effort": $think\n  }\n}';
const GOOGLE_THINKING_TEMPLATE =
  '{\n  "generationConfig": {\n    "thinkingConfig": {\n      "thinkingLevel": $think,\n      "includeThoughts": true\n    }\n  }\n}';
const GEMINI_INTERACTIONS_THINKING_TEMPLATE =
  '{\n  "generation_config": {\n    "thinking_level": $think,\n    "thinking_summaries": "auto"\n  }\n}';
const CLAUDE_THINKING_TEMPLATE =
  '{\n  "thinking": {\n    "type": "adaptive",\n    "display": "summarized"\n  },\n  "output_config": {\n    "effort": $think\n  }\n}';

const OPENAI_LEVELS: ThinkingLevelItem[] = [
  { label: "关闭", value: "" },
  { label: "低", value: "low" },
  { label: "中", value: "medium" },
  { label: "高", value: "high" },
];

const OPENAI_RESPONSES_LEVELS: ThinkingLevelItem[] = [
  { label: "默认", value: "" },
  { label: "最小", value: "minimal" },
  { label: "低", value: "low" },
  { label: "中", value: "medium" },
  { label: "高", value: "high" },
];

const GOOGLE_LEVELS: ThinkingLevelItem[] = [
  { label: "默认", value: "" },
  { label: "最小", value: "minimal" },
  { label: "低", value: "low" },
  { label: "中", value: "medium" },
  { label: "高", value: "high" },
  { label: "极高", value: "xhigh" },
];

const CLAUDE_LEVELS: ThinkingLevelItem[] = [
  { label: "默认", value: "" },
  { label: "低", value: "low" },
  { label: "中", value: "medium" },
  { label: "高", value: "high" },
  { label: "极高", value: "xhigh" },
  { label: "最大", value: "max" },
];

/** 对齐 `core/model/ThinkingConfig.kt` 的 `ProviderType.defaultThinking()`。 */
export function defaultThinkingForProvider(providerType?: string): ThinkingConfig {
  switch (providerType) {
    case "OpenAIResponses":
      return { template: OPENAI_RESPONSES_THINKING_TEMPLATE, levels: OPENAI_RESPONSES_LEVELS, selectedIndex: 0 };
    case "Google":
      return { template: GOOGLE_THINKING_TEMPLATE, levels: GOOGLE_LEVELS, selectedIndex: 0 };
    case "GeminiInteractions":
      return {
        template: GEMINI_INTERACTIONS_THINKING_TEMPLATE,
        levels: GOOGLE_LEVELS,
        selectedIndex: 0,
      };
    case "Claude":
      return { template: CLAUDE_THINKING_TEMPLATE, levels: CLAUDE_LEVELS, selectedIndex: 0 };
    default:
      return { template: OPENAI_THINKING_TEMPLATE, levels: OPENAI_LEVELS, selectedIndex: 0 };
  }
}

export function resolveThinkingConfig(
  model: ModelInfo | null | undefined,
  providers: Provider[],
): ThinkingConfig {
  const providerType = model
    ? providers.find((p) => p.id === model.providerId)?.type
    : undefined;
  return model?.thinking ?? defaultThinkingForProvider(providerType);
}

/** 对齐 `core/domain/session/ModelThinkingSelection.kt`：选中协议默认时归一为 `null`。 */
export function nextThinkingSelection(
  model: ModelInfo,
  providers: Provider[],
  index: number,
): ThinkingConfig | null {
  const providerType = providers.find((p) => p.id === model.providerId)?.type;
  const def = defaultThinkingForProvider(providerType);
  const base = model.thinking ?? def;
  const maxIdx = Math.max(0, base.levels.length - 1);
  const clamped = Math.max(0, Math.min(index, maxIdx));
  const next: ThinkingConfig = { ...base, selectedIndex: clamped };
  const isDefault =
    next.selectedIndex === def.selectedIndex &&
    next.template === def.template &&
    next.levels.length === def.levels.length &&
    next.levels.every((lv, i) => lv.label === def.levels[i].label && lv.value === def.levels[i].value);
  return isDefault ? null : next;
}

/**
 * 与安卓 `ChatDrawerViewModel.filterSessionsForWorkspace` 保持一致的归属判定：
 * 会话有有效 workspaceId 时归属对应工作区；否则归属首个工作区。
 */
export function filterSessionsByWorkspace(
  sessions: ChatSession[],
  workspaces: Workspace[],
  activeWorkspaceId: string | null,
): ChatSession[] {
  if (workspaces.length === 0) return sessions;
  const validIds = new Set(workspaces.map((w) => w.id));
  const defaultId = workspaces[0].id;
  const effectiveId =
    activeWorkspaceId && validIds.has(activeWorkspaceId) ? activeWorkspaceId : defaultId;
  return sessions.filter((s) => {
    const wsId = s.config?.workspaceId;
    const owner = wsId && validIds.has(wsId) ? wsId : defaultId;
    return owner === effectiveId;
  });
}

/**
 * 与后端 `ChatGenerationRunner.kt:113` 严格同口径解析当前有效模型 ID：
 * `session.modelId → session.config.chatModelId → globalConfig.chatModelId → selection.modelId → 首个 CHAT 模型`。
 * 只返回在当前 `models` 列表中真实存在的模型 ID，避免脏 ID 假选中。
 */
export function resolveEffectiveModelId(
  session: ChatSession | null | undefined,
  globalConfig: SessionConfig | null | undefined,
  selectionModelId: string,
  models: ModelInfo[],
): string {
  const validIds = new Set(models.map((m) => m.id));
  const candidates = [
    session?.modelId ?? "",
    session?.config?.chatModelId ?? "",
    globalConfig?.chatModelId ?? "",
    selectionModelId,
  ];
  for (const id of candidates) {
    const clean = id.trim();
    if (clean && validIds.has(clean)) return clean;
  }
  const chatModels = models.filter((m) => m.type === "CHAT");
  return chatModels[0]?.id ?? models[0]?.id ?? "";
}
