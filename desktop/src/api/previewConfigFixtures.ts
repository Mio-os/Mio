import type {
  AutomationTask,
  BundledSkill,
  DataBackupEstimate,
  HostDirectoryListing,
  HostDirectoryRoots,
  KnowledgeBase,
  McpServer,
  MemoryFile,
  NetworkLogEntry,
  SkillSummary,
  StorageStats,
  TavernPreset,
  ToolCatalogItem,
  UsageStats,
  UserProfile,
  WebSearchSettings,
  WorkEnv,
  WorkEnvCapability,
} from "./configTypes";
import type { Assistant, SessionConfig } from "./types";

export interface PreviewConfigStore {
  userProfile: UserProfile;
  globalConfig: SessionConfig;
  assistants: Assistant[];
  presets: TavernPreset[];
  mcpServers: McpServer[];
  toolCatalog: ToolCatalogItem[];
  webSearch: WebSearchSettings;
  knowledgeBases: KnowledgeBase[];
  skills: SkillSummary[];
  skillTexts: Map<string, string>;
  bundledSkills: BundledSkill[];
  memoryFiles: Map<string, MemoryFile[]>;
  workEnvs: WorkEnv[];
  workEnvCap: WorkEnvCapability;
  automations: AutomationTask[];
  usageStats: UsageStats;
  storageStats: StorageStats;
  backupEstimate: DataBackupEstimate;
  networkLogs: NetworkLogEntry[];
}

