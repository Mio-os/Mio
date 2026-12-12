import type {
  InstalledPlugin,
  PluginManifest,
  PluginPermissionTier,
  PluginRiskReport,
  PluginToolSpec,
  StagedPlugin,
} from "./configTypes";

/** 完整对齐双核 `PluginPermission` 高敏与隐私权限键集合（连 JVM 不下发 risk 时本地推算三档围栏）。 */
const TIER3_KEYS = new Set([
  "sessions.write", "messages.write", "assistants.write", "tools.invoke",
  "memory.write", "knowledge.write", "presets.write", "media.write",
  "workenv.write", "automation.write", "skills.write", "sessions.fork",
  "settings.write", "providers.read", "providers.write", "mcp.read",
  "mcp.write", "backup.manage", "storage.clean", "debug.read",
  "device.control", "agent.hooks", "agent.run_task",
  "shell", "exec", "fs.write", "fs.host", "fs.all", "system", "browser", "env", "process",
]);

const TIER2_KEYS = new Set([
  "sessions.read", "messages.read", "assistants.read", "models.read",
  "memory.read", "knowledge.read", "presets.read", "media.read",
  "voice", "workenv.read", "automation.read", "skills.read",
  "settings.read", "stats.read", "llm.complete",
  "network", "websocket", "clipboard", "chat.read", "notifications", "fs.read",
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

  return {
    tier,
    requiresSecondConfirm: tier === "TIER3_HIGH_RISK",
    warnings,
  };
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
  const hooks = Array.isArray(src.hooks) ? src.hooks : [];

  return {
    id: String(src.id ?? ""),
    name: String(src.name ?? src.id ?? ""),
    version: String(src.version ?? "1.0.0"),
    description: String(src.description ?? ""),
    entry: String(src.entry ?? "main.js"),
    permissions,
    tools,
    hooks,
  };
}

export interface RawInstalledPluginDto {
  manifestJson?: string;
  manifest?: Partial<PluginManifest> | null;
  enabled?: boolean;
  uiEnabled?: boolean;
  dirPath?: string;
  skillNames?: string[];
  risk?: PluginRiskReport | null;
}

export interface RawStagedPluginDto {
  manifestJson?: string;
  manifest?: Partial<PluginManifest> | null;
  stagingPath?: string;
  keepSource?: boolean;
  skillNames?: string[];
  risk?: PluginRiskReport | null;
}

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
  };
}
