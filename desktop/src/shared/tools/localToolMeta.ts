import type { ToolCatalogItem } from "@/api/configTypes";
import type { AppIconName } from "@/designsystem/icons/AppIcons";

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
 * 1:1 对齐安卓 `feature/tools/LocalToolSection.kt` 分区顺序与组内顺序，
 * 供「会话配置盒 → 本地工具开关」与「设置 → 工具目录」共用单一真相源。
 */
export const LOCAL_TOOL_SECTIONS: readonly LocalToolSectionDef[] = [
  {
    id: "search",
    title: "搜索与网页",
    groupIds: ["web", "web_search_api", "vercel_gateway", "moegirl", "google", "hanime", "webgrab"],
  },
  { id: "knowledge", title: "知识库", groupIds: ["knowledge"] },
  { id: "workenv", title: "工作环境与终端", groupIds: ["workenv", "terminal"] },
  { id: "image", title: "图像与多模态创作", groupIds: ["creation", "image", "image_advanced"] },
  { id: "video", title: "视频生成", groupIds: ["video_generation"] },
  { id: "memory", title: "长期记忆", groupIds: ["memory"] },
  { id: "skill", title: "技能", groupIds: ["skill"] },
  {
    id: "agent",
    title: "Agent 与任务调度",
    groupIds: [
      "core",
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
  { id: "auto_use", title: "设备与浏览器", groupIds: ["device", "mobile", "browser"] },
  { id: "app_config", title: "应用配置", groupIds: ["appconfig"] },
];

const GROUP_META_MAP: Record<string, Omit<LocalToolGroupMeta, "id">> = {
  web: {
    name: "联网与网页",
    subtitle: "实时网页搜索与指定 URL 正文抓取",
    icon: "Search",
    sectionId: "search",
  },
  terminal: {
    name: "终端与后台进程",
    subtitle: "执行 Shell 命令并管理长运行后台进程",
    icon: "Terminal",
    sectionId: "workenv",
  },
  creation: {
    name: "多模态创作",
    subtitle: "调用通用生图、ComfyUI 高级生图与图库查询",
    icon: "Creation",
    sectionId: "image",
  },
  core: {
    name: "工具按需发现",
    subtitle: "通过 search_tools 按需搜索并揭示未常驻工具",
    icon: "ViewTrace",
    sectionId: "agent",
  },
  mobile: {
    name: "手机操控",
    subtitle: "驱动安卓无障碍与屏幕交互自动化",
    icon: "Terminal",
    sectionId: "auto_use",
  },
  web_search_api: {
    name: "联网搜索",
    subtitle: "检索实时网页与新闻资讯",
    icon: "Search",
    sectionId: "search",
  },
  vercel_gateway: {
    name: "Vercel 网关",
    subtitle: "通过 Vercel AI Gateway 扩展模型与网页能力",
    icon: "Browser",
    sectionId: "search",
  },
  moegirl: {
    name: "萌娘百科",
    subtitle: "检索萌娘百科二次元词条与正文",
    icon: "Knowledge",
    sectionId: "search",
  },
  google: {
    name: "网页检索",
    subtitle: "通用网页搜索与摘要提取",
    icon: "Search",
    sectionId: "search",
  },
  hanime: {
    name: "动漫番剧检索",
    subtitle: "检索番剧条目与详情信息",
    icon: "Video",
    sectionId: "search",
  },
  webgrab: {
    name: "网页抓取",
    subtitle: "抓取并清洗指定 URL 正文内容",
    icon: "OpenExternal",
    sectionId: "search",
  },
  knowledge: {
    name: "知识库",
    subtitle: "在已绑定的本地知识库中执行语义与全文检索",
    icon: "Knowledge",
    sectionId: "knowledge",
  },
  workenv: {
    name: "工作环境与文件",
    subtitle: "读写工作区文件、检索代码与执行 Shell 命令",
    icon: "WorkEnv",
    sectionId: "workenv",
  },
  image: {
    name: "生图工具",
    subtitle: "调用通用生图模型生成图片",
    icon: "Image",
    sectionId: "image",
  },
  image_advanced: {
    name: "高级生图工具",
    subtitle: "使用独立图像协议或 ComfyUI 工作流生图",
    icon: "Creation",
    sectionId: "image",
  },
  video_generation: {
    name: "视频生成工具",
    subtitle: "创建视频生成任务并查询进度",
    icon: "Video",
    sectionId: "video",
  },
  memory: {
    name: "长期记忆",
    subtitle: "读取、写入与检索全局与工作区记忆文件",
    icon: "Memory",
    sectionId: "memory",
  },
  skill: {
    name: "技能目录",
    subtitle: "按需发现并加载 SKILL.md 技能指导文档",
    icon: "Skill",
    sectionId: "skill",
  },
  agent: {
    name: "子代理协作",
    subtitle: "派发独立子代理并发执行复杂任务",
    icon: "Agent",
    sectionId: "agent",
  },
  session: {
    name: "会话检索",
    subtitle: "跨会话检索与回顾历史消息上下文",
    icon: "Chat",
    sectionId: "agent",
  },
  context_view: {
    name: "上下文视图",
    subtitle: "查看工作区文件目录与当前上下文预算",
    icon: "Code",
    sectionId: "agent",
  },
  job: {
    name: "后台任务",
    subtitle: "管理并查询长时间运行的后台命令与进程",
    icon: "BackgroundCenter",
    sectionId: "agent",
  },
  interaction: {
    name: "交互提问",
    subtitle: "在执行关键决策前向用户发起结构化确认",
    icon: "Preference",
    sectionId: "agent",
  },
  goal: {
    name: "长期目标",
    subtitle: "维护当前会话的阶段目标与完成度检查",
    icon: "ViewStats",
    sectionId: "agent",
  },
  todo: {
    name: "任务清单",
    subtitle: "记录与更新当前会话的待办进度列表",
    icon: "Copied",
    sectionId: "agent",
  },
  schedule: {
    name: "定时自动化",
    subtitle: "创建与管理定时 Cron 或轮次触发任务",
    icon: "Schedule",
    sectionId: "agent",
  },
  search: {
    name: "工具按需发现",
    subtitle: "允许模型通过 search_tools 按需揭示未常驻工具",
    icon: "ViewTrace",
    sectionId: "agent",
  },
  device: {
    name: "设备操控",
    subtitle: "访问宿主机设备级自动化能力",
    icon: "Terminal",
    sectionId: "auto_use",
  },
  browser: {
    name: "内置浏览器",
    subtitle: "驱动浏览器打开网页、截屏与交互操作",
    icon: "Browser",
    sectionId: "auto_use",
  },
  appconfig: {
    name: "应用配置",
    subtitle: "读写提供商、角色卡与全局应用配置",
    icon: "ConfigBox",
    sectionId: "app_config",
  },
};

/** 严格保留后端返回的 `item.group` 原值（保证与双核 `definitions_filtered` 100% 精确匹配），仅在缺失时按前缀兜底推断。 */
export function resolveToolGroupId(item: ToolCatalogItem): string {
  const raw = (item.group ?? "").trim();
  if (raw) return raw;
  const n = item.name.toLowerCase();
  if (n.startsWith("web_search")) return "web_search_api";
  if (n.startsWith("web_fetch") || n.startsWith("webgrab")) return "webgrab";
  if (n.startsWith("knowledge")) return "knowledge";
  if (n.startsWith("memory")) return "memory";
  if (n.startsWith("skill")) return "skill";
  if (n.startsWith("browser")) return "browser";
  if (n.startsWith("device") || n.startsWith("mobile")) return "device";
  if (n.startsWith("todo")) return "todo";
  if (n.startsWith("goal")) return "goal";
  if (n.startsWith("schedule") || n.startsWith("automation")) return "schedule";
  if (n.startsWith("subagent") || n.startsWith("agent")) return "agent";
  if (n.startsWith("job") || n.startsWith("process")) return "job";
  if (n.startsWith("ask_") || n.startsWith("interact")) return "interaction";
  if (n.startsWith("search_tools")) return "search";
  if (n.startsWith("image") || n.startsWith("generate_image")) return "image";
  if (n.startsWith("video") || n.startsWith("generate_video")) return "video_generation";
  if (n.startsWith("appconfig") || n.startsWith("config_")) return "appconfig";
  if (
    n.startsWith("read_") ||
    n.startsWith("write_") ||
    n.startsWith("edit_") ||
    n.startsWith("list_") ||
    n.startsWith("glob") ||
    n.startsWith("grep") ||
    n.startsWith("run_") ||
    n.startsWith("shell") ||
    n.startsWith("workenv")
  ) {
    return "workenv";
  }
  return "other";
}

export function getLocalToolGroupMeta(groupId: string): LocalToolGroupMeta {
  const hit = GROUP_META_MAP[groupId];
  if (hit) return { id: groupId, ...hit };
  return {
    id: groupId,
    name: groupId === "other" ? "扩展与自定义工具" : groupId,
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

/**
 * 将 `GET /api/v1/tools/catalog` 返回的扁平目录按安卓 `LocalToolSection` 分区与工具组聚合，
 * 过滤掉 MCP 工具（MCP 独立归入 MCP 页签），未知/插件组自动收口至「扩展工具」不丢失。
 */
export function groupLocalToolCatalog(catalog: ToolCatalogItem[]): GroupedToolSection[] {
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
      const tools = byGroup.get(gid);
      if (tools && tools.length > 0) {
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
