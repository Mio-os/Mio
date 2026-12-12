import type {
  AdvancedImageGenRequest, ComfyImageJob, ComfyImageJobSubmitRequest, ComfyWorkflow,
  MediaUploadResult, SimpleImageGenRequest, VideoSubmitRequest, VideoTask,
} from "./creationTypes";
import type {
  AdvancedImageAccess, AdvancedImageProfile, AutomationTask, BackgroundJobSnapshot,
  BundledSkill, DataBackupEstimate, DataBackupResult, GalleryImageStorage,
  HostDirectoryListing, HostDirectoryRoots, InstalledPlugin, KnowledgeBase,
  KnowledgeDocument, KnowledgeSearchHit, KnowledgeSearchResult, McpServer, MediaImageEntry,
  MemoryCategory, MemoryFile, MemoryScope, NetworkLogEntry, OrphanCleanResult, OrphanScanReport,
  PluginInstallRequest, PluginManifest, ProviderTestResponse, RegexGroupWithCount, RegexScript,
  SessionLogRecord, SkillSummary, StagedPlugin, StorageStats, TavernPreset,
  ToolCatalogItem, ToolSettings, UsageStats, UserProfile, VideoAccess, VideoProfile,
  VoiceProfile, WebSearchSettings, WorkEnv, WorkEnvCapability,
} from "./configTypes";
import { dispatchFlowSseFrame, type FlowSnapshot, type FlowStreamHandlers } from "./flowTypes";
import { HttpTransport } from "./httpTransport";
import {
  normalizeInstalledPlugin,
  normalizeStagedPlugin,
  parsePluginManifestJson,
  type RawInstalledPluginDto,
  type RawStagedPluginDto,
} from "./pluginAdapter";
import type { MioBackendClient } from "./socketContract";
import type {
  Assistant, ChatSession, CompressResponse, HealthResponse, ModelInfo, Provider, SelectionState,
  SendChatRequest, SendChatResponse, ServerEventEnvelope, ServerInfoResponse,
  SessionConfig, SessionPermission, SessionPermissionState, SessionSnapshot,
  SessionTimeline, Workspace,
} from "./types";

const enc = encodeURIComponent;

/**
 * 桌面端真实 HTTP/SSE 总插座实现：
 * 全部路由 1:1 映射 `core/server` 与 `core-rs` 的 `/api/v1/*` 契约，底层收口至唯一 `HttpTransport`。
 */
export class HttpMioClient implements MioBackendClient {
  private readonly http: HttpTransport;

  constructor(baseUrl: string, token: string) {
    this.http = new HttpTransport(baseUrl, token);
  }

  // ── 1. 系统与事件流 ──
  health = (): Promise<HealthResponse> => this.http.requestJson("GET", "/health", undefined, false);
  info = (): Promise<ServerInfoResponse> => this.http.requestJson("GET", "/info");
  subscribeEvents = (
    onEvent: (env: ServerEventEnvelope) => void,
    onError: (err: Error) => void,
  ): (() => void) => this.http.subscribeSse("/events", onEvent, onError);

