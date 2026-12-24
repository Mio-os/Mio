import { create } from "zustand";
import {
  applyMioThemeToDocument,
  BUILTIN_SURFACE_RECIPES,
  DEFAULT_STYLE_KIT_ID,
  defaultSurfaceRecipeForStyleKit,
  INK_PACK_MAP,
  isStyleKitId,
  isSurfaceRecipeEqual,
  normalizeSurfacePackRecipe,
  resolveStyleKit,
  subscribeStyleKitRegistry,
  surfaceRecipeSuspendsWallpaper,
  type BuiltinSurfacePackId,
  type ColorMode,
  type InkPackId,
  type M3SchemeVariant,
  type SavedCustomTheme,
  type StyleKitId,
  type SurfacePackRecipe,
  type ThemePresetId,
} from "@/designsystem";
import { safeStorageGet, safeStorageRemove, safeStorageSet } from "./safeStorage";

/**
 * 桌面端 4 层正交外观状态仓库（严格分离「风格独立」与「外置共用」）：
 * 1. 环境态（全局共用）：colorMode（跟随系统 / 浅色 / 深色）；
 * 2. UI 风格本体（各自独立）：styleKitId + surfaceByStyleKit（每套风格各自独立记忆其材质档位与光学微调）；
 * 3. 色彩系统（外置全风格共用）：presetId / activeCustomColorId / savedColorThemes / inkPackId；
 * 4. 个人习惯（壁纸与字体，独立存于 preferencesStore）。
 */

const KEY_MODE = "mio.desktop.theme.mode";
const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_SURFACE_BY_STYLE = "mio.desktop.theme.surfaceByStyle.v3";
const KEY_COLOR_PRESET = "mio.desktop.theme.colorPreset.v3";
const KEY_ACTIVE_CUSTOM_COLOR = "mio.desktop.theme.activeCustomColor.v3";
const KEY_SAVED_COLORS = "mio.desktop.theme.savedColors.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

function readMode(): ColorMode {
  const v = safeStorageGet(KEY_MODE);
  if (v === "system" || v === "light" || v === "dark") return v;
  return "system";
}

function resolveColorMode(mode: ColorMode): "light" | "dark" {
  if (mode === "dark") return "dark";
  if (mode === "light") return "light";
  if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
    return window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light";
  }
  return "light";
}

let pendingPersistedStyleKitId: string | null = null;

function isSyntacticallySafeStyleKitId(raw: unknown): raw is string {
  if (typeof raw !== "string") return false;
  const trimmed = raw.trim();
  return (
    trimmed.length > 0 &&
    trimmed.length <= 128 &&
    !/[\x00-\x1f\x7f]/.test(trimmed) &&
    trimmed !== "__proto__" &&
    trimmed !== "constructor" &&
    trimmed !== "prototype"
  );
}

function readStyleKit(): StyleKitId {
  const raw = safeStorageGet(KEY_STYLE_KIT);
  const v = typeof raw === "string" ? raw.trim() : "";
  if (isStyleKitId(v)) {
    pendingPersistedStyleKitId = null;
    return v;
  }
  pendingPersistedStyleKitId = isSyntacticallySafeStyleKitId(v) ? v : null;
  return DEFAULT_STYLE_KIT_ID;
}

function readSurfaceByStyle(): Partial<Record<StyleKitId, SurfacePackRecipe>> {
  try {
    const raw = safeStorageGet(KEY_SURFACE_BY_STYLE);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object") return {};
    const out: Partial<Record<StyleKitId, SurfacePackRecipe>> = {};
    for (const [key, val] of Object.entries(parsed as Record<string, unknown>)) {
      if (!isSyntacticallySafeStyleKitId(key) || !val || typeof val !== "object") continue;
      const cleanKey = key.trim();
      out[cleanKey] = normalizeSurfacePackRecipe({
        ...(val as SurfacePackRecipe),
        id: `${cleanKey}-surface`,
      });
    }
    return out;
  } catch {
    return {};
  }
}

