import type { ToolCatalogItem } from "@/api/configTypes";
import type { AppIconName } from "@/designsystem";

export interface LocalToolGroupMeta {
  id: string;
  name: string;
  subtitle: string;
  icon: AppIconName;
  sectionId: LocalToolSectionId;
}

export type LocalToolSectionId =
  | "search"
  | "knowledge"
  | "workenv"
  | "image"
  | "video"
  | "memory"
  | "skill"
  | "agent"
  | "auto_use"
  | "app_config"
  | "other";

export interface LocalToolSectionDef {
  id: LocalToolSectionId;
  title: string;
  groupIds: readonly string[];
}

/**
 * 严格 1:1 对齐安卓 `feature/tools/LocalToolSection.kt` 与 `strings.xml`：
 * 10 大分区 × 25 个标准工具组，顺序、分组 ID、中文名与副标题全部与安卓和双核后端保持单一真相源。
 */
export const LOCAL_TOOL_SECTIONS: readonly LocalToolSectionDef[] = [
  {
    id: "search",
    title: "搜索",
    groupIds: ["web_search_api", "vercel_gateway", "moegirl", "google", "hanime", "webgrab"],
  },
  { id: "knowledge", title: "知识", groupIds: ["knowledge"] },
  { id: "workenv", title: "工作环境", groupIds: ["workenv"] },
  { id: "image", title: "图片", groupIds: ["image", "image_advanced"] },
  { id: "video", title: "视频", groupIds: ["video_generation"] },
  { id: "memory", title: "记忆", groupIds: ["memory"] },
  { id: "skill", title: "技能", groupIds: ["skill"] },
  {
    id: "agent",
    title: "Agent",
    groupIds: [
      "agent",
      "session",
      "context_view",
      "job",
      "interaction",
      "goal",
      "todo",
      "schedule",
      "search",
    ],
  },
  { id: "auto_use", title: "Auto use", groupIds: ["device", "browser"] },
  { id: "app_config", title: "配置管理", groupIds: ["appconfig"] },
];

