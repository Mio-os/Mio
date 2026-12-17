export interface HealthResponse {
  ok: boolean;
  protocolVersion: number;
}

export interface ServerInfoResponse {
  nodeId: string;
  name: string;
  osName: string;
  arch: string;
  protocolVersion: number;
  capabilities: string[];
  platform: string;
  runtimeMode: string;
  sandboxBackend?: string | null;
  sandboxReady?: boolean;
}

/** 侧边栏主角：真实宿主机工作区（对齐 `core/model/Workspace.kt`）。 */
export interface Workspace {
  id: string;
  name: string;
  path: string;
  avatar: string;
  createdAt: number;
  updatedAt: number;
}

/** 角色卡 / 助手（对齐 `core/model/Assistant.kt`）。 */
export interface Assistant {
  id: string;
  name: string;
  avatar: string;
  description: string;
  personality?: string;
  scenario?: string;
  firstMessage?: string;
  mesExamples?: string;
  alternateGreetings?: string[];
}

/** 全局配置与会话配置快照（对齐 `core/model/SessionConfig.kt`）。 */
export interface SessionConfig {
  localTools?: string[];
  presetId?: string;
  regexEnabled?: boolean;
  regexGroupIds?: string[];
  compressModelId?: string;
  compressPrecompactPercent?: number;
  compressTriggerPercent?: number;
  compressKeepPercent?: number;
  compressRatio?: number;
  knowledgeBaseId?: string;
  workenvId?: string;
  workspaceId?: string;
  defaultAssistantId?: string;
  imageModelId?: string;
  advancedImageProfileId?: string;
  chatModelId?: string;
  workspaceContext?: boolean;
  workspaceBindingId?: string;
  workspaceCwd?: string;
  memoryAutoExtract?: boolean;
  memoryExtractModelId?: string;
  memoryExtractPresetId?: string;
  videoProfileId?: string;
  enabledHooks?: string[];
  /** 执行沙箱模式（`"off"` 宿主机直通 / `"strict"` 强制 OS 级沙箱，默认 `"off"`）。 */
  sandboxMode?: "off" | "strict";
  /** 严格沙箱网络策略（`"inherit"` 允许联网 / `"deny"` 断网，默认 `"inherit"`）。 */
  sandboxNetwork?: "inherit" | "deny";
  /** 是否在写入文件前自动拍摄 Shadow-Git 回合快照（默认关闭）。 */
  autoCheckpoints?: boolean;
}

export interface ChatSession {
  id: string;
  title: string;
  assistantId: string;
  modelId?: string | null;
  createdAt: number;
  updatedAt: number;
  pinned: boolean;
  parentSessionId?: string | null;
  config?: SessionConfig | null;
  sessionType: "MAIN" | "SUBAGENT";
  depth: number;
}

export type ProviderType = "OpenAI" | "OpenAIResponses" | "Google" | "Claude";

export interface Provider {
  id: string;
  name: string;
  type: ProviderType | string;
  baseUrl?: string;
  apiKey?: string;
  path?: string;
  enabled: boolean;
  kind: "MODEL" | "VOICE";
  thinkingPassback?: boolean;
}

export type ModelType = "CHAT" | "EMBEDDING" | "IMAGE" | "RERANK" | "TTS" | "ASR";
export type Modality = "TEXT" | "IMAGE" | "AUDIO";

export interface CompressResponse {
  outcome: string;
  foldedCount: number;
  reason?: string | null;
  chain?: ChatMessage[];
  prunedCalls?: number;
  freedTokens?: number;
}

export interface ThinkingLevelItem {
  label: string;
  value: string;
}

export interface ThinkingConfig {
  template: string;
  levels: ThinkingLevelItem[];
  selectedIndex: number;
}

export type SessionPermission = "PLAN" | "GUARDED" | "FULL";

export interface SessionPermissionState {
  mode: SessionPermission;
  challengeId?: string | null;
  stopping?: boolean;
}

export interface SelectionState {
  modelId: string;
  assistantId: string;
  sessionId: string;
  restoreLastSession?: boolean;
}

