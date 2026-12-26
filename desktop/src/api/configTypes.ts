import type { ComfyWorkflow } from "./creationTypes";
import type * as Generated from "./generated/mioModel.generated";

/**
 * 全站后台配置、运维、资产与统计域 DTO。
 * 全部 Rust `mio-model` 线协议类型均单源引用 `./generated/mioModel.generated`，严禁手工重复抄写。
 */

/** 系统内置默认提示预设 ID（全局/会话配置必填基线，严禁空串；1:1 对齐 Rust/Android `BUILTIN_PRESET_ID`）。 */
export const BUILTIN_PRESET_ID = "builtin_default";

export type {
  AutomationTask,
  AutomationTrigger,
  HostDirectoryEntry,
  HostDirectoryListing,
  HostDirectoryRoot,
  HostDirectoryRoots,
  KnowledgeBase,
  KnowledgeDocument,
  KnowledgeSearchHit,
  KnowledgeSearchResult,
  McpServer,
  McpTransport,
  MemoryCategory,
  MemoryFile,
  MemoryScope,
  MemoryScopeType,
  PluginManifest,
  PluginPermissionTier,
  PluginRiskReport,
  PluginToolSpec,
  PresetEntry,
  RegexPlacement,
  RegexScript,
  SkillSummary,
  TavernPreset,
  VoiceProtocol,
  WebSearchConnection,
  WebSearchEngine,
  WebSearchSettings,
  WorkEnv,
  WorkEnvCapability,
  WorkEnvKind,
} from "./generated/mioModel.generated";

export type UserProfile = Generated.UserProfileDto;
export type NodeBackgroundSlot = "landscape" | "portrait";
export type NodeBackgroundMode = "solid" | "gradient" | "image";

export interface NodeBackground {
  mode: NodeBackgroundMode;
  solidColor: string;
  gradientId: string;
  imageOpacity: number;
  showOnLockScreen: boolean;
  hasLandscape: boolean;
  landscapeVersion: string;
  hasPortrait: boolean;
  portraitVersion: string;
  updatedAt: number;
}

export interface NodeBackgroundPatch {
  mode?: NodeBackgroundMode;
  solidColor?: string;
  gradientId?: string;
  imageOpacity?: number;
  showOnLockScreen?: boolean;
  clearLandscape?: boolean;
  clearPortrait?: boolean;
}

export interface LockWallpaperMeta {
  hasLandscape: boolean;
  landscapeVersion: string;
  hasPortrait: boolean;
  portraitVersion: string;
  imageOpacity: number;
}
export type ProviderTestResponse = Generated.ProviderTestResponseDto;
export type RegexGroupWithCount = Generated.RegexGroup;
export type ToolSettings = Generated.ToolSettingsDto;
export type WebSearchServiceConfig = Generated.WebSearchService;
export type PluginInstallRequest = Generated.PluginInstallRequestDtoInput;
export type BundledSkill = Generated.BundledSkillDto;

// ── 语音 / 高级图像 / 视频配置（前端与 Rust `serde_json::Value` 存储列的强类型视图） ──

export type VoiceKind = "TTS" | "ASR";
export type TtsPlaybackMode = "Batch" | "Streaming";

export interface VoiceProfile {
  id: string;
  name: string;
  kind: VoiceKind;
  protocol: Generated.VoiceProtocol;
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

/** 细化 Rust `serde_json::Value` 的 `profile` 字段（其余字段 100% 继承单源生成）。 */
export type AdvancedImageAccess = Omit<Generated.AdvancedImageAccessDto, "profile"> & {
  profile: AdvancedImageProfile;
};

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

/** 细化 Rust `serde_json::Value` 的 `profile` 字段（其余字段 100% 继承单源生成）。 */
export type VideoAccess = Omit<Generated.VideoAccessDto, "profile"> & {
  profile: VideoProfile;
};

/** 工具目录展示项（单源取自 Rust `ToolDefinitionDto` 必要展示子集）。 */
export type ToolCatalogItem = Pick<Generated.ToolDefinitionDto, "name" | "description"> &
  Partial<Pick<Generated.ToolDefinitionDto, "source" | "group">>;

// ── 插件清单结构化视图（经 `pluginAdapter.ts` 规范化，兼容双核） ──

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

/** 经 `pluginAdapter.ts` 补齐非空 `manifest` 与 `risk` 后的已安装插件模型（继承单源 Rust 字段）。 */
export type InstalledPlugin = Omit<Generated.InstalledPluginDto, "manifest" | "risk" | "script"> & {
  manifest: Generated.PluginManifest;
  risk: Generated.PluginRiskReport;
  script?: string;
  parsedSettings?: PluginSettingSpec[];
  parsedRuntime?: PluginRuntimeSpec | null;
  parsedUi?: PluginUiSpec | null;
};

/** 经 `pluginAdapter.ts` 补齐非空 `manifest` 与 `risk` 后的暂存插件模型（继承单源 Rust 字段）。 */
export type StagedPlugin = Omit<Generated.StagedPluginDto, "manifest" | "risk"> & {
  manifest: Generated.PluginManifest;
  risk: Generated.PluginRiskReport;
  parsedSettings?: PluginSettingSpec[];
  parsedRuntime?: PluginRuntimeSpec | null;
  parsedUi?: PluginUiSpec | null;
};

export * from "./usageTypes";
