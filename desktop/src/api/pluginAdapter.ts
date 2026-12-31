import type {
  InstalledPlugin,
  McpServer,
  PluginManifest,
  PluginPermissionTier,
  PluginRiskReport,
  PluginRuntimeSpec,
  PluginSettingSpec,
  PluginSettingType,
  PluginToolSpec,
  PluginUiSpec,
  StagedPlugin,
} from "./configTypes";
import type * as Generated from "./generated/mioModel.generated";

/** 完整对齐双核 `PluginPermission` 高敏与隐私权限键集合（连 JVM 不下发 risk 时本地推算三档围栏）。 */
const TIER3_KEYS = new Set([
  "sessions.write", "messages.write", "assistants.write", "tools.invoke",
  "memory.write", "knowledge.write", "presets.write", "media.write",
  "workspace.write", "automation.write", "skills.write", "sessions.fork",
  "settings.write", "providers.read", "providers.write", "mcp.read",
  "mcp.write", "backup.manage", "storage.clean", "debug.read",
  "device.control", "agent.hooks", "agent.run_task",
  "shell", "exec", "fs.write", "fs.host", "fs.all", "system", "browser", "env", "process",
]);

const TIER2_KEYS = new Set([
  "sessions.read", "messages.read", "assistants.read", "models.read",
  "memory.read", "knowledge.read", "presets.read", "media.read",
  "voice", "workspace.read", "automation.read", "skills.read",
  "settings.read", "stats.read", "llm.complete",
  "network", "http", "https", "ws", "wss", "websocket", "clipboard", "chat.read", "notifications", "fs.read",
]);

function matchesPermSet(perm: string, set: Set<string>): boolean {
  const norm = perm.trim().toLowerCase();
  if (set.has(norm)) return true;
  for (const key of set) {
    if (norm.startsWith(`${key}:`)) return true;
  }
  return false;
}

export function derivePluginRisk(manifest: PluginManifest): PluginRiskReport {
  let tier: PluginPermissionTier = "TIER1_ROUTINE";
  const warnings: string[] = [];

  for (const perm of manifest.permissions) {
    if (matchesPermSet(perm, TIER3_KEYS)) {
      tier = "TIER3_HIGH_RISK";
      warnings.push(`高敏权限「${perm}」：可能读写敏感凭据、修改数据或执行外部控制，必须二次确认。`);
    } else if (matchesPermSet(perm, TIER2_KEYS)) {
      if (tier === "TIER1_ROUTINE") tier = "TIER2_PRIVACY";
      warnings.push(`隐私权限「${perm}」：可能读取会话、记忆、知识库或媒体资产。`);
    }
  }

  // 对齐 Rust `manifest.rs::classify_risk`：未申报 `agent.hooks` 仍挂载钩子、或附带 STDIO/远程 MCP 服务均按同档围栏升级。
  const hasAgentHooksPerm = manifest.permissions.some(
    (p) => p.trim().toLowerCase() === "agent.hooks",
  );
  if (Array.isArray(manifest.hooks) && manifest.hooks.length > 0 && !hasAgentHooksPerm) {
    tier = "TIER3_HIGH_RISK";
    warnings.push(
      `声明了 ${manifest.hooks.length} 项运行时钩子（可拦截或改写每轮模型与工具流转），必须二次确认。`,
    );
  }
  if (Array.isArray(manifest.mcpServers)) {
    for (const srv of manifest.mcpServers) {
      const transport = String(srv.transport ?? "").toUpperCase();
      const label = srv.name || srv.id || "MCP 服务";
      if (transport === "STDIO") {
        tier = "TIER3_HIGH_RISK";
        warnings.push(`附带本地 STDIO MCP 服务「${label}」：将直接在本机拉起外部子进程，必须二次确认。`);
      } else if (transport === "HTTP" || transport === "SSE") {
        if (tier === "TIER1_ROUTINE") tier = "TIER2_PRIVACY";
        warnings.push(`附带远程 MCP 服务「${label}」（${transport}）：将向外部端点发送上下文。`);
      }
    }
  }

  return {
    tier,
    requiresSecondConfirm: tier === "TIER3_HIGH_RISK",
    warnings,
  };
}

const VALID_SETTING_TYPES = new Set<PluginSettingType>([
  "text",
  "secret",
  "boolean",
  "select",
  "assistant",
  "session",
]);

function normalizeSettingSpec(raw: unknown): PluginSettingSpec | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const o = raw as Record<string, unknown>;
  const key = String(o.key ?? "").trim();
  if (!key) return null;
  const rawType = String(o.type ?? "text").trim().toLowerCase() as PluginSettingType;
  const type: PluginSettingType = VALID_SETTING_TYPES.has(rawType) ? rawType : "text";
  return {
    key,
    label: typeof o.label === "string" ? o.label : "",
    type,
    description: typeof o.description === "string" ? o.description : "",
    required: Boolean(o.required),
    default: o.default !== undefined && o.default !== null ? String(o.default) : "",
    options: Array.isArray(o.options) ? o.options.map((x) => String(x)) : [],
  };
}

function normalizeUiSpec(raw: unknown): PluginUiSpec | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const o = raw as Record<string, unknown>;
  const entry = typeof o.entry === "string" && o.entry.trim() ? o.entry.trim() : "ui/index.html";
  return {
    title: typeof o.title === "string" ? o.title : "",
    entry,
  };
}

