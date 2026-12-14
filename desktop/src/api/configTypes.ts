import type { ComfyWorkflow } from "./creationTypes";

/**
 * 全站后台配置、运维、资产与统计域 DTO（严格对齐 `core/model/*.kt` 与 `core/server-api` 线缆字段）。
 */

/** 用户资料（严格对齐双核 `UserProfileDto`：头像二进制走 `/api/v1/user-profile/avatar`）。 */
export interface UserProfile {
  name: string;
  persona: string;
  avatarVersion: string;
  hasAvatar: boolean;
}

export type VoiceKind = "TTS" | "ASR";
export type TtsPlaybackMode = "Batch" | "Streaming";
export type VoiceProtocol =
  | "OpenAICompat"
  | "MiMo"
  | "Gemini"
  | "DeepSeek"
  | "MiniMax"
  | "Qwen"
  | "Grok"
  | "ElevenLabs"
  | "StepFun"
  | "FishAudio"
  | "Doubao";

export interface VoiceProfile {
  id: string;
  name: string;
  kind: VoiceKind;
  protocol: VoiceProtocol;
  baseUrl: string;
  apiKey: string;
  path: string;
  model: string;
  voice: string;
  instruction: string;
  format: string;
  maxCharsPerSegment: number;
  enabled: boolean;
  ttsPlaybackMode?: TtsPlaybackMode;
  voiceDisplayName?: string;
}

export type AdvancedImageProtocol =
  | "GEMINI"
  | "OPENAI_IMAGES"
  | "ARK_SEEDREAM"
  | "DASHSCOPE_QWEN_IMAGE"
  | "COMFYUI";

export interface AdvancedImageProfile {
  id: string;
  name: string;
  baseUrl: string;
  wireId: string;
  aspectRatio: string;
  protocol: AdvancedImageProtocol;
  path: string;
  workflow?: ComfyWorkflow | null;
}

export interface AdvancedImageAccess {
  profile: AdvancedImageProfile;
  apiKey: string;
}

export type VideoProtocol = "SEEDANCE" | "HAPPYHORSE" | "COMFYUI";

export interface VideoProfile {
  id: string;
  name: string;
  baseUrl: string;
  wireId: string;
  aspectRatio: string;
  protocol: VideoProtocol;
  duration?: number | null;
  resolution?: string | null;
  path: string;
  workflow?: ComfyWorkflow | null;
}

export interface VideoAccess {
  profile: VideoProfile;
  apiKey: string;
}

export interface ProviderTestResponse {
  ok: boolean;
  text?: string | null;
  error?: string | null;
}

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
  systemPrompt?: boolean;
  marker?: boolean;
  forbidOverrides?: boolean;
  mounted?: boolean;
}

export interface TavernPreset {
  id: string;
  name: string;
  squashSystemMessages: boolean;
  entries: PresetEntry[];
}

export type RegexPlacement = "USER_INPUT" | "AI_OUTPUT" | "REASONING";

export interface RegexScript {
  id: string;
  name: string;
  ownerAssistantId?: string | null;
  groupId?: string | null;
  scope: "GLOBAL" | "SCOPED";
  findRegex: string;
  replaceString: string;
  trimStrings: string[];
  placement: RegexPlacement[];
  disabled: boolean;
  minDepth?: number | null;
  maxDepth?: number | null;
  sortOrder: number;
}

export interface RegexGroupWithCount {
  id: string;
  name: string;
  scriptCount: number;
}

export type McpTransport = "HTTP" | "SSE" | "STDIO";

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

export interface ToolCatalogItem {
  name: string;
  description: string;
  source?: string;
  group?: string;
}

export interface ToolSettings {
  vercelGatewayApiKey: string;
  hanimeCookie: string;
  mcpLongTaskServerIds: string[];
  mcpOAuthTokens: Record<string, string>;
}

export type WebSearchEngine = "ZHIPU" | "BRAVE" | "EXA" | "DEEPSEEK" | "SEARXNG";

export interface WebSearchConnection {
  engine: WebSearchEngine | string;
  apiKey: string;
  instanceUrl: string;
  zhipuEngine: string;
}

/** 联网搜索服务条目（严格对齐双核 `WebSearchService`）。 */
export interface WebSearchServiceConfig {
  id: string;
  toolName: string;
  displayName: string;
  connection: WebSearchConnection;
  description: string;
  enabled: boolean;
}

export interface WebSearchSettings {
  services: WebSearchServiceConfig[];
}

export type PluginPermissionTier = "TIER1_ROUTINE" | "TIER2_PRIVACY" | "TIER3_HIGH_RISK";

export interface PluginToolSpec {
  name: string;
  description: string;
  inputSchema?: Record<string, unknown>;
  handler: string;
}

