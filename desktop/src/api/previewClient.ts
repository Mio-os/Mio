import type {
  AutomationTask,
  BackgroundJobSnapshot,
  BundledSkill,
  DataBackupEstimate,
  DataBackupResult,
  GalleryImageStorage,
  HostDirectoryListing,
  HostDirectoryRoots,
  KnowledgeBase,
  KnowledgeDocument,
  KnowledgeSearchHit,
  McpServer,
  MediaImageEntry,
  MemoryCategory,
  MemoryFile,
  MemoryScope,
  NetworkLogEntry,
  OrphanCleanResult,
  OrphanScanReport,
  PluginListResponse,
  ProviderTestResponse,
  RegexGroupWithCount,
  RegexScript,
  RemoteModelEntry,
  SessionLogRecord,
  SkillSummary,
  StorageStats,
  TavernPreset,
  ToolCatalogItem,
  ToolSettings,
  UsageStats,
  UserProfile,
  WebSearchSettings,
  WorkEnv,
  WorkEnvCapability,
} from "./configTypes";
import {
  createInitialPreviewConfig,
  getPreviewHostListing,
  getPreviewHostRoots,
} from "./previewConfigFixtures";
import {
  createInitialModels,
  createInitialProviders,
  createInitialSessions,
  createInitialTimelines,
  createInitialWorkspaces,
} from "./previewFixtures";
import { runPreviewMockStream } from "./previewStreamSim";
import type { MioBackendClient } from "./socketContract";
import type {
  Assistant,
  ChatSession,
  HealthResponse,
  ModelInfo,
  Provider,
  SendChatRequest,
  SendChatResponse,
  ServerEvent,
  ServerEventEnvelope,
  ServerInfoResponse,
  SessionConfig,
  SessionTimeline,
  Workspace,
} from "./types";

/**
 * 纯 UI 离线预览总插座（完整实现 `MioBackendClient`，供无后端时检验全站所有配置页与聊天流）。
 */
export class PreviewMioClient implements MioBackendClient {
  readonly isPreview = true;
  private listeners = new Set<(env: ServerEventEnvelope) => void>();
  private seq = 1;
  private activeTimers = new Map<string, number>();

  private workspaces: Workspace[] = createInitialWorkspaces();
  private providers: Provider[] = createInitialProviders();
  private models: ModelInfo[] = createInitialModels();
  private sessions: ChatSession[] = createInitialSessions();
  private timelines = createInitialTimelines();
  private cfg = createInitialPreviewConfig();
  private regexScripts: RegexScript[] = [];
  private regexGroups: RegexGroupWithCount[] = [];
  private toolDescriptions: Record<string, string> = {};
  private vercelKey = "";
  private kbDocs = new Map<string, KnowledgeDocument[]>();
  private mediaImages: MediaImageEntry[] = [];

  private emit(event: ServerEvent) {
    const env: ServerEventEnvelope = { seq: this.seq++, timestampMs: Date.now(), event };
    for (const fn of this.listeners) fn(env);
  }

  // ── 1. 系统与事件流 ──
  async health(): Promise<HealthResponse> {
    return { ok: true, protocolVersion: 1 };
  }
  async info(): Promise<ServerInfoResponse> {
    return {
      nodeId: "preview-local",
      name: "离线预览（无后端）",
      osName: "windows",
      arch: "x86_64",
      protocolVersion: 1,
      capabilities: ["core.chat", "core.workspaces", "core.config"],
      platform: "windows",
      runtimeMode: "preview",
    };
  }
  subscribeEvents(
    onEvent: (env: ServerEventEnvelope) => void,
    _onError?: (err: Error) => void,
  ): () => void {
    this.listeners.add(onEvent);
    onEvent({
      seq: 0,
      timestampMs: Date.now(),
      event: { type: "heartbeat", serverTimeMs: Date.now(), resumed: false },
    });
    const hb = window.setInterval(() => {
      onEvent({
        seq: 0,
        timestampMs: Date.now(),
        event: { type: "heartbeat", serverTimeMs: Date.now(), resumed: false },
      });
    }, 15_000);
    return () => {
      window.clearInterval(hb);
      this.listeners.delete(onEvent);
    };
  }

