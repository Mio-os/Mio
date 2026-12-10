import { create } from "zustand";
import {
  applyMioThemeToDocument,
  type ColorMode,
  type SurfaceStyle,
  type ThemePresetId,
} from "@/designsystem/theme/presets";

const KEY_PRESET = "mio.desktop.theme.preset";
const KEY_MODE = "mio.desktop.theme.mode";
const KEY_SURFACE = "mio.desktop.theme.surface";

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

interface ThemeState {
  presetId: ThemePresetId;
  colorMode: ColorMode;
  surfaceStyle: SurfaceStyle;
  setPresetId: (id: ThemePresetId) => void;
  setColorMode: (mode: ColorMode) => void;
  setSurfaceStyle: (style: SurfaceStyle) => void;
  syncDocument: () => void;
}

export const useThemeStore = create<ThemeState>((set, get) => ({
  presetId: readPreset(),
  colorMode: readMode(),
  surfaceStyle: readSurface(),

  setPresetId(presetId) {
    localStorage.setItem(KEY_PRESET, presetId);
    set({ presetId });
    applyMioThemeToDocument(presetId, get().colorMode, get().surfaceStyle);
  },

  setColorMode(colorMode) {
    localStorage.setItem(KEY_MODE, colorMode);
    set({ colorMode });
    applyMioThemeToDocument(get().presetId, colorMode, get().surfaceStyle);
  },

  setSurfaceStyle(surfaceStyle) {
    localStorage.setItem(KEY_SURFACE, surfaceStyle);
    set({ surfaceStyle });
    applyMioThemeToDocument(get().presetId, get().colorMode, surfaceStyle);
  },

  syncDocument() {
    applyMioThemeToDocument(get().presetId, get().colorMode, get().surfaceStyle);
  },
}));
