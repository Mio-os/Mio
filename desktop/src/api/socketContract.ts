import type {
  AdvancedImageGenRequest,
  ComfyImageJob,
  ComfyImageJobSubmitRequest,
  ComfyWorkflow,
  ConnectR2Request,
  MediaSettingsDto,
  MediaUploadResult,
  PublishCreationRequest,
  SimpleImageGenRequest,
  VideoSubmitRequest,
  VideoTask,
} from "./creationTypes";
import type { FlowSnapshot, FlowStreamHandlers } from "./flowTypes";
import type {
  AsrTranscribeRequest,
  DataBackupInspection,
  GeminiVoice,
  LinuxEnvActionResponse,
  LinuxEnvSnapshot,
  McpAppResource,
  McpDirectoryEntry,
  McpGetPromptResult,
  McpOAuthCallbackResponse,
  McpOAuthState,
  McpPromptItem,
  McpReadSkillFileResult,
  McpResourceEntry,
  McpRuntimeSnapshot,
  McpSkillEntry,
  McpSkillListResult,
  MediaImageInfo,
  NodeFileStat,
  NodeFileText,
  PluginRuntimeStatus,
  ProjectSkillFileContent,
  ProjectSkillStatus,
  RestoreCheckpointResult,
  SkillFileEntry,
  SweepOrphansResponse,
  TrustProjectSkillResult,
  TtsSynthesizeRequest,
  UnifiedSkillItem,
  VercelGatewayResponse,
  WebSearchQueryResult,
  WorkEnvExtension,
  WorkEnvFileEntry,
  WorkEnvFileText,
  WorkEnvStats,
  WorkspaceCheckpoint,
  WorkspaceHooksStatus,
} from "./runtimeTypes";
import type {
  ActiveBackgroundRun,
  AdvancedImageAccess,
  AdvancedImageProfile,
  AutomationTask,
  BackgroundJobSnapshot,
  BundledSkill,
  DataBackupEstimate,
  DataBackupResult,
  GalleryImageStorage,
  HostDirectoryListing,
  HostDirectoryRoots,
  InstalledPlugin,
  KnowledgeBase,
  KnowledgeDocument,
  KnowledgeSearchHit,
  McpServer,
  MediaImageEntry,
  MemoryCategory,
  MemoryFile,
  MemoryScope,
  NetworkLogEntry,
  NodeBackground,
  NodeBackgroundPatch,
  NodeBackgroundSlot,
  OrphanCleanResult,
  OrphanScanReport,
  PluginInstallRequest,
  PluginManifest,
  ProviderTestResponse,
  RegexGroupWithCount,
  RegexScript,
  SessionLogRecord,
  SkillSummary,
  StagedPlugin,
  StorageStats,
  StoredDocumentInfo,
  TavernPreset,
  ToolCatalogItem,
  ToolSettings,
  UsageStats,
  UserProfile,
  VideoAccess,
  VideoProfile,
  VoiceProfile,
  WebSearchConnection,
  WebSearchServiceConfig,
  WebSearchSettings,
  WorkEnv,
  WorkEnvCapability,
} from "./configTypes";
import type {
  Assistant,
  ChatMessagePart,
  ChatSession,
  CompressResponse,
  HealthResponse,
  ModelInfo,
  PendingMessageItem,
  Provider,
  SelectionState,
  SendChatRequest,
  SendChatResponse,
  ServerEventEnvelope,
  ServerInfoResponse,
  SessionBranchResponse,
  SessionConfig,
  SessionPermission,
  SessionPermissionState,
  SessionSnapshot,
  SessionTimeline,
  TodoItemInfo,
  Workspace,
  WorkspaceConfig,
} from "./types";

/**
 * 桌面端全局唯一总插座（Single Unified Socket）：
 * UI 层所有数据读写一律从此处分发至真实后端节点（JVM `mio-server` 或 Rust `core-rs`）。
 */