  // ── 2. 工作区与聊天核心 ──
  async listWorkspaces(): Promise<Workspace[]> {
    return [...this.workspaces];
  }
  async createWorkspace(name: string, path: string): Promise<Workspace> {
    const now = Date.now();
    const ws: Workspace = {
      id: `ws-${now}`,
      name: name.trim(),
      path: path.trim(),
      avatar: "",
      createdAt: now,
      updatedAt: now,
    };
    this.workspaces = [ws, ...this.workspaces];
    this.emit({ type: "invalidate", scope: "workspace", id: ws.id });
    return ws;
  }
  async renameWorkspace(id: string, name: string): Promise<void> {
    const ws = this.workspaces.find((w) => w.id === id);
    if (ws) ws.name = name.trim();
  }
  async deleteWorkspace(id: string): Promise<void> {
    this.workspaces = this.workspaces.filter((w) => w.id !== id);
  }
  async listSessions(): Promise<ChatSession[]> {
    return [...this.sessions].sort(
      (a, b) => Number(b.pinned) - Number(a.pinned) || b.updatedAt - a.updatedAt,
    );
  }
  async getTimeline(sid: string): Promise<SessionTimeline> {
    const tl = this.timelines.get(sid);
    return tl
      ? { messages: tl.messages.map((m) => ({ ...m, parts: [...m.parts] })), versions: { ...tl.versions } }
      : { messages: [], versions: {} };
  }
  async createSession(workspaceId?: string, modelId = "m1"): Promise<ChatSession> {
    const now = Date.now();
    const ws = this.workspaces.find((w) => w.id === workspaceId) ?? this.workspaces[0] ?? null;
    const s: ChatSession = {
      id: `preview-${now}`,
      title: "新对话",
      assistantId: "",
      modelId: modelId || "m1",
      createdAt: now,
      updatedAt: now,
      pinned: false,
      config: ws ? { workspaceId: ws.id, workspaceCwd: ws.path } : null,
      sessionType: "MAIN",
      depth: 0,
    };
    this.sessions.unshift(s);
    this.timelines.set(s.id, { messages: [], versions: {} });
    return s;
  }
  async renameSession(sid: string, title: string): Promise<void> {
    const s = this.sessions.find((x) => x.id === sid);
    if (s) s.title = title;
  }
  async setPinned(sid: string, pinned: boolean): Promise<void> {
    const s = this.sessions.find((x) => x.id === sid);
    if (s) s.pinned = pinned;
  }
  async deleteSession(sid: string): Promise<void> {
    this.sessions = this.sessions.filter((x) => x.id !== sid);
    this.timelines.delete(sid);
  }
  async watchSession(): Promise<void> {}
  async unwatchSession(): Promise<void> {}
  async sendMessage(req: SendChatRequest): Promise<SendChatResponse> {
    let sid = req.sessionId;
    if (!sid || !this.timelines.has(sid)) {
      const created = await this.createSession(req.workspaceId, req.modelId);
      created.title = req.text.slice(0, 18) || "新对话";
      sid = created.id;
    }
    const tl = this.timelines.get(sid)!;
    const now = Date.now();
    tl.messages.push({ id: `u-${now}`, role: "User", parts: [{ type: "text", content: req.text }], createdAt: now });
    const session = this.sessions.find((x) => x.id === sid);
    if (session) session.updatedAt = now;
    this.startMockStream(sid, `r-${now + 1}`, req.text, req.modelId || "m1");
    return { accepted: true, sessionId: sid, runId: `run-${now}`, queued: false };
  }
  async stopSession(sid: string): Promise<void> {
    const timer = this.activeTimers.get(sid);
    if (timer !== undefined) {
      window.clearInterval(timer);
      this.activeTimers.delete(sid);
      this.emit({ type: "display_ended", sessionId: sid });
    }
  }
  async regenerateMessage(sid: string, messageId: string, replyId: string): Promise<void> {
    const tl = this.timelines.get(sid);
    if (!tl) return;
    const idx = tl.messages.findIndex((m) => m.id === messageId);
    const prompt =
      idx > 0 && tl.messages[idx - 1].parts[0]?.type === "text"
        ? String((tl.messages[idx - 1].parts[0] as { content: string }).content)
        : "重新生成演示";
    this.startMockStream(sid, replyId, prompt, "m1");
  }
  async deleteMessage(sid: string, messageId: string): Promise<void> {
    const tl = this.timelines.get(sid);
    if (tl) tl.messages = tl.messages.filter((m) => m.id !== messageId);
  }
  async selectVersion(): Promise<void> {}