export type PluginSettingType = "text" | "secret" | "boolean" | "select" | "assistant" | "session";

export interface PluginSettingSpec {
  key: string;
  label?: string;
  type: PluginSettingType;
  description?: string;
  required?: boolean;
  default?: string;
  options?: string[];
}

export interface PluginRuntimeSpec {
  onStart?: string | null;
  onPoll?: string | null;
  pollIntervalMs?: number;
  onEvent?: string | null;
  events?: string[];
}

export interface PluginUiSpec {
  title?: string;
  entry?: string;
}

export interface PluginManifest {
  schema?: string | null;
  id: string;
  name: string;
  version: string;
  description: string;
  entry: string;
  hasMioExtension?: boolean;
  mcpServers?: McpServer[];
  permissions: string[];
  tools: PluginToolSpec[];
  /** 兼容双核对象数组 `PluginHookSpec[]` 与旧字符串写法。 */
  hooks: unknown[];
  settings?: PluginSettingSpec[];
  runtime?: PluginRuntimeSpec | null;
  ui?: PluginUiSpec | null;
}

export interface PluginRiskReport {
  tier: PluginPermissionTier;
  requiresSecondConfirm: boolean;
  warnings: string[];
}

export interface InstalledPlugin {
  manifestJson: string;
  manifest: PluginManifest;
  enabled: boolean;
  uiEnabled?: boolean;
  dirPath: string;
  skillNames?: string[];
  risk: PluginRiskReport;
}

export interface StagedPlugin {
  manifestJson: string;
  manifest: PluginManifest;
  stagingPath: string;
  keepSource?: boolean;
  skillNames?: string[];
  risk: PluginRiskReport;
}

export interface PluginInstallRequest {
  stagingPath: string;
  confirmHighRisk: boolean;
  removeSource?: boolean;
}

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

export interface KnowledgeDocument {
  id: string;
  kbId: string;
  name: string;
  status: string;
  charCount?: number;
  chunkCount?: number;
  failReason?: string;
  createdAt?: number;
}

export interface KnowledgeSearchHit {
  chunkId: string;
  docName: string;
  text: string;
  score: number;
}

export interface KnowledgeSearchResult {
  hits: KnowledgeSearchHit[];
  embeddedCount?: number;
  candidateCount?: number;
  bestScore?: number | null;
}

export interface SkillSummary {
  name: string;
  description: string;
  fileCount: number;
  hasSkillMd: boolean;
  lastModifiedMillis: number;
}

export interface BundledSkill {
  id: string;
  name: string;
  description: string;
  sourceLabel: string;
}

export type MemoryScopeType = "GLOBAL" | "WORKSPACE";
export type MemoryCategory = "PROFILE" | "COMPREHENSIVE";

export interface MemoryScope {
  type: MemoryScopeType;
  id: string;
}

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
  version?: string;
}

export type WorkEnvKind = "ANDROID_PROOT" | "HOST_SANDBOX" | "HOST_DIRECT";

export interface WorkEnv {
  id: string;
  name: string;
  createdAt: number;
  updatedAt: number;
  kind: WorkEnvKind;
  hostPath: string;
}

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

export interface HostDirectoryRoot {
  id: string;
  label: string;
  path: string;
  isDefault: boolean;
  isWorkspace: boolean;
  accessible: boolean;
}

export interface HostDirectoryRoots {
  osName: string;
  defaultPath: string;
  roots: HostDirectoryRoot[];
  hostAccessGranted: boolean;
  permissionHint?: string | null;
}

export interface HostDirectoryEntry {
  name: string;
  path: string;
  isDirectory: boolean;
  sizeBytes?: number;
  hasProjectInstructions?: boolean;
  writable?: boolean;
}

export interface HostDirectoryListing {
  currentPath: string;
  parentPath?: string | null;
  entries: HostDirectoryEntry[];
  canCreate: boolean;
  error?: string | null;
}

export type AutomationTrigger =
  | { type: "at"; instant: number }
  | { type: "after"; delaySeconds: number }
  | { type: "every"; intervalSeconds: number }
  | { type: "daily"; time: string; zone: string }
  | { type: "weekly"; time: string; zone: string; weekdays: number[] }
  | { type: "cron"; expression: string; zone: string }
  | { type: "rounds"; everyNTurns: number };

export interface AutomationTask {
  id: string;
  title: string;
  kind: "SYSTEM" | "USER";
  enabled: boolean;
  triggers: AutomationTrigger[];
  anchorType: "GLOBAL" | "SESSION" | "ASSISTANT" | string;
  anchorId: string;
  execution: "SESSION_WAKE" | "CHILD" | "INJECT";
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
  prompt: string;
}

export * from "./usageTypes";
