import { create } from "zustand";

const KEY_SIDEBAR_W = "mio.desktop.layout.sidebarWidth.v1";
const KEY_SETTINGS_NAV_W = "mio.desktop.layout.settingsNavWidth.v1";
const KEY_SETTINGS_NAV_COLLAPSED = "mio.desktop.layout.settingsNavCollapsed.v1";
const KEY_INSPECTOR_W = "mio.desktop.layout.inspectorWidth.v1";
const KEY_CHAT_COLUMN_W = "mio.desktop.layout.chatColumnWidth.v1";
const KEY_PAGE_COLUMN_W = "mio.desktop.layout.pageColumnWidth.v1";

export const SIDEBAR_MIN_W = 216;
export const SIDEBAR_DEFAULT_W = 268;
export const SIDEBAR_MAX_W = 440;

export const SETTINGS_NAV_MIN_W = 184;
export const SETTINGS_NAV_DEFAULT_W = 228;
export const SETTINGS_NAV_MAX_W = 360;
export const SETTINGS_NAV_COLLAPSED_W = 60;

export const INSPECTOR_MIN_W = 260;
export const INSPECTOR_DEFAULT_W = 320;
export const INSPECTOR_MAX_W = 480;

export const CHAT_COLUMN_MIN_W = 520;
export const CHAT_COLUMN_MAX_W = 1920;

export const PAGE_COLUMN_MIN_W = 600;
export const PAGE_COLUMN_MAX_W = 1920;

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, Math.round(v)));
}

function readNum(key: string, fallback: number, min: number, max: number): number {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    const n = Number(raw);
    return Number.isFinite(n) ? clamp(n, min, max) : fallback;
  } catch {
    return fallback;
  }
}

function readOptionalNum(key: string, min: number, max: number): number | null {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    const n = Number(raw);
    return Number.isFinite(n) ? clamp(n, min, max) : null;
  } catch {
    return null;
  }
}

function readBool(key: string, fallback: boolean): boolean {
  try {
    const raw = localStorage.getItem(key);
    if (raw === "true") return true;
    if (raw === "false") return false;
    return fallback;
  } catch {
    return fallback;
  }
}

function applyColumnCss(cssVar: string, width: number | null) {
  if (typeof document === "undefined") return;
  const root = document.documentElement;
  if (width == null) {
    root.style.removeProperty(cssVar);
  } else {
    root.style.setProperty(cssVar, `min(100%, ${width}px)`);
  }
}

interface LayoutState {
  sidebarWidth: number;
  settingsNavWidth: number;
  /** 设置左侧导航是否收折为极简图标窄条 */
  settingsNavCollapsed: boolean;
  inspectorWidth: number;
  /** 用户拖拽自定义的聊天正文列宽（px），null 表示使用默认自适应宽距 */
  chatColumnWidth: number | null;
  /** 用户拖拽自定义的设置/主页/创作/伙伴页面内容列宽（px），null 表示使用默认自适应宽距 */
  pageColumnWidth: number | null;
  setSidebarWidth: (width: number) => void;
  resetSidebarWidth: () => void;
  setSettingsNavWidth: (width: number) => void;
  resetSettingsNavWidth: () => void;
  setSettingsNavCollapsed: (collapsed: boolean) => void;
  toggleSettingsNavCollapsed: () => void;
  setInspectorWidth: (width: number) => void;
  resetInspectorWidth: () => void;
  setChatColumnWidth: (width: number) => void;
  resetChatColumnWidth: () => void;
  setPageColumnWidth: (width: number) => void;
  resetPageColumnWidth: () => void;
  syncDocument: () => void;
}