  // ── 3. 用户资料与全局配置 ──
  getUserProfile = async (): Promise<UserProfile> => ({ ...this.cfg.userProfile });
  async updateUserProfile(patch: { name?: string; persona?: string; clearAvatar?: boolean }): Promise<UserProfile> {
    if (patch.name !== undefined) this.cfg.userProfile.name = patch.name;
    if (patch.persona !== undefined) this.cfg.userProfile.persona = patch.persona;
    if (patch.clearAvatar) this.cfg.userProfile.avatar = "";
    return { ...this.cfg.userProfile };
  }
  getGlobalConfig = async (): Promise<SessionConfig> => ({ ...this.cfg.globalConfig });
  updateGlobalConfig = async (next: SessionConfig): Promise<SessionConfig> => {
    this.cfg.globalConfig = { ...next };
    return { ...this.cfg.globalConfig };
  };

  // ── 4. 提供商与模型 ──
  listProviders = async (): Promise<Provider[]> => [...this.providers];
  async upsertProvider(p: Provider): Promise<Provider> {
    const idx = this.providers.findIndex((x) => x.id === p.id);
    if (idx >= 0) this.providers[idx] = p;
    else this.providers.push(p);
    return p;
  }
  async deleteProvider(id: string): Promise<void> {
    this.providers = this.providers.filter((x) => x.id !== id);
    this.models = this.models.filter((m) => m.providerId !== id);
  }
  async fetchRemoteModels(provider: Provider): Promise<RemoteModelEntry[]> {
    return [
      { id: `${provider.type.toLowerCase()}-fast`, name: `${provider.name} Fast` },
      { id: `${provider.type.toLowerCase()}-pro`, name: `${provider.name} Pro` },
    ];
  }
  async testProviderConnection(provider: Provider, modelId: string): Promise<ProviderTestResponse> {
    return { ok: true, text: `离线预览连通正常（${provider.name} / ${modelId || "default"}）` };
  }
  async listModels(providerId?: string): Promise<ModelInfo[]> {
    return providerId ? this.models.filter((m) => m.providerId === providerId) : [...this.models];
  }
  async upsertModel(m: ModelInfo): Promise<ModelInfo> {
    const idx = this.models.findIndex((x) => x.id === m.id);
    if (idx >= 0) this.models[idx] = m;
    else this.models.push(m);
    return m;
  }
  async deleteModel(id: string): Promise<void> {
    this.models = this.models.filter((x) => x.id !== id);
  }

  // ── 5. 角色卡（助手） ──
  async listAssistants(): Promise<Assistant[]> {
    return [...this.cfg.assistants];
  }
  async upsertAssistant(a: Assistant): Promise<Assistant> {
    const idx = this.cfg.assistants.findIndex((x) => x.id === a.id);
    if (idx >= 0) this.cfg.assistants[idx] = a;
    else this.cfg.assistants.push(a);
    return a;
  }
  async copyAssistant(id: string): Promise<Assistant> {
    const src = this.cfg.assistants.find((x) => x.id === id);
    const copied: Assistant = {
      ...(src ?? { id: "", name: "角色卡", avatar: "", description: "" }),
      id: `a-${Date.now()}`,
      name: `${src?.name || "角色卡"} 副本`,
    };
    this.cfg.assistants.push(copied);
    return copied;
  }
  async deleteAssistant(id: string): Promise<void> {
    this.cfg.assistants = this.cfg.assistants.filter((x) => x.id !== id);
  }

  // ── 6. 提示注入 ──
  async listPresets(): Promise<TavernPreset[]> {
    return [...this.cfg.presets];
  }
  async upsertPreset(p: TavernPreset): Promise<TavernPreset> {
    const idx = this.cfg.presets.findIndex((x) => x.id === p.id);
    if (idx >= 0) this.cfg.presets[idx] = p;
    else this.cfg.presets.push(p);
    return p;
  }
  async deletePreset(id: string): Promise<void> {
    this.cfg.presets = this.cfg.presets.filter((x) => x.id !== id);
  }
  async listRegexScripts(): Promise<RegexScript[]> {
    return [...this.regexScripts];
  }
  async upsertRegexScript(s: RegexScript): Promise<RegexScript> {
    const idx = this.regexScripts.findIndex((x) => x.id === s.id);
    if (idx >= 0) this.regexScripts[idx] = s;
    else this.regexScripts.push(s);
    return s;
  }
  async deleteRegexScript(id: string): Promise<void> {
    this.regexScripts = this.regexScripts.filter((x) => x.id !== id);
  }
  async listRegexGroups(): Promise<RegexGroupWithCount[]> {
    return [...this.regexGroups];
  }
  async createRegexGroup(name: string): Promise<string> {
    const id = `rg-${Date.now()}`;
    this.regexGroups.push({ id, name, scriptCount: 0 });
    return id;
  }
  async deleteRegexGroup(id: string): Promise<void> {
    this.regexGroups = this.regexGroups.filter((g) => g.id !== id);
  }

