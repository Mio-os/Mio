import type * as Generated from "./generated/mioModel.generated";

/**
 * 核心聊天、模型、会话、事件流与权限 DTO。
 * 全部 Rust `mio-model` 线协议类型均单源引用 `./generated/mioModel.generated`，严禁手工重复抄写。
 */

export type {
  Assistant,
  ChatMessagePart,
  ChatRole,
  GenerationStats,
  HealthResponse,
  Modality,
  ModelType,
  PartPatch,
  Provider,
  ProviderType,
  ReplyContextBudget,
  ServerEvent,
  ServerEventEnvelope,
  ServerInfoResponse,
  SessionPermission,
  SessionPermissionState,
  ThinkingConfig,
  ToolCallStatus,
  Workspace,
} from "./generated/mioModel.generated";

export type ThinkingLevelItem = Generated.ThinkingLevel;
export type SelectionState = Generated.SelectionDto;
export type PendingMessageItem = Generated.PendingMessageDto;
export type SessionBranchResponse = Generated.SessionBranchResponseDto;
export type LiveActivityInfo = Generated.ActivityDto;
export type LiveViewInfo = Generated.LiveViewDto;
export type ApprovalRememberOption = Generated.ApprovalRememberOptionDto;
export type ToolApprovalInfo = Generated.ToolApprovalDto;
export type QuestionOptionInfo = Generated.QuestionOptionDto;
export type PendingQuestionInfo = Generated.PendingQuestionDto;
export type TodoItemInfo = Generated.TodoItem;
export type SendChatResponse = Generated.SendChatResponseDto;
export type TokenUsage = Generated.WireTokenUsage;

/** 全局配置与会话配置快照（对应 Rust `ChatSession.config: Option<serde_json::Value>` 的强类型视图）。 */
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
  containerId?: string;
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

/** 细化 Rust `Option<JsonValue>` 的 `config` 列（其余字段 100% 继承单源生成）。 */
export type ChatSession = Omit<Generated.ChatSession, "config"> & {
  config?: SessionConfig | null;
};

/** 细化 Rust `Option<JsonValue>` 的 `thinking` 列（其余字段 100% 继承单源生成）。 */
export type ModelInfo = Omit<Generated.ModelInfo, "thinking"> & {
  thinking?: Generated.ThinkingConfig | null;
};

/** 细化 Rust `Option<JsonValue>` 的 `usage`/`stats` 列（其余字段 100% 继承单源生成）。 */
export type ChatMessage = Omit<Generated.ChatMessage, "usage" | "stats"> & {
  usage?: Generated.WireTokenUsage | null;
  stats?: Generated.GenerationStats | null;
};

/** 会话时间线（复用细化后的 `ChatMessage`，其余字段 100% 继承单源生成）。 */
export type SessionTimeline = Omit<Generated.SessionTimeline, "messages"> & {
  messages: ChatMessage[];
};

/** 压缩响应（复用细化后的 `ChatMessage`，其余字段 100% 继承单源生成）。 */
export type CompressResponse = Omit<Generated.CompressResponseDto, "chain"> & {
  chain: ChatMessage[];
};

export type SessionGoalStatus = "ACTIVE" | "COMPLETED" | "STOPPED" | "EXHAUSTED";

/** 会话级自主续跑目标（对应 Rust `SessionSnapshotDto.goal: Option<serde_json::Value>` 的强类型视图）。 */
export interface SessionGoalInfo {
  text: string;
  status: SessionGoalStatus;
  turnCount: number;
  maxTurns: number;
  completedAt?: number | null;
}

/** 细化 Rust `Option<JsonValue>` 的 `goal` 列（其余字段 100% 继承单源生成）。 */
export type SessionSnapshot = Omit<Generated.SessionSnapshotDto, "goal"> & {
  goal?: SessionGoalInfo | null;
};

export interface LiveDisplayStats {
  replyId?: string | null;
  usage: TokenUsage;
  stats: Generated.GenerationStats;
}

export type WorkspaceConfig = Omit<Generated.WorkspaceConfigDto, "effective" | "overrides"> & {
  effective: SessionConfig;
  overrides: Partial<SessionConfig>;
};

/** 前端发送聊天入参包装（由 `httpMioClient.ts` 转换为线协议 `SendChatDto`）。 */
export interface SendChatRequest {
  sessionId: string | null;
  workspaceId?: string;
  draftConfig?: Partial<SessionConfig>;
  permissionMode?: Generated.SessionPermission;
  assistantId?: string;
  modelId: string;
  text: string;
  parts?: Generated.ChatMessagePart[];
  requestId: string;
}

/** 前端本地保存的远端节点连接档案（纯前端配置，非 Rust 线协议）。 */
export interface SavedNodeProfile {
  id: string;
  name: string;
  baseUrl: string;
  token: string;
}
