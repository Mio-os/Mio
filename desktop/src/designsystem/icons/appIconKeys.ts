/**
 * 全站 106 个语义图标槽位唯一真源（零运行时依赖叶子文件，供 `AppIcons`、`StylePackIconPack`、校验器与门禁共享，保持 0 环 DAG）。
 * 零 L2A 默认矢量回退：所有风格包必须 100% 自主提供全套 106 枚图标组件。
 */
export const APP_ICON_KEYS = Object.freeze([
  // 顶层页面导航 & 返回
  "Back",
  "Work",
  "Home",
  "Pets",
  "Creation",
  "Settings",
  "Video",

  // 工作区与目录
  "Workspace",
  "WorkspaceOpen",

  // 聊天顶栏与工作台
  "SidebarToggle",
  "ViewChat",
  "ViewObserver",
  "ViewTrace",
  "ViewStats",
  "ConfigBox",
  "BackgroundCenter",
  "InspectorToggle",
  "NewChat",
  "Add",
  "Minus",
  "MoreVertical",
  "Search",
  "Close",
  "Layers",
  "OpenExternal",
  "Browser",

  // 外观与主题
  "Preference",
  "Theme",
  "Light",
  "Dark",
  "System",

  // 节点与连接
  "Server",
  "Online",
  "Offline",
  "Heartbeat",
  "Refresh",
  "Save",

  // 权限与子代理
  "Agent",
  "Permission",
  "ShieldReadOnly",
  "ShieldAuto",
  "ShieldFull",

  // 设置分组与能力入口
  "User",
  "Key",
  "Plugin",
  "Preset",
  "Knowledge",
  "Skill",
  "Memory",
  "Container",
  "Automation",
  "Schedule",
  "ContextCompress",
  "Database",
  "Storage",
  "Usage",
  "Debug",
  "Export",
  "Import",

  // 聊天与输入区
  "Chat",
  "Assistant",
  "CharacterCard",
  "Model",
  "Attach",
  "Image",
  "Send",
  "Stop",
  "Copy",
  "Copied",
  "Regenerate",
  "Edit",
  "Delete",
  "Branch",
  "ResetAfter",
  "Todo",
  "Goal",
  "Promote",
  "Demote",
  "Mic",
  "MicOff",
  "Speak",
  "BatchSelect",
  "Pin",
  "Unpin",
  "JumpToBottom",

  // 过程时间线与工具
  "Thinking",
  "Tool",
  "ToolGoogle",
  "ToolWebFetch",
  "ToolDevice",
  "ContainerInfo",
  "SettingsUi",
  "Terminal",
  "Code",
  "Loading",
  "ChevronDown",
  "ChevronLeft",
  "ChevronRight",
  "ChevronsUpDown",
  "WindowMaximize",
  "WindowRestore",
  "Lock",
  "Unlock",
  "LogOut",
  "Eye",
  "EyeOff",
] as const);

export type AppIconKey = (typeof APP_ICON_KEYS)[number];
export type AppIconName = AppIconKey;
