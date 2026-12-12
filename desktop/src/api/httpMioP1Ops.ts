import type {
  McpServer,
  MemoryCategory,
  MemoryScope,
  ToolCatalogItem,
  UserProfile,
  WebSearchConnection,
  WebSearchServiceConfig,
} from "./configTypes";
import { HttpTransport } from "./httpTransport";
import type {
  DataBackupInspection,
  McpAppResource,
  McpOAuthCallbackResponse,
  McpOAuthState,
  McpRuntimeSnapshot,
  NodeFileStat,
  NodeFileText,
  VercelGatewayResponse,
  WebSearchQueryResult,
  WorkEnvFileEntry,
  WorkEnvFileText,
  WorkEnvStats,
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
  fetchUserAvatarBlob = (): Promise<Blob> => this.http.getBlob("/user-profile/avatar");
  uploadUserAvatar = (file: Blob): Promise<UserProfile> =>
    this.http.postBinaryJson("/user-profile/avatar", file);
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
}
