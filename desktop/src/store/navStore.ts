import { create } from "zustand";

export type AppPage = "chat" | "home" | "pets" | "creation" | "settings";
export type SessionViewMode = "chat" | "observer" | "trace" | "stats";
export type ChatTopPopover = "view" | "config" | "bg" | null;

export type SettingsSectionId =
  | "appearance_theme"
  | "appearance_surface"
  | "appearance_bg"
  | "appearance_font"
  | "chat_render"
  | "chat_display"
  | "chat_behavior"
  | "global_config"
  | "nodes"
  | "providers_general"
  | "providers_image"
  | "providers_asr"
  | "providers_tts"
  | "providers_video"
  | "assistants"
  | "prompts_presets"
  | "prompts_regex"
  | "tools_mcp"
  | "tools_catalog"
  | "tools_search"
  | "tools_plugins"
  | "skills"
  | "knowledge"
  | "memory"
  | "workenv"
  | "automation"
  | "data_backup"
  | "media"
  | "netcapture"
  | "logs";

export type SettingsJumpTarget =
  | SettingsSectionId
  | "appearance"
  | "chat_prefs"
  | "providers"
  | "prompts"
  | "tools";

function resolveSectionTarget(target: SettingsJumpTarget): SettingsSectionId {
  switch (target) {
    case "appearance":
      return "appearance_theme";
    case "chat_prefs":
      return "chat_render";
    case "providers":
      return "providers_general";
    case "prompts":
      return "prompts_presets";
    case "tools":
      return "tools_mcp";
    default:
      return target;
  }
}

interface NavState {
  activePage: AppPage;
  sessionViewMode: SessionViewMode;
  chatTopPopover: ChatTopPopover;
  settingsSection: SettingsSectionId;
  setActivePage: (page: AppPage) => void;
  setSessionViewMode: (mode: SessionViewMode) => void;
  setChatTopPopover: (popover: ChatTopPopover) => void;
  toggleDockPage: (page: Exclude<AppPage, "chat">) => void;
  setSettingsSection: (section: SettingsSectionId) => void;
  openSettingsSection: (section: SettingsJumpTarget) => void;
}

export const useNavStore = create<NavState>((set) => ({
  activePage: "chat",
  sessionViewMode: "chat",
  chatTopPopover: null,
  settingsSection: "appearance_theme",

  setActivePage: (activePage) => set({ activePage, chatTopPopover: null }),

  setSessionViewMode: (sessionViewMode) => set({ sessionViewMode }),

  setChatTopPopover: (chatTopPopover) => set({ chatTopPopover }),

  toggleDockPage: (page) =>
    set((s) => ({
      activePage: s.activePage === page ? "chat" : page,
      chatTopPopover: null,
    })),

  setSettingsSection: (settingsSection) => set({ settingsSection }),

  openSettingsSection: (section) =>
    set({
      activePage: "settings",
      chatTopPopover: null,
      settingsSection: resolveSectionTarget(section),
    }),
}));
