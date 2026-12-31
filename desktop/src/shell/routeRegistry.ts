import { hasNodeCapability, type NodeCapability } from "@/api/capabilities";
import { LOCAL_SIDECAR_NODE_ID } from "@/api/localSidecar";
import type { ServerInfoResponse } from "@/api/types";
import { isBrowserWebRuntime } from "@/api/webAuth";
import type { AppIconName } from "@/designsystem";
import type { AppPage, SettingsSectionId } from "@/store/navStore";

/** 仅独立/远端服务端节点具备安全中心（本机桌面 Sidecar 受管回环进程不动态注册该入口）。 */
export function isSecuritySectionAvailable(activeNodeId: string): boolean {
  return isBrowserWebRuntime() || activeNodeId !== LOCAL_SIDECAR_NODE_ID;
}

/**
 * 顶层页面统一路由注册表（对齐安卓 `AppDestination` 派发机制）：
 * 导航栏胶囊、左上角页签标题与预热入口全部由此单一真相源派发，严禁在页面组件内私写标题表。
 */
export interface AppRouteDescriptor {
  readonly id: AppPage;
  readonly navLabel: string;
  readonly title: string;
  readonly icon: AppIconName;
  /** 13px 字体下完整中文标签预估像素宽，用于顶部胶囊连续无裁切宽度插值 */
  readonly labelWidthPx: number;
  readonly isCenterHome?: boolean;
  readonly tooltip?: string;
  readonly requiredCapability?: NodeCapability;
}

export const APP_ROUTES: readonly AppRouteDescriptor[] = [
  { id: "chat", navLabel: "工作", title: "Mio", icon: "Work", labelWidthPx: 30 },
  {
    id: "pets",
    navLabel: "伙伴",
    title: "伙伴",
    icon: "Pets",
    labelWidthPx: 30,
    tooltip: "伙伴（左键打开 · 右键一键启停）",
  },
  { id: "home", navLabel: "主页", title: "主页", icon: "Home", labelWidthPx: 30, isCenterHome: true },
  {
    id: "creation",
    navLabel: "创作库",
    title: "创作库",
    icon: "Creation",
    labelWidthPx: 44,
    requiredCapability: "creation",
  },
  { id: "settings", navLabel: "设置", title: "设置", icon: "Settings", labelWidthPx: 30 },
];

export function getVisibleAppRoutes(serverInfo: ServerInfoResponse | null): readonly AppRouteDescriptor[] {
  if (!serverInfo) return APP_ROUTES;
  return APP_ROUTES.filter(
    (r) => !r.requiredCapability || hasNodeCapability(serverInfo, r.requiredCapability),
  );
}

const APP_ROUTE_MAP = new Map<AppPage, AppRouteDescriptor>(APP_ROUTES.map((r) => [r.id, r]));

export function getAppRoute(page: AppPage): AppRouteDescriptor {
  return APP_ROUTE_MAP.get(page) ?? APP_ROUTES[0];
}

export function getAppPageTitle(page: AppPage): string {
  return getAppRoute(page).title;
}

/**
 * 设置页唯一两级路由树注册表（1:1 对齐安卓 5 大分组，严禁三级嵌套）：
 * 一级分组：通用设置 / 服务配置 / 功能配置 / 应用数据 / 功能调试；
 * 二级业务页内部的多渠道或分层（如偏好 5 档、提供商 5 渠道、提示注入 2 档、工具集合 3 档）由右侧 `SettingsSubTabs` 承载。
 */
export interface SettingsRouteNode {
  readonly id: string;
  readonly label: string;
  readonly icon: AppIconName;
  readonly section?: SettingsSectionId;
  readonly requiredCapability?: NodeCapability;
  /** 顶部是否自带吸顶 `SettingsSubTabs` 分段栏（用于同步下方主从列表吸顶偏移） */
  readonly hasSubTabs?: boolean;
  /** 默认列表头 `+ 新建` / `+ 安装` 语义文案（聚合页可按当前激活子页签动态覆盖，就近呈现于列表头或空态卡） */
  readonly createLabel?: string;
  readonly children?: readonly SettingsRouteNode[];
}