export interface MioBackendClient {
  // ── 1. 系统与事件流 ──
  health(): Promise<HealthResponse>;
  info(): Promise<ServerInfoResponse>;
  subscribeEvents(
    onEvent: (env: ServerEventEnvelope) => void,
    onError: (err: Error) => void,
  ): () => void;

  // ── 2. 工作区与聊天核心 ──
  listWorkspaces(): Promise<Workspace[]>;
  createWorkspace(name: string, path: string): Promise<Workspace>;
  renameWorkspace(workspaceId: string, name: string): Promise<void>;
  updateWorkspaceAvatar(workspaceId: string, avatar: string): Promise<void>;
  deleteWorkspace(workspaceId: string): Promise<void>;
  getWorkspaceConfig(workspaceId: string): Promise<WorkspaceConfig>;
  updateWorkspaceConfig(
    workspaceId: string,
    patch: Record<string, unknown>,
  ): Promise<WorkspaceConfig>;
  resetWorkspaceConfig(workspaceId: string): Promise<WorkspaceConfig>;
  getWorkspaceHooks(workspaceId: string): Promise<WorkspaceHooksStatus>;
  trustWorkspaceHooks(workspaceId: string, sha256?: string | null): Promise<WorkspaceHooksStatus>;
  revokeWorkspaceHooks(workspaceId: string): Promise<boolean>;
  getWorkspaceProjectSkills(workspaceId: string): Promise<ProjectSkillStatus[]>;
  readWorkspaceProjectSkillFile(
    workspaceId: string,
    path: string,
    file: string,
  ): Promise<ProjectSkillFileContent>;
  trustWorkspaceProjectSkill(
    workspaceId: string,
    path: string,
    sha256?: string | null,
  ): Promise<TrustProjectSkillResult>;
  revokeWorkspaceProjectSkill(workspaceId: string, path: string): Promise<boolean>;
  listSessions(): Promise<ChatSession[]>;
  getTimeline(sessionId: string): Promise<SessionTimeline>;
  createSession(workspaceId?: string, modelId?: string): Promise<ChatSession>;
  renameSession(sessionId: string, title: string): Promise<void>;
  setSessionAssistant(sessionId: string, assistantId: string): Promise<void>;
  updateSessionConfig(sessionId: string, config: SessionConfig): Promise<SessionConfig>;
  resetSessionConfig(sessionId: string): Promise<SessionConfig>;
  compressSession(sessionId: string): Promise<CompressResponse>;
  setPinned(sessionId: string, pinned: boolean): Promise<void>;
  deleteSession(sessionId: string): Promise<void>;
  batchPinSessions(ids: string[], pinned: boolean): Promise<void>;
  batchDeleteSessions(ids: string[]): Promise<void>;
  watchSession(sessionId: string): Promise<SessionSnapshot>;
  unwatchSession(sessionId: string): Promise<void>;
  getSelection(): Promise<SelectionState>;
  updateSelection(patch: { modelId?: string; assistantId?: string; sessionId?: string }): Promise<void>;
  chooseModel(sessionId: string | null, assistantId: string, modelId: string): Promise<void>;
  getSessionPermission(sessionId: string): Promise<SessionPermissionState>;
  requestSessionPermission(sessionId: string, mode: SessionPermission): Promise<SessionPermissionState>;
  confirmSessionPermission(sessionId: string, challengeId: string): Promise<SessionPermissionState>;
  cancelSessionPermission(sessionId: string, challengeId: string): Promise<SessionPermissionState>;
  sendMessage(req: SendChatRequest): Promise<SendChatResponse>;
  enqueueMessage(sessionId: string, parts: ChatMessagePart[]): Promise<boolean>;
  listPendingMessages(sessionId: string): Promise<PendingMessageItem[]>;
  stopAndSendPending(sessionId: string, expectedRunId: string, pendingId: string): Promise<boolean>;
  promotePending(sessionId: string, pendingId: string): Promise<boolean>;
  deletePending(sessionId: string, pendingId: string): Promise<boolean>;
  listTodos(sessionId: string): Promise<TodoItemInfo[]>;
  stopSession(sessionId: string): Promise<boolean>;
  branchSession(sessionId: string): Promise<SessionBranchResponse>;
  editMessage(sessionId: string, messageId: string, text: string): Promise<void>;
  resetAfterMessage(messageId: string): Promise<void>;
  unfoldSummary(summaryId: string): Promise<void>;
  regenerateMessage(sessionId: string, messageId: string, replyId: string): Promise<string | null>;
  deleteMessage(sessionId: string, messageId: string): Promise<void>;
  selectVersion(sessionId: string, versionId: string): Promise<boolean>;
  resolveApproval(
    requestId: string,
    sessionId: string,
    allow: boolean,
    rememberPattern?: string | null,
  ): Promise<boolean>;
  answerQuestion(questionId: string, sessionId: string, answer: string): Promise<boolean>;
  uploadAttachmentDocument(file: Blob, fileName: string): Promise<StoredDocumentInfo>;
  listAttachmentDocuments(): Promise<StoredDocumentInfo[]>;