export function createInitialPreviewConfig(): PreviewConfigStore {
  const now = Date.now();
  const skillTexts = new Map<string, string>([
    [
      "code-review/SKILL.md",
      "---\nname: code-review\ndescription: 检查代码边界、并发安全与性能回归\n---\n\n先通读改动 diff，再给出高优先级风险清单。",
    ],
  ]);

  const memoryFiles = new Map<string, MemoryFile[]>([
    [
      "GLOBAL:",
      [
        {
          category: "PROFILE",
          name: "用户偏好",
          content: "沟通偏好大白话，界面追求极简与实体质感。",
          description: "跨工作区长期偏好",
          aliases: [],
          body: "沟通偏好大白话，界面追求极简与实体质感。",
          updatedAt: now - 3600_000,
          pinned: true,
          sortOrder: 0,
        },
      ],
    ],
    [
      "WORKSPACE:ws-minechat",
      [
        {
          category: "COMPREHENSIVE",
          name: "桌面端架构约束",
          content: "桌面端统一单总插座（HttpTransport -> MioBackendClient），禁止页面直调 fetch。",
          description: "项目工程约定",
          aliases: [],
          body: "桌面端统一单总插座（HttpTransport -> MioBackendClient），禁止页面直调 fetch。",
          updatedAt: now - 1800_000,
          pinned: true,
          sortOrder: 0,
        },
      ],
    ],
  ]);

  return {
    userProfile: { name: "Mio 用户", persona: "多平台 Agent 工作台开发者", avatar: "" },
    globalConfig: {
      chatModelId: "m1",
      compressModelId: "m2",
      compressPrecompactPercent: 50,
      compressTriggerPercent: 75,
      compressKeepPercent: 40,
      compressRatio: 30,
      presetId: "preset-default",
      regexEnabled: true,
      workspaceContext: true,
      memoryAutoExtract: false,
      defaultAssistantId: "",
      knowledgeBaseId: "",
      workenvId: "we-host",
      localTools: ["workenv", "memory", "web_search"],
    },
    assistants: [
      {
        id: "a1",
        name: "默认角色卡",
        avatar: "",
        description: "通用工程与日常问答角色模板（可选挂载）",
        personality: "简洁直接、实事求是",
        scenario: "",
        firstMessage: "",
        mesExamples: "",
      },
    ],
    presets: [
      {
        id: "preset-default",
        name: "Mio 标准预设",
        squashSystemMessages: false,
        entries: [
          {
            entryIndex: 0,
            identifier: "main",
            name: "主系统指令",
            enabled: true,
            role: "system",
            content: "你是 Mio，一位克制、高效的多平台智能体助手。",
            mounted: true,
          },
          {
            entryIndex: 1,
            identifier: "chatHistory",
            name: "聊天历史槽位",
            enabled: true,
            role: "system",
            content: "",
            marker: true,
            mounted: true,
          },
        ],
      },
    ],
    mcpServers: [
      {
        id: "mcp-local-demo",
        name: "Local Docs MCP",
        transport: "HTTP",
        url: "http://127.0.0.1:3100/mcp",
        command: "",
        args: [],
        headersJson: "",
        enabled: true,
      },
    ],
    toolCatalog: [
      { name: "workenv_read_file", description: "读取工作区内的文本文件内容", group: "workenv" },
      { name: "workenv_exec", description: "在绑定的工作环境中执行命令", group: "workenv" },
      { name: "memory_write", description: "写入或更新持久记忆文件", group: "memory" },
      { name: "web_search", description: "调用联网搜索引擎检索实时信息", group: "web_search" },
    ],
    webSearch: {
      services: [
        { id: "tavily", name: "Tavily", type: "TAVILY", enabled: true },
        { id: "exa", name: "Exa", type: "EXA", enabled: false },
      ],
    },
    knowledgeBases: [
      {
        id: "kb-docs",
        name: "MineChat 架构文档",
        embeddingModelId: "",
        rerankModelId: "",
        topK: 5,
        threshold: 0.5,
        createdAt: now - 86_400_000,
      },
    ],
    skills: [
      {
        name: "code-review",
        description: "检查代码边界、并发安全与性能回归",
        fileCount: 1,
        hasSkillMd: true,
        lastModifiedMillis: now - 3600_000,
      },
    ],
    skillTexts,
    bundledSkills: [
      {
        id: "builtin-summarize",
        name: "长文提炼",
        description: "内置只读技能示例",
        sourceLabel: "内置",
      },
    ],
    memoryFiles,
    workEnvs: [
      {
        id: "we-host",
        name: "本机直通环境",
        createdAt: now - 86_400_000,
        updatedAt: now - 60_000,
        kind: "HOST_DIRECT",
        hostPath: "D:\\Mine\\MineChat",
      },
    ],
    workEnvCap: {
      abi: "x86_64",
      ripgrep: true,
      toybox: false,
      detail: "Windows 原生宿主机模式",
      proot: false,
      rootfsStatus: "not_needed",
      osName: "Windows 11",
      shellName: "powershell",
      supportsContainer: false,
    },
    automations: [
      {
        id: "auto-1",
        title: "每日工作区变更摘要",
        kind: "USER",
        enabled: false,
        triggers: [{ type: "daily", time: "09:00", zone: "Asia/Shanghai" }],
        anchorType: "GLOBAL",
        anchorId: "",
        execution: "CHILD",
        modelId: "m1",
        presetId: "preset-default",
        toolGroups: ["workenv"],
        recurring: true,
        createdAt: now - 86_400_000,
        updatedAt: now - 3600_000,
        runCount: 2,
        prompt: "汇总昨日仓库改动并列出待办。",
      },
    ],
    usageStats: {
      today: {
        promptTokens: 12400,
        completionTokens: 3820,
        cachedTokens: 4100,
        userMessages: 8,
        assistantMessages: 8,
        requestCount: 9,
        modelTimeMs: 24500,
        toolTimeMs: 1200,
        ttftSumMs: 5400,
        ttftCount: 9,
      },
      last7Days: {
        promptTokens: 86200,
        completionTokens: 27400,
        cachedTokens: 31000,
        userMessages: 52,
        assistantMessages: 52,
        requestCount: 61,
        modelTimeMs: 182000,
        toolTimeMs: 9500,
        ttftSumMs: 38000,
        ttftCount: 61,
      },
      last30Days: {
        promptTokens: 214000,
        completionTokens: 69100,
        cachedTokens: 88000,
        userMessages: 134,
        assistantMessages: 134,
        requestCount: 155,
        modelTimeMs: 492000,
        toolTimeMs: 22400,
        ttftSumMs: 94000,
        ttftCount: 155,
      },
      total: {
        promptTokens: 214000,
        completionTokens: 69100,
        cachedTokens: 88000,
        userMessages: 134,
        assistantMessages: 134,
        requestCount: 155,
        modelTimeMs: 492000,
        toolTimeMs: 22400,
        ttftSumMs: 94000,
        ttftCount: 155,
      },
      byModel: [
        {
          modelWireId: "gpt-5-preview",
          displayName: "GPT-5 Preview",
          providerType: "OpenAI",
          promptTokens: 142000,
          completionTokens: 45100,
          cachedTokens: 62000,
          assistantMessages: 89,
          requestCount: 102,
          modelTimeMs: 310000,
        },
        {
          modelWireId: "claude-sonnet-preview",
          displayName: "Claude Sonnet Preview",
          providerType: "Claude",
          promptTokens: 72000,
          completionTokens: 24000,
          cachedTokens: 26000,
          assistantMessages: 45,
          requestCount: 53,
          modelTimeMs: 182000,
        },
      ],
      byModelToday: [],
      byModel7d: [],
      byModel30d: [],
    },
    storageStats: {
      textBytes: 184_320,
      imageBytes: 1_240_000,
      documentBytes: 420_000,
      textCharCount: 61_400,
      imageCount: 4,
      documentCount: 2,
    },
    backupEstimate: {
      totalBytes: 2_150_000,
      sections: [
        { name: "databases", bytes: 490_000, fileCount: 5 },
        { name: "media", bytes: 1_240_000, fileCount: 4 },
        { name: "documents", bytes: 420_000, fileCount: 2 },
      ],
    },
    networkLogs: [
      {
        id: "log-1",
        timestamp: now - 120_000,
        method: "POST",
        url: "https://api.openai.com/v1/responses",
        requestHeaders: { "content-type": "application/json", authorization: "Bearer sk-***" },
        requestBodyBytes: 2480,
        responseCode: 200,
        responseHeaders: { "content-type": "text/event-stream" },
        responseBody: "event: response.completed\ndata: {\"status\":\"completed\"}",
        responseBodyTruncated: false,
        responseBodyBytes: 4120,
        responseBodyDone: true,
        responseBodyStatus: "EOF",
        durationMs: 1420,
      },
    ],
  };
}

export function getPreviewHostRoots(): HostDirectoryRoots {
  return {
    osName: "Windows",
    defaultPath: "D:\\Mine",
    hostAccessGranted: true,
    roots: [
      { id: "ws", label: "工作区目录", path: "D:\\Mine", isDefault: true, isWorkspace: true, accessible: true },
      { id: "home", label: "用户目录", path: "C:\\Users\\Demo", isDefault: false, isWorkspace: false, accessible: true },
    ],
  };
}

export function getPreviewHostListing(path: string): HostDirectoryListing {
  const cur = path || "D:\\Mine";
  return {
    currentPath: cur,
    parentPath: cur.includes("\\") ? cur.slice(0, cur.lastIndexOf("\\")) || null : null,
    canCreate: true,
    entries: [
      { name: "MineChat", path: `${cur}\\MineChat`, isDirectory: true, hasProjectInstructions: true, writable: true },
      { name: "Workspaces", path: `${cur}\\Workspaces`, isDirectory: true, writable: true },
    ],
  };
}
