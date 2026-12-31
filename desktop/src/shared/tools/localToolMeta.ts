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
  | "workspace"
  | "media"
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
 * 严格 1:1 对齐 Rust `mio-tools::descriptors::TOOL_GROUPS` 与安卓 `ToolGroups.kt`：
 * 9 大分区 × 20 个标准工具组，顺序、分组 ID、中文名与副标题全部保持单一真相源（零旧名兼容）。
 */
export const LOCAL_TOOL_SECTIONS: readonly LocalToolSectionDef[] = [
  {
    id: "search",
    title: "搜索",
    groupIds: ["web_search", "google", "web_fetch"],
  },
  { id: "knowledge", title: "知识", groupIds: ["knowledge"] },
  { id: "workspace", title: "文件与终端", groupIds: ["workspace"] },
  { id: "media", title: "图像与视频", groupIds: ["media"] },
  { id: "memory", title: "记忆", groupIds: ["memory"] },
  { id: "skill", title: "技能", groupIds: ["skill"] },
  {
    id: "agent",
    title: "Agent",
    groupIds: [
      "agent",
      "session",
      "context",
      "job",
      "interaction",
      "goal",
      "todo",
      "schedule",
      "tool_search",
    ],
  },
  { id: "auto_use", title: "Auto use", groupIds: ["device", "browser"] },
  { id: "app_config", title: "配置管理", groupIds: ["config"] },
];

const GROUP_META_MAP: Record<string, Omit<LocalToolGroupMeta, "id">> = {
  // 1. 搜索（3 组）
  web_search: {
    name: "网络搜索",
    subtitle: "配置独立的搜索工具",
    icon: "Search",
    sectionId: "search",
  },
  google: {
    name: "谷歌搜索",
    subtitle: "网页/新闻/图片搜索与识图",
    icon: "ToolGoogle",
    sectionId: "search",
  },
  web_fetch: {
    name: "网页抓取",
    subtitle: "抓取网页正文",
    icon: "ToolWebFetch",
    sectionId: "search",
  },
  // 2. 知识（1 组）
  knowledge: {
    name: "知识库检索",
    subtitle: "检索本地知识库文档",
    icon: "Knowledge",
    sectionId: "knowledge",
  },
  // 3. 文件与终端（1 组）
  workspace: {
    name: "文件与终端",
    subtitle: "读写工作区文件、搜索代码与执行终端命令",
    icon: "Container",
    sectionId: "workspace",
  },
  // 4. 图像与视频（1 组）
  media: {
    name: "图像与视频",
    subtitle: "生成图像、高级生图与视频创作",
    icon: "Creation",
    sectionId: "media",
  },
  // 5. 记忆（1 组）
  memory: {
    name: "记忆",
    subtitle: "跨对话的长期记忆",
    icon: "Memory",
    sectionId: "memory",
  },
  // 6. 技能（1 组）
  skill: {
    name: "技能",
    subtitle: "以工具显式加载与管理技能",
    icon: "Skill",
    sectionId: "skill",
  },
  // 7. Agent（9 组）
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
  context: {
    name: "无损上下文",
    subtitle: "折叠、钉选上下文与导出",
    icon: "ContainerInfo",
    sectionId: "agent",
  },
  job: {
    name: "后台作业",
    subtitle: "查看后台作业输出、向进程发送输入与取消作业",
    icon: "BackgroundCenter",
    sectionId: "agent",
  },
  interaction: {
    name: "提问与交付",
    subtitle: "向用户提问并交付文件",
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
  tool_search: {
    name: "工具搜索",
    subtitle: "搜索池内工具并按需揭示",
    icon: "ViewTrace",
    sectionId: "agent",
  },
  // 8. Auto use（2 组）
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
  // 9. 配置管理（1 组）
  config: {
    name: "配置管理工具",
    subtitle: "统一查询与修改系统配置",
    icon: "ConfigBox",
    sectionId: "app_config",
  },
};

export const CANONICAL_LOCAL_TOOL_GROUP_IDS: ReadonlySet<string> = new Set(
  Object.keys(GROUP_META_MAP),
);

/** 判断是否为 20 组标准本地工具 ID（排除混入 `localTools[]` 的 MCP server ID）。 */
export function isCanonicalLocalToolGroup(groupId: string): boolean {
  return CANONICAL_LOCAL_TOOL_GROUP_IDS.has(groupId);
}

interface ToolGroupMatcher {
  groupId: string;
  exact?: readonly string[];
  prefixes?: readonly string[];
}

const TOOL_GROUP_MATCHERS: readonly ToolGroupMatcher[] = [
  { groupId: "web_search", exact: ["web_search"], prefixes: ["web_search_"] },
  { groupId: "google", prefixes: ["google_"] },
  { groupId: "web_fetch", exact: ["web_fetch"] },
  { groupId: "knowledge", prefixes: ["knowledge_"] },
  {
    groupId: "workspace",
    exact: [
      "list_files",
      "read_file",
      "write_file",
      "edit_file",
      "delete_file",
      "move_file",
      "glob",
      "grep",
      "apply_patch",
      "shell",
    ],
  },
  { groupId: "media", prefixes: ["media_"] },
  { groupId: "memory", prefixes: ["memory_"] },
  { groupId: "skill", prefixes: ["skill_"] },
  { groupId: "agent", exact: ["code_exec"], prefixes: ["agent_"] },
  { groupId: "session", prefixes: ["session_"] },
  { groupId: "context", prefixes: ["context_"] },
  { groupId: "job", prefixes: ["job_"] },
  { groupId: "interaction", exact: ["ask_user", "present_file"] },
  { groupId: "goal", prefixes: ["goal_"] },
  { groupId: "todo", prefixes: ["todo_"] },
  { groupId: "schedule", prefixes: ["schedule_"] },
  { groupId: "tool_search", exact: ["tool_search"] },
  { groupId: "device", prefixes: ["device_"] },
  { groupId: "browser", prefixes: ["browser_"] },
  { groupId: "config", prefixes: ["config_"] },
];

/** 严格保留后端返回的 `item.group` 原值，仅在缺失时按声明式工具名表兜底推断。 */
export function resolveToolGroupId(item: ToolCatalogItem): string {
  const raw = (item.group ?? "").trim();
  if (raw) return raw;
  const n = item.name.trim().toLowerCase();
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
  /** 为 true 时严格展示全部 9 分区 × 20 标准组（对齐 `ToolToggleSections.kt`） */
  includeAllCanonical?: boolean;
  /** 为 true 时即使尚未配置搜索服务也固定展示 `web_search`（对齐 `LocalToolsContent.kt`） */
  alwaysIncludeWebSearch?: boolean;
}

/**
 * 将 `GET /api/v1/tools/catalog` 返回的扁平目录严格按 9 分区 × 20 组聚合，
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
        (alwaysIncludeWebSearch && gid === "web_search");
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