  // ── 7. 工具、MCP、联网搜索与插件 ──
  async listMcpServers(): Promise<McpServer[]> {
    return [...this.cfg.mcpServers];
  }
  async upsertMcpServer(s: McpServer): Promise<McpServer> {
    const idx = this.cfg.mcpServers.findIndex((x) => x.id === s.id);
    if (idx >= 0) this.cfg.mcpServers[idx] = s;
    else this.cfg.mcpServers.push(s);
    return s;
  }
  async deleteMcpServer(id: string): Promise<void> {
    this.cfg.mcpServers = this.cfg.mcpServers.filter((x) => x.id !== id);
  }
  async listToolCatalog(): Promise<ToolCatalogItem[]> {
    return [...this.cfg.toolCatalog];
  }
  async getToolSettings(): Promise<ToolSettings> {
    return { vercelGatewayApiKey: this.vercelKey, hanimeCookie: "", mcpLongTaskServerIds: [], mcpOAuthTokens: {} };
  }
  async setVercelGatewayKey(value: string): Promise<void> {
    this.vercelKey = value;
  }
  async getToolDescriptions(): Promise<Record<string, string>> {
    return { ...this.toolDescriptions };
  }
  async setToolDescription(toolName: string, description: string): Promise<void> {
    if (description.trim()) this.toolDescriptions[toolName] = description.trim();
    else delete this.toolDescriptions[toolName];
  }
  async getWebSearchSettings(): Promise<WebSearchSettings> {
    return { services: this.cfg.webSearch.services.map((s) => ({ ...s })) };
  }
  async toggleWebSearchService(serviceId: string, enabled: boolean): Promise<void> {
    const item = this.cfg.webSearch.services.find((s) => s.id === serviceId);
    if (item) item.enabled = enabled;
  }
  async listPlugins(): Promise<PluginListResponse> {
    return { plugins: [], broken: [] };
  }
  async togglePlugin(): Promise<void> {}

  // ── 8. 知识库 ──
  async listKnowledgeBases(): Promise<KnowledgeBase[]> {
    return [...this.cfg.knowledgeBases];
  }
  async upsertKnowledgeBase(kb: KnowledgeBase): Promise<KnowledgeBase> {
    const idx = this.cfg.knowledgeBases.findIndex((x) => x.id === kb.id);
    if (idx >= 0) this.cfg.knowledgeBases[idx] = kb;
    else this.cfg.knowledgeBases.push(kb);
    return kb;
  }
  async deleteKnowledgeBase(id: string): Promise<void> {
    this.cfg.knowledgeBases = this.cfg.knowledgeBases.filter((x) => x.id !== id);
    this.kbDocs.delete(id);
  }
  async listKnowledgeDocuments(baseId: string): Promise<KnowledgeDocument[]> {
    return [...(this.kbDocs.get(baseId) ?? [])];
  }
  async uploadKnowledgeDocument(baseId: string, fileName: string): Promise<void> {
    const list = this.kbDocs.get(baseId) ?? [];
    list.push({ id: `doc-${Date.now()}`, knowledgeBaseId: baseId, name: fileName, status: "READY", chunkCount: 6, createdAt: Date.now() });
    this.kbDocs.set(baseId, list);
  }
  async searchKnowledgeBase(_baseId: string, query: string): Promise<KnowledgeSearchHit[]> {
    if (!query.trim()) return [];
    return [{ documentName: "architecture.md", content: `命中预览片段：与「${query}」相关的单总插座与三领地设计说明。`, score: 0.89 }];
  }
  async rebuildKnowledgeBase(): Promise<void> {}
  async deleteKnowledgeDocument(docId: string): Promise<void> {
    for (const [k, list] of this.kbDocs.entries()) {
      this.kbDocs.set(k, list.filter((d) => d.id !== docId));
    }
  }