  // ── 2. 工作区与聊天核心 ──
  listWorkspaces = (): Promise<Workspace[]> => this.http.getOptionalJson("/workspaces", []);
  createWorkspace = (name: string, path: string): Promise<Workspace> =>
    this.http.requestJson("POST", "/workspaces", { name, path });
  renameWorkspace = async (id: string, name: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/workspaces/${enc(id)}/name`, { name });
  };
  deleteWorkspace = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/workspaces/${enc(id)}`);
  };

  listSessions = (): Promise<ChatSession[]> => this.http.requestJson("GET", "/sessions");
  getTimeline = (sid: string): Promise<SessionTimeline> =>
    this.http.requestJson("GET", `/sessions/${enc(sid)}/messages`);
  createSession = (workspaceId?: string, modelId = ""): Promise<ChatSession> =>
    this.http.requestJson("POST", "/sessions/new", {
      assistantId: "",
      modelId,
      ...(workspaceId ? { workspace: { workspaceId } } : {}),
    });
  renameSession = async (sid: string, title: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/sessions/${enc(sid)}/title`, { title });
  };
  setSessionAssistant = async (sid: string, assistantId: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/sessions/${enc(sid)}/assistant`, { name: assistantId });
  };
  updateSessionConfig = (sid: string, config: SessionConfig): Promise<SessionConfig> =>
    this.http.requestJson("PUT", `/sessions/${enc(sid)}/config`, config);
  resetSessionConfig = (sid: string): Promise<SessionConfig> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/config/reset`, {});
  compressSession = (sid: string): Promise<CompressResponse> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/compress`, {});
  setPinned = async (sid: string, pinned: boolean): Promise<void> => {
    await this.http.requestJson("PATCH", `/sessions/${enc(sid)}/pinned`, { pinned });
  };
  deleteSession = async (sid: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/sessions/${enc(sid)}`);
  };
  watchSession = (sid: string): Promise<SessionSnapshot> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/watch`, {});
  unwatchSession = async (sid: string): Promise<void> => {
    await this.http.requestJson("POST", `/sessions/${enc(sid)}/unwatch`, {});
  };
  getSelection = (): Promise<SelectionState> =>
    this.http.getOptionalJson("/selection", {
      modelId: "",
      assistantId: "",
      sessionId: "",
      restoreLastSession: true,
    });
  updateSelection = async (patch: {
    modelId?: string;
    assistantId?: string;
    sessionId?: string;
  }): Promise<void> => {
    await this.http.requestJson("PUT", "/selection", patch);
  };
  chooseModel = async (
    sessionId: string | null,
    assistantId: string,
    modelId: string,
  ): Promise<void> => {
    await this.http.requestJson("POST", "/models/choose", { sessionId, assistantId, modelId });
  };
  getSessionPermission = (sid: string): Promise<SessionPermissionState> =>
    this.http.getOptionalJson(`/sessions/${enc(sid)}/permission`, { mode: "GUARDED" });
  requestSessionPermission = (
    sid: string,
    mode: SessionPermission,
  ): Promise<SessionPermissionState> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/permission`, { mode });
  confirmSessionPermission = (
    sid: string,
    challengeId: string,
  ): Promise<SessionPermissionState> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/permission/confirm`, { challengeId });
  sendMessage = (req: SendChatRequest): Promise<SendChatResponse> =>
    this.http.requestJson("POST", "/sessions/send", {
      sessionId: req.sessionId,
      newChat: {
        assistantId: req.assistantId ?? "",
        modelId: req.modelId,
        ...(req.workspaceId ? { workspace: { workspaceId: req.workspaceId } } : {}),
      },
      parts: [{ type: "text", content: req.text }],
      requestId: req.requestId,
    });
  stopSession = async (sid: string): Promise<void> => {
    await this.http.requestJson("POST", `/sessions/${enc(sid)}/stop`, {});
  };
  regenerateMessage = async (sid: string, messageId: string, replyId: string): Promise<void> => {
    await this.http.requestJson("POST", `/sessions/${enc(sid)}/regenerate`, {
      messageId,
      replyId,
    });
  };
  deleteMessage = async (sid: string, messageId: string): Promise<void> => {
    await this.http.requestJson("POST", `/sessions/${enc(sid)}/delete-message`, { messageId });
  };
  selectVersion = async (sid: string, versionId: string): Promise<void> => {
    await this.http.requestJson("POST", `/sessions/${enc(sid)}/select-version`, { versionId });
  };

  // ── 3. 用户资料与全局配置 ──
  getUserProfile = (): Promise<UserProfile> =>
    this.http.getOptionalJson("/user-profile", {
      name: "Mio 用户",
      persona: "",
      avatarVersion: "",
      hasAvatar: false,
    });
  updateUserProfile = (patch: {
    name?: string;
    persona?: string;
    clearAvatar?: boolean;
  }): Promise<UserProfile> => this.http.requestJson("PUT", "/user-profile", patch);
  getGlobalConfig = (): Promise<SessionConfig> => this.http.getOptionalJson("/config", {});
  updateGlobalConfig = (next: SessionConfig): Promise<SessionConfig> =>
    this.http.requestJson("PUT", "/config", next);

  // ── 4. 提供商与模型 ──
  listProviders = (): Promise<Provider[]> => this.http.requestJson("GET", "/providers");
  upsertProvider = (p: Provider): Promise<Provider> =>
    this.http.requestJson("PUT", `/providers/${enc(p.id)}`, p);
  deleteProvider = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/providers/${enc(id)}`);
  };
  fetchRemoteModels = (provider: Provider, forceRefresh = true): Promise<ModelInfo[]> =>
    this.http.requestJson("POST", "/providers/remote-models", { provider, forceRefresh });
  testProviderConnection = (provider: Provider, modelId: string): Promise<ProviderTestResponse> =>
    this.http.requestJson("POST", "/providers/test-connection", {
      provider,
      modelId,
      prompt: "ping",
      maxTokens: 16,
    });
  listModels = (providerId?: string): Promise<ModelInfo[]> =>
    this.http.requestJson("GET", providerId ? `/models?providerId=${enc(providerId)}` : "/models");
  upsertModel = (m: ModelInfo): Promise<ModelInfo> =>
    this.http.requestJson("PUT", `/models/${enc(m.id)}`, m);
  deleteModel = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/models/${enc(id)}`);
  };
  listVoiceProfiles = (): Promise<VoiceProfile[]> =>
    this.http.getOptionalJson("/voice/profiles", []);
  saveVoiceProfiles = async (profiles: VoiceProfile[]): Promise<void> => {
    await this.http.requestJson("PUT", "/voice/profiles", profiles);
  };
  listImageProfiles = (): Promise<AdvancedImageProfile[]> =>
    this.http.getOptionalJson("/creation/image-profiles", []);
  getImageProfileAccess = (id: string): Promise<AdvancedImageAccess | null> =>
    this.http.getOptionalJson(`/creation/image-profiles/${enc(id)}/access`, null);
  saveImageProfile = async (profile: AdvancedImageProfile, apiKey: string): Promise<void> => {
    await this.http.requestJson("PUT", "/creation/image-profiles", { profile, apiKey });
  };
  deleteImageProfile = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/creation/image-profiles/${enc(id)}`);
  };
  listVideoProfiles = (): Promise<VideoProfile[]> =>
    this.http.getOptionalJson("/creation/video-profiles", []);
  getVideoProfileAccess = (id: string): Promise<VideoAccess | null> =>
    this.http.getOptionalJson(`/creation/video-profiles/${enc(id)}/access`, null);
  saveVideoProfile = async (profile: VideoProfile, apiKey: string): Promise<void> => {
    await this.http.requestJson("PUT", "/creation/video-profiles", { profile, apiKey });
  };
  deleteVideoProfile = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/creation/video-profiles/${enc(id)}`);
  };

  // ── 5. 角色卡（助手） ──
  listAssistants = (): Promise<Assistant[]> => this.http.requestJson("GET", "/assistants");
  upsertAssistant = (a: Assistant): Promise<Assistant> =>
    this.http.requestJson("PUT", `/assistants/${enc(a.id)}`, a);
  copyAssistant = (id: string): Promise<Assistant> =>
    this.http.requestJson("POST", `/assistants/${enc(id)}/copy`, {});
  deleteAssistant = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/assistants/${enc(id)}`);
  };

  // ── 6. 提示注入（预设与显示正则） ──
  listPresets = (): Promise<TavernPreset[]> => this.http.getOptionalJson("/presets", []);
  upsertPreset = (p: TavernPreset): Promise<TavernPreset> =>
    this.http.requestJson("PUT", `/presets/${enc(p.id)}`, p);
  deletePreset = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/presets/${enc(id)}`);
  };
  listRegexScripts = (): Promise<RegexScript[]> => this.http.getOptionalJson("/regex", []);
  upsertRegexScript = (s: RegexScript): Promise<RegexScript> =>
    this.http.requestJson("PUT", `/regex/${enc(s.id)}`, s);
  deleteRegexScript = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/regex/${enc(id)}`);
  };
  listRegexGroups = (): Promise<RegexGroupWithCount[]> =>
    this.http.getOptionalJson("/regex-groups", []);
  createRegexGroup = async (name: string): Promise<string> => {
    const res = await this.http.requestJson<{ value?: string }>("POST", "/regex-groups", { name });
    return res.value ?? "";
  };
  deleteRegexGroup = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/regex-groups/${enc(id)}`);
  };

  // ── 7. 工具、MCP、联网搜索与插件 ──
  listMcpServers = (): Promise<McpServer[]> => this.http.getOptionalJson("/mcp-servers", []);
  upsertMcpServer = (s: McpServer): Promise<McpServer> =>
    this.http.requestJson("PUT", `/mcp-servers/${enc(s.id)}`, s);
  deleteMcpServer = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/mcp-servers/${enc(id)}`);
  };
  listToolCatalog = (): Promise<ToolCatalogItem[]> =>
    this.http.getOptionalJson("/tools/catalog", []);
  getToolSettings = (): Promise<ToolSettings> =>
    this.http.getOptionalJson("/tools/settings", {
      vercelGatewayApiKey: "",
      hanimeCookie: "",
      mcpLongTaskServerIds: [],
      mcpOAuthTokens: {},
    });
  setVercelGatewayKey = async (value: string): Promise<void> => {
    await this.http.requestJson("PUT", "/tools/settings/vercel-key", { value });
  };
  getToolDescriptions = (): Promise<Record<string, string>> =>
    this.http.getOptionalJson("/tools/descriptions", {});
  setToolDescription = async (toolName: string, description: string): Promise<void> => {
    await this.http.requestJson("PUT", "/tools/descriptions", { toolName, description });
  };
  getWebSearchSettings = (): Promise<WebSearchSettings> =>
    this.http.getOptionalJson("/web-search/settings", { services: [] });
  toggleWebSearchService = async (serviceId: string, enabled: boolean): Promise<void> => {
    await this.http.requestJson("PATCH", `/web-search/services/${enc(serviceId)}/enabled`, {
      enabled,
    });
  };
  listPlugins = async (): Promise<InstalledPlugin[]> => {
    const raw = await this.http.getOptionalJson<
      RawInstalledPluginDto[] | { plugins?: RawInstalledPluginDto[] }
    >("/plugins", []);
    const list = Array.isArray(raw) ? raw : Array.isArray(raw?.plugins) ? raw.plugins : [];
    return list.map(normalizeInstalledPlugin);
  };
  stagePluginZip = async (zipFile: Blob | ArrayBuffer): Promise<StagedPlugin> => {
    const raw = await this.http.postBinaryJson<RawStagedPluginDto>("/plugins/stage-zip", zipFile);
    return normalizeStagedPlugin(raw);
  };
  installPlugin = async (req: PluginInstallRequest): Promise<PluginManifest> => {
    const res = await this.http.requestJson<{ value?: string }>("POST", "/plugins/install", {
      stagingPath: req.stagingPath,
      confirmHighRisk: req.confirmHighRisk,
      removeSource: req.removeSource ?? true,
    });
    return parsePluginManifestJson(res?.value);
  };
  togglePlugin = async (pluginId: string, enabled: boolean): Promise<void> => {
    await this.http.requestJson("PATCH", `/plugins/${enc(pluginId)}/enabled`, { enabled });
  };
  uninstallPlugin = async (pluginId: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/plugins/${enc(pluginId)}`);
  };
  getPluginConfig = (pluginId: string): Promise<Record<string, string>> =>
    this.http.getOptionalJson(`/plugins/${enc(pluginId)}/config`, {});
  setPluginConfig = async (pluginId: string, key: string, value: string): Promise<void> => {
    await this.http.requestJson("PUT", `/plugins/${enc(pluginId)}/config/${enc(key)}`, { value });
  };

  // ── 8. 知识库 ──
  listKnowledgeBases = (): Promise<KnowledgeBase[]> =>
    this.http.getOptionalJson("/knowledge/bases", []);
  upsertKnowledgeBase = (kb: KnowledgeBase): Promise<KnowledgeBase> =>
    this.http.requestJson("PUT", `/knowledge/bases/${enc(kb.id)}`, kb);
  deleteKnowledgeBase = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/knowledge/bases/${enc(id)}`);
  };
  listKnowledgeDocuments = (baseId: string): Promise<KnowledgeDocument[]> =>
    this.http.getOptionalJson(`/knowledge/bases/${enc(baseId)}/documents`, []);
  uploadKnowledgeDocument = async (
    baseId: string,
    fileName: string,
    mime: string,
    base64: string,
  ): Promise<void> => {
    await this.http.requestJson("POST", `/knowledge/bases/${enc(baseId)}/documents`, {
      fileName,
      mime,
      base64,
    });
  };
  searchKnowledgeBase = async (baseId: string, query: string): Promise<KnowledgeSearchHit[]> => {
    const res = await this.http.requestJson<KnowledgeSearchResult | KnowledgeSearchHit[]>(
      "POST",
      `/knowledge/bases/${enc(baseId)}/search`,
      { query },
    );
    return Array.isArray(res) ? res : Array.isArray(res?.hits) ? res.hits : [];
  };
  rebuildKnowledgeBase = async (baseId: string): Promise<void> => {
    await this.http.requestJson("POST", `/knowledge/bases/${enc(baseId)}/rebuild`, {});
  };
  deleteKnowledgeDocument = async (docId: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/knowledge/documents/${enc(docId)}`);
  };

  // ── 9. 技能 ──
  listSkills = (): Promise<{ summaries: SkillSummary[]; errorMessage?: string | null }> =>
    this.http.getOptionalJson("/skills", { summaries: [], errorMessage: null });
  listBundledSkills = (): Promise<BundledSkill[]> =>
    this.http.getOptionalJson("/skills/bundled", []);
  readBundledSkill = async (id: string): Promise<string> => {
    const res = await this.http.requestJson<{ value?: string }>("GET", `/skills/bundled/${enc(id)}`);
    return res.value ?? "";
  };
  createSkill = async (name: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean; value?: boolean }>("POST", "/skills", {
      name,
    });
    return Boolean(res.ok ?? res.value);
  };
  deleteSkill = async (name: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean; value?: boolean }>(
      "DELETE",
      `/skills/${enc(name)}`,
    );
    return Boolean(res.ok ?? res.value);
  };
  readSkillText = async (name: string, relPath: string): Promise<string> => {
    const res = await this.http.requestJson<{ value?: string }>(
      "GET",
      `/skills/${enc(name)}/text?path=${enc(relPath)}`,
    );
    return res.value ?? "";
  };
  writeSkillText = async (name: string, relPath: string, content: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean; value?: boolean }>(
      "PUT",
      `/skills/${enc(name)}/text`,
      { relPath, content },
    );
    return Boolean(res.ok ?? res.value);
  };

  // ── 10. 记忆 ──
  listMemoryFiles = (scope: MemoryScope): Promise<MemoryFile[]> =>
    this.http.getOptionalJson(
      `/memory/files?scopeType=${enc(scope.type)}&scopeId=${enc(scope.id)}`,
      [],
    );
  writeMemoryFile = async (
    scope: MemoryScope,
    category: MemoryCategory,
    name: string,
    content: string,
  ): Promise<void> => {
    await this.http.requestJson("POST", "/memory/write", { scope, category, name, content });
  };
  setMemoryPinned = async (
    scope: MemoryScope,
    category: MemoryCategory,
    name: string,
    pinned: boolean,
  ): Promise<void> => {
    await this.http.requestJson("POST", "/memory/pin", { scope, category, name, pinned });
  };
  deleteMemoryFile = async (
    scope: MemoryScope,
    category: MemoryCategory,
    name: string,
  ): Promise<void> => {
    await this.http.requestJson("POST", "/memory/delete", { scope, category, name });
  };

  // ── 11. 工作环境（WorkEnv）与宿主机目录浏览 ──
  listWorkEnvs = (): Promise<WorkEnv[]> => this.http.getOptionalJson("/workenvs", []);
  getWorkEnvCapabilities = (): Promise<WorkEnvCapability | null> =>
    this.http.getOptionalJson<WorkEnvCapability | null>("/workenvs/capabilities", null);
  browseHostRoots = (workenvId = ""): Promise<HostDirectoryRoots> =>
    this.http.getOptionalJson<HostDirectoryRoots>(
      `/workenvs/fs/roots?workenvId=${enc(workenvId)}`,
      { osName: "", defaultPath: "", roots: [], hostAccessGranted: true },
    );
  listHostDirectories = (
    path: string,
    workenvId = "",
    includeFiles = false,
  ): Promise<HostDirectoryListing> =>
    this.http.getOptionalJson<HostDirectoryListing>(
      `/workenvs/fs/dirs?workenvId=${enc(workenvId)}&path=${enc(path)}&includeFiles=${includeFiles ? "true" : "false"}`,
      { currentPath: path, entries: [], canCreate: false, error: "读取目录失败" },
    );
  createHostDirectory = async (
    parentPath: string,
    name: string,
    workenvId = "",
  ): Promise<string | null> => {
    const res = await this.http.requestJson<{ value?: string | null }>("POST", "/workenvs/fs/mkdir", {
      workenvId,
      parentPath,
      name,
    });
    return res.value ?? null;
  };
  createWorkEnv = (name: string): Promise<WorkEnv> =>
    this.http.requestJson("POST", "/workenvs", { name });
  createHostWorkEnv = (
    name: string,
    hostPath: string,
    directAccess: boolean,
  ): Promise<WorkEnv> =>
    this.http.requestJson("POST", "/workenvs/host", { name, hostPath, directAccess });
  renameWorkEnv = async (id: string, name: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/workenvs/${enc(id)}/name`, { name });
  };
  deleteWorkEnv = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/workenvs/${enc(id)}`);
  };

  // ── 12. 自动化 ──
  listAutomations = (): Promise<AutomationTask[]> => this.http.getOptionalJson("/automations", []);
  upsertAutomation = (task: AutomationTask): Promise<AutomationTask> =>
    this.http.requestJson("PUT", `/automations/${enc(task.id)}`, task);
  deleteAutomation = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/automations/${enc(id)}`);
  };
  runAutomation = async (id: string, sessionId = ""): Promise<string> => {
    const res = await this.http.requestJson<{ value?: string }>(
      "POST",
      `/automations/${enc(id)}/run`,
      { sessionId },
    );
    return res.value ?? "";
  };

  // ── 13. 用量、数据备份、存储清理与媒体中转 ──
  getUsageStats = (): Promise<UsageStats | null> =>
    this.http.getOptionalJson<UsageStats | null>("/stats/usage", null);
  getStorageStats = (): Promise<StorageStats | null> =>
    this.http.getOptionalJson<StorageStats | null>("/stats/storage", null);
  estimateBackup = (): Promise<DataBackupEstimate | null> =>
    this.http.getOptionalJson<DataBackupEstimate | null>("/backup/estimate", null);
  exportBackupZip = (): Promise<Blob> => this.http.postDownloadBlob("/backup/export");
  importBackupZip = (file: Blob): Promise<DataBackupResult> =>
    this.http.postBinaryJson<DataBackupResult>("/backup/import", file);
  scanStorageOrphans = (): Promise<OrphanScanReport | null> =>
    this.http.getOptionalJson<OrphanScanReport | null>("/storage/cleaner/scan", null);
  cleanStorageOrphans = (categories: string[] = []): Promise<OrphanCleanResult> =>
    this.http.requestJson("POST", "/storage/cleaner/clean", { categories });
  listMediaImages = (): Promise<MediaImageEntry[]> =>
    this.http.getOptionalJson("/media/images", []);
  getMediaImageStorage = (): Promise<GalleryImageStorage | null> =>
    this.http.getOptionalJson<GalleryImageStorage | null>("/media/images/storage", null);
  fetchMediaBlob = (reference: string): Promise<Blob> =>
    this.http.getBlob(`/media/content?ref=${enc(reference)}`);
  uploadMediaImage = (base64: string, name = "creation.png"): Promise<MediaUploadResult> =>
    this.http.requestJson("POST", "/media/upload", { base64, name });
  deleteMediaImages = async (ids: string[]): Promise<number> => {
    const res = await this.http.requestJson<{ value?: number }>("POST", "/media/images/delete", {
      ids,
    });
    return res.value ?? 0;
  };

  // ── 13.5 创作库（生图 / ComfyUI / 视频） ──
  generateSimpleImage = (req: SimpleImageGenRequest): Promise<Blob> =>
    this.http.postJsonBlob("/creation/image/simple", req);
  generateAdvancedImage = (req: AdvancedImageGenRequest): Promise<Blob> =>
    this.http.postJsonBlob("/creation/image/advanced", req);
  listComfyImageJobs = (): Promise<ComfyImageJob[]> =>
    this.http.getOptionalJson("/creation/comfy/jobs", []);
  submitComfyImageJob = (req: ComfyImageJobSubmitRequest): Promise<ComfyImageJob> =>
    this.http.requestJson("POST", "/creation/comfy/jobs/submit", req);
  resumeComfyImageJob = async (id: string, owner = "library"): Promise<void> => {
    await this.http.requestJson("POST", `/creation/comfy/jobs/${enc(id)}/resume?owner=${enc(owner)}`, {});
  };
  listVideoTasks = (): Promise<VideoTask[]> =>
    this.http.getOptionalJson("/creation/videos", []);
  getVideoWorkflow = (profileId: string): Promise<ComfyWorkflow | null> =>
    this.http.getOptionalJson<ComfyWorkflow | null>(`/creation/videos/profiles/${enc(profileId)}/workflow`, null);
  submitVideoTask = (req: VideoSubmitRequest): Promise<VideoTask> =>
    this.http.requestJson("POST", "/creation/videos/submit", req);
  stopVideoTask = async (id: string): Promise<void> => {
    await this.http.requestJson("POST", `/creation/videos/${enc(id)}/stop`, {});
  };
  resumeVideoTask = async (id: string): Promise<void> => {
    await this.http.requestJson("POST", `/creation/videos/${enc(id)}/resume`, {});
  };
  deleteVideoTask = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/creation/videos/${enc(id)}`);
  };
  fetchVideoBlob = (id: string): Promise<Blob> =>
    this.http.getBlob(`/creation/videos/${enc(id)}/file`);

  // ── 14. 调试、活体流探针与后台中心 ──
  listNetworkLogs = (): Promise<NetworkLogEntry[]> =>
    this.http.getOptionalJson("/network-logs", []);
  clearNetworkLogs = async (): Promise<void> => {
    await this.http.requestJson("DELETE", "/network-logs");
  };
  readSessionLogs = (sessionId: string): Promise<SessionLogRecord[]> =>
    this.http.getOptionalJson(`/session-logs/${enc(sessionId)}?limit=1000`, []);
  getPromptSnapshot = async (hash: string): Promise<string | null> => {
    const res = await this.http.getOptionalJson<{ value?: string } | null>(
      `/session-logs/snapshots/${enc(hash)}`,
      null,
    );
    return res?.value ?? null;
  };
  getFlowSnapshot = (sessionId?: string | null): Promise<FlowSnapshot | null> => {
    const q = sessionId ? `?sessionId=${enc(sessionId)}` : "";
    return this.http.getOptionalJson<FlowSnapshot | null>(`/flow/snapshot${q}`, null);
  };
  subscribeFlowStream = (sessionId: string | null, handlers: FlowStreamHandlers): (() => void) => {
    const q = sessionId ? `?sessionId=${enc(sessionId)}` : "";
    return this.http.subscribeNamedSse(
      `/flow/stream${q}`,
      (eventName, data) => dispatchFlowSseFrame(eventName, data, handlers),
      (err) => handlers.onError?.(err),
    );
  };
  listSubagentSessions = (parentSessionId: string): Promise<ChatSession[]> =>
    this.http.getOptionalJson(`/sessions?parentSessionId=${enc(parentSessionId)}`, []);
  listBackgroundJobs = (): Promise<BackgroundJobSnapshot[]> =>
    this.http.getOptionalJson("/background-jobs", []);
  cancelBackgroundJob = async (jobId: string): Promise<void> => {
    await this.http.requestJson("POST", `/background-jobs/${enc(jobId)}/cancel`, {});
  };
}
