import { create } from "zustand";

export type AppPage = "chat" | "home" | "pets" | "creation" | "settings";

export type SettingsSectionId =
  | "profile"
  | "appearance"
  | "global_config"
  | "nodes"
  | "providers"
  | "assistants"
  | "prompts"
  | "tools"
  | "knowledge"
  | "skills"
  | "memory"
  | "workenv"
  | "automation"
  | "permissions"
  | "data_backup"
  | "media"
  | "netcapture"
  | "logs";

interface NavState {
  activePage: AppPage;
  settingsSection: SettingsSectionId;
  setActivePage: (page: AppPage) => void;
  toggleDockPage: (page: Exclude<AppPage, "chat">) => void;
  setSettingsSection: (section: SettingsSectionId) => void;
  openSettingsSection: (section: SettingsSectionId) => void;
}

export const useNavStore = create<NavState>((set) => ({
  activePage: "chat",
  settingsSection: "appearance",

  setActivePage: (activePage) => set({ activePage }),

  toggleDockPage: (page) =>
    set((s) => ({
      activePage: s.activePage === page ? "chat" : page,
    })),

  setSettingsSection: (settingsSection) => set({ settingsSection }),

  openSettingsSection: (settingsSection) =>
    set({ activePage: "settings", settingsSection }),
}));