function readPresetId(): ThemePresetId {
  const v = safeStorageGet(KEY_COLOR_PRESET);
  // 旧「马卡龙」已升级替换为「Holst 暮紫」，静默承接旧本地存档避免丢失选择
  if (v === "macaron") return "holst";
  if (v === "claude" || v === "holst" || v === "pine_ink" || v === "inkstone" || v === "indigo") {
    return v;
  }
  return "claude";
}

function readSavedColors(): SavedCustomTheme[] {
  try {
    const raw = safeStorageGet(KEY_SAVED_COLORS);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    return arr.filter(
      (item): item is SavedCustomTheme =>
        Boolean(
          item &&
            typeof item === "object" &&
            typeof item.id === "string" &&
            typeof item.name === "string" &&
            typeof item.seedHex === "string" &&
            /^#[0-9a-fA-F]{6}$/.test(item.seedHex),
        ),
    );
  } catch {
    return [];
  }
}

function readActiveCustomColorId(saved: readonly SavedCustomTheme[]): string | null {
  const id = safeStorageGet(KEY_ACTIVE_CUSTOM_COLOR);
  if (!id) return null;
  return saved.some((t) => t.id === id) ? id : null;
}

function readInkPack(): InkPackId {
  const v = safeStorageGet(KEY_INK_PACK);
  if (v && INK_PACK_MAP.has(v as InkPackId)) return v as InkPackId;
  return "standard";
}

export type SurfaceTuningPatch = Partial<
  Pick<SurfacePackRecipe, "baseKind" | "opacity" | "blurPx" | "grainOpacity" | "borderOpacity">
>;

interface ThemeState {
  // 第 1 层：环境态（全局共用）
  colorMode: ColorMode;
  resolvedMode: "light" | "dark";

  // 第 2 层：UI 风格本体（按风格独立记忆材质）
  styleKitId: StyleKitId;
  surfaceByStyleKit: Partial<Record<StyleKitId, SurfacePackRecipe>>;
  activeSurfaceRecipe: SurfacePackRecipe;
  isSurfaceCustomized: boolean;
  suspendsWallpaper: boolean;

  // 第 3 层：外置色彩系统（跨所有 UI 风格共用）
  presetId: ThemePresetId;
  activeCustomColorId: string | null;
  savedColorThemes: SavedCustomTheme[];
  inkPackId: InkPackId;

  // 第 1 层操作
  setColorMode: (mode: ColorMode) => void;

  // 第 2 层操作（仅影响当前 UI 风格，绝不改配色与明暗）
  setStyleKitId: (id: StyleKitId) => void;
  selectStyleSurfacePreset: (presetId: BuiltinSurfacePackId) => void;
  patchStyleSurface: (patch: SurfaceTuningPatch) => void;
  resetStyleSurface: () => void;

  // 第 3 层操作（全风格共用，绝不改 UI 风格与材质）
  selectPresetColor: (presetId: ThemePresetId) => void;
  selectCustomColor: (id: string) => void;
  saveCustomColor: (entry: {
    id?: string;
    name: string;
    seedHex: string;
    variant: M3SchemeVariant;
  }) => SavedCustomTheme;
  deleteCustomColor: (id: string) => void;
  setInkPackId: (inkPackId: InkPackId) => void;

  syncDocument: () => void;
  reloadFromStorage: () => void;
}

interface CoreThemeSnapshot {
  colorMode: ColorMode;
  styleKitId: StyleKitId;
  surfaceByStyleKit: Partial<Record<StyleKitId, SurfacePackRecipe>>;
  presetId: ThemePresetId;
  activeCustomColorId: string | null;
  savedColorThemes: SavedCustomTheme[];
  inkPackId: InkPackId;
}

function buildDerived(snap: CoreThemeSnapshot) {
  const kit = resolveStyleKit(snap.styleKitId);
  const defaultRecipe = defaultSurfaceRecipeForStyleKit(kit);
  const rawScoped = snap.surfaceByStyleKit[kit.id];
  const scopedRecipe =
    rawScoped && kit.surfaceCapabilities.supportedKinds.includes(rawScoped.baseKind)
      ? rawScoped
      : undefined;
  const activeSurfaceRecipe = scopedRecipe ?? defaultRecipe;
  const isSurfaceCustomized = !isSurfaceRecipeEqual(activeSurfaceRecipe, defaultRecipe);
  return {
    ...snap,
    resolvedMode: resolveColorMode(snap.colorMode),
    activeSurfaceRecipe,
    isSurfaceCustomized,
    suspendsWallpaper: surfaceRecipeSuspendsWallpaper(activeSurfaceRecipe),
  };
}

