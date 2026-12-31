import { create } from "zustand";
import type { AppIconName } from "@/designsystem";

export type AppPage = "chat" | "home" | "pets" | "creation" | "settings";
export type SessionViewMode = "chat" | "observer" | "trace" | "stats";
export type ChatTopPopover = "view" | "config" | "bg" | null;

export interface SessionViewDescriptor {
  readonly id: SessionViewMode;
  readonly label: string;
  readonly icon: AppIconName;
}

/** 工作页 4 个子视图唯一元数据表（顶栏图标切换与工作视图菜单共用）。 */
export const SESSION_VIEW_ROUTES: readonly SessionViewDescriptor[] = [
  { id: "chat", label: "对话", icon: "ViewChat" },
  { id: "observer", label: "实况", icon: "ViewObserver" },
  { id: "trace", label: "轨迹", icon: "ViewTrace" },
  { id: "stats", label: "统计", icon: "ViewStats" },
];

/**
 * 设置页唯一两级路由 ID（精炼收敛版，1:1 对齐安卓 5 大分组且剔除过薄单页）：
 * 1. 通用设置：preferences（含外观明暗/材质/主题/聊天/布局/通用/调试）/ global_config
 * 2. 服务配置：nodes / assistants / providers / prompts
 * 3. 功能配置：tools / knowledge / skills / memory / automation / container
 * 4. 应用数据：data_backup / media
 * 5. 功能调试：netcapture / logs
 */
export type SettingsSectionId =
  | "preferences"
  | "global_config"
  | "nodes"
  | "security"
  | "assistants"
  | "providers"
  | "prompts"
  | "tools"
  | "knowledge"
  | "skills"
  | "memory"
  | "automation"
  | "container"
  | "data_backup"
  | "media"
  | "netcapture"
  | "logs";

/** 外部页面深链跳转目标（兼容各渠道/子页签直达，自动映射到两级 section + subTab）。 */
export type SettingsJumpTarget =
  | SettingsSectionId
  | "color_mode"
  | "appearance"
  | "appearance_theme"
  | "appearance_surface"
  | "appearance_bg"
  | "appearance_font"
  | "chat_prefs"
  | "chat_render"
  | "chat_display"
  | "chat_behavior"
  | "providers_general"
  | "providers_image"
  | "providers_asr"
  | "providers_tts"
  | "providers_video"
  | "prompts_presets"
  | "prompts_regex"
  | "tools_catalog"
  | "tools_mcp"
  | "tools_search"
  | "tools_plugins";

function resolveSectionTarget(target: SettingsJumpTarget): {
  section: SettingsSectionId;
  subTab: string | null;
} {
  switch (target) {
    case "color_mode":
    case "appearance":
    case "appearance_theme":
    case "appearance_surface":
    case "appearance_bg":
    case "appearance_font":
      return { section: "preferences", subTab: "visual" };
    case "chat_prefs":
    case "chat_render":
    case "chat_display":
    case "chat_behavior":
      return { section: "preferences", subTab: "chat" };
    case "providers_general":
      return { section: "providers", subTab: "general" };
    case "providers_image":
      return { section: "providers", subTab: "image" };
    case "providers_asr":
      return { section: "providers", subTab: "asr" };
    case "providers_tts":
      return { section: "providers", subTab: "tts" };
    case "providers_video":
      return { section: "providers", subTab: "video" };
    case "prompts_presets":
      return { section: "prompts", subTab: "presets" };
    case "prompts_regex":
      return { section: "prompts", subTab: "regex" };
    case "tools_catalog":
      return { section: "tools", subTab: "local" };
    case "tools_mcp":
      return { section: "tools", subTab: "mcp" };
    case "tools_search":
      return { section: "tools", subTab: "search" };
    case "tools_plugins":
      return { section: "tools", subTab: "plugins" };
    default:
      return { section: target, subTab: null };
  }
}

interface NavState {
  activePage: AppPage;
  sessionViewMode: SessionViewMode;
  chatTopPopover: ChatTopPopover;
  settingsSection: SettingsSectionId;
  /** 二级聚合页初始/深链子页签（如 providers -> image / tools -> mcp / preferences -> visual） */
  settingsSubTab: string | null;
  setActivePage: (page: AppPage) => void;
  setSessionViewMode: (mode: SessionViewMode) => void;
  setChatTopPopover: (popover: ChatTopPopover) => void;
  toggleDockPage: (page: Exclude<AppPage, "chat">) => void;
  setSettingsSection: (section: SettingsSectionId, subTab?: string | null) => void;
  openSettingsSection: (section: SettingsJumpTarget) => void;
}

export const useNavStore = create<NavState>((set) => ({
  activePage: "chat",
  sessionViewMode: "chat",
  chatTopPopover: null,
  settingsSection: "preferences",
  settingsSubTab: null,

  setActivePage: (activePage) => set({ activePage, chatTopPopover: null }),

  setSessionViewMode: (sessionViewMode) => set({ sessionViewMode }),

  setChatTopPopover: (chatTopPopover) => set({ chatTopPopover }),

  toggleDockPage: (page) =>
    set((s) => ({
      activePage: s.activePage === page ? "chat" : page,
      chatTopPopover: null,
    })),

  setSettingsSection: (settingsSection, subTab = null) =>
    set({ settingsSection, settingsSubTab: subTab }),

  openSettingsSection: (target) => {
    const resolved = resolveSectionTarget(target);
    set({
      activePage: "settings",
      chatTopPopover: null,
      settingsSection: resolved.section,
      settingsSubTab: resolved.subTab,
    });
  },
}));