const GROUP_META_MAP: Record<string, Omit<LocalToolGroupMeta, "id">> = {
  // 1. 搜索（6 组）
  web_search_api: {
    name: "网络搜索",
    subtitle: "配置独立的搜索工具",
    icon: "Search",
    sectionId: "search",
  },
  vercel_gateway: {
    name: "Vercel AI Gateway",
    subtitle: "DeepSeek 网页搜索与读取",
    icon: "ToolVercel",
    sectionId: "search",
  },
  moegirl: {
    name: "萌娘百科",
    subtitle: "萌娘百科专用搜索",
    icon: "ToolMoegirl",
    sectionId: "search",
  },
  google: {
    name: "谷歌搜索",
    subtitle: "网页/新闻/图片搜索与识图",
    icon: "ToolGoogle",
    sectionId: "search",
  },
  hanime: {
    name: "Hanime1",
    subtitle: "Hanime平台里番动漫搜索",
    icon: "ToolHanime",
    sectionId: "search",
  },
  webgrab: {
    name: "网页抓取",
    subtitle: "抓取网页正文",
    icon: "ToolWebGrab",
    sectionId: "search",
  },
  // 2. 知识（1 组）
  knowledge: {
    name: "RAG 搜索",
    subtitle: "检索本地知识库文档",
    icon: "Knowledge",
    sectionId: "knowledge",
  },
  // 3. 工作环境（1 组）
  workenv: {
    name: "工作环境",
    subtitle: "启用 workenv_* 操作文件系统",
    icon: "WorkEnv",
    sectionId: "workenv",
  },
  // 4. 图片（2 组）
  image: {
    name: "简单生图工具",
    subtitle: "生成图片并展示",
    icon: "Image",
    sectionId: "image",
  },
  image_advanced: {
    name: "高级生图工具",
    subtitle: "使用独立图片生成协议",
    icon: "Creation",
    sectionId: "image",
  },
  // 5. 视频（1 组）
  video_generation: {
    name: "视频生成工具",
    subtitle: "创建生成视频任务并查询进度",
    icon: "Video",
    sectionId: "video",
  },
  // 6. 记忆（1 组）
  memory: {
    name: "记忆",
    subtitle: "跨对话的长期记忆",
    icon: "Memory",
    sectionId: "memory",
  },
  // 7. 技能（1 组）
  skill: {
    name: "技能",
    subtitle: "以工具显式加载 Skill",
    icon: "Skill",
    sectionId: "skill",
  },
  // 8. Agent（9 组）
  agent: {
    name: "子代理",
    subtitle: "派发子代理独立执行，并支持 code_exec 代码编排",
    icon: "Agent",
    sectionId: "agent",
  },
  session: {
    name: "会话检索",
    subtitle: "搜索其他消息、会话日志并分段回查超长工具输出",
    icon: "Chat",
    sectionId: "agent",
  },
  context_view: {
    name: "无损上下文",
    subtitle: "折叠、钉选上下文与导出",
    icon: "WorkenvInfo",
    sectionId: "agent",
  },
  job: {
    name: "后台作业",
    subtitle: "列出容器后台命令等作业及状态",
    icon: "BackgroundCenter",
    sectionId: "agent",
  },
  interaction: {
    name: "提问与交付",
    subtitle: "向用户提问并且交付文件",
    icon: "SettingsUi",
    sectionId: "agent",
  },
  goal: {
    name: "目标",
    subtitle: "设目标后自动连跑多轮直到完成",
    icon: "Goal",
    sectionId: "agent",
  },
  todo: {
    name: "任务清单",
    subtitle: "多步任务的进度清单",
    icon: "Todo",
    sectionId: "agent",
  },
  schedule: {
    name: "定时唤醒",
    subtitle: "到点自动发起一轮对话",
    icon: "Schedule",
    sectionId: "agent",
  },
  search: {
    name: "工具搜索",
    subtitle: "搜索池内工具并按需揭示",
    icon: "ViewTrace",
    sectionId: "agent",
  },
  // 9. Auto use（2 组）
  device: {
    name: "Device use 工具",
    subtitle: "自动化操控设备",
    icon: "ToolDevice",
    sectionId: "auto_use",
  },
  browser: {
    name: "Browser use 工具",
    subtitle: "自动操纵浏览器",
    icon: "Browser",
    sectionId: "auto_use",
  },
  // 10. 配置管理（1 组）
  appconfig: {
    name: "配置管理工具",
    subtitle: "统一查询与修改系统配置",
    icon: "ConfigBox",
    sectionId: "app_config",
  },
};

export const CANONICAL_LOCAL_TOOL_GROUP_IDS: ReadonlySet<string> = new Set(
  Object.keys(GROUP_META_MAP),
);

/** 判断是否为 25 组标准本地工具 ID（排除混入 `localTools[]` 的 MCP server ID）。 */
export function isCanonicalLocalToolGroup(groupId: string): boolean {
  return CANONICAL_LOCAL_TOOL_GROUP_IDS.has(groupId);
}

interface ToolGroupMatcher {
  groupId: string;
  exact?: readonly string[];
  prefixes?: readonly string[];
}

const TOOL_GROUP_MATCHERS: readonly ToolGroupMatcher[] = [
  { groupId: "web_search_api", prefixes: ["web_search"] },
  { groupId: "vercel_gateway", prefixes: ["vercel_"] },
  { groupId: "moegirl", prefixes: ["moegirl"] },
  { groupId: "google", prefixes: ["google_"] },
  { groupId: "hanime", prefixes: ["hanime"] },
  { groupId: "webgrab", exact: ["url_content"], prefixes: ["web_grab", "webgrab"] },
  { groupId: "knowledge", prefixes: ["search_knowledge", "knowledge"] },
  { groupId: "workenv", prefixes: ["workenv_"] },
  { groupId: "image_advanced", prefixes: ["generate_image_advanced", "get_image_task"] },
  { groupId: "image", prefixes: ["generate_image"] },
  { groupId: "video_generation", prefixes: ["generate_video", "get_video_task"] },
  { groupId: "memory", prefixes: ["memory_"] },
  { groupId: "skill", prefixes: ["skill"] },
  { groupId: "agent", exact: ["code_exec"], prefixes: ["agent_"] },
  { groupId: "session", exact: ["read_tool_output"], prefixes: ["session_"] },
  { groupId: "context_view", prefixes: ["context_"] },
  { groupId: "job", prefixes: ["job_"] },
  { groupId: "interaction", exact: ["present"], prefixes: ["ask_"] },
  { groupId: "goal", prefixes: ["goal_"] },
  { groupId: "todo", prefixes: ["todo_"] },
  { groupId: "schedule", prefixes: ["schedule_"] },
  { groupId: "search", prefixes: ["search_tools"] },
  { groupId: "device", prefixes: ["device_", "mobile_"] },
  { groupId: "browser", prefixes: ["browser_"] },
  { groupId: "appconfig", prefixes: ["config_", "appconfig_"] },
];