export type SessionGoalStatus = "ACTIVE" | "COMPLETED" | "STOPPED" | "EXHAUSTED";

/** 会话级自主续跑目标（1:1 对齐 `core/model/Goal.kt` 与 `job_goal_tools.rs::SessionGoal`）。 */
export interface SessionGoalInfo {
  text: string;
  status: SessionGoalStatus;
  turnCount: number;
  maxTurns: number;
  completedAt?: number | null;
}

export interface PendingMessageItem {
  id: string;
  preview: string;
  kind?: string;
  source?: string;
  parts?: ChatMessagePart[] | null;
  texts?: string[];
}

export interface SessionBranchResponse {
  sessionId?: string | null;
}

export interface LiveDisplayStats {
  replyId?: string | null;
  usage: TokenUsage;
  stats: GenerationStats;
}

export interface SessionSnapshot {
  sessionId: string;
  running: boolean;
  live?: LiveViewInfo | null;
  goal?: SessionGoalInfo | null;
  permission?: SessionPermissionState;
  approvals?: ToolApprovalInfo[];
  questions?: PendingQuestionInfo[];
  pending?: PendingMessageItem[];
  todos?: TodoItemInfo[];
  liveReplyId?: string | null;
  liveReplyParts?: ChatMessagePart[] | null;
  liveReplyRev?: number;
}

export interface ModelInfo {
  id: string;
  wireId: string;
  name: string;
  providerId: string;
  providerName: string;
  type: ModelType | string;
  inputModalities?: Modality[];
  outputModalities?: Modality[];
  contextTokens?: number;
  temperature?: number | null;
  topP?: number | null;
  thinking?: ThinkingConfig | null;
  maxOutputTokens?: number | null;
  capabilityConfig?: string;
  enabled?: boolean;
}

export type ChatRole = "User" | "Assistant";

export type ChatMessagePart =
  | {
      type: "thinking";
      content: string;
      createdAt?: number;
      finishedAt?: number | null;
      signature?: string | null;
    }
  | {
      type: "text";
      content: string;
    }
  | {
      type: "tool";
      name: string;
      content?: string;
      arguments?: string;
      running?: boolean;
      toolCallId?: string | null;
    }
  | {
      type: "hook";
      hookId: string;
      stage: string;
      title: string;
      detail?: string;
      status?: string;
      durationMs?: number | null;
      running?: boolean;
    }
  | {
      type: "image";
      url: string;
    }
  | {
      type: "document";
      url: string;
      fileName: string;
    }
  | {
      type: "summary";
      content: string;
      foldedFromId: string;
      foldedToId: string;
      createdAt?: number;
    }
  | {
      type: "deliverable";
      path: string;
      description: string;
    }
  | {
      type: "a2ui";
      raw: string;
    }
  | {
      type: "web_search";
      report?: unknown;
    }
  | {
      type: "mcp_app";
      serverId: string;
      toolName: string;
      resourceUri: string;
      title?: string;
      arguments?: string;
      resultJson?: string;
    };

export interface TokenUsage {
  promptTokens?: number;
  cachedTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
}

export interface ReplyContextBudget {
  promptTokens?: number;
  completionTokens?: number;
  coveredReplyTokens?: number;
}

/** 严格对齐双核 `GenerationStats` 7 字段（兼容读取历史 durationMs/firstTokenMs）。 */
export interface GenerationStats {
  requestCount?: number;
  modelTimeMs?: number;
  toolTimeMs?: number;
  ttftSumMs?: number;
  ttftCount?: number;
  interrupted?: boolean;
  contextBudget?: ReplyContextBudget | null;
}

export interface ChatMessage {
  id: string;
  role: ChatRole;
  parts: ChatMessagePart[];
  slotId?: string | null;
  slotOrder?: number;
  versionIndex?: number;
  isSelected?: boolean;
  modelId?: string | null;
  source?: string;
  createdAt: number;
  finishedAt?: number | null;
  usage?: TokenUsage | null;
  stats?: GenerationStats | null;
}

export interface SessionTimeline {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
}

