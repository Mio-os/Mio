import { create } from "zustand";
import type { M3SchemeVariant, SavedCustomTheme } from "@/designsystem/theme/m3Generator";
import type { InkPackId } from "@/designsystem/theme/inkEngine";
import {
  applyMioThemeToDocument,
  type ColorMode,
  type SurfaceStyle,
  type ThemePresetId,
} from "@/designsystem/theme/presets";

const KEY_PRESET = "mio.desktop.theme.preset";
const KEY_MODE = "mio.desktop.theme.mode";
const KEY_SURFACE = "mio.desktop.theme.surface";
const KEY_INK_PACK = "mio.desktop.theme.inkPack";
const KEY_CUSTOM_SEED = "mio.desktop.theme.customSeed";
const KEY_M3_VARIANT = "mio.desktop.theme.m3Variant";
const KEY_SAVED_THEMES = "mio.desktop.theme.savedCustom";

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

function readSurface(): SurfaceStyle {
  const v = localStorage.getItem(KEY_SURFACE);
  if (v === "glass" || v === "grain" || v === "clean") return v;
  return "glass";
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

interface ThemeState {
  presetId: ThemePresetId;
  colorMode: ColorMode;
  surfaceStyle: SurfaceStyle;
  inkPackId: InkPackId;
  customSeedHex: string | null;
  m3Variant: M3SchemeVariant;
  savedCustomThemes: SavedCustomTheme[];
  setPresetId: (id: ThemePresetId) => void;
  setColorMode: (mode: ColorMode) => void;
  setSurfaceStyle: (style: SurfaceStyle) => void;
  setInkPackId: (id: InkPackId) => void;
  setCustomTheme: (seedHex: string, variant?: M3SchemeVariant) => void;
  setM3Variant: (variant: M3SchemeVariant) => void;
  saveCustomTheme: (name: string, seedHex: string, variant: M3SchemeVariant) => void;
  deleteCustomTheme: (id: string) => void;
  syncDocument: () => void;
  reloadFromStorage: () => void;
}

export const useThemeStore = create<ThemeState>((set, get) => ({
  presetId: readPreset(),
  colorMode: readMode(),
  surfaceStyle: readSurface(),
  inkPackId: readInkPack(),
  customSeedHex: readCustomSeed(),
  m3Variant: readVariant(),
  savedCustomThemes: readSavedThemes(),

  setPresetId(presetId) {
    localStorage.setItem(KEY_PRESET, presetId);
    localStorage.removeItem(KEY_CUSTOM_SEED);
    set({ presetId, customSeedHex: null });
    const s = get();
    applyMioThemeToDocument(presetId, s.colorMode, s.surfaceStyle, null, s.m3Variant, s.inkPackId);
  },

  setColorMode(colorMode) {
    localStorage.setItem(KEY_MODE, colorMode);
    set({ colorMode });
    const s = get();
    applyMioThemeToDocument(s.presetId, colorMode, s.surfaceStyle, s.customSeedHex, s.m3Variant, s.inkPackId);
  },

  setSurfaceStyle(surfaceStyle) {
    localStorage.setItem(KEY_SURFACE, surfaceStyle);
    set({ surfaceStyle });
    const s = get();
    applyMioThemeToDocument(s.presetId, s.colorMode, surfaceStyle, s.customSeedHex, s.m3Variant, s.inkPackId);
  },

  setInkPackId(inkPackId) {
    localStorage.setItem(KEY_INK_PACK, inkPackId);
    set({ inkPackId });
    const s = get();
    applyMioThemeToDocument(s.presetId, s.colorMode, s.surfaceStyle, s.customSeedHex, s.m3Variant, inkPackId);
  },

  setCustomTheme(seedHex, variant) {
    const nextVariant = variant ?? get().m3Variant;
    localStorage.setItem(KEY_CUSTOM_SEED, seedHex);
    localStorage.setItem(KEY_M3_VARIANT, nextVariant);
    set({ customSeedHex: seedHex, m3Variant: nextVariant });
    const s = get();
    applyMioThemeToDocument(s.presetId, s.colorMode, s.surfaceStyle, seedHex, nextVariant, s.inkPackId);
  },

  setM3Variant(m3Variant) {
    localStorage.setItem(KEY_M3_VARIANT, m3Variant);
    set({ m3Variant });
    const s = get();
    applyMioThemeToDocument(s.presetId, s.colorMode, s.surfaceStyle, s.customSeedHex, m3Variant, s.inkPackId);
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
    const s = get();
    applyMioThemeToDocument(s.presetId, s.colorMode, s.surfaceStyle, seedHex, variant, s.inkPackId);
  },

  deleteCustomTheme(id) {
    const next = get().savedCustomThemes.filter((t) => t.id !== id);
    localStorage.setItem(KEY_SAVED_THEMES, JSON.stringify(next));
    set({ savedCustomThemes: next });
  },

  syncDocument() {
    const s = get();
    applyMioThemeToDocument(s.presetId, s.colorMode, s.surfaceStyle, s.customSeedHex, s.m3Variant, s.inkPackId);
  },

  reloadFromStorage() {
    const next = {
      presetId: readPreset(),
      colorMode: readMode(),
      surfaceStyle: readSurface(),
      inkPackId: readInkPack(),
      customSeedHex: readCustomSeed(),
      m3Variant: readVariant(),
      savedCustomThemes: readSavedThemes(),
    };
    set(next);
    applyMioThemeToDocument(
      next.presetId,
      next.colorMode,
      next.surfaceStyle,
      next.customSeedHex,
      next.m3Variant,
      next.inkPackId,
    );
  },
}));
