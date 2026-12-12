import type { MemoryScope, ToolCatalogItem, VoiceProfile } from "./configTypes";
import type { Provider } from "./types";

// ── MCP 运行时探测、资源读取与 OAuth 2.1 ──

export interface McpServerStatus {
  protocolVersion?: string | null;
  mode?: string | null;
  serverName?: string | null;
  supportsTasks?: boolean;
  authRequired?: boolean;
  authChallenge?: string | null;
  errorMessage?: string | null;
}

export interface McpRuntimeSnapshot {
  connectionStates: Record<string, string>;
  serverStatuses: Record<string, McpServerStatus>;
  cachedToolCounts: Record<string, number>;
  cachedTools: ToolCatalogItem[];
}

export interface McpAppResource {
  uri: string;
  html: string;
  mimeType: string;
  connectDomains: string[];
  resourceDomains: string[];
}

export interface McpOAuthState {
  authorizedServerIds: string[];
}

export interface McpOAuthCallbackResponse {
  handled: boolean;
  serverId?: string | null;
  success: boolean;
  errorMessage?: string | null;
}

// ── 联网搜索在线测试结果与 Vercel Gateway 测试 ──

export interface WebSearchHit {
  title: string;
  url: string;
  snippet: string;
  publishedAt?: string | null;
}

export interface WebSearchQueryResult {
  query: string;
  results: WebSearchHit[];
  error?: string | null;
}

export interface VercelGatewayResponse {
  ok: boolean;
  text: string;
  sourceUrls: string[];
  failure?: string | null;
}

// ── 节点受控文件访问（交付卡预览）与 WorkEnv 文件浏览器 ──

export interface NodeFileStat {
  path: string;
  name: string;
  sizeBytes: number;
  mimeType: string;
  isText: boolean;
  lastModified: number;
  etag: string;
}

export interface NodeFileText {
  path: string;
  name: string;
  text: string;
  encoding: string;
  totalBytes: number;
  truncated: boolean;
}

export interface WorkEnvStats {
  fileCount: number;
  totalBytes: number;
}

export interface WorkEnvFileEntry {
  name: string;
  relPath: string;
  isDirectory: boolean;
  sizeBytes: number;
  lastModified: number;
}

export interface WorkEnvFileText {
  text: string;
  truncated: boolean;
  totalBytes: number;
  binary: boolean;
  encoding: string;
}

// ── ZIP 备份预检（导入前核验清单） ──

export interface BackupDatabaseInfo {
  name: string;
  schemaVersion: number;
  identityHash: string;
  bytes: number;
  sha256: string;
}

export interface BackupSectionInfo {
  name: string;
  fileCount: number;
  bytes: number;
  sha256: string;
}

export interface DataBackupManifest {
  formatVersion: number;
  appVersionName: string;
  appVersionCode: number;
  exportedAt: number;
  device: string;
  filesDir: string;
  databases: BackupDatabaseInfo[];
  sections: BackupSectionInfo[];
  refs: Record<string, number>;
}

export interface DataBackupInspection {
  manifest: DataBackupManifest;
  formatVersion: number;
}

export type NonGlobalMemoryScope = MemoryScope;

// ── P2：语音 ASR/TTS/Gemini、插件运行态、技能树、媒体详情、容器扩展与 ComfyUI 校验 ──

export interface AsrTranscribeRequest {
  provider: Provider;
  modelName: string;
  audioBase64: string;
  fileName?: string;
  language?: string;
  prompt?: string;
  protocol?: string;
}

export interface TtsSynthesizeRequest {
  provider: Provider;
  modelName: string;
  voice: string;
  text: string;
  responseFormat?: string;
  protocol?: string;
  instruction?: string;
}

export interface GeminiVoice {
  id: string;
  displayName: string;
  type: string;
}

export interface PluginRuntimeStatus {
  pluginId: string;
  state: string;
  detail: string;
  lastActivityAt: number;
}

export interface SkillFileEntry {
  relPath: string;
  name: string;
  isDir: boolean;
  sizeBytes: number;
}

export interface MediaImageInfo {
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

export interface WorkEnvExtension {
  global: boolean;
  nativeShell: boolean;
}

export interface SweepOrphansResponse {
  deleted: number;
}

export type GeminiVoiceProfileInput = VoiceProfile;