export const useLayoutStore = create<LayoutState>((set, get) => ({
  sidebarWidth: readNum(KEY_SIDEBAR_W, SIDEBAR_DEFAULT_W, SIDEBAR_MIN_W, SIDEBAR_MAX_W),
  settingsNavWidth: readNum(
    KEY_SETTINGS_NAV_W,
    SETTINGS_NAV_DEFAULT_W,
    SETTINGS_NAV_MIN_W,
    SETTINGS_NAV_MAX_W,
  ),
  settingsNavCollapsed: readBool(KEY_SETTINGS_NAV_COLLAPSED, false),
  inspectorWidth: readNum(KEY_INSPECTOR_W, INSPECTOR_DEFAULT_W, INSPECTOR_MIN_W, INSPECTOR_MAX_W),
  chatColumnWidth: readOptionalNum(KEY_CHAT_COLUMN_W, CHAT_COLUMN_MIN_W, CHAT_COLUMN_MAX_W),
  pageColumnWidth: readOptionalNum(KEY_PAGE_COLUMN_W, PAGE_COLUMN_MIN_W, PAGE_COLUMN_MAX_W),

  setSidebarWidth(width) {
    const maxAllowed =
      typeof window !== "undefined"
        ? Math.min(SIDEBAR_MAX_W, Math.max(SIDEBAR_MIN_W, Math.floor(window.innerWidth * 0.42)))
        : SIDEBAR_MAX_W;
    const next = clamp(width, SIDEBAR_MIN_W, maxAllowed);
    localStorage.setItem(KEY_SIDEBAR_W, String(next));
    set({ sidebarWidth: next });
  },

  resetSidebarWidth() {
    localStorage.setItem(KEY_SIDEBAR_W, String(SIDEBAR_DEFAULT_W));
    set({ sidebarWidth: SIDEBAR_DEFAULT_W });
  },

  setSettingsNavWidth(width) {
    const maxAllowed =
      typeof window !== "undefined"
        ? Math.min(
            SETTINGS_NAV_MAX_W,
            Math.max(SETTINGS_NAV_MIN_W, Math.floor(window.innerWidth * 0.36)),
          )
        : SETTINGS_NAV_MAX_W;
    const next = clamp(width, SETTINGS_NAV_MIN_W, maxAllowed);
    localStorage.setItem(KEY_SETTINGS_NAV_W, String(next));
    set({ settingsNavWidth: next });
  },

  resetSettingsNavWidth() {
    localStorage.setItem(KEY_SETTINGS_NAV_W, String(SETTINGS_NAV_DEFAULT_W));
    set({ settingsNavWidth: SETTINGS_NAV_DEFAULT_W });
  },

  setSettingsNavCollapsed(collapsed) {
    localStorage.setItem(KEY_SETTINGS_NAV_COLLAPSED, String(collapsed));
    set({ settingsNavCollapsed: collapsed });
  },

  toggleSettingsNavCollapsed() {
    const next = !get().settingsNavCollapsed;
    localStorage.setItem(KEY_SETTINGS_NAV_COLLAPSED, String(next));
    set({ settingsNavCollapsed: next });
  },

  setInspectorWidth(width) {
    const maxAllowed =
      typeof window !== "undefined"
        ? Math.min(INSPECTOR_MAX_W, Math.max(INSPECTOR_MIN_W, Math.floor(window.innerWidth * 0.42)))
        : INSPECTOR_MAX_W;
    const next = clamp(width, INSPECTOR_MIN_W, maxAllowed);
    localStorage.setItem(KEY_INSPECTOR_W, String(next));
    set({ inspectorWidth: next });
  },

  resetInspectorWidth() {
    localStorage.setItem(KEY_INSPECTOR_W, String(INSPECTOR_DEFAULT_W));
    set({ inspectorWidth: INSPECTOR_DEFAULT_W });
  },

  setChatColumnWidth(width) {
    const next = clamp(width, CHAT_COLUMN_MIN_W, CHAT_COLUMN_MAX_W);
    localStorage.setItem(KEY_CHAT_COLUMN_W, String(next));
    applyColumnCss("--mio-chat-column", next);
    set({ chatColumnWidth: next });
  },

  resetChatColumnWidth() {
    localStorage.removeItem(KEY_CHAT_COLUMN_W);
    applyColumnCss("--mio-chat-column", null);
    set({ chatColumnWidth: null });
  },

  setPageColumnWidth(width) {
    const next = clamp(width, PAGE_COLUMN_MIN_W, PAGE_COLUMN_MAX_W);
    localStorage.setItem(KEY_PAGE_COLUMN_W, String(next));
    applyColumnCss("--mio-page-column", next);
    set({ pageColumnWidth: next });
  },

  resetPageColumnWidth() {
    localStorage.removeItem(KEY_PAGE_COLUMN_W);
    applyColumnCss("--mio-page-column", null);
    set({ pageColumnWidth: null });
  },

  syncDocument() {
    applyColumnCss("--mio-chat-column", get().chatColumnWidth);
    applyColumnCss("--mio-page-column", get().pageColumnWidth);
  },
}));
