/* eslint-disable */
// AUTO-GENERATED FROM `core-rs/crates/mio-model/src/*.rs` — DO NOT EDIT MANUALLY.
// Regenerate with: `python tools/codegen/generate_ts_contracts.py`
// Coverage: 312 serializable Rust structs/enums out of 315 total public mio-model types.

export type JsonValue =
  | string
  | number
  | boolean
  | null
  | JsonValue[]
  | { [key: string]: JsonValue };

// Source: core-rs/crates/mio-model/src/chat.rs:22
export type ChatRole = "User" | "Assistant";

// Source: core-rs/crates/mio-model/src/chat.rs:53
export type ReceiptPlacement = "SAME_RUN" | "NEW_RUN";

// Source: core-rs/crates/mio-model/src/chat.rs:64
export type ToolCallStatus =
  | "STREAMING_ARGS"
  | "AWAITING_APPROVAL"
  | "RUNNING"
  | "BACKGROUNDED"
  | "SUCCEEDED"
  | "FAILED"
  | "TIMED_OUT"
  | "CANCELLED"
  | "DENIED"
  | "INTERRUPTED";

// Source: core-rs/crates/mio-model/src/chat.rs:80
export type ChatMessagePart =
  | { type: "thinking"; content: string; createdAt: number; finishedAt?: number | null; signature?: string | null }
  | { type: "text"; content: string }
  | { type: "tool"; name: string; content: string; arguments: string; running: boolean; status?: ToolCallStatus | null; jobId?: string | null; toolCallId?: string | null; thoughtSignature?: string | null }
  | { type: "image"; url: string }
  | { type: "document"; url: string; fileName: string }
  | { type: "summary"; content: string; foldedFromId: string; foldedToId: string; createdAt: number }
  | { type: "deliverable"; path: string; description: string }
  | { type: "web_search"; report: JsonValue }
  | { type: "a2ui"; raw: string }
  | { type: "mcp_app"; serverId: string; toolName: string; resourceUri: string; title: string; arguments: string; resultJson: string }
  | { type: "hook"; hookId: string; stage: string; title: string; detail: string; status: string; durationMs?: number | null; running: boolean }
  | { type: "native_state"; protocol: string; originProviderId: string; originModelId: string; payload: JsonValue; blockOrder?: string[] | null };

// Source: core-rs/crates/mio-model/src/chat.rs:216
export interface ChatMessage {
  id: string;
  role: ChatRole;
  parts: ChatMessagePart[];
  slotId?: string | null;
  slotOrder: number;
  versionIndex: number;
  isSelected: boolean;
  modelId?: string | null;
  source: string;
  createdAt: number;
  finishedAt?: number | null;
  usage?: JsonValue | null;
  lastUsage?: JsonValue | null;
  stats?: JsonValue | null;
  receiptPlacement?: ReceiptPlacement | null;
}
export interface ChatMessageInput {
  id: string;
  role: ChatRole;
  parts: ChatMessagePart[];
  slotId?: string | null;
  slotOrder?: number;
  versionIndex?: number;
  isSelected?: boolean;
  modelId?: string | null;
  source?: string;
  createdAt?: number;
  finishedAt?: number | null;
  usage?: JsonValue | null;
  lastUsage?: JsonValue | null;
  stats?: JsonValue | null;
  receiptPlacement?: ReceiptPlacement | null;
}

// Source: core-rs/crates/mio-model/src/chat.rs:256
export interface SessionTimeline {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
}

// Source: core-rs/crates/mio-model/src/chat.rs:262
export type TimelineWindowMode = "Around" | "Before" | "After" | "Refresh";

// Source: core-rs/crates/mio-model/src/chat.rs:272
export interface TimelineWindowRequest {
  anchorId?: string | null;
  mode: TimelineWindowMode;
  lastId?: string | null;
  fallbackId?: string | null;
}
export interface TimelineWindowRequestInput {
  anchorId?: string | null;
  mode?: TimelineWindowMode;
  lastId?: string | null;
  fallbackId?: string | null;
}

// Source: core-rs/crates/mio-model/src/chat.rs:285
export interface TimelineWindow {
  timeline: SessionTimeline;
  hasOlder: boolean;
  newerCount: number;
  restoredAnchorId?: string | null;
}

// Source: core-rs/crates/mio-model/src/chat.rs:295
export interface Assistant {
  id: string;
  name: string;
  avatar: string;
  description: string;
  personality: string;
  scenario: string;
  firstMessage: string;
  mesExamples: string;
  alternateGreetings: string[];
}
export interface AssistantInput {
  id?: string;
  name: string;
  avatar?: string;
  description?: string;
  personality?: string;
  scenario?: string;
  firstMessage?: string;
  mesExamples?: string;
  alternateGreetings?: string[];
}

// Source: core-rs/crates/mio-model/src/chat.rs:317
export type SessionType = "MAIN" | "SUBAGENT";