  // ── 3. 用户资料与全局配置 ──
  getUserProfile(): Promise<UserProfile>;
  updateUserProfile(patch: { name?: string; persona?: string; clearAvatar?: boolean }): Promise<UserProfile>;
  fetchUserAvatarBlob(version?: string): Promise<Blob>;
  uploadUserAvatar(file: Blob): Promise<UserProfile>;
  getNodeBackground(): Promise<NodeBackground>;
  updateNodeBackground(patch: NodeBackgroundPatch): Promise<NodeBackground>;
  fetchNodeBackgroundBlob(
    slot: NodeBackgroundSlot,
    fallback?: boolean,
    version?: string,
  ): Promise<Blob>;
  uploadNodeBackgroundImage(slot: NodeBackgroundSlot, file: Blob): Promise<NodeBackground>;
  deleteNodeBackgroundImage(slot: NodeBackgroundSlot): Promise<NodeBackground>;
  getGlobalConfig(): Promise<SessionConfig>;
  updateGlobalConfig(next: SessionConfig): Promise<SessionConfig>;

  // ── 4. 五类提供商与模型（通用模型 / 图像 / ASR / TTS / 视频严格配置隔离）──
  listProviders(): Promise<Provider[]>;
  upsertProvider(provider: Provider): Promise<Provider>;
  deleteProvider(providerId: string): Promise<void>;
  reorderProviders(ids: string[]): Promise<void>;
  fetchRemoteModels(provider: Provider, forceRefresh?: boolean): Promise<ModelInfo[]>;
  testProviderConnection(provider: Provider, modelId: string): Promise<ProviderTestResponse>;
  listModels(providerId?: string): Promise<ModelInfo[]>;
  upsertModel(model: ModelInfo): Promise<ModelInfo>;
  deleteModel(modelId: string): Promise<void>;
  listVoiceProfiles(): Promise<VoiceProfile[]>;
  saveVoiceProfiles(profiles: VoiceProfile[]): Promise<void>;
  transcribeAsr(req: AsrTranscribeRequest): Promise<string>;
  synthesizeTts(req: TtsSynthesizeRequest): Promise<Blob>;
  streamTtsPcm(
    req: TtsSynthesizeRequest,
    signal?: AbortSignal,
  ): Promise<ReadableStream<Uint8Array> | null>;
  listGeminiVoices(profile: VoiceProfile): Promise<GeminiVoice[]>;
  replicateGeminiVoice(
    profile: VoiceProfile,
    name: string,
    sampleBase64: string,
    consentBase64: string,
  ): Promise<GeminiVoice>;
  listImageProfiles(): Promise<AdvancedImageProfile[]>;
  getImageProfileAccess(id: string): Promise<AdvancedImageAccess | null>;
  saveImageProfile(profile: AdvancedImageProfile, apiKey: string): Promise<void>;
  deleteImageProfile(id: string): Promise<void>;
  listVideoProfiles(): Promise<VideoProfile[]>;
  getVideoProfileAccess(id: string): Promise<VideoAccess | null>;
  saveVideoProfile(profile: VideoProfile, apiKey: string): Promise<void>;
  deleteVideoProfile(id: string): Promise<void>;

