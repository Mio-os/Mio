import { create } from "zustand";

const KEY_SIDEBAR_W = "mio.desktop.layout.sidebarWidth.v1";
const KEY_INSPECTOR_W = "mio.desktop.layout.inspectorWidth.v1";

export const SIDEBAR_MIN_W = 216;
export const SIDEBAR_DEFAULT_W = 268;
export const SIDEBAR_MAX_W = 440;

export const INSPECTOR_MIN_W = 260;
export const INSPECTOR_DEFAULT_W = 320;
export const INSPECTOR_MAX_W = 480;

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

interface LayoutState {
  sidebarWidth: number;
  inspectorWidth: number;
  setSidebarWidth: (width: number) => void;
  resetSidebarWidth: () => void;
  setInspectorWidth: (width: number) => void;
  resetInspectorWidth: () => void;
}

export const useLayoutStore = create<LayoutState>((set) => ({
  sidebarWidth: readNum(KEY_SIDEBAR_W, SIDEBAR_DEFAULT_W, SIDEBAR_MIN_W, SIDEBAR_MAX_W),
  inspectorWidth: readNum(KEY_INSPECTOR_W, INSPECTOR_DEFAULT_W, INSPECTOR_MIN_W, INSPECTOR_MAX_W),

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
}));