  // ── 9. 技能 ──
  async listSkills(): Promise<{ summaries: SkillSummary[]; errorMessage?: string | null }> {
    return { summaries: [...this.cfg.skills], errorMessage: null };
  }
  async listBundledSkills(): Promise<BundledSkill[]> {
    return [...this.cfg.bundledSkills];
  }
  async readBundledSkill(id: string): Promise<string> {
    return `# ${id}\n\n内置只读技能说明。`;
  }
  async createSkill(name: string): Promise<boolean> {
    const clean = name.trim();
    if (!clean || this.cfg.skills.some((s) => s.name === clean)) return false;
    this.cfg.skills.unshift({ name: clean, description: "", fileCount: 1, hasSkillMd: true, lastModifiedMillis: Date.now() });
    this.cfg.skillTexts.set(`${clean}/SKILL.md`, `---\nname: ${clean}\ndescription: \n---\n`);
    return true;
  }
  async deleteSkill(name: string): Promise<boolean> {
    this.cfg.skills = this.cfg.skills.filter((s) => s.name !== name);
    this.cfg.skillTexts.delete(`${name}/SKILL.md`);
    return true;
  }
  async readSkillText(name: string, relPath: string): Promise<string> {
    return this.cfg.skillTexts.get(`${name}/${relPath}`) ?? "";
  }
  async writeSkillText(name: string, relPath: string, content: string): Promise<boolean> {
    this.cfg.skillTexts.set(`${name}/${relPath}`, content);
    return true;
  }

  // ── 10. 记忆 ──
  async listMemoryFiles(scope: MemoryScope): Promise<MemoryFile[]> {
    return [...(this.cfg.memoryFiles.get(`${scope.type}:${scope.id}`) ?? [])];
  }
  async writeMemoryFile(scope: MemoryScope, category: MemoryCategory, name: string, content: string): Promise<void> {
    const key = `${scope.type}:${scope.id}`;
    const list = [...(this.cfg.memoryFiles.get(key) ?? [])];
    const idx = list.findIndex((f) => f.category === category && f.name === name);
    const entry: MemoryFile = {
      category,
      name,
      content,
      description: "",
      aliases: [],
      body: content,
      updatedAt: Date.now(),
      pinned: idx >= 0 ? list[idx].pinned : false,
      sortOrder: idx >= 0 ? list[idx].sortOrder : list.length,
    };
    if (idx >= 0) list[idx] = entry;
    else list.push(entry);
    this.cfg.memoryFiles.set(key, list);
  }
  async setMemoryPinned(scope: MemoryScope, category: MemoryCategory, name: string, pinned: boolean): Promise<void> {
    const key = `${scope.type}:${scope.id}`;
    const list = this.cfg.memoryFiles.get(key) ?? [];
    const item = list.find((f) => f.category === category && f.name === name);
    if (item) item.pinned = pinned;
  }
  async deleteMemoryFile(scope: MemoryScope, category: MemoryCategory, name: string): Promise<void> {
    const key = `${scope.type}:${scope.id}`;
    const list = this.cfg.memoryFiles.get(key) ?? [];
    this.cfg.memoryFiles.set(key, list.filter((f) => !(f.category === category && f.name === name)));
  }

  // ── 11. 工作环境与宿主机目录浏览 ──
  listWorkEnvs = async (): Promise<WorkEnv[]> => [...this.cfg.workEnvs];
  getWorkEnvCapabilities = async (): Promise<WorkEnvCapability | null> => ({ ...this.cfg.workEnvCap });
  browseHostRoots = async (): Promise<HostDirectoryRoots> => getPreviewHostRoots();
  listHostDirectories = async (path: string): Promise<HostDirectoryListing> => getPreviewHostListing(path);
  createHostDirectory = async (parentPath: string, name: string): Promise<string | null> =>
    `${parentPath.replace(/[\\/]+$/, "")}\\${name.trim()}`;
  async createWorkEnv(name: string): Promise<WorkEnv> {
    const now = Date.now();
    const env: WorkEnv = { id: `we-${now}`, name, createdAt: now, updatedAt: now, kind: "HOST_SANDBOX", hostPath: "" };
    this.cfg.workEnvs.push(env);
    return env;
  }
  async createHostWorkEnv(name: string, hostPath: string, directAccess: boolean): Promise<WorkEnv> {
    const now = Date.now();
    const env: WorkEnv = {
      id: `we-${now}`,
      name,
      createdAt: now,
      updatedAt: now,
      kind: directAccess ? "HOST_DIRECT" : "HOST_SANDBOX",
      hostPath,
    };
    this.cfg.workEnvs.push(env);
    return env;
  }
  async renameWorkEnv(id: string, name: string): Promise<void> {
    const item = this.cfg.workEnvs.find((w) => w.id === id);
    if (item) item.name = name;
  }
  async deleteWorkEnv(id: string): Promise<void> {
    this.cfg.workEnvs = this.cfg.workEnvs.filter((w) => w.id !== id);
  }

