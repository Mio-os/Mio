import { create } from "zustand";

export type AppPage = "chat" | "home" | "pets" | "creation" | "settings";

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
  settingsSection: SettingsSectionId;
  setActivePage: (page: AppPage) => void;
  toggleDockPage: (page: Exclude<AppPage, "chat">) => void;
  setSettingsSection: (section: SettingsSectionId) => void;
  openSettingsSection: (section: SettingsJumpTarget) => void;
}

export const useNavStore = create<NavState>((set) => ({
  activePage: "chat",
  settingsSection: "appearance_theme",

  setActivePage: (activePage) => set({ activePage }),

  toggleDockPage: (page) =>
    set((s) => ({
      activePage: s.activePage === page ? "chat" : page,
    })),

  setSettingsSection: (settingsSection) => set({ settingsSection }),

  openSettingsSection: (section) =>
    set({ activePage: "settings", settingsSection: resolveSectionTarget(section) }),
}));
