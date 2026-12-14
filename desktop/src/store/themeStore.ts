import { create } from "zustand";
import {
  applyUiStylePackToDocument,
  DEFAULT_UI_STYLE_PACK_ID,
  isBuiltinUiStylePackId,
  isUiStylePackEffectivelyEqual,
  normalizeUiStylePack,
  resolveUiStylePack,
  type ColorMode,
  type StyleKitId,
  type UiStylePack,
} from "@/designsystem";

const KEY_MODE = "mio.desktop.theme.mode";
const KEY_ACTIVE_PACK = "mio.desktop.theme.activeStylePack.v2";
const KEY_ACTIVE_OVERRIDE = "mio.desktop.theme.activeStyleOverride.v2";
const KEY_SAVED_PACKS = "mio.desktop.theme.savedStylePacks.v2";

function readMode(): ColorMode {
  const v = localStorage.getItem(KEY_MODE);
  if (v === "system" || v === "light" || v === "dark") return v;
  return "system";
}

function readSavedStylePacks(): UiStylePack[] {
  try {
    const raw = localStorage.getItem(KEY_SAVED_PACKS);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    return arr
      .filter((item): item is Partial<UiStylePack> => Boolean(item && typeof item === "object"))
      .map((item) => normalizeUiStylePack({ ...item, builtIn: false }));
  } catch {
    return [];
  }
}

function readActivePackId(savedPacks: readonly UiStylePack[]): string {
  const v = localStorage.getItem(KEY_ACTIVE_PACK);
  if (!v) return DEFAULT_UI_STYLE_PACK_ID;
  if (isBuiltinUiStylePackId(v) || savedPacks.some((p) => p.id === v)) return v;
  return DEFAULT_UI_STYLE_PACK_ID;
}