  // ── 12. 自动化 ──
  async listAutomations(): Promise<AutomationTask[]> {
    return [...this.cfg.automations];
  }
  async upsertAutomation(task: AutomationTask): Promise<AutomationTask> {
    const idx = this.cfg.automations.findIndex((t) => t.id === task.id);
    if (idx >= 0) this.cfg.automations[idx] = task;
    else this.cfg.automations.push(task);
    return task;
  }
  async deleteAutomation(id: string): Promise<void> {
    this.cfg.automations = this.cfg.automations.filter((t) => t.id !== id);
  }
  async runAutomation(id: string): Promise<string> {
    const item = this.cfg.automations.find((t) => t.id === id);
    if (item) {
      item.runCount += 1;
      item.lastRunAt = Date.now();
    }
    return `run-preview-${Date.now()}`;
  }

  // ── 13. 用量、数据备份、存储清理与媒体中转 ──
  getUsageStats = async (): Promise<UsageStats | null> => this.cfg.usageStats;
  getStorageStats = async (): Promise<StorageStats | null> => this.cfg.storageStats;
  estimateBackup = async (): Promise<DataBackupEstimate | null> => this.cfg.backupEstimate;
  exportBackupZip = async (): Promise<Blob> =>
    new Blob([JSON.stringify({ preview: true, exportedAt: Date.now() }, null, 2)], { type: "application/zip" });
  importBackupZip = async (): Promise<DataBackupResult> => ({
    type: "needs_restart",
    message: "离线预览：模拟导入完成。",
  });
  scanStorageOrphans = async (): Promise<OrphanScanReport | null> => ({
    categories: [{ category: "TEMP_FILES", itemCount: 2, bytes: 24_576 }],
    scannedAt: Date.now(),
  });
  cleanStorageOrphans = async (): Promise<OrphanCleanResult> => ({ deletedItems: 2, freedBytes: 24_576 });
  listMediaImages = async (): Promise<MediaImageEntry[]> => [...this.mediaImages];
  getMediaImageStorage = async (): Promise<GalleryImageStorage | null> => ({
    count: this.mediaImages.length,
    localBytes: 0,
  });
  async deleteMediaImages(ids: string[]): Promise<number> {
    const set = new Set(ids);
    const before = this.mediaImages.length;
    this.mediaImages = this.mediaImages.filter((m) => !set.has(m.reference));
    return before - this.mediaImages.length;
  }

  // ── 14. 调试与后台中心 ──
  listNetworkLogs = async (): Promise<NetworkLogEntry[]> => [...this.cfg.networkLogs];
  clearNetworkLogs = async (): Promise<void> => { this.cfg.networkLogs = []; };
  readSessionLogs = async (sessionId: string): Promise<SessionLogRecord[]> => [
    { seq: 1, timestamp: Date.now(), kind: "SESSION_READY", summary: `会话 ${sessionId} 就绪` },
  ];
  listSubagentSessions = async (): Promise<ChatSession[]> => [];
  listBackgroundJobs = async (): Promise<BackgroundJobSnapshot[]> => [];
  cancelBackgroundJob = async (): Promise<void> => {};

  private startMockStream(sessionId: string, replyId: string, prompt: string, modelId: string) {
    void this.stopSession(sessionId);
    const timer = runPreviewMockStream({
      sessionId,
      replyId,
      prompt,
      modelId,
      timelines: this.timelines,
      emit: (ev) => this.emit(ev),
      onFinish: () => {
        this.activeTimers.delete(sessionId);
      },
    });
    this.activeTimers.set(sessionId, timer);
  }
}