/** 严格保留后端返回的 `item.group` 原值，仅在缺失时按声明式工具名表兜底推断。 */
export function resolveToolGroupId(item: ToolCatalogItem): string {
  const raw = (item.group ?? "").trim();
  if (raw) return raw;
  const n = item.name.toLowerCase();
  for (const matcher of TOOL_GROUP_MATCHERS) {
    if (matcher.exact?.includes(n)) return matcher.groupId;
    if (matcher.prefixes?.some((prefix) => n.startsWith(prefix))) return matcher.groupId;
  }
  return "other";
}

export function getLocalToolGroupMeta(groupId: string): LocalToolGroupMeta {
  const hit = GROUP_META_MAP[groupId];
  if (hit) return { id: groupId, ...hit };
  return {
    id: groupId,
    name: groupId === "other" ? "扩展工具" : groupId,
    subtitle: "来自插件或运行时动态注册的本地工具",
    icon: "Tool",
    sectionId: "other",
  };
}

export interface GroupedToolSet {
  meta: LocalToolGroupMeta;
  tools: ToolCatalogItem[];
}

export interface GroupedToolSection {
  id: LocalToolSectionId;
  title: string;
  groups: GroupedToolSet[];
}

export interface GroupCatalogOptions {
  /** 为 true 时严格展示安卓全部 10 分区 × 25 标准组（对齐 `ToolToggleSections.kt`） */
  includeAllCanonical?: boolean;
  /** 为 true 时即使尚未配置搜索服务也固定展示 `web_search_api`（对齐 `LocalToolsContent.kt`） */
  alwaysIncludeWebSearch?: boolean;
}

/**
 * 将 `GET /api/v1/tools/catalog` 返回的扁平目录严格按安卓 `LocalToolSection` 10 分区 × 25 组聚合，
 * 过滤掉 MCP 工具（MCP 独立归入 MCP 页签），插件/未知组自动收口至「扩展工具」不丢失。
 */
export function groupLocalToolCatalog(
  catalog: ToolCatalogItem[],
  options: GroupCatalogOptions = {},
): GroupedToolSection[] {
  const { includeAllCanonical = false, alwaysIncludeWebSearch = false } = options;
  const byGroup = new Map<string, ToolCatalogItem[]>();
  for (const item of catalog) {
    if ((item.source ?? "").toUpperCase() === "MCP") continue;
    const gid = resolveToolGroupId(item);
    const list = byGroup.get(gid) ?? [];
    list.push(item);
    byGroup.set(gid, list);
  }

  const placed = new Set<string>();
  const sections: GroupedToolSection[] = [];

  for (const sec of LOCAL_TOOL_SECTIONS) {
    const groups: GroupedToolSet[] = [];
    for (const gid of sec.groupIds) {
      const tools = byGroup.get(gid) ?? [];
      const shouldInclude =
        includeAllCanonical ||
        tools.length > 0 ||
        (alwaysIncludeWebSearch && gid === "web_search_api");
      if (shouldInclude) {
        placed.add(gid);
        groups.push({ meta: getLocalToolGroupMeta(gid), tools });
      }
    }
    if (groups.length > 0) {
      sections.push({ id: sec.id, title: sec.title, groups });
    }
  }

  const extras: GroupedToolSet[] = [];
  for (const [gid, tools] of byGroup.entries()) {
    if (placed.has(gid) || tools.length === 0) continue;
    extras.push({ meta: getLocalToolGroupMeta(gid), tools });
  }
  if (extras.length > 0) {
    sections.push({ id: "other", title: "扩展工具", groups: extras });
  }

  return sections;
}
