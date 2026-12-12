import type { NodeCapability } from "@/api/capabilities";
import type { AppIconName } from "@/designsystem/icons/AppIcons";
import type { AppPage, SettingsSectionId } from "@/store/navStore";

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
  { id: "creation", navLabel: "创作库", title: "创作库", icon: "Creation", labelWidthPx: 44 },
  { id: "settings", navLabel: "设置", title: "设置", icon: "Settings", labelWidthPx: 30 },
];

const APP_ROUTE_MAP = new Map<AppPage, AppRouteDescriptor>(APP_ROUTES.map((r) => [r.id, r]));

export function getAppRoute(page: AppPage): AppRouteDescriptor {
  return APP_ROUTE_MAP.get(page) ?? APP_ROUTES[0];
}

export function getAppPageTitle(page: AppPage): string {
  return getAppRoute(page).title;
}

/**
 * 设置页嵌套路由树唯一注册表：
 * 统一承载节点 ID、中文标题、标准图标、能力显隐门槛与右上角 `+` 新建文案，消除多处分散常量。
 */
export interface SettingsRouteNode {
  readonly id: string;
  readonly label: string;
  readonly icon: AppIconName;
  readonly section?: SettingsSectionId;
  readonly requiredCapability?: NodeCapability;
  /** 若当前子页支持右上角统一 `+` 新建胶囊，声明其按钮文案 */
  readonly createLabel?: string;
  readonly children?: readonly SettingsRouteNode[];
}

export const SETTINGS_ROUTE_TREE: readonly SettingsRouteNode[] = [
  {
    id: "group_appearance",
    label: "外观",
    icon: "Preference",
    children: [
      {
        id: "appearance_theme",
        label: "主题配色",
        icon: "Theme",
        section: "appearance_theme",
        createLabel: "新建自定义主题",
      },
      { id: "appearance_surface", label: "明暗与材质", icon: "Light", section: "appearance_surface" },
      { id: "appearance_bg", label: "聊天背景", icon: "Image", section: "appearance_bg" },
      { id: "appearance_font", label: "字体排版", icon: "Edit", section: "appearance_font" },
    ],
  },
  {
    id: "group_chat",
    label: "聊天",
    icon: "Chat",
    children: [
      { id: "chat_render", label: "内容渲染", icon: "Code", section: "chat_render" },
      { id: "chat_display", label: "消息展示", icon: "ViewChat", section: "chat_display" },
      { id: "chat_behavior", label: "交互与动效", icon: "Thinking", section: "chat_behavior" },
    ],
  },
  {
    id: "global_config",
    label: "通用与启动",
    icon: "ConfigBox",
    section: "global_config",
  },
  {
    id: "group_services",
    label: "服务与模型",
    icon: "Server",
    children: [
      { id: "nodes", label: "服务器节点", icon: "Server", section: "nodes", createLabel: "新建服务器节点" },
      {
        id: "group_providers",
        label: "提供商",
        icon: "Model",
        children: [
          {
            id: "providers_general",
            label: "通用模型",
            icon: "Model",
            section: "providers_general",
            createLabel: "新建通用模型提供商",
          },
          {
            id: "providers_image",
            label: "图像生成",
            icon: "Image",
            section: "providers_image",
            requiredCapability: "creation",
            createLabel: "新建图像生成渠道",
          },
          {
            id: "providers_asr",
            label: "语音识别",
            icon: "Heartbeat",
            section: "providers_asr",
            requiredCapability: "voice",
            createLabel: "新建语音识别渠道",
          },
          {
            id: "providers_tts",
            label: "语音合成",
            icon: "Chat",
            section: "providers_tts",
            requiredCapability: "voice",
            createLabel: "新建语音合成渠道",
          },
          {
            id: "providers_video",
            label: "视频生成",
            icon: "Video",
            section: "providers_video",
            requiredCapability: "creation",
            createLabel: "新建视频生成渠道",
          },
        ],
      },
      { id: "assistants", label: "角色卡", icon: "Assistant", section: "assistants", createLabel: "新建角色卡" },
      {
        id: "group_prompts",
        label: "提示注入",
        icon: "Preset",
        children: [
          {
            id: "prompts_presets",
            label: "提示预设",
            icon: "Preset",
            section: "prompts_presets",
            createLabel: "新建提示预设",
          },
          {
            id: "prompts_regex",
            label: "显示正则",
            icon: "Layers",
            section: "prompts_regex",
            createLabel: "新建显示正则",
          },
        ],
      },
    ],
  },
  {
    id: "group_capabilities",
    label: "能力与扩展",
    icon: "Plugin",
    children: [
      {
        id: "group_tools",
        label: "工具与 MCP",
        icon: "Tool",
        children: [
          {
            id: "tools_mcp",
            label: "MCP 服务",
            icon: "Plugin",
            section: "tools_mcp",
            createLabel: "新建 MCP 服务",
          },
          { id: "tools_catalog", label: "本地工具", icon: "Tool", section: "tools_catalog" },
          {
            id: "tools_search",
            label: "联网搜索",
            icon: "Browser",
            section: "tools_search",
            requiredCapability: "web_search",
            createLabel: "新建搜索引擎",
          },
          {
            id: "tools_plugins",
            label: "插件管理",
            icon: "Layers",
            section: "tools_plugins",
            requiredCapability: "plugins",
            createLabel: "安装插件",
          },
        ],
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
        id: "knowledge",
        label: "知识库",
        icon: "Knowledge",
        section: "knowledge",
        requiredCapability: "knowledge",
        createLabel: "新建知识库",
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
        id: "workenv",
        label: "工作环境",
        icon: "WorkEnv",
        section: "workenv",
        requiredCapability: "workenv",
        createLabel: "新建脚本容器",
      },
      {
        id: "automation",
        label: "自动化",
        icon: "Automation",
        section: "automation",
        requiredCapability: "automation",
        createLabel: "新建自动化任务",
      },
    ],
  },
  {
    id: "group_data",
    label: "数据与媒体",
    icon: "Database",
    children: [
      { id: "data_backup", label: "数据与备份", icon: "Database", section: "data_backup" },
      { id: "media", label: "媒体中转与管理", icon: "Storage", section: "media", requiredCapability: "media" },
    ],
  },
  {
    id: "group_debug",
    label: "调试与诊断",
    icon: "Debug",
    children: [
      { id: "netcapture", label: "网络抓包", icon: "Heartbeat", section: "netcapture" },
      { id: "logs", label: "运行日志与调试", icon: "Debug", section: "logs" },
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