// Source: core-rs/crates/mio-model/src/chat.rs:334
export interface ChatSession {
  id: string;
  title: string;
  assistantId: string;
  modelId?: string | null;
  createdAt: number;
  updatedAt: number;
  pinned: boolean;
  parentSessionId?: string | null;
  originMessageId?: string | null;
  config?: JsonValue | null;
  sessionType: SessionType;
  depth: number;
  dispatchedByAutomation: boolean;
}
export interface ChatSessionInput {
  id: string;
  title: string;
  assistantId?: string;
  modelId?: string | null;
  createdAt?: number;
  updatedAt?: number;
  pinned?: boolean;
  parentSessionId?: string | null;
  originMessageId?: string | null;
  config?: JsonValue | null;
  sessionType?: SessionType;
  depth?: number;
  dispatchedByAutomation?: boolean;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:11
export interface AsrTranscribeRequestDto {
  provider: Provider;
  modelName: string;
  audioBase64: string;
  fileName: string;
  language: string;
  prompt: string;
  protocol: string;
}
export interface AsrTranscribeRequestDtoInput {
  provider: Provider;
  modelName: string;
  audioBase64: string;
  fileName?: string;
  language?: string;
  prompt?: string;
  protocol?: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:35
export interface TtsSynthesizeRequestDto {
  provider: Provider;
  modelName: string;
  voice: string;
  text: string;
  responseFormat: string;
  protocol: string;
  instruction: string;
}
export interface TtsSynthesizeRequestDtoInput {
  provider: Provider;
  modelName: string;
  voice: string;
  text: string;
  responseFormat?: string;
  protocol?: string;
  instruction?: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:54
export interface GeminiVoiceDto {
  id: string;
  displayName: string;
  type: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:63
export interface GeminiVoicesListRequestDto {
  profile: JsonValue;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:69
export interface GeminiVoiceReplicateRequestDto {
  profile: JsonValue;
  name: string;
  sampleBase64: string;
  consentBase64: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:80
export interface AdvancedImageAccessDto {
  profile: JsonValue;
  apiKey: string;
}
export interface AdvancedImageAccessDtoInput {
  profile: JsonValue;
  apiKey?: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:88
export interface VideoAccessDto {
  profile: JsonValue;
  apiKey: string;
}
export interface VideoAccessDtoInput {
  profile: JsonValue;
  apiKey?: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:96
export interface SimpleImageGenRequestDto {
  provider: Provider;
  modelName: string;
  prompt: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:104
export interface AdvancedImageGenRequestDto {
  profile: JsonValue;
  apiKey: string;
  prompt: string;
  aspectRatio: string;
}
export interface AdvancedImageGenRequestDtoInput {
  profile: JsonValue;
  apiKey?: string;
  prompt: string;
  aspectRatio?: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:115
export interface ComfyDefinitionsRequestDto {
  base: string;
  key: string;
}
export interface ComfyDefinitionsRequestDtoInput {
  base: string;
  key?: string;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:123
export interface ComfyProfileTestRequestDto {
  base: string;
  key: string;
  graph: JsonValue;
  args: Record<string, JsonValue>;
  video: boolean;
}
export interface ComfyProfileTestRequestDtoInput {
  base: string;
  key?: string;
  graph: JsonValue;
  args?: Record<string, JsonValue>;
  video?: boolean;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:136
export interface ComfyImageJobDto {
  id: string;
  owner: string;
  state: string;
  detail: string;
  image?: string | null;
}
export interface ComfyImageJobDtoInput {
  id: string;
  owner: string;
  state: string;
  detail?: string;
  image?: string | null;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:148
export interface ComfyImageJobSubmitDto {
  source: JsonValue;
  args: Record<string, JsonValue>;
  owner: string;
  operation: string;
  offer?: JsonValue | null;
}
export interface ComfyImageJobSubmitDtoInput {
  source: JsonValue;
  args?: Record<string, JsonValue>;
  owner?: string;
  operation?: string;
  offer?: JsonValue | null;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:162
export interface VideoTaskDto {
  id: string;
  owner: string;
  prompt: string;
  profileName: string;
  phase: string;
  detail: string;
  updated: number;
  durationMs: number;
  width: number;
  height: number;
}
export interface VideoTaskDtoInput {
  id: string;
  owner: string;
  prompt: string;
  profileName: string;
  phase: string;
  detail?: string;
  updated?: number;
  durationMs?: number;
  width?: number;
  height?: number;
}

// Source: core-rs/crates/mio-model/src/creation_dtos.rs:182
export interface VideoSubmitDto {
  profileId: string;
  prompt: string;
  owner: string;
  operation: string;
  arguments?: Record<string, JsonValue> | null;
  offer?: JsonValue | null;
}
export interface VideoSubmitDtoInput {
  profileId: string;
  prompt?: string;
  owner?: string;
  operation?: string;
  arguments?: Record<string, JsonValue> | null;
  offer?: JsonValue | null;
}

// Source: core-rs/crates/mio-model/src/dialect.rs:56
export type MaxTokensField = "max_tokens" | "max_completion_tokens" | "max_output_tokens";

// Source: core-rs/crates/mio-model/src/dialect.rs:64
export type SystemRoleMode = "system" | "developer" | "top_level_system" | "system_instruction" | "interactions_system_input";

// Source: core-rs/crates/mio-model/src/dialect.rs:74
export type AuthStyle = "bearer" | "x_api_key" | "goog_api_key";

// Source: core-rs/crates/mio-model/src/dialect.rs:82
export type ThinkingDisplayMode = "summarized" | "omitted";

// Source: core-rs/crates/mio-model/src/dialect.rs:89
export type ThinkingSummariesMode = "auto" | "none";

// Source: core-rs/crates/mio-model/src/dialect.rs:96
export type PromptCacheTtl = "disabled" | "ephemeral5m" | "ephemeral1h";

// Source: core-rs/crates/mio-model/src/dialect.rs:104
export type PromptCacheRetention = "default" | "disabled" | "in_memory" | "24h";

// Source: core-rs/crates/mio-model/src/dialect.rs:115
export type TruncationMode = "disabled" | "auto";

// Source: core-rs/crates/mio-model/src/dialect.rs:122
export type ServerStateMode = "stateless" | "chained_if_eligible";

// Source: core-rs/crates/mio-model/src/dialect.rs:129
export type ReasoningSummaryMode = "omit" | "auto" | "concise" | "detailed";

// Source: core-rs/crates/mio-model/src/dialect.rs:138
export type ClaudeWebSearchVersion = "web_search20250305" | "web_search20260209" | "web_search20260318";

// Source: core-rs/crates/mio-model/src/dialect.rs:157
export type StreamTransportKind = "http_sse" | "http_sse_resumable" | "web_socket";

// Source: core-rs/crates/mio-model/src/dialect.rs:165
export type ThinkingWireMode =
  | { mode: "omit" }
  | { mode: "explicit_disabled" }
  | { mode: "legacy_budget" }
  | { mode: "adaptive"; display: ThinkingDisplayMode }
  | { mode: "level" }
  | { mode: "open_ai_effort" }
  | { mode: "deep_seek_reasoning_content" };

// Source: core-rs/crates/mio-model/src/dialect.rs:178
export interface ProtocolDialectPatch {
  schemaVersion?: number | null;
  presetId?: string | null;
  maxTokensField?: MaxTokensField | null;
  systemRoleMode?: SystemRoleMode | null;
  authStyle?: AuthStyle | null;
  thinkingWireMode?: ThinkingWireMode | null;
  includeEncryptedReasoning?: boolean | null;
  thinkingSummaries?: ThinkingSummariesMode | null;
  thinkingBudgetTokens?: number | null;
  fallbackMaxTokens?: number | null;
  sendStreamOptions?: boolean | null;
  promptCacheTtl?: PromptCacheTtl | null;
  promptCacheBlockFallback?: boolean | null;
  promptCacheRetention?: PromptCacheRetention | null;
  promptCacheKey?: string | null;
  truncationMode?: TruncationMode | null;
  serverStateMode?: ServerStateMode | null;
  supportsServerState?: boolean | null;
  serverStateMaxAgeDays?: number | null;
  reasoningSummary?: ReasoningSummaryMode | null;
  anthropicVersion?: string | null;
  strictClaude202610?: boolean | null;
  claudeWebSearchVersion?: ClaudeWebSearchVersion | null;
  enableServerCompaction?: boolean | null;
  enableUrlContext?: boolean | null;
  enableCodeExecution?: boolean | null;
  transport?: StreamTransportKind | null;
  retryableHttpStatuses?: number[] | null;
}

// Source: core-rs/crates/mio-model/src/dialect.rs:240
export interface DialectProfile {
  schemaVersion: number;
  presetId?: string | null;
  maxTokensField: MaxTokensField;
  systemRoleMode: SystemRoleMode;
  authStyle: AuthStyle;
  thinkingWireMode: ThinkingWireMode;
  includeEncryptedReasoning: boolean;
  thinkingSummaries: ThinkingSummariesMode;
  thinkingBudgetTokens?: number | null;
  fallbackMaxTokens?: number | null;
  sendStreamOptions: boolean;
  promptCacheTtl: PromptCacheTtl;
  promptCacheBlockFallback: boolean;
  promptCacheRetention: PromptCacheRetention;
  promptCacheKey?: string | null;
  truncationMode: TruncationMode;
  serverStateMode: ServerStateMode;
  supportsServerState: boolean;
  serverStateMaxAgeDays: number;
  reasoningSummary: ReasoningSummaryMode;
  anthropicVersion?: string | null;
  strictClaude202610: boolean;
  claudeWebSearchVersion: ClaudeWebSearchVersion;
  enableServerCompaction: boolean;
  enableUrlContext: boolean;
  enableCodeExecution: boolean;
  transport: StreamTransportKind;
  retryableHttpStatuses: number[];
}

// Source: core-rs/crates/mio-model/src/flow.rs:97
export interface FlowSignal {
  flowId: string;
  seq: number;
  ts: number;
  sessionId?: string | null;
  parentSessionId?: string | null;
  runId?: string | null;
  from: string;
  to: string;
  fromPort?: string | null;
  toPort?: string | null;
  subTarget?: string | null;
  phase: string;
  label: string;
  bytes?: number | null;
  count?: number | null;
  durationMs?: number | null;
  detail?: string | null;
}

// Source: core-rs/crates/mio-model/src/flow.rs:130
export interface FlowSnapshot {
  topologyVersion: number;
  serverTimeMs: number;
  activeFlows: FlowSignal[];
  recentFlows: FlowSignal[];
}
export interface FlowSnapshotInput {
  topologyVersion: number;
  serverTimeMs: number;
  activeFlows?: FlowSignal[];
  recentFlows?: FlowSignal[];
}

// Source: core-rs/crates/mio-model/src/flow.rs:142
export interface NetworkLogEntry {
  id: string;
  timestamp: number;
  method: string;
  url: string;
  requestHeaders: Record<string, string>;
  requestBodyBytes?: number | null;
  requestBodyCaptureFailed: boolean;
  responseCode?: number | null;
  responseHeaders: Record<string, string>;
  responseBody?: string | null;
  responseBodyTruncated: boolean;
  responseBodyBytes: number;
  responseBodyDone: boolean;
  responseBodyStatus: string;
  responseBodyError?: string | null;
  lastByteAt?: number | null;
  cancelSource?: string | null;
  runId?: string | null;
  sessionId?: string | null;
  durationMs?: number | null;
  error?: string | null;
}
export interface NetworkLogEntryInput {
  id: string;
  timestamp: number;
  method: string;
  url: string;
  requestHeaders?: Record<string, string>;
  requestBodyBytes?: number | null;
  requestBodyCaptureFailed?: boolean;
  responseCode?: number | null;
  responseHeaders?: Record<string, string>;
  responseBody?: string | null;
  responseBodyTruncated?: boolean;
  responseBodyBytes?: number;
  responseBodyDone?: boolean;
  responseBodyStatus?: string;
  responseBodyError?: string | null;
  lastByteAt?: number | null;
  cancelSource?: string | null;
  runId?: string | null;
  sessionId?: string | null;
  durationMs?: number | null;
  error?: string | null;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:8
export interface KnowledgeBase {
  id: string;
  name: string;
  embeddingModelId: string;
  rerankModelId: string;
  topK: number;
  threshold: number;
  dimensions?: number | null;
  createdAt: number;
}
export interface KnowledgeBaseInput {
  id: string;
  name: string;
  embeddingModelId?: string;
  rerankModelId?: string;
  topK?: number;
  threshold?: number;
  dimensions?: number | null;
  createdAt?: number;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:35
export type KnowledgeDocumentStatus = "PENDING" | "INDEXING" | "READY" | "FAILED";

// Source: core-rs/crates/mio-model/src/knowledge.rs:65
export interface KnowledgeDocument {
  id: string;
  kbId: string;
  name: string;
  charCount: number;
  chunkCount: number;
  status: KnowledgeDocumentStatus;
  failReason: string;
  createdAt: number;
}
export interface KnowledgeDocumentInput {
  id: string;
  kbId: string;
  name: string;
  charCount?: number;
  chunkCount?: number;
  status?: KnowledgeDocumentStatus;
  failReason?: string;
  createdAt?: number;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:83
export interface KnowledgeSearchHit {
  chunkId: string;
  docName: string;
  text: string;
  score: number;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:92
export interface RerankHit {
  index: number;
  relevanceScore: number;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:99
export interface KnowledgeSearchResult {
  hits: KnowledgeSearchHit[];
  embeddedCount: number;
  candidateCount: number;
  bestScore?: number | null;
}
export interface KnowledgeSearchResultInput {
  hits?: KnowledgeSearchHit[];
  embeddedCount?: number;
  candidateCount?: number;
  bestScore?: number | null;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:112
export interface KnowledgeDocSourceDto {
  name: string;
  text: string;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:119
export interface KnowledgeUploadDto {
  fileName: string;
  mime: string;
  base64: string;
}
export interface KnowledgeUploadDtoInput {
  fileName: string;
  mime?: string;
  base64: string;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:132
export interface KnowledgeSearchQueryDto {
  query: string;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:138
export interface IntValueDto {
  value: number;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:148
export type MemoryScopeType = "WORKSPACE" | "GLOBAL";

// Source: core-rs/crates/mio-model/src/knowledge.rs:172
export interface MemoryScope {
  type: MemoryScopeType;
  id: string;
}
export interface MemoryScopeInput {
  type: MemoryScopeType;
  id?: string;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:204
export type MemoryCategory = "PROFILE" | "COMPREHENSIVE";

// Source: core-rs/crates/mio-model/src/knowledge.rs:228
export interface MemoryFile {
  category: MemoryCategory;
  name: string;
  content: string;
  description: string;
  aliases: string[];
  body: string;
  updatedAt: number;
  pinned: boolean;
  sortOrder: number;
  version: string;
}
export interface MemoryFileInput {
  category: MemoryCategory;
  name: string;
  content: string;
  description?: string;
  aliases?: string[];
  body?: string;
  updatedAt: number;
  pinned?: boolean;
  sortOrder?: number;
  version?: string;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:262
export type MemoryWriteResult =
  | { type: "success"; file?: MemoryFile | null }
  | { type: "conflict"; current?: MemoryFile | null }
  | { type: "rejected"; reason: string };

// Source: core-rs/crates/mio-model/src/knowledge.rs:273
export interface MemoryWriteDto {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  content: string;
  ifVersion?: string | null;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:284
export interface MemoryReplaceDto {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  oldStr: string;
  newStr: string;
  ifVersion?: string | null;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:296
export interface MemoryAppendDto {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  line: string;
  ifVersion?: string | null;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:307
export interface MemoryFieldsDto {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  newName: string;
  description: string;
  aliases: string[];
  body: string;
}
export interface MemoryFieldsDtoInput {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  newName: string;
  description: string;
  aliases?: string[];
  body: string;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:320
export interface MemoryDeleteDto {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  ifVersion?: string | null;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:330
export interface MemoryPinDto {
  scope: MemoryScope;
  category: MemoryCategory;
  name: string;
  pinned: boolean;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:339
export interface MemoryReorderDto {
  scope: MemoryScope;
  category: MemoryCategory;
  orderedNames: string[];
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:349
export interface SessionEvent {
  seq: number;
  ts: number;
  sessionId: string;
  type: string;
  payload: JsonValue;
}
export interface SessionEventInput {
  seq: number;
  ts: number;
  sessionId: string;
  type: string;
  payload?: JsonValue;
}

// Source: core-rs/crates/mio-model/src/knowledge.rs:361
export interface PromptSnapshot {
  hash: string;
  bytes: number;
  gzip: boolean;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:12
export interface McpSkillFileEntryDto {
  path: string;
  sha256?: string | null;
  size?: number | null;
  mimeType?: string | null;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:24
export interface McpSkillEntryDto {
  uri: string;
  name: string;
  description: string;
  frontmatter: JsonValue;
  files: McpSkillFileEntryDto[];
}
export interface McpSkillEntryDtoInput {
  uri: string;
  name: string;
  description?: string;
  frontmatter?: JsonValue;
  files?: McpSkillFileEntryDto[];
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:37
export interface McpSkillListResultDto {
  skills: McpSkillEntryDto[];
  nextCursor?: string | null;
}
export interface McpSkillListResultDtoInput {
  skills?: McpSkillEntryDto[];
  nextCursor?: string | null;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:46
export interface McpListSkillsRequestDto {
  server: McpServer;
  cursor?: string | null;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:54
export interface McpGetSkillRequestDto {
  server: McpServer;
  uri: string;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:61
export interface McpReadDirectoryRequestDto {
  server: McpServer;
  uri: string;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:68
export interface McpDirectoryEntryDto {
  uri: string;
  name: string;
  isDirectory: boolean;
  size?: number | null;
  mimeType?: string | null;
}
export interface McpDirectoryEntryDtoInput {
  uri: string;
  name: string;
  isDirectory?: boolean;
  size?: number | null;
  mimeType?: string | null;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:81
export interface McpReadSkillFileRequestDto {
  server: McpServer;
  uri: string;
  expectedSha256?: string | null;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:90
export interface McpReadSkillFileResponseDto {
  uri: string;
  text: string;
  sha256: string;
  verified: boolean;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:100
export interface UnifiedSkillItemDto {
  uri: string;
  source: string;
  name: string;
  description: string;
  groupOrServer?: string | null;
  toolNames?: string[];
}
export interface UnifiedSkillItemDtoInput {
  uri: string;
  source: string;
  name: string;
  description?: string;
  groupOrServer?: string | null;
  toolNames?: string[];
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:114
export interface McpPromptArgumentDto {
  name: string;
  description?: string | null;
  required: boolean;
}
export interface McpPromptArgumentDtoInput {
  name: string;
  description?: string | null;
  required?: boolean;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:124
export interface McpPromptDto {
  name: string;
  description?: string | null;
  arguments: McpPromptArgumentDto[];
}
export interface McpPromptDtoInput {
  name: string;
  description?: string | null;
  arguments?: McpPromptArgumentDto[];
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:134
export interface McpGetPromptRequestDto {
  server: McpServer;
  name: string;
  arguments: Record<string, string>;
}
export interface McpGetPromptRequestDtoInput {
  server: McpServer;
  name: string;
  arguments?: Record<string, string>;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:143
export interface McpPromptMessageDto {
  role: string;
  content: JsonValue;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:150
export interface McpGetPromptResultDto {
  description?: string | null;
  messages: McpPromptMessageDto[];
}
export interface McpGetPromptResultDtoInput {
  description?: string | null;
  messages?: McpPromptMessageDto[];
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:159
export interface McpResourceEntryDto {
  uri: string;
  name: string;
  description?: string | null;
  mimeType?: string | null;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:172
export interface WorkspaceCheckpointDto {
  id: string;
  sessionId: string;
  workspaceId: string;
  workspaceRoot: string;
  runId?: string | null;
  step: number;
  triggerTool: string;
  label: string;
  commitHash: string;
  treeHash: string;
  fileCount: number;
  createdAt: number;
}

// Source: core-rs/crates/mio-model/src/mcp_ext.rs:190
export interface RestoreCheckpointResponseDto {
  restoredCheckpointId: string;
  safetyCheckpointId: string;
  restoredFiles: number;
  removedFiles: number;
}

// Source: core-rs/crates/mio-model/src/model_capabilities.rs:10
export type VideoInputMode = "Auto" | "Disabled" | "Enabled";

// Source: core-rs/crates/mio-model/src/model_capabilities.rs:17
export type VideoInputFormat = "ChatVideoUrl" | "GeminiInline";

// Source: core-rs/crates/mio-model/src/model_capabilities.rs:24
export type NativeWebSearch = "OPEN_AI" | "GEMINI" | "CLAUDE";

// Source: core-rs/crates/mio-model/src/ops.rs:8
export type SubagentStatus = "RUNNING" | "COMPLETED" | "ABORTED" | "FAILED" | "LOST";

// Source: core-rs/crates/mio-model/src/ops.rs:18
export interface SubagentSnapshot {
  agentId: string;
  parentSessionId: string;
  childSessionId: string;
  title: string;
  status: SubagentStatus;
  requireResult: boolean;
  startedAt: number;
  finishedAt?: number | null;
  resultSummary?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:34
export interface SubagentDispatchDto {
  parentSessionId: string;
  title: string;
  prompt: string;
  requireResult: boolean;
  modelId?: string | null;
  permissionMode?: string | null;
  isolation?: string | null;
  maxSteps?: number | null;
}
export interface SubagentDispatchDtoInput {
  parentSessionId: string;
  title: string;
  prompt: string;
  requireResult?: boolean;
  modelId?: string | null;
  permissionMode?: string | null;
  isolation?: string | null;
  maxSteps?: number | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:55
export interface RunCheckpoint {
  runId: string;
  sessionId: string;
  step: number;
  status: string;
  updatedAt: number;
  pendingToolCalls: string[];
  partialText: string;
  metadata: Record<string, string>;
}
export interface RunCheckpointInput {
  runId: string;
  sessionId: string;
  step: number;
  status: string;
  updatedAt: number;
  pendingToolCalls?: string[];
  partialText?: string;
  metadata?: Record<string, string>;
}

// Source: core-rs/crates/mio-model/src/ops.rs:73
export type AutomationKind = "SYSTEM" | "USER";

// Source: core-rs/crates/mio-model/src/ops.rs:81
export type ExecutionKind = "SESSION_WAKE" | "CHILD" | "INJECT";

// Source: core-rs/crates/mio-model/src/ops.rs:90
export type AutomationPosition = "BEFORE_REPLY" | "AFTER_REPLY";

// Source: core-rs/crates/mio-model/src/ops.rs:98
export type AutomationAction = "PROMPT" | "STORY_SCENE";

// Source: core-rs/crates/mio-model/src/ops.rs:106
export type AutomationTrigger =
  | { type: "at"; instant: number }
  | { type: "after"; delaySeconds: number }
  | { type: "every"; intervalSeconds: number }
  | { type: "daily"; time: string; zone: string }
  | { type: "weekly"; time: string; zone: string; weekdays: number[] }
  | { type: "cron"; expression: string; zone: string }
  | { type: "rounds"; everyNTurns: number };

// Source: core-rs/crates/mio-model/src/ops.rs:132
export interface AutomationTask {
  id: string;
  title: string;
  kind: AutomationKind;
  enabled: boolean;
  triggers: AutomationTrigger[];
  anchorType: string;
  anchorId: string;
  execution: ExecutionKind;
  modelId: string;
  presetId: string;
  toolGroups: string[];
  recurring: boolean;
  maxRuns?: number | null;
  createdAt: number;
  updatedAt: number;
  nextFireAt?: number | null;
  lastRunAt?: number | null;
  runCount: number;
  consecutiveMisses: number;
  action: AutomationAction;
  position: AutomationPosition;
  returnResult: boolean;
  presetBindingRequired: boolean;
  bindingOverrides: JsonValue;
  resolvedConfig?: JsonValue | null;
  scopeAvailable: boolean;
  recipe?: JsonValue | null;
  prompt: string;
  cancelOnJobId?: string | null;
}
export interface AutomationTaskInput {
  id: string;
  title: string;
  kind?: AutomationKind;
  enabled?: boolean;
  triggers?: AutomationTrigger[];
  anchorType?: string;
  anchorId?: string;
  execution?: ExecutionKind;
  modelId?: string;
  presetId?: string;
  toolGroups?: string[];
  recurring?: boolean;
  maxRuns?: number | null;
  createdAt?: number;
  updatedAt?: number;
  nextFireAt?: number | null;
  lastRunAt?: number | null;
  runCount?: number;
  consecutiveMisses?: number;
  action?: AutomationAction;
  position?: AutomationPosition;
  returnResult?: boolean;
  presetBindingRequired?: boolean;
  bindingOverrides?: JsonValue;
  resolvedConfig?: JsonValue | null;
  scopeAvailable?: boolean;
  recipe?: JsonValue | null;
  prompt?: string;
  cancelOnJobId?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:201
export interface AutomationConfigBaseResponseDto {
  baseline?: JsonValue | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:208
export interface AutomationCreateDto {
  task: AutomationTask;
  overrides: JsonValue;
  sessionAssistantId?: string | null;
}
export interface AutomationCreateDtoInput {
  task: AutomationTask;
  overrides?: JsonValue;
  sessionAssistantId?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:218
export interface AutomationScopeDto {
  anchorType: string;
  anchorId: string;
  assistantId?: string | null;
}
export interface AutomationScopeDtoInput {
  anchorType: string;
  anchorId?: string;
  assistantId?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:228
export interface AutomationBindingPatchDto {
  fieldName: string;
  values?: JsonValue | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:236
export interface AutomationManualRunDto {
  sessionId: string;
}
export interface AutomationManualRunDtoInput {
  sessionId?: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:252
export type PluginPermissionTier = "TIER1_ROUTINE" | "TIER2_PRIVACY" | "TIER3_HIGH_RISK";

// Source: core-rs/crates/mio-model/src/ops.rs:261
export interface PluginToolSpec {
  name: string;
  description: string;
  inputSchema: JsonValue;
  handler: string;
  access?: string | null;
  executionMode?: string | null;
  timeoutMs?: number | null;
  [extra: string]: unknown;
}
export interface PluginToolSpecInput {
  name: string;
  description?: string;
  inputSchema?: JsonValue;
  handler?: string;
  access?: string | null;
  executionMode?: string | null;
  timeoutMs?: number | null;
  [extra: string]: unknown;
}

// Source: core-rs/crates/mio-model/src/ops.rs:285
export interface PluginManifest {
  schema?: string | null;
  id: string;
  name: string;
  version: string;
  description: string;
  entry: string;
  hasMioExtension: boolean;
  mcpServers?: McpServer[];
  permissions: string[];
  tools: PluginToolSpec[];
  hooks: JsonValue[];
  settings?: JsonValue[];
  runtime?: JsonValue | null;
  commands?: JsonValue[];
  ui?: JsonValue | null;
  [extra: string]: unknown;
}
export interface PluginManifestInput {
  schema?: string | null;
  id: string;
  name: string;
  version?: string;
  description?: string;
  entry?: string;
  hasMioExtension?: boolean;
  mcpServers?: McpServer[];
  permissions?: string[];
  tools?: PluginToolSpec[];
  hooks?: JsonValue[];
  settings?: JsonValue[];
  runtime?: JsonValue | null;
  commands?: JsonValue[];
  ui?: JsonValue | null;
  [extra: string]: unknown;
}

// Source: core-rs/crates/mio-model/src/ops.rs:327
export interface PluginRiskReport {
  tier: PluginPermissionTier;
  requiresSecondConfirm: boolean;
  warnings: string[];
}
export interface PluginRiskReportInput {
  tier: PluginPermissionTier;
  requiresSecondConfirm: boolean;
  warnings?: string[];
}

// Source: core-rs/crates/mio-model/src/ops.rs:337
export interface InstalledPluginDto {
  manifestJson: string;
  script: string;
  enabled: boolean;
  dirPath: string;
  skillNames: string[];
  uiEnabled: boolean;
  manifest?: PluginManifest | null;
  risk?: PluginRiskReport | null;
}
export interface InstalledPluginDtoInput {
  manifestJson: string;
  script?: string;
  enabled?: boolean;
  dirPath?: string;
  skillNames?: string[];
  uiEnabled?: boolean;
  manifest?: PluginManifest | null;
  risk?: PluginRiskReport | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:357
export interface BrokenPluginDto {
  id: string;
  dirPath: string;
  reason: string;
}
export interface BrokenPluginDtoInput {
  id: string;
  dirPath?: string;
  reason?: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:367
export interface PluginListResponseDto {
  plugins: InstalledPluginDto[];
  broken: BrokenPluginDto[];
}
export interface PluginListResponseDtoInput {
  plugins?: InstalledPluginDto[];
  broken?: BrokenPluginDto[];
}

// Source: core-rs/crates/mio-model/src/ops.rs:376
export interface StagedPluginDto {
  manifestJson: string;
  stagingPath: string;
  keepSource: boolean;
  skillNames: string[];
  manifest?: PluginManifest | null;
  risk?: PluginRiskReport | null;
}
export interface StagedPluginDtoInput {
  manifestJson: string;
  stagingPath: string;
  keepSource?: boolean;
  skillNames?: string[];
  manifest?: PluginManifest | null;
  risk?: PluginRiskReport | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:391
export interface DevPluginDto {
  manifestJson: string;
  dirPath: string;
  envName: string;
  skillNames: string[];
}
export interface DevPluginDtoInput {
  manifestJson: string;
  dirPath: string;
  envName: string;
  skillNames?: string[];
}

// Source: core-rs/crates/mio-model/src/ops.rs:401
export interface PluginInstallRequestDto {
  stagingPath: string;
  existingToolNames: string[];
  removeSource: boolean;
  confirmHighRisk?: boolean | null;
}
export interface PluginInstallRequestDtoInput {
  stagingPath: string;
  existingToolNames?: string[];
  removeSource?: boolean;
  confirmHighRisk?: boolean | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:413
export interface PluginStageCleanupDto {
  stagingPath: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:419
export interface PluginToggleDto {
  enabled: boolean;
}

// Source: core-rs/crates/mio-model/src/ops.rs:425
export interface PluginConfigValueDto {
  value: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:431
export interface PluginUiInvokeRequestDto {
  args: Record<string, JsonValue>;
}
export interface PluginUiInvokeRequestDtoInput {
  args?: Record<string, JsonValue>;
}

// Source: core-rs/crates/mio-model/src/ops.rs:438
export interface PluginUiInvokeResponseDto {
  result: JsonValue;
}

// Source: core-rs/crates/mio-model/src/ops.rs:444
export interface PluginRuntimeStatusDto {
  pluginId: string;
  state: string;
  detail: string;
  lastActivityAt: number;
}
export interface PluginRuntimeStatusDtoInput {
  pluginId: string;
  state: string;
  detail?: string;
  lastActivityAt?: number;
}

// Source: core-rs/crates/mio-model/src/ops.rs:457
export type ImageCreationMode = "SIMPLE" | "ADVANCED";

// Source: core-rs/crates/mio-model/src/ops.rs:464
export type ImageCreationOrigin = "LIBRARY" | "TOOLCALL";

// Source: core-rs/crates/mio-model/src/ops.rs:471
export interface ImageCreationSource {
  mode: ImageCreationMode;
  bindingId: string;
  origin: ImageCreationOrigin;
  prompt: string;
  sessionId?: string | null;
  operationId?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:484
export interface MediaImageEntryDto {
  reference: string;
  time?: number | null;
  width?: number | null;
  height?: number | null;
  creation?: ImageCreationSource | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:498
export interface MediaPublishCreationDto {
  base64: string;
  mime: string;
  source: ImageCreationSource;
}
export interface MediaPublishCreationDtoInput {
  base64: string;
  mime?: string;
  source: ImageCreationSource;
}

// Source: core-rs/crates/mio-model/src/ops.rs:507
export interface MediaSettingsDto {
  cloudOutput: boolean;
  r2Endpoint: string;
  r2Bucket: string;
  connected: boolean;
}
export interface MediaSettingsDtoInput {
  cloudOutput?: boolean;
  r2Endpoint?: string;
  r2Bucket?: string;
  connected?: boolean;
}

// Source: core-rs/crates/mio-model/src/ops.rs:520
export interface ConnectR2Dto {
  endpoint: string;
  bucket: string;
  accessKey: string;
  secret: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:529
export interface CloudOutputDto {
  enabled: boolean;
}

// Source: core-rs/crates/mio-model/src/ops.rs:535
export interface MediaUploadDto {
  name: string;
  mime: string;
  base64: string;
}
export interface MediaUploadDtoInput {
  name: string;
  mime?: string;
  base64: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:548
export interface MediaUploadResponseDto {
  reference: string;
  signedPath: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:555
export interface SignedMediaUrlDto {
  path: string;
  expiresAtEpochSec: number;
}

// Source: core-rs/crates/mio-model/src/ops.rs:566
export interface BackupDatabaseInfo {
  name: string;
  schemaVersion: number;
  identityHash: string;
  bytes: number;
  sha256: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:576
export interface BackupSection {
  name: string;
  fileCount: number;
  bytes: number;
  sha256: string;
}

// Source: core-rs/crates/mio-model/src/ops.rs:585
export interface DataBackupManifest {
  formatVersion: number;
  appVersionName: string;
  appVersionCode: number;
  exportedAt: number;
  device: string;
  filesDir: string;
  databases: BackupDatabaseInfo[];
  sections: BackupSection[];
  refs: Record<string, number>;
}
export interface DataBackupManifestInput {
  formatVersion?: number;
  appVersionName?: string;
  appVersionCode?: number;
  exportedAt?: number;
  device?: string;
  filesDir?: string;
  databases?: BackupDatabaseInfo[];
  sections?: BackupSection[];
  refs?: Record<string, number>;
}

// Source: core-rs/crates/mio-model/src/ops.rs:612
export interface BackupSectionEstimate {
  name: string;
  bytes: number;
  fileCount: number;
}

// Source: core-rs/crates/mio-model/src/ops.rs:620
export interface DataBackupEstimate {
  totalBytes: number;
  sections: BackupSectionEstimate[];
}
export interface DataBackupEstimateInput {
  totalBytes: number;
  sections?: BackupSectionEstimate[];
}

// Source: core-rs/crates/mio-model/src/ops.rs:628
export interface DataBackupInspection {
  manifest: DataBackupManifest;
  formatVersion: number;
}

// Source: core-rs/crates/mio-model/src/ops.rs:635
export type DataBackupResult =
  | { type: "exported"; bytes: number }
  | { type: "needs_restart"; message?: string | null }
  | { type: "failed"; message: string };

// Source: core-rs/crates/mio-model/src/ops.rs:651
export interface HostDirectoryRoot {
  id: string;
  label: string;
  path: string;
  isDefault: boolean;
  isWorkspace: boolean;
  accessible: boolean;
}
export interface HostDirectoryRootInput {
  id: string;
  label: string;
  path: string;
  isDefault?: boolean;
  isWorkspace?: boolean;
  accessible?: boolean;
}

// Source: core-rs/crates/mio-model/src/ops.rs:665
export interface HostDirectoryRoots {
  osName: string;
  defaultPath: string;
  roots: HostDirectoryRoot[];
  hostAccessGranted: boolean;
  permissionHint?: string | null;
}
export interface HostDirectoryRootsInput {
  osName?: string;
  defaultPath?: string;
  roots?: HostDirectoryRoot[];
  hostAccessGranted?: boolean;
  permissionHint?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:680
export interface HostDirectoryEntry {
  name: string;
  path: string;
  isDirectory: boolean;
  sizeBytes: number;
  hasProjectInstructions: boolean;
  writable: boolean;
}
export interface HostDirectoryEntryInput {
  name: string;
  path: string;
  isDirectory?: boolean;
  sizeBytes?: number;
  hasProjectInstructions?: boolean;
  writable?: boolean;
}

// Source: core-rs/crates/mio-model/src/ops.rs:695
export interface HostDirectoryListing {
  currentPath: string;
  parentPath?: string | null;
  entries: HostDirectoryEntry[];
  canCreate: boolean;
  error?: string | null;
}
export interface HostDirectoryListingInput {
  currentPath: string;
  parentPath?: string | null;
  entries?: HostDirectoryEntry[];
  canCreate?: boolean;
  error?: string | null;
}

// Source: core-rs/crates/mio-model/src/ops.rs:709
export interface HostDirectoryCreateDto {
  workenvId: string;
  parentPath: string;
  name: string;
}
export interface HostDirectoryCreateDtoInput {
  workenvId?: string;
  parentPath?: string;
  name: string;
}

// Source: core-rs/crates/mio-model/src/part_patch.rs:9
export type PartPatch =
  | { type: "append_text"; index: number; delta: string }
  | { type: "append_thinking"; index: number; delta: string; finishedAt?: number | null }
  | { type: "append_tool_arguments"; index: number; delta: string }
  | { type: "append_part"; part: ChatMessagePart }
  | { type: "replace_part"; index: number; part: ChatMessagePart }
  | { type: "reset"; parts: ChatMessagePart[] };

// Source: core-rs/crates/mio-model/src/prompt.rs:25
export interface TavernPreset {
  id: string;
  name: string;
  squashSystemMessages: boolean;
  entries: PresetEntry[];
}
export interface TavernPresetInput {
  id?: string;
  name: string;
  squashSystemMessages?: boolean;
  entries?: PresetEntry[];
}

// Source: core-rs/crates/mio-model/src/prompt.rs:38
export interface PresetEntry {
  entryIndex: number;
  identifier: string;
  name: string;
  enabled: boolean;
  role: string;
  content: string;
  injectionPosition?: number | null;
  injectionDepth?: number | null;
  injectionOrder?: number | null;
  systemPrompt: boolean;
  marker: boolean;
  forbidOverrides: boolean;
  mounted: boolean;
}
export interface PresetEntryInput {
  entryIndex: number;
  identifier: string;
  name?: string;
  enabled?: boolean;
  role?: string;
  content?: string;
  injectionPosition?: number | null;
  injectionDepth?: number | null;
  injectionOrder?: number | null;
  systemPrompt?: boolean;
  marker?: boolean;
  forbidOverrides?: boolean;
  mounted?: boolean;
}

// Source: core-rs/crates/mio-model/src/prompt.rs:76
export type RegexScope = "GLOBAL" | "SCOPED";

// Source: core-rs/crates/mio-model/src/prompt.rs:102
export type RegexPlacement = "USER_INPUT" | "AI_OUTPUT" | "REASONING";

// Source: core-rs/crates/mio-model/src/prompt.rs:138
export interface RegexGroup {
  id: string;
  name: string;
  ownerAssistantId?: string | null;
  scriptCount: number;
}
export interface RegexGroupInput {
  id: string;
  name: string;
  ownerAssistantId?: string | null;
  scriptCount?: number;
}

// Source: core-rs/crates/mio-model/src/prompt.rs:150
export interface RegexScript {
  id: string;
  name: string;
  ownerAssistantId?: string | null;
  groupId?: string | null;
  scope: RegexScope;
  findRegex: string;
  replaceString: string;
  trimStrings: string[];
  placement: RegexPlacement[];
  disabled: boolean;
  minDepth?: number | null;
  maxDepth?: number | null;
  sortOrder: number;
}
export interface RegexScriptInput {
  id?: string;
  name: string;
  ownerAssistantId?: string | null;
  groupId?: string | null;
  scope?: RegexScope;
  findRegex: string;
  replaceString?: string;
  trimStrings?: string[];
  placement?: RegexPlacement[];
  disabled?: boolean;
  minDepth?: number | null;
  maxDepth?: number | null;
  sortOrder?: number;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:43
export type SandboxMode = "off" | "strict";

// Source: core-rs/crates/mio-model/src/protocol.rs:72
export type SandboxNetworkPolicy = "inherit" | "deny";

// Source: core-rs/crates/mio-model/src/protocol.rs:137
export type RunSource = "USER" | "SCHEDULE" | "JOB" | "SUBAGENT" | "EXTERNAL" | "GOAL" | "MEMORY";

// Source: core-rs/crates/mio-model/src/protocol.rs:185
export interface ApiError {
  code: string;
  message: string;
  retryable: boolean;
}
export interface ApiErrorInput {
  code: string;
  message: string;
  retryable?: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:204
export interface HealthResponse {
  ok: boolean;
  protocolVersion: number;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:220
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
  sandboxReady: boolean;
}
export interface ServerInfoResponseInput {
  nodeId: string;
  name: string;
  osName: string;
  arch: string;
  protocolVersion: number;
  capabilities?: string[];
  platform?: string;
  runtimeMode?: string;
  sandboxBackend?: string | null;
  sandboxReady?: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:244
export interface ServerEventEnvelope {
  seq: number;
  timestampMs: number;
  event: ServerEvent;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:252
export type ServerEvent =
  | { type: "heartbeat"; serverTimeMs: number; resumed: boolean }
  | { type: "invalidate"; scope: string; id?: string | null; replyId?: string | null; message?: ChatMessage | null; versions?: string[] | null }
  | { type: "display_started"; sessionId: string; replyId?: string | null }
  | { type: "display_ended"; sessionId: string; replyId?: string | null }
  | { type: "display_failed"; sessionId: string; message: string; runId?: string | null }
  | { type: "display_parts"; sessionId: string; replyId?: string | null; parts: ChatMessagePart[] }
  | { type: "display_parts_delta"; sessionId: string; replyId?: string | null; baseRev: number; rev: number; ops: PartPatch[] }
  | { type: "display_stats"; sessionId: string; replyId?: string | null; usage: WireTokenUsage; stats: GenerationStats }
  | { type: "terminal"; sessionId: string; runId: string; kind: string; replyId?: string | null; message?: string | null }
  | { type: "live_state"; sessionId: string; running: boolean; live?: LiveViewDto | null; goal?: JsonValue | null }
  | { type: "pending_queue"; sessionId: string; items: PendingMessageDto[] }
  | { type: "interactions"; sessionId: string; approvals: ToolApprovalDto[]; questions: PendingQuestionDto[] }
  | { type: "permission_state"; sessionId: string; state: SessionPermissionState }
  | { type: "todo_state"; sessionId: string; items: TodoItem[] }
  | { type: "session_snapshot"; snapshot: SessionSnapshotDto }
  | { type: "hook_executed"; sessionId: string; hookId: string; event: string; outcome: string; durationMs: number; detail?: string | null; runId?: string | null };

// Source: core-rs/crates/mio-model/src/protocol.rs:405
export interface ReportedTokens {
  input?: number | null;
  output?: number | null;
  read?: number | null;
  write?: number | null;
  exclusiveInput: boolean;
}
export interface ReportedTokensInput {
  input?: number | null;
  output?: number | null;
  read?: number | null;
  write?: number | null;
  exclusiveInput?: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:420
export interface WireTokenUsage {
  promptTokens: number;
  cachedTokens: number;
  completionTokens: number;
  reported?: ReportedTokens | null;
}
export interface WireTokenUsageInput {
  promptTokens?: number;
  cachedTokens?: number;
  completionTokens?: number;
  reported?: ReportedTokens | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:433
export interface ReplyContextBudget {
  promptTokens: number;
  completionTokens: number;
  coveredReplyTokens: number;
}
export interface ReplyContextBudgetInput {
  promptTokens?: number;
  completionTokens?: number;
  coveredReplyTokens?: number;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:445
export interface GenerationStats {
  requestCount: number;
  modelTimeMs: number;
  toolTimeMs: number;
  ttftSumMs: number;
  ttftCount: number;
  interrupted: boolean;
  contextBudget?: ReplyContextBudget | null;
}
export interface GenerationStatsInput {
  requestCount?: number;
  modelTimeMs?: number;
  toolTimeMs?: number;
  ttftSumMs?: number;
  ttftCount?: number;
  interrupted?: boolean;
  contextBudget?: ReplyContextBudget | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:466
export interface IdListDto {
  ids: string[];
}

// Source: core-rs/crates/mio-model/src/protocol.rs:472
export interface BoolResponseDto {
  ok: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:478
export interface RenameDto {
  title: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:484
export interface NameDto {
  name: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:490
export interface StringValueDto {
  value?: string | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:509
export interface SetPinnedDto {
  pinned: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:515
export interface BatchPinnedDto {
  ids: string[];
  pinned: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:522
export interface AppendUserDto {
  id: string;
  parts: ChatMessagePart[];
  source: string;
}
export interface AppendUserDtoInput {
  id: string;
  parts: ChatMessagePart[];
  source?: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:535
export interface EditPartsDto {
  parts: ChatMessagePart[];
}

// Source: core-rs/crates/mio-model/src/protocol.rs:541
export interface UnfoldSummaryDto {
  summaryId: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:547
export interface AttachmentRefQueryDto {
  path: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:553
export interface SelectionDto {
  modelId: string;
  assistantId: string;
  sessionId: string;
  restoreLastSession: boolean;
}
export interface SelectionDtoInput {
  modelId?: string;
  assistantId?: string;
  sessionId?: string;
  restoreLastSession?: boolean;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:581
export interface SetSelectionDto {
  modelId?: string | null;
  assistantId?: string | null;
  sessionId?: string | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:591
export interface NewChatDto {
  assistantId: string;
  modelId: string;
  workspaceId?: string | null;
  draftConfig?: JsonValue | null;
  workspace?: JsonValue | null;
  permissionMode?: SessionPermission | null;
}
export interface NewChatDtoInput {
  assistantId?: string;
  modelId?: string;
  workspaceId?: string | null;
  draftConfig?: JsonValue | null;
  workspace?: JsonValue | null;
  permissionMode?: SessionPermission | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:609
export interface GreetingPreviewDto {
  texts: string[];
  selectedIndex: number;
}
export interface GreetingPreviewDtoInput {
  texts?: string[];
  selectedIndex?: number;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:618
export interface SendChatDto {
  sessionId?: string | null;
  newChat: NewChatDto;
  parts: ChatMessagePart[];
  requestId: string;
  greeting?: GreetingPreviewDto | null;
}
export interface SendChatDtoInput {
  sessionId?: string | null;
  newChat?: NewChatDto;
  parts: ChatMessagePart[];
  requestId?: string;
  greeting?: GreetingPreviewDto | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:632
export interface SendChatResponseDto {
  accepted: boolean;
  sessionId: string;
  runId: string;
  queued: boolean;
  message?: string | null;
}
export interface SendChatResponseDtoInput {
  accepted: boolean;
  sessionId?: string;
  runId?: string;
  queued?: boolean;
  message?: string | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:646
export interface SubmitExternalDto {
  parts: ChatMessagePart[];
}

// Source: core-rs/crates/mio-model/src/protocol.rs:652
export interface RunIdResponseDto {
  runId: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:658
export interface RegenerateDto {
  messageId: string;
  replyId: string;
}
export interface RegenerateDtoInput {
  messageId: string;
  replyId?: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:666
export interface RegenerateResponseDto {
  runId?: string | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:673
export interface EditMessageDto {
  messageId: string;
  text: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:680
export interface DeleteMessageDto {
  messageId: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:686
export interface SelectVersionDto {
  versionId: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:692
export interface RetryDto {
  attempt: number;
  maxAttempts: number;
  reason: string;
  delayMs: number;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:701
export interface ActivityDto {
  hookId: string;
  stage: string;
  label: string;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:709
export interface LiveViewDto {
  replyId?: string | null;
  phase: string;
  flowNode?: string | null;
  retry?: RetryDto | null;
  runId?: string | null;
  output?: string | null;
  awaitingConfirmation: boolean;
  activity?: ActivityDto | null;
}
export interface LiveViewDtoInput {
  replyId?: string | null;
  phase: string;
  flowNode?: string | null;
  retry?: RetryDto | null;
  runId?: string | null;
  output?: string | null;
  awaitingConfirmation?: boolean;
  activity?: ActivityDto | null;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:729
export interface RunViewDto {
  runId: string;
  sessionId: string;
  source: RunSource;
  state: string;
  resultMessageId?: string | null;
  failureCode?: string | null;
  startedAt: number;
}
export interface RunViewDtoInput {
  runId: string;
  sessionId: string;
  source: RunSource;
  state: string;
  resultMessageId?: string | null;
  failureCode?: string | null;
  startedAt?: number;
}

// Source: core-rs/crates/mio-model/src/protocol.rs:744
export interface PendingMessageDto {
  id: string;
  preview: string;
  kind: string;
  source: string;
  parts?: ChatMessagePart[] | null;
  texts: string[];
}
export interface PendingMessageDtoInput {
  id: string;
  preview: string;
  kind: string;
  source: string;
  parts?: ChatMessagePart[] | null;
  texts?: string[];
}

// Source: core-rs/crates/mio-model/src/protocol.rs:757
export interface SessionSnapshotDto {
  sessionId: string;
  running: boolean;
  live?: LiveViewDto | null;
  goal?: JsonValue | null;
  approvals: ToolApprovalDto[];
  questions: PendingQuestionDto[];
  permission: SessionPermissionState;
  pending: PendingMessageDto[];
  todos: TodoItem[];
  liveReplyId?: string | null;
  liveReplyParts?: ChatMessagePart[] | null;
  liveReplyRev: number;
}
export interface SessionSnapshotDtoInput {
  sessionId: string;
  running?: boolean;
  live?: LiveViewDto | null;
  goal?: JsonValue | null;
  approvals?: ToolApprovalDto[];
  questions?: PendingQuestionDto[];
  permission?: SessionPermissionState;
  pending?: PendingMessageDto[];
  todos?: TodoItem[];
  liveReplyId?: string | null;
  liveReplyParts?: ChatMessagePart[] | null;
  liveReplyRev?: number;
}

// Source: core-rs/crates/mio-model/src/provider.rs:5
export type ProviderType = "OpenAI" | "OpenAIResponses" | "Google" | "GeminiInteractions" | "Claude";

// Source: core-rs/crates/mio-model/src/provider.rs:56
export type ProviderKind = "MODEL" | "VOICE";

// Source: core-rs/crates/mio-model/src/provider.rs:124
export interface Provider {
  id: string;
  name: string;
  type: ProviderType;
  baseUrl: string;
  apiKey: string;
  path: string;
  enabled: boolean;
  kind: ProviderKind;
  thinkingPassback: boolean;
  protocolConfig: string;
}
export interface ProviderInput {
  id?: string;
  name: string;
  type: ProviderType;
  baseUrl?: string;
  apiKey?: string;
  path?: string;
  enabled?: boolean;
  kind?: ProviderKind;
  thinkingPassback?: boolean;
  protocolConfig?: string;
}

// Source: core-rs/crates/mio-model/src/provider.rs:201
export type ModelType = "CHAT" | "EMBEDDING" | "IMAGE" | "RERANK" | "TTS" | "ASR";

// Source: core-rs/crates/mio-model/src/provider.rs:237
export type Modality = "TEXT" | "IMAGE" | "AUDIO";

// Source: core-rs/crates/mio-model/src/provider.rs:283
export interface ModelInfo {
  id: string;
  wireId: string;
  name: string;
  providerId: string;
  providerName: string;
  type: ModelType;
  inputModalities: Modality[];
  outputModalities: Modality[];
  contextTokens: number;
  temperature?: number | null;
  topP?: number | null;
  thinking?: JsonValue | null;
  capabilityConfig: string;
  maxOutputTokens?: number | null;
}
export interface ModelInfoInput {
  id?: string;
  wireId: string;
  name: string;
  providerId: string;
  providerName?: string;
  type?: ModelType;
  inputModalities?: Modality[];
  outputModalities?: Modality[];
  contextTokens?: number;
  temperature?: number | null;
  topP?: number | null;
  thinking?: JsonValue | null;
  capabilityConfig?: string;
  maxOutputTokens?: number | null;
}

// Source: core-rs/crates/mio-model/src/session_config.rs:14
export interface WorkspaceConfigDto {
  effective: JsonValue;
  overrides: JsonValue;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:11
export interface RemoteModelsRequestDto {
  provider: Provider;
  forceRefresh: boolean;
}
export interface RemoteModelsRequestDtoInput {
  provider: Provider;
  forceRefresh?: boolean;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:19
export interface ProviderTestRequestDto {
  provider: Provider;
  modelId: string;
  prompt: string;
  maxTokens: number;
}
export interface ProviderTestRequestDtoInput {
  provider: Provider;
  modelId: string;
  prompt?: string;
  maxTokens?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:38
export interface ProviderTestResponseDto {
  ok: boolean;
  text: string;
  error?: string | null;
}
export interface ProviderTestResponseDtoInput {
  ok: boolean;
  text?: string;
  error?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:50
export interface SessionBranchResponseDto {
  sessionId?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:57
export interface ChooseModelDto {
  sessionId?: string | null;
  assistantId: string;
  modelId: string;
}
export interface ChooseModelDtoInput {
  sessionId?: string | null;
  assistantId?: string;
  modelId: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:67
export interface StopAndSendPendingDto {
  expectedRunId: string;
  pendingId: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:74
export interface SubmitCardDto {
  text: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:80
export interface TakePendingResponseDto {
  parts?: ChatMessagePart[] | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:87
export interface CompressResponseDto {
  outcome: string;
  foldedCount: number;
  reason?: string | null;
  chain: ChatMessage[];
  prunedCalls: number;
  freedTokens: number;
}
export interface CompressResponseDtoInput {
  outcome: string;
  foldedCount?: number;
  reason?: string | null;
  chain?: ChatMessage[];
  prunedCalls?: number;
  freedTokens?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:105
export interface JobArtifactDto {
  kind: string;
  uri: string;
  label: string;
}
export interface JobArtifactDtoInput {
  kind: string;
  uri: string;
  label?: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:114
export interface BackgroundJobSnapshotDto {
  id: string;
  envId: string;
  command: string;
  state: string;
  startedAt: number;
  finishedAt?: number | null;
  exit?: number | null;
  error?: string | null;
  kind: string;
  title: string;
  sessionId?: string | null;
  summary: string;
  artifacts: JobArtifactDto[];
  cancelAction: string;
}
export interface BackgroundJobSnapshotDtoInput {
  id: string;
  envId?: string;
  command?: string;
  state: string;
  startedAt: number;
  finishedAt?: number | null;
  exit?: number | null;
  error?: string | null;
  kind?: string;
  title?: string;
  sessionId?: string | null;
  summary?: string;
  artifacts?: JobArtifactDto[];
  cancelAction?: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:152
export interface JobOutputResponseDto {
  output: string;
}
export interface JobOutputResponseDtoInput {
  output?: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:159
export interface ActiveBackgroundRunDto {
  runId: string;
  sessionId: string;
  title: string;
  startedAt: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:170
export interface UserProfileDto {
  name: string;
  persona: string;
  avatarVersion: string;
  hasAvatar: boolean;
}
export interface UserProfileDtoInput {
  name: string;
  persona?: string;
  avatarVersion?: string;
  hasAvatar?: boolean;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:193
export interface UserProfilePatchDto {
  name?: string | null;
  persona?: string | null;
  clearAvatar: boolean;
}
export interface UserProfilePatchDtoInput {
  name?: string | null;
  persona?: string | null;
  clearAvatar?: boolean;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:206
export interface ToolSettingsDto {
  vercelGatewayApiKey: string;
  hanimeCookie: string;
  mcpLongTaskServerIds: string[];
  mcpOAuthTokens: Record<string, string>;
}
export interface ToolSettingsDtoInput {
  vercelGatewayApiKey?: string;
  hanimeCookie?: string;
  mcpLongTaskServerIds?: string[];
  mcpOAuthTokens?: Record<string, string>;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:219
export interface McpLongTaskToggleDto {
  serverId: string;
  enabled: boolean;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:226
export interface McpOAuthTokenDto {
  serverId: string;
  tokenJson?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:234
export interface VercelGatewayRequestDto {
  query?: string | null;
  url?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:243
export interface VercelGatewayResponseDto {
  ok: boolean;
  text: string;
  sourceUrls: string[];
  failure?: string | null;
}
export interface VercelGatewayResponseDtoInput {
  ok: boolean;
  text?: string;
  sourceUrls?: string[];
  failure?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:257
export interface PermissionEnvironmentDto {
  workspaceId: string;
  storage: string;
  externalPath: string;
  nativeShell: boolean;
  bindingId: string;
  workspacePath: string;
}
export interface PermissionEnvironmentDtoInput {
  workspaceId?: string;
  storage?: string;
  externalPath?: string;
  nativeShell?: boolean;
  bindingId?: string;
  workspacePath?: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:291
export interface WorkspaceSourcesRequestDto {
  sessionId: string;
  config: JsonValue;
}
export interface WorkspaceSourcesRequestDtoInput {
  sessionId?: string;
  config?: JsonValue;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:300
export interface WorkspaceInstructionEntryDto {
  path: string;
  enabled: boolean;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:307
export interface WorkspaceNoticeDto {
  path: string;
  reason: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:314
export interface WorkspaceSourcesResponseDto {
  available: boolean;
  instructions: WorkspaceInstructionEntryDto[];
  skills: string[];
  notices: WorkspaceNoticeDto[];
}
export interface WorkspaceSourcesResponseDtoInput {
  available?: boolean;
  instructions?: WorkspaceInstructionEntryDto[];
  skills?: string[];
  notices?: WorkspaceNoticeDto[];
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:333
export interface UsageMetrics {
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  userMessages: number;
  assistantMessages: number;
  requestCount: number;
  modelTimeMs: number;
  toolTimeMs: number;
  ttftSumMs: number;
  ttftCount: number;
}
export interface UsageMetricsInput {
  promptTokens?: number;
  completionTokens?: number;
  cachedTokens?: number;
  userMessages?: number;
  assistantMessages?: number;
  requestCount?: number;
  modelTimeMs?: number;
  toolTimeMs?: number;
  ttftSumMs?: number;
  ttftCount?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:358
export interface DailyUsagePoint {
  day: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  userMessages: number;
  assistantMessages: number;
  requestCount: number;
}
export interface DailyUsagePointInput {
  day: string;
  promptTokens?: number;
  completionTokens?: number;
  cachedTokens?: number;
  userMessages?: number;
  assistantMessages?: number;
  requestCount?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:376
export interface AssistantUsageSummary {
  assistantId: string;
  name: string;
  avatar: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  userMessages: number;
  assistantMessages: number;
  requestCount: number;
  sessionCount: number;
}
export interface AssistantUsageSummaryInput {
  assistantId: string;
  name: string;
  avatar?: string;
  promptTokens?: number;
  completionTokens?: number;
  cachedTokens?: number;
  userMessages?: number;
  assistantMessages?: number;
  requestCount?: number;
  sessionCount?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:399
export interface ModelUsageSummary {
  modelWireId: string;
  displayName: string;
  providerType: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  assistantMessages: number;
  requestCount: number;
  modelTimeMs: number;
}
export interface ModelUsageSummaryInput {
  modelWireId: string;
  displayName?: string;
  providerType?: string;
  promptTokens?: number;
  completionTokens?: number;
  cachedTokens?: number;
  assistantMessages?: number;
  requestCount?: number;
  modelTimeMs?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:421
export interface UsageNodeProfile {
  firstUsedAt: number;
  activeDays: number;
  totalSessionsCreated: number;
  currentMainSessions: number;
  currentSubagentSessions: number;
  assistantCount: number;
  modelCount: number;
  providerCount: number;
}
export interface UsageNodeProfileInput {
  firstUsedAt?: number;
  activeDays?: number;
  totalSessionsCreated?: number;
  currentMainSessions?: number;
  currentSubagentSessions?: number;
  assistantCount?: number;
  modelCount?: number;
  providerCount?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:442
export interface UsageStats {
  today: UsageMetrics;
  last7Days: UsageMetrics;
  last30Days: UsageMetrics;
  total: UsageMetrics;
  dailySeries: DailyUsagePoint[];
  byAssistant: AssistantUsageSummary[];
  byModel: ModelUsageSummary[];
  byAssistantToday: AssistantUsageSummary[];
  byModelToday: ModelUsageSummary[];
  byAssistant7d: AssistantUsageSummary[];
  byModel7d: ModelUsageSummary[];
  byAssistant30d: AssistantUsageSummary[];
  byModel30d: ModelUsageSummary[];
  nodeProfile: UsageNodeProfile;
}
export interface UsageStatsInput {
  today?: UsageMetrics;
  last7Days?: UsageMetrics;
  last30Days?: UsageMetrics;
  total?: UsageMetrics;
  dailySeries?: DailyUsagePoint[];
  byAssistant?: AssistantUsageSummary[];
  byModel?: ModelUsageSummary[];
  byAssistantToday?: AssistantUsageSummary[];
  byModelToday?: ModelUsageSummary[];
  byAssistant7d?: AssistantUsageSummary[];
  byModel7d?: ModelUsageSummary[];
  byAssistant30d?: AssistantUsageSummary[];
  byModel30d?: ModelUsageSummary[];
  nodeProfile?: UsageNodeProfile;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:475
export interface AssistantUsage {
  assistantId: string;
  assistantName: string;
  assistantAvatar: string;
  textBytes: number;
  imageBytes: number;
  documentBytes: number;
}
export interface AssistantUsageInput {
  assistantId: string;
  assistantName: string;
  assistantAvatar?: string;
  textBytes?: number;
  imageBytes?: number;
  documentBytes?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:490
export interface StorageStats {
  textBytes: number;
  imageBytes: number;
  documentBytes: number;
  textCharCount: number;
  imageCount: number;
  documentCount: number;
  assistantUsages: AssistantUsage[];
}
export interface StorageStatsInput {
  textBytes?: number;
  imageBytes?: number;
  documentBytes?: number;
  textCharCount?: number;
  imageCount?: number;
  documentCount?: number;
  assistantUsages?: AssistantUsage[];
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:511
export interface OrphanCategoryReportDto {
  category: string;
  itemCount: number;
  bytes: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:519
export interface OrphanScanReportDto {
  categories: OrphanCategoryReportDto[];
  scannedAt: number;
}
export interface OrphanScanReportDtoInput {
  categories?: OrphanCategoryReportDto[];
  scannedAt?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:528
export interface OrphanCleanRequestDto {
  categories: string[];
}
export interface OrphanCleanRequestDtoInput {
  categories?: string[];
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:535
export interface OrphanCleanResultDto {
  deletedItems: number;
  freedBytes: number;
}
export interface OrphanCleanResultDtoInput {
  deletedItems?: number;
  freedBytes?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:544
export interface GalleryImageStorageDto {
  count: number;
  localBytes: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:551
export interface MediaImageInfoDto {
  title: string;
  sha256?: string | null;
  mime?: string | null;
  sizeBytes?: number | null;
  width?: number | null;
  height?: number | null;
  time?: number | null;
  description?: string | null;
  hasCloudObject: boolean;
  sourceUrl?: string | null;
  deleted: boolean;
  originalFileName?: string | null;
}
export interface MediaImageInfoDtoInput {
  title: string;
  sha256?: string | null;
  mime?: string | null;
  sizeBytes?: number | null;
  width?: number | null;
  height?: number | null;
  time?: number | null;
  description?: string | null;
  hasCloudObject?: boolean;
  sourceUrl?: string | null;
  deleted?: boolean;
  originalFileName?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:579
export interface SweepOrphansRequestDto {
  keepYoungerThanMs: number;
}
export interface SweepOrphansRequestDtoInput {
  keepYoungerThanMs?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:598
export interface SweepOrphansResponseDto {
  deleted: number;
}
export interface SweepOrphansResponseDtoInput {
  deleted?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:605
export interface StoredDocumentDto {
  url: string;
  name: string;
  sizeBytes: number;
  lastModified: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:616
export interface McpServerStatusDto {
  protocolVersion?: string | null;
  mode?: string | null;
  serverName?: string | null;
  supportsTasks: boolean;
  authRequired: boolean;
  authChallenge?: string | null;
  errorMessage?: string | null;
}
export interface McpServerStatusDtoInput {
  protocolVersion?: string | null;
  mode?: string | null;
  serverName?: string | null;
  supportsTasks?: boolean;
  authRequired?: boolean;
  authChallenge?: string | null;
  errorMessage?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:635
export interface McpRuntimeSnapshotDto {
  connectionStates: Record<string, string>;
  serverStatuses: Record<string, McpServerStatusDto>;
  cachedToolCounts: Record<string, number>;
  cachedTools: ToolDefinitionDto[];
}
export interface McpRuntimeSnapshotDtoInput {
  connectionStates?: Record<string, string>;
  serverStatuses?: Record<string, McpServerStatusDto>;
  cachedToolCounts?: Record<string, number>;
  cachedTools?: ToolDefinitionDto[];
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:648
export interface McpServerActionDto {
  server: McpServer;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:654
export interface McpAppResourceDto {
  uri: string;
  html: string;
  mimeType: string;
  connectDomains: string[];
  resourceDomains: string[];
}
export interface McpAppResourceDtoInput {
  uri: string;
  html: string;
  mimeType?: string;
  connectDomains?: string[];
  resourceDomains?: string[];
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:671
export interface McpReadResourceDto {
  server: McpServer;
  uri: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:678
export interface McpCallAppToolDto {
  server: McpServer;
  name: string;
  arguments: Record<string, JsonValue>;
}
export interface McpCallAppToolDtoInput {
  server: McpServer;
  name: string;
  arguments?: Record<string, JsonValue>;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:687
export interface McpCallAppToolResponseDto {
  result: JsonValue;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:693
export interface McpOAuthStateDto {
  authorizedServerIds: string[];
}
export interface McpOAuthStateDtoInput {
  authorizedServerIds?: string[];
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:700
export interface McpOAuthStartRequestDto {
  server: McpServer;
  wwwAuthenticate?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:708
export interface McpOAuthStartResponseDto {
  authorizeUrl: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:714
export interface McpOAuthCallbackRequestDto {
  uri: string;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:720
export interface McpOAuthCallbackResponseDto {
  handled: boolean;
  serverId?: string | null;
  success: boolean;
  errorMessage?: string | null;
}
export interface McpOAuthCallbackResponseDtoInput {
  handled: boolean;
  serverId?: string | null;
  success?: boolean;
  errorMessage?: string | null;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:734
export interface IndexedSessionEventDto {
  event: SessionEvent;
  segment: number;
  offset: number;
  bytes: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:743
export interface SessionLogPageRequestDto {
  before?: IndexedSessionEventDto | null;
  limit: number;
}
export interface SessionLogPageRequestDtoInput {
  before?: IndexedSessionEventDto | null;
  limit?: number;
}

// Source: core-rs/crates/mio-model/src/sync_dtos.rs:756
export interface SessionLogDetailRequestDto {
  entry: IndexedSessionEventDto;
}

// Source: core-rs/crates/mio-model/src/thinking.rs:26
export interface ThinkingLevel {
  label: string;
  value: string;
}
export interface ThinkingLevelInput {
  label: string;
  value?: string;
}

// Source: core-rs/crates/mio-model/src/thinking.rs:53
export interface ThinkingConfig {
  template: string;
  levels: ThinkingLevel[];
  selectedIndex: number;
}
export interface ThinkingConfigInput {
  template?: string;
  levels?: ThinkingLevel[];
  selectedIndex?: number;
}

// Source: core-rs/crates/mio-model/src/tools.rs:6
export type SessionPermission = "PLAN" | "GUARDED" | "FULL";

// Source: core-rs/crates/mio-model/src/tools.rs:34
export type ToolAccess = "READ" | "WRITE" | "CHANGE" | "SHELL" | "NATIVE" | "ALWAYS_ASK" | "UNKNOWN";

// Source: core-rs/crates/mio-model/src/tools.rs:51
export type ToolExecutionMode = "AUTO" | "PARALLEL" | "EXCLUSIVE";

// Source: core-rs/crates/mio-model/src/tools.rs:85
export interface SessionPermissionState {
  mode: SessionPermission;
  challengeId?: string | null;
  stopping: boolean;
}
export interface SessionPermissionStateInput {
  mode?: SessionPermission;
  challengeId?: string | null;
  stopping?: boolean;
}

// Source: core-rs/crates/mio-model/src/tools.rs:96
export type TodoStatus = "PENDING" | "IN_PROGRESS" | "COMPLETED" | "SKIPPED" | "FAILED";

// Source: core-rs/crates/mio-model/src/tools.rs:107
export type TodoPriority = "HIGH" | "MEDIUM" | "LOW";

// Source: core-rs/crates/mio-model/src/tools.rs:116
export interface TodoItem {
  text: string;
  status: TodoStatus;
  priority: TodoPriority;
}
export interface TodoItemInput {
  text: string;
  status?: TodoStatus;
  priority?: TodoPriority;
}

// Source: core-rs/crates/mio-model/src/tools.rs:126
export interface ApprovalRememberOptionDto {
  pattern: string;
  label: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:133
export interface ToolApprovalDto {
  id: string;
  sessionId: string;
  toolName: string;
  displayText: string;
  rememberOption?: ApprovalRememberOptionDto | null;
  riskWarning?: string | null;
}

// Source: core-rs/crates/mio-model/src/tools.rs:146
export interface QuestionOptionDto {
  label: string;
  description?: string | null;
}

// Source: core-rs/crates/mio-model/src/tools.rs:154
export interface PendingQuestionDto {
  id: string;
  question: string;
  options: QuestionOptionDto[];
  multiSelect: boolean;
  createdAt: number;
  header?: string | null;
  sessionId: string;
  rootSessionId: string;
}
export interface PendingQuestionDtoInput {
  id: string;
  question: string;
  options?: QuestionOptionDto[];
  multiSelect?: boolean;
  createdAt?: number;
  header?: string | null;
  sessionId?: string;
  rootSessionId?: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:173
export interface ApprovalResolveDto {
  sessionId: string;
  allow: boolean;
  rememberPattern?: string | null;
}

// Source: core-rs/crates/mio-model/src/tools.rs:182
export interface QuestionAnswerDto {
  sessionId: string;
  answer: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:189
export interface PermissionChangeRequestDto {
  mode: SessionPermission;
}

// Source: core-rs/crates/mio-model/src/tools.rs:195
export interface PermissionChallengeDto {
  challengeId: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:202
export type McpTransport = "HTTP" | "SSE" | "STDIO";

// Source: core-rs/crates/mio-model/src/tools.rs:230
export interface McpServer {
  id: string;
  name: string;
  transport: McpTransport;
  url: string;
  command: string;
  args: string[];
  headersJson: string;
  enabled: boolean;
}
export interface McpServerInput {
  id: string;
  name: string;
  transport?: McpTransport;
  url?: string;
  command?: string;
  args?: string[];
  headersJson?: string;
  enabled?: boolean;
}

// Source: core-rs/crates/mio-model/src/tools.rs:254
export interface Workspace {
  id: string;
  name: string;
  path: string;
  avatar: string;
  createdAt: number;
  updatedAt: number;
}
export interface WorkspaceInput {
  id: string;
  name: string;
  path: string;
  avatar?: string;
  createdAt?: number;
  updatedAt?: number;
}

// Source: core-rs/crates/mio-model/src/tools.rs:268
export interface CreateWorkspaceDto {
  name: string;
  path: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:276
export interface SkillSummary {
  name: string;
  description: string;
  fileCount: number;
  hasSkillMd: boolean;
  lastModifiedMillis: number;
}
export interface SkillSummaryInput {
  name: string;
  description?: string;
  fileCount?: number;
  hasSkillMd?: boolean;
  lastModifiedMillis?: number;
}

// Source: core-rs/crates/mio-model/src/tools.rs:290
export interface SkillFileEntry {
  relPath: string;
  name: string;
  isDir: boolean;
  sizeBytes: number;
}
export interface SkillFileEntryInput {
  relPath: string;
  name: string;
  isDir: boolean;
  sizeBytes?: number;
}

// Source: core-rs/crates/mio-model/src/tools.rs:300
export interface BundledSkillDto {
  id: string;
  name: string;
  description: string;
  sourceLabel: string;
}
export interface BundledSkillDtoInput {
  id: string;
  name: string;
  description?: string;
  sourceLabel?: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:311
export interface SkillPathDto {
  relPath: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:317
export interface SkillListDto {
  summaries: SkillSummary[];
  errorMessage?: string | null;
}

// Source: core-rs/crates/mio-model/src/tools.rs:325
export interface SkillTextWriteDto {
  relPath: string;
  content: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:335
export interface McpAppUiMeta {
  resourceUri: string;
  visibility: string[];
  title: string;
}
export interface McpAppUiMetaInput {
  resourceUri?: string;
  visibility?: string[];
  title?: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:347
export interface ToolDefinitionDto {
  name: string;
  description: string;
  inputSchema: Record<string, JsonValue>;
  source: string;
  group: string;
  approval: string;
  access: ToolAccess;
  executionMode: string;
  timeoutMs?: number | null;
  mcpUi?: McpAppUiMeta | null;
  requiresInteractionHost: boolean;
  hiddenFromModelCatalog: boolean;
}
export interface ToolDefinitionDtoInput {
  name: string;
  description: string;
  inputSchema: Record<string, JsonValue>;
  source?: string;
  group?: string;
  approval?: string;
  access?: ToolAccess;
  executionMode?: string;
  timeoutMs?: number | null;
  mcpUi?: McpAppUiMeta | null;
  requiresInteractionHost?: boolean;
  hiddenFromModelCatalog?: boolean;
}

// Source: core-rs/crates/mio-model/src/tools.rs:385
export interface ToolDescriptionOverrideDto {
  toolName: string;
  description: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:394
export type WebSearchEngine = "ZHIPU" | "BRAVE" | "EXA" | "DEEPSEEK" | "SEARXNG";

// Source: core-rs/crates/mio-model/src/tools.rs:405
export interface WebSearchConnection {
  engine: WebSearchEngine;
  apiKey: string;
  instanceUrl: string;
  zhipuEngine: string;
}
export interface WebSearchConnectionInput {
  engine?: WebSearchEngine;
  apiKey?: string;
  instanceUrl?: string;
  zhipuEngine?: string;
}

// Source: core-rs/crates/mio-model/src/tools.rs:422
export interface WebSearchService {
  id: string;
  toolName: string;
  displayName: string;
  connection: WebSearchConnection;
  description: string;
  enabled: boolean;
}
export interface WebSearchServiceInput {
  id: string;
  toolName: string;
  displayName: string;
  connection: WebSearchConnection;
  description?: string;
  enabled?: boolean;
}

// Source: core-rs/crates/mio-model/src/tools.rs:435
export interface WebSearchSettings {
  services: WebSearchService[];
}
export interface WebSearchSettingsInput {
  services?: WebSearchService[];
}

// Source: core-rs/crates/mio-model/src/tools.rs:442
export interface WebSearchSaveDto {
  service: WebSearchService;
  creating: boolean;
}
export interface WebSearchSaveDtoInput {
  service: WebSearchService;
  creating?: boolean;
}

// Source: core-rs/crates/mio-model/src/tools.rs:450
export interface WebSearchToggleDto {
  enabled: boolean;
}

// Source: core-rs/crates/mio-model/src/tools.rs:456
export interface WebSearchExecuteDto {
  connection: WebSearchConnection;
  query: string;
  limit: number;
}
export interface WebSearchExecuteDtoInput {
  connection: WebSearchConnection;
  query: string;
  limit?: number;
}

// Source: core-rs/crates/mio-model/src/tools.rs:469
export interface WebSearchHit {
  title: string;
  url: string;
  snippet: string;
  publishedAt?: string | null;
}
export interface WebSearchHitInput {
  title: string;
  url: string;
  snippet?: string;
  publishedAt?: string | null;
}

// Source: core-rs/crates/mio-model/src/tools.rs:480
export interface WebSearchQueryResult {
  query: string;
  results: WebSearchHit[];
  error?: string | null;
}
export interface WebSearchQueryResultInput {
  query: string;
  results?: WebSearchHit[];
  error?: string | null;
}

// Source: core-rs/crates/mio-model/src/voice_protocol.rs:39
export type VoiceProtocol = "OpenAICompat" | "MiMo" | "Gemini" | "DeepSeek" | "MiniMax" | "Qwen" | "Grok" | "ElevenLabs" | "StepFun" | "FishAudio" | "Doubao";

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:8
export type WorkEnvKind = "ANDROID_PROOT" | "HOST_SANDBOX" | "HOST_DIRECT";

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:17
export interface WorkEnv {
  id: string;
  name: string;
  createdAt: number;
  updatedAt: number;
  kind: WorkEnvKind;
  hostPath: string;
}
export interface WorkEnvInput {
  id: string;
  name: string;
  createdAt?: number;
  updatedAt?: number;
  kind?: WorkEnvKind;
  hostPath?: string;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:32
export interface WorkEnvExtension {
  global: boolean;
  nativeShell: boolean;
}
export interface WorkEnvExtensionInput {
  global?: boolean;
  nativeShell?: boolean;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:41
export interface WorkEnvCapability {
  abi: string;
  ripgrep: boolean;
  toybox: boolean;
  detail: string;
  proot: boolean;
  rootfsStatus: string;
  osName: string;
  shellName: string;
  supportsContainer: boolean;
}
export interface WorkEnvCapabilityInput {
  abi: string;
  ripgrep: boolean;
  toybox: boolean;
  detail?: string;
  proot?: boolean;
  rootfsStatus?: string;
  osName?: string;
  shellName?: string;
  supportsContainer?: boolean;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:65
export interface WorkEnvStats {
  fileCount: number;
  totalBytes: number;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:72
export interface WorkEnvFileEntry {
  name: string;
  relPath: string;
  isDirectory: boolean;
  sizeBytes: number;
  lastModified: number;
}
export interface WorkEnvFileEntryInput {
  name: string;
  relPath: string;
  isDirectory: boolean;
  sizeBytes?: number;
  lastModified?: number;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:84
export interface WorkEnvFileText {
  text: string;
  truncated: boolean;
  totalBytes: number;
  binary: boolean;
  encoding: string;
}
export interface WorkEnvFileTextInput {
  text: string;
  truncated?: boolean;
  totalBytes?: number;
  binary?: boolean;
  encoding?: string;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:102
export interface CreateHostWorkEnvDto {
  name: string;
  hostPath: string;
  directAccess: boolean;
}
export interface CreateHostWorkEnvDtoInput {
  name: string;
  hostPath: string;
  directAccess?: boolean;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:111
export interface WorkEnvWriteTextDto {
  relPath: string;
  content: string;
  encodingName: string;
}
export interface WorkEnvWriteTextDtoInput {
  relPath: string;
  content: string;
  encodingName?: string;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:120
export interface WorkEnvCreateEntryDto {
  relDir: string;
  name: string;
  isDirectory: boolean;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:128
export interface WorkEnvImportDto {
  relDir: string;
  name: string;
  base64: string;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:136
export interface NodeFileStat {
  path: string;
  name: string;
  sizeBytes: number;
  mimeType: string;
  isText: boolean;
  lastModified: number;
  etag: string;
}
export interface NodeFileStatInput {
  path: string;
  name: string;
  sizeBytes: number;
  mimeType: string;
  isText: boolean;
  lastModified?: number;
  etag?: string;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:150
export interface NodeFileText {
  path: string;
  name: string;
  text: string;
  encoding: string;
  totalBytes: number;
  truncated: boolean;
}
export interface NodeFileTextInput {
  path: string;
  name: string;
  text: string;
  encoding?: string;
  totalBytes?: number;
  truncated?: boolean;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:166
export interface LinuxEnvSnapshotDto {
  defaultContainerUrl: string;
  statuses: Record<string, JsonValue>;
  installFailures: Record<string, string>;
}
export interface LinuxEnvSnapshotDtoInput {
  defaultContainerUrl?: string;
  statuses?: Record<string, JsonValue>;
  installFailures?: Record<string, string>;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:177
export interface LinuxEnvActionRequestDto {
  url: string;
}
export interface LinuxEnvActionRequestDtoInput {
  url?: string;
}

// Source: core-rs/crates/mio-model/src/workenv_dtos.rs:184
export interface LinuxEnvActionResponseDto {
  error?: string | null;
  accepted: boolean;
  path: string;
  imageInfo?: JsonValue | null;
}
export interface LinuxEnvActionResponseDtoInput {
  error?: string | null;
  accepted?: boolean;
  path?: string;
  imageInfo?: JsonValue | null;
}
