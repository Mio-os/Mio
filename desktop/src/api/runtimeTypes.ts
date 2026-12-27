import type { MemoryScope, VoiceProfile } from "./configTypes";
import type * as Generated from "./generated/mioModel.generated";

/**
 * 运行时探测、文件访问、备份预检、语音、MCP 扩展、快照与容器域 DTO。
 * 全部 Rust `mio-model` 线协议类型均单源引用 `./generated/mioModel.generated`。
 */

export type {
  BackupDatabaseInfo,
  DataBackupInspection,
  DataBackupManifest,
  NodeFileStat,
  NodeFileText,
  SkillFileEntry,
  WebSearchHit,
  WebSearchQueryResult,
  WorkEnvExtension,
  WorkEnvFileEntry,
  WorkEnvFileText,
  WorkEnvStats,
} from "./generated/mioModel.generated";

// ── MCP 运行时探测、资源读取与 OAuth 2.1 ──

export type McpServerStatus = Generated.McpServerStatusDto;
export type McpRuntimeSnapshot = Generated.McpRuntimeSnapshotDto;
export type McpAppResource = Generated.McpAppResourceDto;
export type McpOAuthState = Generated.McpOAuthStateDto;
export type McpOAuthCallbackResponse = Generated.McpOAuthCallbackResponseDto;

// ── 联网搜索在线测试结果与 Vercel Gateway 测试 ──

export type VercelGatewayResponse = Generated.VercelGatewayResponseDto;

// ── ZIP 备份预检（导入前核验清单） ──

export type BackupSectionInfo = Generated.BackupSection;
export type NonGlobalMemoryScope = MemoryScope;

// ── P2：语音 ASR/TTS/Gemini、插件运行态、技能树、媒体详情、容器扩展与 ComfyUI 校验 ──

export type AsrTranscribeRequest = Generated.AsrTranscribeRequestDtoInput;
export type TtsSynthesizeRequest = Generated.TtsSynthesizeRequestDtoInput;
export type GeminiVoice = Generated.GeminiVoiceDto;
export type PluginRuntimeStatus = Generated.PluginRuntimeStatusDto;
export type MediaImageInfo = Generated.MediaImageInfoDto;
export type SweepOrphansResponse = Generated.SweepOrphansResponseDto;
export type GeminiVoiceProfileInput = VoiceProfile;

// ── Wave 1 / Wave 2：工作区钩子零信任门、MCP 扩展（Prompts/Resources/SEP-2640 Skills）、统一技能目录与代码快照 ──

export interface WorkspaceHookRule {
  event: string;
  command: string;
  matcher?: string | null;
  timeoutSeconds: number;
}

export interface WorkspaceHooksStatus {
  workspaceId: string;
  exists: boolean;
  trusted: boolean;
  sha256?: string | null;
  trustedSha256?: string | null;
  hooks: WorkspaceHookRule[];
  parseError?: string | null;
}

export interface ProjectSkillStatus {
  name: string;
  relPath: string;
  dirRelPath: string;
  description: string;
  trusted: boolean;
  tampered: boolean;
  sha256: string;
  trustedSha256?: string | null;
  allowedTools: string[];
  auxiliaryFiles: string[];
  sizeBytes: number;
  contentPreview: string;
  contentTruncated: boolean;
}

export interface TrustProjectSkillResult {
  ok: boolean;
  path: string;
  sha256: string;
  status?: ProjectSkillStatus | null;
}

export interface ProjectSkillFileContent {
  file: string;
  content: string;
  sizeBytes: number;
  sha256: string;
}

export type McpPromptArgument = Generated.McpPromptArgumentDto;
export type McpPromptItem = Generated.McpPromptDto;
export type McpPromptMessage = Generated.McpPromptMessageDto;
export type McpGetPromptResult = Generated.McpGetPromptResultDto;
export type McpResourceEntry = Generated.McpResourceEntryDto;
export type McpSkillFileEntry = Generated.McpSkillFileEntryDto;
export type McpSkillEntry = Generated.McpSkillEntryDto;
export type McpSkillListResult = Generated.McpSkillListResultDto;
export type McpDirectoryEntry = Generated.McpDirectoryEntryDto;
export type McpReadSkillFileResult = Generated.McpReadSkillFileResponseDto;

export type UnifiedSkillSource = "local" | "plugin" | "mcp" | "builtin" | string;
export type UnifiedSkillItem = Generated.UnifiedSkillItemDto;
export type WorkspaceCheckpoint = Generated.WorkspaceCheckpointDto;
export type RestoreCheckpointResult = Generated.RestoreCheckpointResponseDto;

// ── Linux 容器 Rootfs 镜像与状态（对应 Rust `serde_json::Value` 细化列） ──

export interface RootfsImageInfo {
  imageId: string;
  displayName: string;
  version: string;
  abi: string;
  sha256?: string;
  sizeBytes?: number;
  installedAt?: number;
}

export type LinuxEnvStatus =
  | { type: "not_installed" }
  | { type: "downloading"; percent: number }
  | { type: "extracting"; entries: number }
  | { type: "installed"; image: RootfsImageInfo }
  | { type: "broken"; reason: string };

/** 细化 Rust `Record<string, JsonValue>` 的 `statuses` 列（其余字段 100% 继承单源生成）。 */
export type LinuxEnvSnapshot = Omit<Generated.LinuxEnvSnapshotDto, "statuses"> & {
  statuses: Record<string, LinuxEnvStatus>;
};

/** 细化 Rust `Option<JsonValue>` 的 `imageInfo` 列（其余字段 100% 继承单源生成）。 */
export type LinuxEnvActionResponse = Omit<Generated.LinuxEnvActionResponseDto, "imageInfo"> & {
  imageInfo?: RootfsImageInfo | null;
};