export const SETTINGS_ROUTE_TREE: readonly SettingsRouteNode[] = [
  {
    id: "group_general",
    label: "通用设置",
    icon: "Settings",
    children: [
      { id: "preferences", label: "偏好设置", icon: "Preference", section: "preferences", hasSubTabs: true },
      { id: "global_config", label: "全局配置", icon: "ConfigBox", section: "global_config" },
    ],
  },
  {
    id: "group_service",
    label: "服务配置",
    icon: "Server",
    children: [
      {
        id: "nodes",
        label: "服务器节点",
        icon: "Server",
        section: "nodes",
        createLabel: "新建服务器节点",
      },
      {
        id: "security",
        label: "安全中心",
        icon: "Lock",
        section: "security",
      },
      {
        id: "assistants",
        label: "助手",
        icon: "Assistant",
        section: "assistants",
        createLabel: "新建助手",
      },
      {
        id: "providers",
        label: "提供商",
        icon: "Model",
        section: "providers",
        hasSubTabs: true,
        createLabel: "新建通用模型提供商",
      },
      {
        id: "prompts",
        label: "提示注入",
        icon: "Preset",
        section: "prompts",
        hasSubTabs: true,
        createLabel: "新建提示预设",
      },
    ],
  },
  {
    id: "group_feature",
    label: "功能配置",
    icon: "Plugin",
    children: [
      {
        id: "tools",
        label: "工具集合",
        icon: "Tool",
        section: "tools",
        hasSubTabs: true,
      },
      {
        id: "knowledge",
        label: "知识库",
        icon: "Knowledge",
        section: "knowledge",
        requiredCapability: "knowledge",
        createLabel: "新建知识库",
      },
      {
        id: "skills",
        label: "技能",
        icon: "Skill",
        section: "skills",
        requiredCapability: "skills",
        createLabel: "新建技能",
      },
      {
        id: "memory",
        label: "记忆",
        icon: "Memory",
        section: "memory",
        requiredCapability: "memory",
        createLabel: "新建记忆",
      },
      {
        id: "automation",
        label: "自动化",
        icon: "Automation",
        section: "automation",
        requiredCapability: "automation",
        createLabel: "新建自动化任务",
      },
      {
        id: "container",
        label: "Linux 容器",
        icon: "Container",
        section: "container",
        requiredCapability: "linux_container",
        createLabel: "新建容器",
      },
    ],
  },
  {
    id: "group_data",
    label: "应用数据",
    icon: "Database",
    children: [
      { id: "data_backup", label: "数据与备份", icon: "Database", section: "data_backup" },
      {
        id: "media",
        label: "媒体中转与管理",
        icon: "Storage",
        section: "media",
        requiredCapability: "media",
      },
    ],
  },
  {
    id: "group_debug",
    label: "功能调试",
    icon: "Debug",
    children: [
      {
        id: "netcapture",
        label: "网络抓包",
        icon: "Heartbeat",
        section: "netcapture",
      },
      { id: "logs", label: "运行日志", icon: "Debug", section: "logs" },
    ],
  },
];

const SETTINGS_SECTION_MAP = new Map<SettingsSectionId, SettingsRouteNode>();

(function indexTree(nodes: readonly SettingsRouteNode[]) {
  for (const node of nodes) {
    if (node.section) SETTINGS_SECTION_MAP.set(node.section, node);
    if (node.children) indexTree(node.children);
  }
})(SETTINGS_ROUTE_TREE);

export function findSettingsSectionMeta(section: SettingsSectionId): SettingsRouteNode | undefined {
  return SETTINGS_SECTION_MAP.get(section);
}

export function findSettingsSectionLabel(section: SettingsSectionId): string {
  return SETTINGS_SECTION_MAP.get(section)?.label ?? "";
}

export function getSettingsCreateLabel(section: SettingsSectionId): string | undefined {
  return SETTINGS_SECTION_MAP.get(section)?.createLabel;
}

export function sectionHasSubTabs(section: SettingsSectionId): boolean {
  return Boolean(SETTINGS_SECTION_MAP.get(section)?.hasSubTabs);
}