function readActiveOverride(basePack: UiStylePack): UiStylePack | null {
  try {
    const raw = localStorage.getItem(KEY_ACTIVE_OVERRIDE);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object") return null;
    const normalized = normalizeUiStylePack({ ...parsed, id: basePack.id, builtIn: basePack.builtIn });
    return isUiStylePackEffectivelyEqual(normalized, basePack) ? null : normalized;
  } catch {
    return null;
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

export type UiStylePackPatch = Partial<
  Pick<UiStylePack, "styleKitId" | "surface" | "color" | "inkPackId">
>;

interface ThemeState {
  /** 独立外观明暗模式（跟随系统 / 浅色 / 深色） */
  colorMode: ColorMode;
  resolvedMode: "light" | "dark";
  /** 当前选中的 UI 风格包 ID（内置 4 套与用户自建包单轨统一） */
  activeStylePackId: string;
  /** 用户保存的自建 UI 风格包列表（唯一自定义风格列表） */
  savedStylePacks: UiStylePack[];
  /** 用户在当前风格包基础上做的临时子项微调（未微调时为 null） */
  activeStyleOverride: UiStylePack | null;
  /** 当前实际生效的完整 UI 风格包（有子项微调时为微调态，否则等于所选基础包） */
  effectiveStylePack: UiStylePack;
  /** 派发给外壳层的当前生效形态骨相 ID */
  styleKitId: StyleKitId;
  /** 当前生效参数是否偏离所选基础风格包 */
  isStyleModified: boolean;

  setColorMode: (mode: ColorMode) => void;
  selectStylePack: (packId: string) => void;
  patchActiveStyle: (patch: UiStylePackPatch) => void;
  resetActiveStyleOverride: () => void;
  saveStylePack: (pack: UiStylePack) => UiStylePack;
  deleteStylePack: (packId: string) => void;
  syncDocument: () => void;
  reloadFromStorage: () => void;
}

function buildDerivedState(
  colorMode: ColorMode,
  activeStylePackId: string,
  savedStylePacks: UiStylePack[],
  activeStyleOverride: UiStylePack | null,
) {
  const basePack = resolveUiStylePack(activeStylePackId, savedStylePacks);
  const effectiveStylePack = activeStyleOverride ?? basePack;
  return {
    colorMode,
    resolvedMode: resolveColorMode(colorMode),
    activeStylePackId: basePack.id,
    savedStylePacks,
    activeStyleOverride,
    effectiveStylePack,
    styleKitId: effectiveStylePack.styleKitId,
    isStyleModified: activeStyleOverride !== null,
  };
}

function loadInitialState() {
  const colorMode = readMode();
  const savedStylePacks = readSavedStylePacks();
  const activeStylePackId = readActivePackId(savedStylePacks);
  const basePack = resolveUiStylePack(activeStylePackId, savedStylePacks);
  const activeStyleOverride = readActiveOverride(basePack);
  return buildDerivedState(colorMode, basePack.id, savedStylePacks, activeStyleOverride);
}

export const useThemeStore = create<ThemeState>((set, get) => {
  const initial = loadInitialState();

  return {
    ...initial,

    setColorMode(colorMode) {
      localStorage.setItem(KEY_MODE, colorMode);
      const next = buildDerivedState(
        colorMode,
        get().activeStylePackId,
        get().savedStylePacks,
        get().activeStyleOverride,
      );
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
    },

    selectStylePack(packId) {
      const saved = get().savedStylePacks;
      const basePack = resolveUiStylePack(packId, saved);
      localStorage.setItem(KEY_ACTIVE_PACK, basePack.id);
      localStorage.removeItem(KEY_ACTIVE_OVERRIDE);
      const next = buildDerivedState(get().colorMode, basePack.id, saved, null);
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
    },

    patchActiveStyle(patch) {
      const s = get();
      const basePack = resolveUiStylePack(s.activeStylePackId, s.savedStylePacks);
      const merged = normalizeUiStylePack({
        ...s.effectiveStylePack,
        ...patch,
        id: basePack.id,
        name: basePack.name,
        label: basePack.label,
        builtIn: basePack.builtIn,
      });
      const isModified = !isUiStylePackEffectivelyEqual(merged, basePack);
      const nextOverride = isModified ? merged : null;
      if (nextOverride) {
        localStorage.setItem(KEY_ACTIVE_OVERRIDE, JSON.stringify(nextOverride));
      } else {
        localStorage.removeItem(KEY_ACTIVE_OVERRIDE);
      }
      const next = buildDerivedState(s.colorMode, basePack.id, s.savedStylePacks, nextOverride);
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
    },

    resetActiveStyleOverride() {
      const s = get();
      localStorage.removeItem(KEY_ACTIVE_OVERRIDE);
      const next = buildDerivedState(s.colorMode, s.activeStylePackId, s.savedStylePacks, null);
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
    },

    saveStylePack(rawPack) {
      const normalized = normalizeUiStylePack({
        ...rawPack,
        id:
          rawPack.id.trim() && !isBuiltinUiStylePackId(rawPack.id)
            ? rawPack.id
            : `style-${Date.now()}`,
        builtIn: false,
      });
      const existing = get().savedStylePacks;
      const idx = existing.findIndex((p) => p.id === normalized.id);
      const nextSaved =
        idx >= 0
          ? existing.map((p, i) => (i === idx ? normalized : p))
          : [...existing, normalized];

      localStorage.setItem(KEY_SAVED_PACKS, JSON.stringify(nextSaved));
      localStorage.setItem(KEY_ACTIVE_PACK, normalized.id);
      localStorage.removeItem(KEY_ACTIVE_OVERRIDE);

      const next = buildDerivedState(get().colorMode, normalized.id, nextSaved, null);
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
      return normalized;
    },

    deleteStylePack(packId) {
      const s = get();
      const nextSaved = s.savedStylePacks.filter((p) => p.id !== packId);
      const wasActive = s.activeStylePackId === packId;
      const nextActiveId = wasActive ? DEFAULT_UI_STYLE_PACK_ID : s.activeStylePackId;
      const nextOverride = wasActive ? null : s.activeStyleOverride;

      localStorage.setItem(KEY_SAVED_PACKS, JSON.stringify(nextSaved));
      localStorage.setItem(KEY_ACTIVE_PACK, nextActiveId);
      if (wasActive) {
        localStorage.removeItem(KEY_ACTIVE_OVERRIDE);
      }

      const next = buildDerivedState(s.colorMode, nextActiveId, nextSaved, nextOverride);
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
    },

    syncDocument() {
      const s = get();
      const resolvedMode = resolveColorMode(s.colorMode);
      if (s.resolvedMode !== resolvedMode) {
        set({ resolvedMode });
      }
      applyUiStylePackToDocument(s.effectiveStylePack, s.colorMode);
    },

    reloadFromStorage() {
      const next = loadInitialState();
      set(next);
      applyUiStylePackToDocument(next.effectiveStylePack, next.colorMode);
    },
  };
});
