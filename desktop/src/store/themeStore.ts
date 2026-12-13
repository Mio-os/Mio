import { create } from "zustand";
import {
  applyMioThemeToDocument,
  DEFAULT_STYLE_KIT_ID,
  DEFAULT_SURFACE_PACK_ID,
  isBuiltinSurfacePackId,
  isStyleKitId,
  normalizeSurfacePackRecipe,
  type ColorMode,
  type InkPackId,
  type M3SchemeVariant,
  type SavedCustomTheme,
  type StyleKitId,
  type SurfacePackId,
  type SurfacePackRecipe,
  type ThemePresetId,
} from "@/designsystem";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit";
const KEY_PRESET = "mio.desktop.theme.preset";
const KEY_MODE = "mio.desktop.theme.mode";
const KEY_SURFACE = "mio.desktop.theme.surface";
const KEY_SAVED_SURFACE_PACKS = "mio.desktop.theme.savedSurfacePacks";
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

function readSavedSurfacePacks(): SurfacePackRecipe[] {
  try {
    const raw = localStorage.getItem(KEY_SAVED_SURFACE_PACKS);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    return arr
      .filter((item): item is SurfacePackRecipe => Boolean(item && typeof item === "object"))
      .map((item) => normalizeSurfacePackRecipe({ ...item, builtIn: false }));
  } catch {
    return [];
  }
}

function readSurfacePack(customPacks: readonly SurfacePackRecipe[]): SurfacePackId {
  const v = localStorage.getItem(KEY_SURFACE);
  if (!v) return DEFAULT_SURFACE_PACK_ID;
  if (isBuiltinSurfacePackId(v) || customPacks.some((p) => p.id === v)) return v;
  return DEFAULT_SURFACE_PACK_ID;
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
  /** 第 2 层：当前激活表面材质包 ID（内置包 "glass"|"grain"|"clean" 与自定义包共用单轨 ID） */
  surfacePackId: SurfacePackId;
  /** 用户保存的自定义材质包配方列表（与内置包数据结构 100% 同构） */
  savedCustomSurfacePacks: SurfacePackRecipe[];
  /** 第 3 层：配色方案、明暗模式与文字墨水 */
  presetId: ThemePresetId;
  colorMode: ColorMode;
  resolvedMode: "light" | "dark";
  inkPackId: InkPackId;
  customSeedHex: string | null;
  m3Variant: M3SchemeVariant;
  savedCustomThemes: SavedCustomTheme[];
  setStyleKitId: (id: StyleKitId) => void;
  setSurfacePackId: (id: SurfacePackId) => void;
  saveCustomSurfacePack: (recipe: SurfacePackRecipe) => SurfacePackRecipe;
  deleteCustomSurfacePack: (id: string) => void;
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

function syncFromState(
  s: Pick<
    ThemeState,
    | "presetId"
    | "colorMode"
    | "surfacePackId"
    | "customSeedHex"
    | "m3Variant"
    | "inkPackId"
    | "styleKitId"
    | "savedCustomSurfacePacks"
  >,
) {
  applyMioThemeToDocument(
    s.presetId,
    s.colorMode,
    s.surfacePackId,
    s.customSeedHex,
    s.m3Variant,
    s.inkPackId,
    s.styleKitId,
    s.savedCustomSurfacePacks,
  );
}

export const useThemeStore = create<ThemeState>((set, get) => {
  const initialMode = readMode();
  const initialCustomPacks = readSavedSurfacePacks();
  return {
    styleKitId: readStyleKit(),
    surfacePackId: readSurfacePack(initialCustomPacks),
    savedCustomSurfacePacks: initialCustomPacks,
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

    saveCustomSurfacePack(rawRecipe) {
      const normalized = normalizeSurfacePackRecipe({
        ...rawRecipe,
        id:
          rawRecipe.id.trim() && !isBuiltinSurfacePackId(rawRecipe.id)
            ? rawRecipe.id
            : `custom-${Date.now()}`,
        builtIn: false,
      });
      const existing = get().savedCustomSurfacePacks;
      const idx = existing.findIndex((p) => p.id === normalized.id);
      const next =
        idx >= 0
          ? existing.map((p, i) => (i === idx ? normalized : p))
          : [...existing, normalized];
      localStorage.setItem(KEY_SAVED_SURFACE_PACKS, JSON.stringify(next));
      localStorage.setItem(KEY_SURFACE, normalized.id);
      set({ savedCustomSurfacePacks: next, surfacePackId: normalized.id });
      syncFromState(get());
      return normalized;
    },

    deleteCustomSurfacePack(id) {
      const next = get().savedCustomSurfacePacks.filter((p) => p.id !== id);
      const nextActive =
        get().surfacePackId === id ? DEFAULT_SURFACE_PACK_ID : get().surfacePackId;
      localStorage.setItem(KEY_SAVED_SURFACE_PACKS, JSON.stringify(next));
      localStorage.setItem(KEY_SURFACE, nextActive);
      set({ savedCustomSurfacePacks: next, surfacePackId: nextActive });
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
      const savedCustomSurfacePacks = readSavedSurfacePacks();
      const next = {
        styleKitId: readStyleKit(),
        surfacePackId: readSurfacePack(savedCustomSurfacePacks),
        savedCustomSurfacePacks,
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