  // ── 5. 角色卡（助手） ──
  listAssistants(): Promise<Assistant[]>;
  upsertAssistant(assistant: Assistant): Promise<Assistant>;
  copyAssistant(assistantId: string): Promise<Assistant>;
  uploadAssistantAvatar(assistantId: string, ext: string, file: Blob): Promise<string>;
  fetchAssistantAvatarBlob(assistantId: string): Promise<Blob>;
  deleteAssistant(assistantId: string): Promise<void>;

  // ── 6. 提示注入（预设与显示正则） ──
  listPresets(): Promise<TavernPreset[]>;
  upsertPreset(preset: TavernPreset): Promise<TavernPreset>;
  deletePreset(presetId: string): Promise<void>;
  listRegexScripts(opts?: { assistantId?: string; groupId?: string }): Promise<RegexScript[]>;
  upsertRegexScript(script: RegexScript): Promise<RegexScript>;
  deleteRegexScript(scriptId: string): Promise<void>;
  listRegexGroups(): Promise<RegexGroupWithCount[]>;
  createRegexGroup(name: string): Promise<string>;
  renameRegexGroup(id: string, name: string): Promise<void>;
  deleteRegexGroup(groupId: string): Promise<void>;

  // ── 7. 工具、MCP、联网搜索与插件 ──
  listMcpServers(): Promise<McpServer[]>;
  upsertMcpServer(server: McpServer): Promise<McpServer>;
  deleteMcpServer(serverId: string): Promise<void>;
  getMcpRuntimeSnapshot(): Promise<McpRuntimeSnapshot>;
  checkMcpServer(server: McpServer): Promise<McpRuntimeSnapshot>;
  listMcpServerTools(server: McpServer): Promise<ToolCatalogItem[]>;
  refreshMcpCatalog(ids?: string[]): Promise<ToolCatalogItem[]>;
  invalidateMcpServer(serverId: string): Promise<void>;
  readMcpResource(server: McpServer, uri: string): Promise<McpAppResource>;
  listMcpPrompts(server: McpServer): Promise<McpPromptItem[]>;
  getMcpPrompt(
    server: McpServer,
    name: string,
    args?: Record<string, string>,
  ): Promise<McpGetPromptResult>;
  listMcpResources(server: McpServer): Promise<McpResourceEntry[]>;
  listMcpSkills(server: McpServer, cursor?: string | null): Promise<McpSkillListResult>;
  getMcpSkill(server: McpServer, uri: string): Promise<McpSkillEntry>;
  readMcpDirectory(server: McpServer, uri: string): Promise<McpDirectoryEntry[]>;
  readMcpSkillFile(
    server: McpServer,
    uri: string,
    expectedSha256?: string | null,
  ): Promise<McpReadSkillFileResult>;
  callMcpAppTool(server: McpServer, name: string, args?: Record<string, unknown>): Promise<unknown>;
  getMcpOAuthState(): Promise<McpOAuthState>;
  startMcpOAuth(server: McpServer, wwwAuthenticate?: string | null): Promise<string>;
  submitMcpOAuthCallback(uri: string): Promise<McpOAuthCallbackResponse>;
  clearMcpOAuth(serverId: string): Promise<void>;
  setMcpLongTask(serverId: string, enabled: boolean): Promise<void>;
  setMcpOAuthToken(serverId: string, tokenJson: string | null): Promise<void>;
  listToolCatalog(): Promise<ToolCatalogItem[]>;
  getToolSettings(): Promise<ToolSettings>;
  setVercelGatewayKey(value: string): Promise<void>;
  setHanimeCookie(value: string): Promise<void>;
  testVercelSearch(query: string): Promise<VercelGatewayResponse>;
  testVercelFetch(url: string): Promise<VercelGatewayResponse>;
  getToolDescriptions(): Promise<Record<string, string>>;
  setToolDescription(toolName: string, description: string): Promise<void>;
  getWebSearchSettings(): Promise<WebSearchSettings>;
  saveWebSearchService(service: WebSearchServiceConfig, creating?: boolean): Promise<void>;
  toggleWebSearchService(serviceId: string, enabled: boolean): Promise<void>;
  deleteWebSearchService(serviceId: string): Promise<void>;
  queryWebSearch(connection: WebSearchConnection, query: string, limit?: number): Promise<WebSearchQueryResult>;
  listPlugins(): Promise<InstalledPlugin[]>;
  listPluginRuntimeStatuses(): Promise<PluginRuntimeStatus[]>;
  stagePluginZip(zipFile: Blob | ArrayBuffer): Promise<StagedPlugin>;
  cancelPluginStage(stagingPath: string): Promise<void>;
  installPlugin(req: PluginInstallRequest): Promise<PluginManifest>;
  togglePlugin(pluginId: string, enabled: boolean): Promise<void>;
  togglePluginUi(pluginId: string, enabled: boolean): Promise<void>;
  fetchPluginUiAsset(pluginId: string, path: string): Promise<Blob>;
  invokePluginUiAction(pluginId: string, fnName: string, args?: Record<string, unknown>): Promise<unknown>;
  uninstallPlugin(pluginId: string): Promise<void>;
  getPluginConfig(pluginId: string): Promise<Record<string, string>>;
  setPluginConfig(pluginId: string, key: string, value: string): Promise<void>;

