import type {
  McpServer,
  MemoryCategory,
  MemoryScope,
  NodeBackground,
  NodeBackgroundPatch,
  NodeBackgroundSlot,
  ToolCatalogItem,
  UserProfile,
  VoiceProfile,
  WebSearchConnection,
  WebSearchServiceConfig,
} from "./configTypes";
import { HttpTransport } from "./httpTransport";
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

const enc = encodeURIComponent;

/**
 * 桌面端 HTTP 总插座的 P1 运行时扩展分片：
 * MCP 运行时探测/OAuth/资源、联网搜索 CRUD 与测活、受控文件/WorkEnv 文件树、头像资产与运维增强。
 */
export class HttpMioP1OpsClient {
  protected readonly http: HttpTransport;

  constructor(baseUrl: string, token: string) {
    this.http = new HttpTransport(baseUrl, token);
  }

  // ── MCP 运行时、OAuth 2.1 与设置 ──
  getMcpRuntimeSnapshot = (): Promise<McpRuntimeSnapshot> =>
    this.http.requestJson("GET", "/mcp-runtime/snapshot");
  checkMcpServer = (server: McpServer): Promise<McpRuntimeSnapshot> =>
    this.http.requestJson("POST", "/mcp-runtime/check", { server });
  listMcpServerTools = (server: McpServer): Promise<ToolCatalogItem[]> =>
    this.http.requestJson("POST", "/mcp-runtime/list-tools", { server });
  refreshMcpCatalog = (ids: string[] = []): Promise<ToolCatalogItem[]> =>
    this.http.requestJson("POST", "/tools/catalog/refresh-mcp", { ids });
  invalidateMcpServer = async (serverId: string): Promise<void> => {
    await this.http.requestJson("POST", `/mcp-runtime/invalidate/${enc(serverId)}`, {});
  };
  readMcpResource = (server: McpServer, uri: string): Promise<McpAppResource> =>
    this.http.requestJson("POST", "/mcp-runtime/read-resource", { server, uri });
  callMcpAppTool = async (
    server: McpServer,
    name: string,
    args: Record<string, unknown> = {},
  ): Promise<unknown> => {
    const res = await this.http.requestJson<{ result: unknown }>(
      "POST",
      "/mcp-runtime/call-app-tool",
      { server, name, arguments: args },
    );
    return res.result;
  };
  getMcpOAuthState = (): Promise<McpOAuthState> =>
    this.http.getOptionalJson("/mcp-runtime/oauth/state", { authorizedServerIds: [] });
  startMcpOAuth = async (server: McpServer, wwwAuthenticate?: string | null): Promise<string> => {
    const res = await this.http.requestJson<{ authorizeUrl: string }>(
      "POST",
      "/mcp-runtime/oauth/start",
      { server, ...(wwwAuthenticate ? { wwwAuthenticate } : {}) },
    );
    return res.authorizeUrl;
  };
  submitMcpOAuthCallback = (uri: string): Promise<McpOAuthCallbackResponse> =>
    this.http.requestJson("POST", "/mcp-runtime/oauth/callback", { uri });
  clearMcpOAuth = async (serverId: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/mcp-runtime/oauth/${enc(serverId)}`);
  };
  setMcpLongTask = async (serverId: string, enabled: boolean): Promise<void> => {
    await this.http.requestJson("PUT", "/tools/settings/mcp-long-task", { serverId, enabled });
  };
  setMcpOAuthToken = async (serverId: string, tokenJson: string | null): Promise<void> => {
    await this.http.requestJson("PUT", "/tools/settings/mcp-oauth", { serverId, tokenJson });
  };

  // ── 联网搜索全量 CRUD / 在线测活 & Vercel Gateway 测试 ──
  saveWebSearchService = async (service: WebSearchServiceConfig, creating = false): Promise<void> => {
    await this.http.requestJson("PUT", "/web-search/services", { service, creating });
  };
  deleteWebSearchService = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/web-search/services/${enc(id)}`);
  };
  queryWebSearch = (
    connection: WebSearchConnection,
    query: string,
    limit = 5,
  ): Promise<WebSearchQueryResult> =>
    this.http.requestJson("POST", "/web-search/query", { connection, query, limit });
  testVercelSearch = (query: string): Promise<VercelGatewayResponse> =>
    this.http.requestJson("POST", "/tools/vercel/search", { query });
  testVercelFetch = (url: string): Promise<VercelGatewayResponse> =>
    this.http.requestJson("POST", "/tools/vercel/fetch", { url });

  // ── 节点受控文件访问（交付卡预览）与 WorkEnv 文件树 ──
  statNodeFile = (path: string): Promise<NodeFileStat> =>
    this.http.requestJson("GET", `/files/stat?path=${enc(path)}`);
  readNodeFileText = (path: string, maxBytes?: number): Promise<NodeFileText> => {
    const q = maxBytes ? `&maxBytes=${maxBytes}` : "";
    return this.http.requestJson("GET", `/files/text?path=${enc(path)}${q}`);
  };
  fetchNodeFileRaw = (path: string): Promise<Blob> =>
    this.http.getBlob(`/files/raw?path=${enc(path)}`);

  getWorkEnvStats = (id: string): Promise<WorkEnvStats> =>
    this.http.getOptionalJson(`/workenvs/${enc(id)}/stats`, { fileCount: 0, totalBytes: 0 });
  listWorkEnvFiles = (id: string, path = ""): Promise<WorkEnvFileEntry[]> =>
    this.http.requestJson("GET", `/workenvs/${enc(id)}/files?path=${enc(path)}`);
  readWorkEnvFileText = (id: string, path: string, maxBytes?: number): Promise<WorkEnvFileText> => {
    const q = maxBytes ? `&maxBytes=${maxBytes}` : "";
    return this.http.requestJson("GET", `/workenvs/${enc(id)}/files/text?path=${enc(path)}${q}`);
  };
  writeWorkEnvFileText = async (id: string, relPath: string, content: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "PUT",
      `/workenvs/${enc(id)}/files/text`,
      { relPath, content },
    );
    return Boolean(res?.ok);
  };
  fetchWorkEnvFileRaw = (id: string, path: string): Promise<Blob> =>
    this.http.getBlob(`/workenvs/${enc(id)}/files/raw?path=${enc(path)}`);
  createWorkEnvEntry = async (
    id: string,
    relDir: string,
    name: string,
    isDirectory: boolean,
  ): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "POST",
      `/workenvs/${enc(id)}/files/entry`,
      { relDir, name, isDirectory },
    );
    return Boolean(res?.ok);
  };
  importWorkEnvFile = async (
    id: string,
    relDir: string,
    name: string,
    base64: string,
  ): Promise<string | null> => {
    const res = await this.http.requestJson<{ value?: string | null }>(
      "POST",
      `/workenvs/${enc(id)}/files/import`,
      { relDir, name, base64 },
    );
    return res?.value ?? null;
  };
  deleteWorkEnvFile = async (id: string, path: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "DELETE",
      `/workenvs/${enc(id)}/files?path=${enc(path)}`,
    );
    return Boolean(res?.ok);
  };
  exportWorkEnvZip = (id: string): Promise<Blob> =>
    this.http.getBlob(`/workenvs/${enc(id)}/export-zip`);

  // ── 头像二进制资产、自动化高级操作、知识库/记忆/提供商/正则组/备份预检 ──
  fetchUserAvatarBlob = (version?: string): Promise<Blob> => {
    const cleanVer = version?.trim();
    return this.http.getBlob(
      cleanVer ? `/user-profile/avatar?v=${enc(cleanVer)}` : "/user-profile/avatar",
    );
  };
  uploadUserAvatar = (file: Blob): Promise<UserProfile> =>
    this.http.postBinaryJson("/user-profile/avatar", file);
  getNodeBackground = (): Promise<NodeBackground> =>
    this.http.getOptionalJson<NodeBackground>("/node-background", {
      mode: "solid",
      solidColor: "",
      gradientId: "aurora",
      imageOpacity: 0.32,
      showOnLockScreen: false,
      hasLandscape: false,
      landscapeVersion: "",
      hasPortrait: false,
      portraitVersion: "",
      updatedAt: 0,
    });
  updateNodeBackground = (patch: NodeBackgroundPatch): Promise<NodeBackground> =>
    this.http.requestJson("PUT", "/node-background", patch);
  fetchNodeBackgroundBlob = (
    slot: NodeBackgroundSlot,
    fallback = true,
    version?: string,
  ): Promise<Blob> => {
    const cleanVer = version?.trim();
    const qs = `fallback=${fallback ? "true" : "false"}${cleanVer ? `&v=${enc(cleanVer)}` : ""}`;
    return this.http.getBlob(`/node-background/image/${enc(slot)}?${qs}`);
  };
  uploadNodeBackgroundImage = (slot: NodeBackgroundSlot, file: Blob): Promise<NodeBackground> =>
    this.http.postBinaryJson(`/node-background/image/${enc(slot)}`, file);
  deleteNodeBackgroundImage = (slot: NodeBackgroundSlot): Promise<NodeBackground> =>
    this.http.requestJson("DELETE", `/node-background/image/${enc(slot)}`);
  uploadAssistantAvatar = async (
    assistantId: string,
    ext: string,
    file: Blob,
  ): Promise<string> => {
    const res = await this.http.postBinaryJson<{ name: string }>(
      `/assistants/${enc(assistantId)}/asset/avatar?ext=${enc(ext || "jpg")}`,
      file,
    );
    return res.name;
  };
  fetchAssistantAvatarBlob = (assistantId: string): Promise<Blob> =>
    this.http.getBlob(`/assistants/${enc(assistantId)}/asset/avatar`);
  updateWorkspaceAvatar = async (workspaceId: string, avatar: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/workspaces/${enc(workspaceId)}/avatar`, {
      value: avatar,
    });
  };

  copyAutomation = async (id: string, name: string): Promise<void> => {
    await this.http.requestJson("POST", `/automations/${enc(id)}/copy`, { name });
  };
  setAutomationScope = async (
    id: string,
    anchorType: "GLOBAL" | "SESSION",
    anchorId: string,
  ): Promise<string> => {
    const res = await this.http.requestJson<{ value?: string }>(
      "PATCH",
      `/automations/${enc(id)}/scope`,
      { anchorType, anchorId },
    );
    return res?.value ?? "";
  };
  getAutomationExecutionError = async (sessionId: string): Promise<string | null> => {
    const res = await this.http.getOptionalJson<{ value?: string | null }>(
      `/automations/execution-error/${enc(sessionId)}`,
      { value: null },
    );
    return res?.value ?? null;
  };

  getKnowledgeStaleCount = async (baseId: string): Promise<number> => {
    const res = await this.http.getOptionalJson<{ value?: number }>(
      `/knowledge/bases/${enc(baseId)}/stale-count`,
      { value: 0 },
    );
    return res?.value ?? 0;
  };
  renameKnowledgeDocument = async (docId: string, name: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/knowledge/documents/${enc(docId)}/name`, { name });
  };
  retryKnowledgeDocument = async (docId: string): Promise<void> => {
    await this.http.requestJson("POST", `/knowledge/documents/${enc(docId)}/retry`, {});
  };

  listNonGlobalMemoryScopes = (): Promise<MemoryScope[]> =>
    this.http.getOptionalJson("/memory/non-global-scopes", []);
  deleteMemoryScope = async (scope: MemoryScope): Promise<void> => {
    await this.http.requestJson("POST", "/memory/delete-scope", scope);
  };
  reorderMemoryFiles = async (
    scope: MemoryScope,
    category: MemoryCategory,
    orderedNames: string[],
  ): Promise<void> => {
    await this.http.requestJson("POST", "/memory/reorder", { scope, category, orderedNames });
  };

  reorderProviders = async (ids: string[]): Promise<void> => {
    await this.http.requestJson("POST", "/providers/reorder", { ids });
  };
  renameRegexGroup = async (id: string, name: string): Promise<void> => {
    await this.http.requestJson("PATCH", `/regex-groups/${enc(id)}/name`, { name });
  };
  inspectBackupZip = (file: Blob): Promise<DataBackupInspection> =>
    this.http.postBinaryJson("/backup/inspect", file);
  cancelBackup = async (): Promise<void> => {
    await this.http.requestJson("POST", "/backup/cancel", {});
  };

  // ── P2：语音 ASR/TTS/Gemini、插件运行态/UI、技能目录树、会话批量、媒体详情、抓包请求体与容器扩展 ──
  transcribeAsr = async (req: AsrTranscribeRequest): Promise<string> => {
    const res = await this.http.requestJson<{ value?: string }>("POST", "/voice/asr/transcribe", req);
    return res?.value ?? "";
  };
  synthesizeTts = (req: TtsSynthesizeRequest): Promise<Blob> =>
    this.http.postJsonBlob("/voice/tts/synthesize", req);
  streamTtsPcm = (
    req: TtsSynthesizeRequest,
    signal?: AbortSignal,
  ): Promise<ReadableStream<Uint8Array> | null> =>
    this.http.postJsonStream("/voice/tts/stream-pcm", req, signal);
  listGeminiVoices = (profile: VoiceProfile): Promise<GeminiVoice[]> =>
    this.http.requestJson("POST", "/voice/gemini/list", { profile });
  replicateGeminiVoice = (
    profile: VoiceProfile,
    name: string,
    sampleBase64: string,
    consentBase64: string,
  ): Promise<GeminiVoice> =>
    this.http.requestJson("POST", "/voice/gemini/replicate", {
      profile,
      name,
      sampleBase64,
      consentBase64,
    });

  listPluginRuntimeStatuses = async (): Promise<PluginRuntimeStatus[]> => {
    const raw = await this.http.getOptionalJson<
      PluginRuntimeStatus[] | Record<string, Partial<PluginRuntimeStatus>>
    >("/plugins/runtime-status", []);
    if (Array.isArray(raw)) return raw;
    if (raw && typeof raw === "object") {
      return Object.entries(raw).map(([pluginId, st]) => ({
        pluginId: st?.pluginId || pluginId,
        state: st?.state ?? "IDLE",
        detail: st?.detail ?? "",
        lastActivityAt: typeof st?.lastActivityAt === "number" ? st.lastActivityAt : 0,
      }));
    }
    return [];
  };
  cancelPluginStage = async (stagingPath: string): Promise<void> => {
    await this.http.requestJson("POST", "/plugins/stage/cancel", { stagingPath });
  };
  togglePluginUi = async (pluginId: string, enabled: boolean): Promise<void> => {
    await this.http.requestJson("PATCH", `/plugins/${enc(pluginId)}/ui-enabled`, { enabled });
  };
  fetchPluginUiAsset = (pluginId: string, path: string): Promise<Blob> =>
    this.http.getBlob(`/plugins/${enc(pluginId)}/ui-asset?path=${enc(path)}`);
  invokePluginUiAction = async (
    pluginId: string,
    fnName: string,
    args: Record<string, unknown> = {},
  ): Promise<unknown> => {
    const res = await this.http.requestJson<{ result: unknown }>(
      "POST",
      `/plugins/${enc(pluginId)}/ui-action/${enc(fnName)}`,
      { args },
    );
    return res.result;
  };

  listSkillTree = (name: string, path = ""): Promise<SkillFileEntry[]> =>
    this.http.requestJson("GET", `/skills/${enc(name)}/tree?path=${enc(path)}`);
  createSkillFolder = async (name: string, relPath: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "POST",
      `/skills/${enc(name)}/folder`,
      { relPath },
    );
    return Boolean(res?.ok);
  };
  deleteSkillEntry = async (name: string, path: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "DELETE",
      `/skills/${enc(name)}/entry?path=${enc(path)}`,
    );
    return Boolean(res?.ok);
  };

  batchPinSessions = async (ids: string[], pinned: boolean): Promise<void> => {
    await this.http.requestJson("POST", "/sessions/batch-pin", { ids, pinned });
  };
  batchDeleteSessions = async (ids: string[]): Promise<void> => {
    await this.http.requestJson("POST", "/sessions/batch-delete", { ids });
  };

  getMediaImageInfo = (reference: string): Promise<MediaImageInfo> =>
    this.http.requestJson("GET", `/media/images/info?ref=${enc(reference)}`);
  fetchNetworkRequestBody = async (logId: string): Promise<string> => {
    const blob = await this.http.getBlob(`/network-logs/${enc(logId)}/request-body`);
    return await blob.text();
  };
  sweepAttachmentOrphans = (keepYoungerThanMs = 5 * 60 * 1000): Promise<SweepOrphansResponse> =>
    this.http.requestJson("POST", "/attachments/sweep", { keepYoungerThanMs });

  fetchComfyDefinitions = (base: string, key = ""): Promise<Record<string, unknown>> =>
    this.http.requestJson("POST", "/creation/comfy/definitions", { base, key });
  verifyComfyProfile = (
    base: string,
    key: string,
    graph: Record<string, unknown>,
    args: Record<string, unknown> = {},
    video = false,
  ): Promise<unknown> =>
    this.http.requestJson("POST", "/creation/comfy/verify", { base, key, graph, args, video });

  getWorkEnvExtension = (id: string): Promise<WorkEnvExtension> =>
    this.http.getOptionalJson(`/workenvs/${enc(id)}/extension`, {
      global: false,
      nativeShell: false,
    });
  putWorkEnvExtension = async (id: string, ext: WorkEnvExtension): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "PUT",
      `/workenvs/${enc(id)}/extension`,
      ext,
    );
    return Boolean(res?.ok);
  };

  // ── Wave 1 / Wave 2：工作区钩子零信任门、MCP 扩展（Prompts/Resources/SEP-2640 Skills）、统一技能目录与代码快照 ──
  getWorkspaceHooks = (workspaceId: string): Promise<WorkspaceHooksStatus> =>
    this.http.getOptionalJson(`/workspaces/${enc(workspaceId)}/hooks`, {
      workspaceId,
      exists: false,
      trusted: false,
      hooks: [],
    });
  trustWorkspaceHooks = (
    workspaceId: string,
    sha256?: string | null,
  ): Promise<WorkspaceHooksStatus> =>
    this.http.requestJson("POST", `/workspaces/${enc(workspaceId)}/hooks/trust`, {
      ...(sha256 ? { sha256 } : {}),
    });
  revokeWorkspaceHooks = async (workspaceId: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "DELETE",
      `/workspaces/${enc(workspaceId)}/hooks/trust`,
    );
    return Boolean(res?.ok);
  };
  getWorkspaceProjectSkills = (workspaceId: string): Promise<ProjectSkillStatus[]> =>
    this.http.getOptionalJson(`/workspaces/${enc(workspaceId)}/skills`, []);
  readWorkspaceProjectSkillFile = (
    workspaceId: string,
    path: string,
    file: string,
  ): Promise<ProjectSkillFileContent> =>
    this.http.requestJson(
      "GET",
      `/workspaces/${enc(workspaceId)}/skills/file?path=${enc(path)}&file=${enc(file)}`,
    );
  trustWorkspaceProjectSkill = (
    workspaceId: string,
    path: string,
    sha256?: string | null,
  ): Promise<TrustProjectSkillResult> =>
    this.http.requestJson("POST", `/workspaces/${enc(workspaceId)}/skills/trust`, {
      path,
      ...(sha256 ? { sha256 } : {}),
    });
  revokeWorkspaceProjectSkill = async (workspaceId: string, path: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "POST",
      `/workspaces/${enc(workspaceId)}/skills/revoke`,
      { path },
    );
    return Boolean(res?.ok);
  };

  listMcpPrompts = (server: McpServer): Promise<McpPromptItem[]> =>
    this.http.requestJson("POST", "/mcp-runtime/list-prompts", { server });
  getMcpPrompt = (
    server: McpServer,
    name: string,
    args: Record<string, string> = {},
  ): Promise<McpGetPromptResult> =>
    this.http.requestJson("POST", "/mcp-runtime/get-prompt", { server, name, arguments: args });
  listMcpResources = (server: McpServer): Promise<McpResourceEntry[]> =>
    this.http.requestJson("POST", "/mcp-runtime/list-resources", { server });
  listMcpSkills = (server: McpServer, cursor?: string | null): Promise<McpSkillListResult> =>
    this.http.requestJson("POST", "/mcp-runtime/list-skills", {
      server,
      ...(cursor ? { cursor } : {}),
    });
  getMcpSkill = (server: McpServer, uri: string): Promise<McpSkillEntry> =>
    this.http.requestJson("POST", "/mcp-runtime/get-skill", { server, uri });
  readMcpDirectory = (server: McpServer, uri: string): Promise<McpDirectoryEntry[]> =>
    this.http.requestJson("POST", "/mcp-runtime/read-directory", { server, uri });
  readMcpSkillFile = (
    server: McpServer,
    uri: string,
    expectedSha256?: string | null,
  ): Promise<McpReadSkillFileResult> =>
    this.http.requestJson("POST", "/mcp-runtime/read-skill-file", {
      server,
      uri,
      ...(expectedSha256 ? { expectedSha256 } : {}),
    });

  listUnifiedSkillsCatalog = (workspaceId?: string): Promise<UnifiedSkillItem[]> => {
    const ws = workspaceId?.trim();
    return this.http.getOptionalJson(
      ws ? `/skills/catalog?workspaceId=${enc(ws)}` : "/skills/catalog",
      [],
    );
  };

  listSessionCheckpoints = (sessionId: string, limit = 50): Promise<WorkspaceCheckpoint[]> =>
    this.http.getOptionalJson(
      `/sessions/${enc(sessionId)}/checkpoints?limit=${limit}`,
      [],
    );
  restoreSessionCheckpoint = (
    sessionId: string,
    checkpointId: string,
  ): Promise<RestoreCheckpointResult> =>
    this.http.requestJson(
      "POST",
      `/sessions/${enc(sessionId)}/checkpoints/${enc(checkpointId)}/restore`,
      {},
    );

  // ── PRoot Linux 容器管理（Android 容器节点可用；无容器节点 501 降级为 null） ──
  getLinuxEnvSnapshot = (): Promise<LinuxEnvSnapshot | null> =>
    this.http.getOptionalJson<LinuxEnvSnapshot | null>("/linux-env", null);
  startInstallLinuxEnv = (envId: string, url = ""): Promise<LinuxEnvActionResponse> =>
    this.http.requestJson("POST", `/linux-env/${enc(envId)}/start-install`, { url });
  reinstallLinuxEnv = (envId: string, url = ""): Promise<LinuxEnvActionResponse> =>
    this.http.requestJson("POST", `/linux-env/${enc(envId)}/reinstall`, { url });
  uninstallLinuxEnv = (envId: string): Promise<LinuxEnvActionResponse> =>
    this.http.requestJson("DELETE", `/linux-env/${enc(envId)}`);
  getLinuxEnvPath = async (envId: string): Promise<string> => {
    const res = await this.http.getOptionalJson<LinuxEnvActionResponse | null>(
      `/linux-env/${enc(envId)}/path`,
      null,
    );
    return res?.path ?? "";
  };
  clearLinuxEnvFailure = async (envId: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "DELETE",
      `/linux-env/${enc(envId)}/failure`,
    );
    return Boolean(res?.ok);
  };
}