function normalizeRuntimeSpec(raw: unknown): PluginRuntimeSpec | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const o = raw as Record<string, unknown>;
  return {
    onStart: typeof o.onStart === "string" ? o.onStart : null,
    onPoll: typeof o.onPoll === "string" ? o.onPoll : null,
    pollIntervalMs: typeof o.pollIntervalMs === "number" ? o.pollIntervalMs : 3_000,
    onEvent: typeof o.onEvent === "string" ? o.onEvent : null,
    events: Array.isArray(o.events) ? o.events.map((x) => String(x)) : [],
  };
}

export function extractPluginSettings(manifest: PluginManifest): PluginSettingSpec[] {
  return Array.isArray(manifest.settings)
    ? manifest.settings.map(normalizeSettingSpec).filter((s): s is PluginSettingSpec => s !== null)
    : [];
}

export function extractPluginUi(manifest: PluginManifest): PluginUiSpec | null {
  return normalizeUiSpec(manifest.ui);
}

export function extractPluginRuntime(manifest: PluginManifest): PluginRuntimeSpec | null {
  return normalizeRuntimeSpec(manifest.runtime);
}

export function parsePluginManifestJson(
  manifestJson?: string | null,
  fallback?: Partial<PluginManifest> | null,
): PluginManifest {
  let parsed: Record<string, unknown> = {};
  if (manifestJson && manifestJson.trim()) {
    try {
      const obj = JSON.parse(manifestJson);
      if (obj && typeof obj === "object") parsed = obj as Record<string, unknown>;
    } catch {
      // 畸形清单降级读 fallback
    }
  }
  const src = { ...(fallback ?? {}), ...parsed } as Record<string, unknown>;
  const permissions = Array.isArray(src.permissions)
    ? src.permissions.map((p) => String(p))
    : [];
  const tools = Array.isArray(src.tools)
    ? (src.tools.filter((t) => t && typeof t === "object") as PluginToolSpec[])
    : [];
  const hooks = Array.isArray(src.hooks) ? (src.hooks as Generated.JsonValue[]) : [];
  const rawSettings = Array.isArray(src.settings) ? (src.settings as Generated.JsonValue[]) : [];
  const ui = normalizeUiSpec(src.ui);
  const runtime = normalizeRuntimeSpec(src.runtime);

  const entry = typeof src.entry === "string" ? src.entry : "";
  const mcpServers = Array.isArray(src.mcpServers)
    ? (src.mcpServers.filter((m) => m && typeof m === "object") as McpServer[])
    : [];
  const hasMioExtension =
    typeof src.hasMioExtension === "boolean"
      ? src.hasMioExtension
      : Boolean(
          entry.trim() ||
            tools.length > 0 ||
            hooks.length > 0 ||
            rawSettings.length > 0 ||
            ui ||
            runtime,
        );

  return {
    schema: typeof src.schema === "string" ? src.schema : null,
    id: String(src.id ?? ""),
    name: String(src.name ?? src.id ?? ""),
    version: String(src.version ?? "1.0.0"),
    description: String(src.description ?? ""),
    entry,
    hasMioExtension,
    mcpServers,
    permissions,
    tools,
    hooks,
    settings: rawSettings,
    runtime: (src.runtime ?? null) as Generated.JsonValue | null,
    ui: (src.ui ?? null) as Generated.JsonValue | null,
  };
}

export type RawInstalledPluginDto = Partial<Generated.InstalledPluginDto>;
export type RawStagedPluginDto = Partial<Generated.StagedPluginDto>;

export function normalizeInstalledPlugin(raw: RawInstalledPluginDto): InstalledPlugin {
  const manifestJson = raw.manifestJson ?? (raw.manifest ? JSON.stringify(raw.manifest) : "{}");
  const manifest = parsePluginManifestJson(manifestJson, raw.manifest);
  return {
    manifestJson,
    manifest,
    enabled: Boolean(raw.enabled ?? true),
    uiEnabled: raw.uiEnabled ?? true,
    dirPath: raw.dirPath ?? "",
    skillNames: Array.isArray(raw.skillNames) ? raw.skillNames : [],
    risk: raw.risk ?? derivePluginRisk(manifest),
    script: raw.script,
    parsedSettings: extractPluginSettings(manifest),
    parsedRuntime: extractPluginRuntime(manifest),
    parsedUi: extractPluginUi(manifest),
  };
}

export function normalizeStagedPlugin(raw: RawStagedPluginDto): StagedPlugin {
  const manifestJson = raw.manifestJson ?? (raw.manifest ? JSON.stringify(raw.manifest) : "{}");
  const manifest = parsePluginManifestJson(manifestJson, raw.manifest);
  return {
    manifestJson,
    manifest,
    stagingPath: raw.stagingPath ?? "",
    keepSource: Boolean(raw.keepSource),
    skillNames: Array.isArray(raw.skillNames) ? raw.skillNames : [],
    risk: raw.risk ?? derivePluginRisk(manifest),
    parsedSettings: extractPluginSettings(manifest),
    parsedRuntime: extractPluginRuntime(manifest),
    parsedUi: extractPluginUi(manifest),
  };
}