  // ── 8. 知识库 ──
  listKnowledgeBases(): Promise<KnowledgeBase[]>;
  upsertKnowledgeBase(kb: KnowledgeBase): Promise<KnowledgeBase>;
  deleteKnowledgeBase(id: string): Promise<void>;
  listKnowledgeDocuments(baseId: string): Promise<KnowledgeDocument[]>;
  uploadKnowledgeDocument(
    baseId: string,
    fileName: string,
    mime: string,
    base64: string,
  ): Promise<void>;
  searchKnowledgeBase(baseId: string, query: string): Promise<KnowledgeSearchHit[]>;
  rebuildKnowledgeBase(baseId: string): Promise<void>;
  getKnowledgeStaleCount(baseId: string): Promise<number>;
  renameKnowledgeDocument(docId: string, name: string): Promise<void>;
  retryKnowledgeDocument(docId: string): Promise<void>;
  deleteKnowledgeDocument(docId: string): Promise<void>;

  // ── 9. 技能 ──
  listSkills(): Promise<{ summaries: SkillSummary[]; errorMessage?: string | null }>;
  listUnifiedSkillsCatalog(workspaceId?: string): Promise<UnifiedSkillItem[]>;
  listBundledSkills(): Promise<BundledSkill[]>;
  readBundledSkill(id: string): Promise<string>;
  createSkill(name: string): Promise<boolean>;
  deleteSkill(name: string): Promise<boolean>;
  listSkillTree(name: string, path?: string): Promise<SkillFileEntry[]>;
  createSkillFolder(name: string, relPath: string): Promise<boolean>;
  deleteSkillEntry(name: string, path: string): Promise<boolean>;
  readSkillText(name: string, relPath: string): Promise<string>;
  writeSkillText(name: string, relPath: string, content: string): Promise<boolean>;

