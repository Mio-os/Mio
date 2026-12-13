import { create } from "zustand";
import {
  applyMioThemeToDocument,
  DEFAULT_STYLE_KIT_ID,
  DEFAULT_SURFACE_PACK_ID,
  isStyleKitId,
  isSurfacePackId,
  type ColorMode,
  type InkPackId,
  type M3SchemeVariant,
  type SavedCustomTheme,
  type StyleKitId,
  type SurfacePackId,
  type ThemePresetId,
} from "@/designsystem";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit";
const KEY_PRESET = "mio.desktop.theme.preset";
const KEY_MODE = "mio.desktop.theme.mode";
const KEY_SURFACE = "mio.desktop.theme.surface";
const KEY_INK_PACK = "mio.desktop.theme.inkPack";
const KEY_CUSTOM_SEED = "mio.desktop.theme.customSeed";
const KEY_M3_VARIANT = "mio.desktop.theme.m3Variant";
const KEY_SAVED_THEMES = "mio.desktop.theme.savedCustom";

function readStyleKit(): StyleKitId {
  const v = localStorage.getItem(KEY_STYLE_KIT);
  return isStyleKitId(v) ? v : DEFAULT_STYLE_KIT_ID;
}

function readPreset(): ThemePresetId {
  const v = localStorage.getItem(KEY_PRESET);
  if (v === "claude" || v === "macaron" || v === "pine_ink" || v === "inkstone") return v;
  return "claude";
}

function readMode(): ColorMode {
  const v = localStorage.getItem(KEY_MODE);
  if (v === "system" || v === "light" || v === "dark") return v;
  return "system";
}

function readSurfacePack(): SurfacePackId {
  const v = localStorage.getItem(KEY_SURFACE);
  return isSurfacePackId(v) ? v : DEFAULT_SURFACE_PACK_ID;
}

function readInkPack(): InkPackId {
  const v = localStorage.getItem(KEY_INK_PACK);
  if (v === "standard" || v === "sunset_silk" || v === "aurora_mist" || v === "jade_ink") {
    return v;
  }
  return "standard";
}

function readCustomSeed(): string | null {
  const v = localStorage.getItem(KEY_CUSTOM_SEED);
  return v && /^#[0-9a-fA-F]{6}$/.test(v) ? v : null;
}

function readVariant(): M3SchemeVariant {
  const v = localStorage.getItem(KEY_M3_VARIANT);
  if (
    v === "tonal_spot" ||
    v === "vibrant" ||
    v === "expressive" ||
    v === "fidelity" ||
    v === "neutral"
  ) {
    return v;
  }
  return "tonal_spot";
}

function readSavedThemes(): SavedCustomTheme[] {
  try {
    const raw = localStorage.getItem(KEY_SAVED_THEMES);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    return Array.isArray(arr) ? arr : [];
  } catch {
    return [];
  }
}

function resolveColorMode(mode: ColorMode): "light" | "dark" {
  if (mode === "dark") return "dark";
  if (mode === "light") return "light";
  if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
    return window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light";
  }
  return "light";
}

interface ThemeState {
  /** 第 1 层：界面风格骨相（决定外壳骨架、圆角刻度、动效与槽位空间拓扑） */
  styleKitId: StyleKitId;
  /** 第 2 层：表面材质包面料（决定光学模糊、细颗粒与发丝描边，兼容原 KEY_SURFACE 存储键） */
  surfacePackId: SurfacePackId;
  /** 第 3 层：配色方案、明暗模式与文字墨水 */
  presetId: ThemePresetId;
  colorMode: ColorMode;
  /** 响应系统明暗变化的最终解析态，全站组件（如画布渐变/壁纸遮罩）以此为唯一明暗真相源。 */
  resolvedMode: "light" | "dark";
  inkPackId: InkPackId;
  customSeedHex: string | null;
  m3Variant: M3SchemeVariant;
  savedCustomThemes: SavedCustomTheme[];
  setStyleKitId: (id: StyleKitId) => void;
  setSurfacePackId: (id: SurfacePackId) => void;
  setPresetId: (id: ThemePresetId) => void;
  setColorMode: (mode: ColorMode) => void;
  setInkPackId: (id: InkPackId) => void;
  setCustomTheme: (seedHex: string, variant?: M3SchemeVariant) => void;
  setM3Variant: (variant: M3SchemeVariant) => void;
  saveCustomTheme: (name: string, seedHex: string, variant: M3SchemeVariant) => void;
  deleteCustomTheme: (id: string) => void;
  syncDocument: () => void;
  reloadFromStorage: () => void;
}

