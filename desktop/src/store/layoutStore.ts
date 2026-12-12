import { create } from "zustand";

const KEY_SIDEBAR_W = "mio.desktop.layout.sidebarWidth.v1";
const KEY_INSPECTOR_W = "mio.desktop.layout.inspectorWidth.v1";
const KEY_CHAT_COLUMN_W = "mio.desktop.layout.chatColumnWidth.v1";

export const SIDEBAR_MIN_W = 216;
export const SIDEBAR_DEFAULT_W = 268;
export const SIDEBAR_MAX_W = 440;

export const INSPECTOR_MIN_W = 260;
export const INSPECTOR_DEFAULT_W = 320;
export const INSPECTOR_MAX_W = 480;

export const CHAT_COLUMN_MIN_W = 520;
export const CHAT_COLUMN_MAX_W = 1920;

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

function applyChatColumnCss(width: number | null) {
  if (typeof document === "undefined") return;
  const root = document.documentElement;
  if (width == null) {
    root.style.removeProperty("--mio-chat-column");
  } else {
    root.style.setProperty("--mio-chat-column", `min(100%, ${width}px)`);
  }
}

interface LayoutState {
  sidebarWidth: number;
  inspectorWidth: number;
  /** 用户拖拽自定义的聊天正文列宽（px），null 表示使用默认自适应宽距 */
  chatColumnWidth: number | null;
  setSidebarWidth: (width: number) => void;
  resetSidebarWidth: () => void;
  setInspectorWidth: (width: number) => void;
  resetInspectorWidth: () => void;
  setChatColumnWidth: (width: number) => void;
  resetChatColumnWidth: () => void;
  syncDocument: () => void;
}

export const useLayoutStore = create<LayoutState>((set, get) => ({
  sidebarWidth: readNum(KEY_SIDEBAR_W, SIDEBAR_DEFAULT_W, SIDEBAR_MIN_W, SIDEBAR_MAX_W),
  inspectorWidth: readNum(KEY_INSPECTOR_W, INSPECTOR_DEFAULT_W, INSPECTOR_MIN_W, INSPECTOR_MAX_W),
  chatColumnWidth: readOptionalNum(KEY_CHAT_COLUMN_W, CHAT_COLUMN_MIN_W, CHAT_COLUMN_MAX_W),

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
    applyChatColumnCss(next);
    set({ chatColumnWidth: next });
  },

  resetChatColumnWidth() {
    localStorage.removeItem(KEY_CHAT_COLUMN_W);
    applyChatColumnCss(null);
    set({ chatColumnWidth: null });
  },

  syncDocument() {
    applyChatColumnCss(get().chatColumnWidth);
  },
}));