  // ── 10. 记忆 ──
  listMemoryFiles(scope: MemoryScope): Promise<MemoryFile[]>;
  listNonGlobalMemoryScopes(): Promise<MemoryScope[]>;
  deleteMemoryScope(scope: MemoryScope): Promise<void>;
  reorderMemoryFiles(scope: MemoryScope, category: MemoryCategory, orderedNames: string[]): Promise<void>;
  writeMemoryFile(
    scope: MemoryScope,
    category: MemoryCategory,
    name: string,
    content: string,
  ): Promise<void>;
  setMemoryPinned(
    scope: MemoryScope,
    category: MemoryCategory,
    name: string,
    pinned: boolean,
  ): Promise<void>;
  deleteMemoryFile(scope: MemoryScope, category: MemoryCategory, name: string): Promise<void>;

  // ── 11. 工作环境（WorkEnv）与宿主机目录浏览 ──
  listWorkEnvs(): Promise<WorkEnv[]>;
  getWorkEnvCapabilities(): Promise<WorkEnvCapability | null>;
  browseHostRoots(workenvId?: string): Promise<HostDirectoryRoots>;
  listHostDirectories(
    path: string,
    workenvId?: string,
    includeFiles?: boolean,
  ): Promise<HostDirectoryListing>;
  createHostDirectory(parentPath: string, name: string, workenvId?: string): Promise<string | null>;
  createWorkEnv(name: string): Promise<WorkEnv>;
  createHostWorkEnv(name: string, hostPath: string, directAccess: boolean): Promise<WorkEnv>;
  renameWorkEnv(id: string, name: string): Promise<void>;
  deleteWorkEnv(id: string): Promise<void>;
  getWorkEnvExtension(id: string): Promise<WorkEnvExtension>;
  putWorkEnvExtension(id: string, ext: WorkEnvExtension): Promise<boolean>;
  statNodeFile(path: string): Promise<NodeFileStat>;
  readNodeFileText(path: string, maxBytes?: number): Promise<NodeFileText>;
  fetchNodeFileRaw(path: string): Promise<Blob>;
  getWorkEnvStats(id: string): Promise<WorkEnvStats>;
  listWorkEnvFiles(id: string, path?: string): Promise<WorkEnvFileEntry[]>;
  readWorkEnvFileText(id: string, path: string, maxBytes?: number): Promise<WorkEnvFileText>;
  writeWorkEnvFileText(id: string, relPath: string, content: string): Promise<boolean>;
  fetchWorkEnvFileRaw(id: string, path: string): Promise<Blob>;
  createWorkEnvEntry(id: string, relDir: string, name: string, isDirectory: boolean): Promise<boolean>;
  importWorkEnvFile(id: string, relDir: string, name: string, base64: string): Promise<string | null>;
  deleteWorkEnvFile(id: string, path: string): Promise<boolean>;
  exportWorkEnvZip(id: string): Promise<Blob>;
  getLinuxEnvSnapshot(): Promise<LinuxEnvSnapshot | null>;
  startInstallLinuxEnv(envId: string, url?: string): Promise<LinuxEnvActionResponse>;
  reinstallLinuxEnv(envId: string, url?: string): Promise<LinuxEnvActionResponse>;
  uninstallLinuxEnv(envId: string): Promise<LinuxEnvActionResponse>;
  getLinuxEnvPath(envId: string): Promise<string>;
  clearLinuxEnvFailure(envId: string): Promise<boolean>;

  // ── 12. 自动化 ──
  listAutomations(): Promise<AutomationTask[]>;
  upsertAutomation(task: AutomationTask): Promise<AutomationTask>;
  copyAutomation(id: string, name: string): Promise<void>;
  setAutomationScope(id: string, anchorType: "GLOBAL" | "SESSION", anchorId: string): Promise<string>;
  getAutomationExecutionError(sessionId: string): Promise<string | null>;
  deleteAutomation(id: string): Promise<void>;
  runAutomation(id: string, sessionId?: string): Promise<string>;