export type PartPatch =
  | { type: "append_text"; index: number; delta: string }
  | { type: "append_thinking"; index: number; delta: string; finishedAt?: number | null }
  | { type: "append_part"; part: ChatMessagePart }
  | { type: "replace_part"; index: number; part: ChatMessagePart }
  | { type: "reset"; parts: ChatMessagePart[] };

export interface LiveActivityInfo {
  hookId: string;
  stage: string;
  label: string;
}

export interface LiveViewInfo {
  replyId?: string | null;
  phase?: string;
  flowNode?: string | null;
  runId?: string | null;
  output?: "THINKING" | "TOOL" | "REPLY" | string | null;
  awaitingConfirmation?: boolean;
  activity?: LiveActivityInfo | null;
  retry?: { attempt: number; maxAttempts: number; reason: string; delayMs: number } | null;
}

export interface ApprovalRememberOption {
  pattern: string;
  label: string;
}

export interface ToolApprovalInfo {
  id: string;
  sessionId: string;
  toolName: string;
  displayText: string;
  rememberOption?: ApprovalRememberOption | null;
  riskWarning?: string | null;
}

export interface QuestionOptionInfo {
  label: string;
  description?: string | null;
}

export interface PendingQuestionInfo {
  id: string;
  question: string;
  options?: QuestionOptionInfo[];
  header?: string | null;
  multiSelect?: boolean;
  createdAt?: number;
  sessionId?: string;
}

export interface TodoItemInfo {
  id?: string;
  content?: string;
  text?: string;
  title?: string;
  status?: string;
  completed?: boolean;
}

export type ServerEvent =
  | { type: "heartbeat"; serverTimeMs: number; resumed?: boolean }
  | {
      type: "invalidate";
      scope: string;
      id?: string | null;
      replyId?: string | null;
      message?: ChatMessage | null;
      versions?: string[] | null;
    }
  | { type: "display_started"; sessionId: string; replyId?: string | null }
  | { type: "display_ended"; sessionId: string; replyId?: string | null }
  | { type: "display_failed"; sessionId: string; message: string; runId?: string | null }
  | {
      type: "display_parts";
      sessionId: string;
      replyId?: string | null;
      parts: ChatMessagePart[];
    }
  | {
      type: "display_parts_delta";
      sessionId: string;
      replyId?: string | null;
      baseRev: number;
      rev: number;
      ops: PartPatch[];
    }
  | {
      type: "display_stats";
      sessionId: string;
      replyId?: string | null;
      usage: TokenUsage;
      stats: GenerationStats;
    }
  | {
      type: "terminal";
      sessionId: string;
      runId: string;
      kind: string;
      replyId?: string | null;
      message?: string | null;
    }
  | {
      type: "live_state";
      sessionId: string;
      running: boolean;
      live?: LiveViewInfo | null;
      goal?: SessionGoalInfo | null;
    }
  | {
      type: "interactions";
      sessionId: string;
      approvals?: ToolApprovalInfo[];
      questions?: PendingQuestionInfo[];
    }
  | {
      type: "permission_state";
      sessionId: string;
      state: SessionPermissionState;
    }
  | {
      type: "pending_queue";
      sessionId: string;
      items?: PendingMessageItem[];
    }
  | {
      type: "todo_state";
      sessionId: string;
      items?: TodoItemInfo[];
    }
  | {
      type: "hook_executed";
      sessionId: string;
      hookId: string;
      event: string;
      outcome: string;
      durationMs: number;
      detail?: string | null;
      runId?: string | null;
    }
  | { type: string; [key: string]: unknown };

export interface ServerEventEnvelope {
  seq: number;
  timestampMs: number;
  event: ServerEvent;
}

export interface SendChatRequest {
  sessionId: string | null;
  workspaceId?: string;
  assistantId?: string;
  modelId: string;
  text: string;
  parts?: ChatMessagePart[];
  requestId: string;
}

export interface SendChatResponse {
  accepted: boolean;
  sessionId: string;
  runId: string;
  queued: boolean;
  message?: string | null;
}

export interface SavedNodeProfile {
  id: string;
  name: string;
  baseUrl: string;
  token: string;
}