function syncDom(state: ReturnType<typeof buildDerived>) {
  const activeCustom = state.activeCustomColorId
    ? state.savedColorThemes.find((t) => t.id === state.activeCustomColorId) ?? null
    : null;

  applyMioThemeToDocument(
    state.presetId,
    state.colorMode,
    state.activeSurfaceRecipe.id,
    activeCustom ? activeCustom.seedHex : null,
    activeCustom ? activeCustom.variant : "tonal_spot",
    state.inkPackId,
    state.styleKitId,
    [state.activeSurfaceRecipe],
  );
}

function loadInitial() {
  const savedColorThemes = readSavedColors();
  return buildDerived({
    colorMode: readMode(),
    styleKitId: readStyleKit(),
    surfaceByStyleKit: readSurfaceByStyle(),
    presetId: readPresetId(),
    activeCustomColorId: readActiveCustomColorId(savedColorThemes),
    savedColorThemes,
    inkPackId: readInkPack(),
  });
}

function persistSurfaceMap(map: Partial<Record<StyleKitId, SurfacePackRecipe>>) {
  safeStorageSet(KEY_SURFACE_BY_STYLE, JSON.stringify(map));
}

export const useThemeStore = create<ThemeState>((set, get) => {
  const initial = loadInitial();

  return {
    ...initial,

    setColorMode(colorMode) {
      safeStorageSet(KEY_MODE, colorMode);
      const next = buildDerived({ ...get(), colorMode });
      set(next);
      syncDom(next);
    },

    setStyleKitId(styleKitId) {
      pendingPersistedStyleKitId = null;
      const kit = resolveStyleKit(styleKitId);
      safeStorageSet(KEY_STYLE_KIT, kit.id);
      const next = buildDerived({ ...get(), styleKitId: kit.id });
      set(next);
      syncDom(next);
    },

    selectStyleSurfacePreset(presetId) {
      const s = get();
      const kit = resolveStyleKit(s.styleKitId);
      const preset = BUILTIN_SURFACE_RECIPES.find((r) => r.id === presetId);
      if (!preset) return;
      if (!kit.surfaceCapabilities.supportedKinds.includes(preset.baseKind)) return;

      const defaultRecipe = defaultSurfaceRecipeForStyleKit(kit);
      const nextMap = { ...s.surfaceByStyleKit };
      if (isSurfaceRecipeEqual(preset, defaultRecipe)) {
        delete nextMap[kit.id];
      } else {
        nextMap[kit.id] = { ...preset, id: `${kit.id}-surface`, builtIn: false };
      }
      persistSurfaceMap(nextMap);
      const next = buildDerived({ ...s, surfaceByStyleKit: nextMap });
      set(next);
      syncDom(next);
    },

    patchStyleSurface(patch) {
      const s = get();
      const kit = resolveStyleKit(s.styleKitId);
      const baseKind = patch.baseKind ?? s.activeSurfaceRecipe.baseKind;
      if (!kit.surfaceCapabilities.supportedKinds.includes(baseKind)) return;

      const merged = normalizeSurfacePackRecipe({
        ...s.activeSurfaceRecipe,
        ...patch,
        id: `${kit.id}-surface`,
        name: `${kit.label} · 材质`,
        builtIn: false,
      });
      const defaultRecipe = defaultSurfaceRecipeForStyleKit(kit);
      const nextMap = { ...s.surfaceByStyleKit };
      if (isSurfaceRecipeEqual(merged, defaultRecipe)) {
        delete nextMap[kit.id];
      } else {
        nextMap[kit.id] = merged;
      }
      persistSurfaceMap(nextMap);
      const next = buildDerived({ ...s, surfaceByStyleKit: nextMap });
      set(next);
      syncDom(next);
    },

    resetStyleSurface() {
      const s = get();
      const nextMap = { ...s.surfaceByStyleKit };
      delete nextMap[s.styleKitId];
      persistSurfaceMap(nextMap);
      const next = buildDerived({ ...s, surfaceByStyleKit: nextMap });
      set(next);
      syncDom(next);
    },

    selectPresetColor(presetId) {
      safeStorageSet(KEY_COLOR_PRESET, presetId);
      safeStorageRemove(KEY_ACTIVE_CUSTOM_COLOR);
      const next = buildDerived({ ...get(), presetId, activeCustomColorId: null });
      set(next);
      syncDom(next);
    },

    selectCustomColor(id) {
      const s = get();
      if (!s.savedColorThemes.some((t) => t.id === id)) return;
      safeStorageSet(KEY_ACTIVE_CUSTOM_COLOR, id);
      const next = buildDerived({ ...s, activeCustomColorId: id });
      set(next);
      syncDom(next);
    },

    saveCustomColor({ id, name, seedHex, variant }) {
      const s = get();
      const upperHex = seedHex.toUpperCase();
      const trimmedName = name.trim() || upperHex;
      const existingIdx = id ? s.savedColorThemes.findIndex((t) => t.id === id) : -1;
      const entry: SavedCustomTheme = {
        id: existingIdx >= 0 ? s.savedColorThemes[existingIdx].id : `m3-${Date.now()}`,
        name: trimmedName,
        seedHex: upperHex,
        variant,
      };
      const nextSaved =
        existingIdx >= 0
          ? s.savedColorThemes.map((t, i) => (i === existingIdx ? entry : t))
          : [...s.savedColorThemes, entry];

      safeStorageSet(KEY_SAVED_COLORS, JSON.stringify(nextSaved));
      safeStorageSet(KEY_ACTIVE_CUSTOM_COLOR, entry.id);

      const next = buildDerived({
        ...s,
        savedColorThemes: nextSaved,
        activeCustomColorId: entry.id,
      });
      set(next);
      syncDom(next);
      return entry;
    },

    deleteCustomColor(id) {
      const s = get();
      const nextSaved = s.savedColorThemes.filter((t) => t.id !== id);
      const nextActiveCustomId = s.activeCustomColorId === id ? null : s.activeCustomColorId;
      safeStorageSet(KEY_SAVED_COLORS, JSON.stringify(nextSaved));
      if (nextActiveCustomId) {
        safeStorageSet(KEY_ACTIVE_CUSTOM_COLOR, nextActiveCustomId);
      } else {
        safeStorageRemove(KEY_ACTIVE_CUSTOM_COLOR);
      }
      const next = buildDerived({
        ...s,
        savedColorThemes: nextSaved,
        activeCustomColorId: nextActiveCustomId,
      });
      set(next);
      syncDom(next);
    },

    setInkPackId(inkPackId) {
      safeStorageSet(KEY_INK_PACK, inkPackId);
      const next = buildDerived({ ...get(), inkPackId });
      set(next);
      syncDom(next);
    },

    syncDocument() {
      const next = buildDerived({ ...get() });
      if (next.resolvedMode !== get().resolvedMode) {
        set({ resolvedMode: next.resolvedMode });
      }
      syncDom(next);
    },

    reloadFromStorage() {
      const next = loadInitial();
      set(next);
      syncDom(next);
    },
  };
});

subscribeStyleKitRegistry((event) => {
  const st = useThemeStore.getState();
  if (
    event.type === "unregister" &&
    (st.styleKitId === event.id || !isStyleKitId(st.styleKitId))
  ) {
    pendingPersistedStyleKitId = null;
    st.setStyleKitId(DEFAULT_STYLE_KIT_ID);
  } else if (
    event.type === "register" &&
    (st.styleKitId === event.id || pendingPersistedStyleKitId === event.id)
  ) {
    pendingPersistedStyleKitId = null;
    const next = buildDerived({ ...st, styleKitId: event.id });
    useThemeStore.setState(next);
    syncDom(next);
  }
});