  // ── 13. 用量、数据备份、存储清理与媒体中转 ──
  getUsageStats(): Promise<UsageStats | null>;
  getStorageStats(): Promise<StorageStats | null>;
  estimateBackup(): Promise<DataBackupEstimate | null>;
  inspectBackupZip(file: Blob): Promise<DataBackupInspection>;
  exportBackupZip(): Promise<Blob>;
  importBackupZip(file: Blob): Promise<DataBackupResult>;
  cancelBackup(): Promise<void>;
  scanStorageOrphans(): Promise<OrphanScanReport | null>;
  cleanStorageOrphans(categories?: string[]): Promise<OrphanCleanResult>;
  sweepAttachmentOrphans(keepYoungerThanMs?: number): Promise<SweepOrphansResponse>;
  listMediaImages(): Promise<MediaImageEntry[]>;
  getMediaImageInfo(reference: string): Promise<MediaImageInfo>;
  getMediaImageStorage(): Promise<GalleryImageStorage | null>;
  fetchMediaBlob(reference: string): Promise<Blob>;
  uploadMediaImage(base64: string, name?: string): Promise<MediaUploadResult>;
  publishCreation(req: PublishCreationRequest): Promise<MediaUploadResult>;
  deleteMediaImages(ids: string[]): Promise<number>;
  getMediaSettings(): Promise<MediaSettingsDto>;
  connectMediaR2(req: ConnectR2Request): Promise<MediaSettingsDto>;
  testMediaR2(): Promise<boolean>;
  setMediaCloudOutput(enabled: boolean): Promise<MediaSettingsDto>;

  // ── 13.5 创作库（生图 / ComfyUI 作业 / 视频生成与拉取） ──
  generateSimpleImage(req: SimpleImageGenRequest): Promise<Blob>;
  generateAdvancedImage(req: AdvancedImageGenRequest): Promise<Blob>;
  listComfyImageJobs(): Promise<ComfyImageJob[]>;
  fetchComfyDefinitions(base: string, key?: string): Promise<Record<string, unknown>>;
  verifyComfyProfile(
    base: string,
    key: string,
    graph: Record<string, unknown>,
    args?: Record<string, unknown>,
    video?: boolean,
  ): Promise<unknown>;
  submitComfyImageJob(req: ComfyImageJobSubmitRequest): Promise<ComfyImageJob>;
  resumeComfyImageJob(id: string, owner?: string): Promise<void>;
  listVideoTasks(): Promise<VideoTask[]>;
  getVideoWorkflow(profileId: string): Promise<ComfyWorkflow | null>;
  submitVideoTask(req: VideoSubmitRequest): Promise<VideoTask>;
  stopVideoTask(id: string): Promise<void>;
  resumeVideoTask(id: string): Promise<void>;
  deleteVideoTask(id: string): Promise<void>;
  fetchVideoBlob(id: string): Promise<Blob>;

  // ── 14. 调试与后台中心（网络抓包、会话运行日志、活体流探针、子代理与后台作业） ──
  listNetworkLogs(): Promise<NetworkLogEntry[]>;
  fetchNetworkRequestBody(logId: string): Promise<string>;
  clearNetworkLogs(): Promise<void>;
  readSessionLogs(sessionId: string): Promise<SessionLogRecord[]>;
  getPromptSnapshot(hash: string): Promise<string | null>;
  getFlowSnapshot(sessionId?: string | null): Promise<FlowSnapshot | null>;
  subscribeFlowStream(sessionId: string | null, handlers: FlowStreamHandlers): () => void;
  listSubagentSessions(parentSessionId: string): Promise<ChatSession[]>;
  listRuns(): Promise<Array<{ runId: string; sessionId: string; state: string; failureCode?: string | null }>>;
  listBackgroundJobs(): Promise<BackgroundJobSnapshot[]>;
  readBackgroundJobOutput(jobId: string): Promise<string>;
  cancelBackgroundJob(jobId: string): Promise<void>;
  listActiveAutomations(): Promise<ActiveBackgroundRun[]>;
  listSessionCheckpoints(sessionId: string, limit?: number): Promise<WorkspaceCheckpoint[]>;
  restoreSessionCheckpoint(sessionId: string, checkpointId: string): Promise<RestoreCheckpointResult>;
}