function syncFromState(s: Pick<ThemeState, "presetId" | "colorMode" | "surfacePackId" | "customSeedHex" | "m3Variant" | "inkPackId" | "styleKitId">) {
  applyMioThemeToDocument(
    s.presetId,
    s.colorMode,
    s.surfacePackId,
    s.customSeedHex,
    s.m3Variant,
    s.inkPackId,
    s.styleKitId,
  );
}

export const useThemeStore = create<ThemeState>((set, get) => {
  const initialMode = readMode();
  return {
    styleKitId: readStyleKit(),
    surfacePackId: readSurfacePack(),
    presetId: readPreset(),
    colorMode: initialMode,
    resolvedMode: resolveColorMode(initialMode),
    inkPackId: readInkPack(),
    customSeedHex: readCustomSeed(),
    m3Variant: readVariant(),
    savedCustomThemes: readSavedThemes(),

    setStyleKitId(styleKitId) {
      localStorage.setItem(KEY_STYLE_KIT, styleKitId);
      set({ styleKitId });
      syncFromState(get());
    },

    setSurfacePackId(surfacePackId) {
      localStorage.setItem(KEY_SURFACE, surfacePackId);
      set({ surfacePackId });
      syncFromState(get());
    },

    setPresetId(presetId) {
      localStorage.setItem(KEY_PRESET, presetId);
      localStorage.removeItem(KEY_CUSTOM_SEED);
      set({ presetId, customSeedHex: null });
      syncFromState(get());
    },

    setColorMode(colorMode) {
      localStorage.setItem(KEY_MODE, colorMode);
      set({ colorMode, resolvedMode: resolveColorMode(colorMode) });
      syncFromState(get());
    },

    setInkPackId(inkPackId) {
      localStorage.setItem(KEY_INK_PACK, inkPackId);
      set({ inkPackId });
      syncFromState(get());
    },

    setCustomTheme(seedHex, variant) {
      const nextVariant = variant ?? get().m3Variant;
      localStorage.setItem(KEY_CUSTOM_SEED, seedHex);
      localStorage.setItem(KEY_M3_VARIANT, nextVariant);
      set({ customSeedHex: seedHex, m3Variant: nextVariant });
      syncFromState(get());
    },

    setM3Variant(m3Variant) {
      localStorage.setItem(KEY_M3_VARIANT, m3Variant);
      set({ m3Variant });
      syncFromState(get());
    },

    saveCustomTheme(name, seedHex, variant) {
      const entry: SavedCustomTheme = {
        id: `m3-${Date.now()}`,
        name: name.trim() || seedHex.toUpperCase(),
        seedHex,
        variant,
      };
      const next = [...get().savedCustomThemes, entry];
      localStorage.setItem(KEY_SAVED_THEMES, JSON.stringify(next));
      localStorage.setItem(KEY_CUSTOM_SEED, seedHex);
      localStorage.setItem(KEY_M3_VARIANT, variant);
      set({ savedCustomThemes: next, customSeedHex: seedHex, m3Variant: variant });
      syncFromState(get());
    },

    deleteCustomTheme(id) {
      const next = get().savedCustomThemes.filter((t) => t.id !== id);
      localStorage.setItem(KEY_SAVED_THEMES, JSON.stringify(next));
      set({ savedCustomThemes: next });
    },

    syncDocument() {
      const s = get();
      const resolvedMode = resolveColorMode(s.colorMode);
      if (s.resolvedMode !== resolvedMode) {
        set({ resolvedMode });
      }
      syncFromState(get());
    },

    reloadFromStorage() {
      const colorMode = readMode();
      const next = {
        styleKitId: readStyleKit(),
        surfacePackId: readSurfacePack(),
        presetId: readPreset(),
        colorMode,
        resolvedMode: resolveColorMode(colorMode),
        inkPackId: readInkPack(),
        customSeedHex: readCustomSeed(),
        m3Variant: readVariant(),
        savedCustomThemes: readSavedThemes(),
      };
      set(next);
      syncFromState(next);
    },
  };
});
