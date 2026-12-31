import { create } from "zustand";
import {
  applyResolvedStylePackToDocument,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  isStylePackId,
  isSyntacticallySafeStyleKitId,
  isTuningCustomized,
  packSupportsCapability,
  resolveStylePack,
  sanitizeTuningValues,
  subscribeStylePackRegistry,
  type ColorMode,
  type ColorPresetImportResult,
  type InkPackId,
  type M3SchemeVariant,
  type SavedCustomTheme,
  type StylePackId,
  type StyleTuningValue,
  type StyleTuningValues,
  type ThemePresetId,
} from "@/designsystem";
import { safeStorageGet, safeStorageRemove, safeStorageSet } from "./safeStorage";

/**
 * 桌面端 4 层正交外观状态仓库（开放式 StylePack × 独立色源三层解耦架构）：
 * 1. 环境态（全局共用）：colorMode（跟随系统 / 浅色 / 深色）；
 * 2. UI 风格本体（各自独立）：styleKitId + tuningByStyleKit（每套风格按 `tuningSchema` 白名单独立记忆微调参数，
 *    已物理清退旧表面迁移逻辑，盘上残留旧键一律静默忽略）；
 * 3. 色彩系统（外置全风格共用）：presetId / activeCustomColorId / savedColorThemes（含 48 槽冻结明暗色板与老存档无损升格）/ inkPackId；
 * 4. 个人习惯（壁纸与阅读字号/字重，独立存于 preferencesStore；字体家族由激活 StylePack 1:1 决定）。
 */

const KEY_MODE = "mio.desktop.theme.mode";
const KEY_BOOT_BG_LIGHT = "mio.desktop.theme.bootBg.light.v1";
const KEY_BOOT_BG_DARK = "mio.desktop.theme.bootBg.dark.v1";
const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_TUNING_BY_STYLE = "mio.desktop.theme.tuningByStyle.v4";
const KEY_COLOR_PRESET = "mio.desktop.theme.colorPreset.v3";
const KEY_ACTIVE_CUSTOM_COLOR = "mio.desktop.theme.activeCustomColor.v3";
const KEY_SAVED_COLORS = "mio.desktop.theme.savedColors.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

const FORBIDDEN_TUNING_KEYS = new Set(["__proto__", "constructor", "prototype"]);
const VALID_HEX_RE = /^#[0-9a-fA-F]{6}$/;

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

function readStyleKit(): StylePackId {
  const primaryId = getPrimaryStylePackId();
  const raw = safeStorageGet(KEY_STYLE_KIT);
  if (typeof raw !== "string" || !isSyntacticallySafeStyleKitId(raw)) {
    pendingPersistedStyleKitId = null;
    return primaryId;
  }
  const v = raw.trim();
  if (isStylePackId(v)) {
    pendingPersistedStyleKitId = null;
    return v;
  }
  pendingPersistedStyleKitId = v;
  return primaryId;
}

function extractSafePrimitiveTuning(raw: Record<string, unknown>): Record<string, StyleTuningValue> {
  const clean: Record<string, StyleTuningValue> = {};
  for (const [k, v] of Object.entries(raw)) {
    if (FORBIDDEN_TUNING_KEYS.has(k)) continue;
    if (typeof v === "number" && Number.isFinite(v)) {
      clean[k] = v;
    } else if (typeof v === "boolean" || typeof v === "string") {
      clean[k] = v;
    }
  }
  return clean;
}

function sanitizeStoredEntryForPack(
  packId: string,
  rawObj: Record<string, unknown>,
): Record<string, StyleTuningValue> {
  if (!isStylePackId(packId)) {
    return extractSafePrimitiveTuning(rawObj);
  }
  if (Object.keys(rawObj).length === 0) {
    return {};
  }
  const pack = resolveStylePack(packId);
  const sanitized = sanitizeTuningValues(pack.tuningSchema, rawObj);
  return isTuningCustomized(pack.tuningSchema, sanitized) ? sanitized : {};
}

function parseJsonObjectSafe(raw: string | null): Record<string, unknown> | null {
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
    return parsed as Record<string, unknown>;
  } catch {
    // 损坏或截断的持久化 JSON 静默忽略，回退默认值
    return null;
  }
}

function readTuningByStyle(): Record<string, Record<string, StyleTuningValue>> {
  const out: Record<string, Record<string, StyleTuningValue>> = {};
  const parsedV4 = parseJsonObjectSafe(safeStorageGet(KEY_TUNING_BY_STYLE));
  if (parsedV4) {
    for (const [key, val] of Object.entries(parsedV4)) {
      if (!isSyntacticallySafeStyleKitId(key)) continue;
      if (!val || typeof val !== "object" || Array.isArray(val)) continue;
      const cleanKey = key.trim();
      out[cleanKey] = sanitizeStoredEntryForPack(cleanKey, val as Record<string, unknown>);
    }
  }
  return out;
}

function readPresetId(): ThemePresetId {
  const catalog = getColorCatalogFacade();
  const v = safeStorageGet(KEY_COLOR_PRESET);
  // 旧「马卡龙」已升级替换为「Holst 暮紫」，静默承接旧本地存档避免丢失选择
  if (v === "macaron") return "holst";
  if (v) {
    const matched = catalog.findPreset(v);
    if (matched) return matched.id;
  }
  return catalog.presets()[0].id;
}

function readSavedColors(): SavedCustomTheme[] {
  try {
    const raw = safeStorageGet(KEY_SAVED_COLORS);
    if (!raw) return [];
    const arr: unknown = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    const catalog = getColorCatalogFacade();
    const out: SavedCustomTheme[] = [];
    for (const item of arr) {
      const upgraded = catalog.upgradeLegacySavedCustomTheme(item);
      if (upgraded) out.push(upgraded);
    }
    return out;
  } catch {
    // 自定义配色列表 JSON 损坏时安全降级为空列表
    return [];
  }
}

function readActiveCustomColorId(saved: readonly SavedCustomTheme[]): string | null {
  const id = safeStorageGet(KEY_ACTIVE_CUSTOM_COLOR);
  if (!id) return null;
  return saved.some((t) => t.id === id) ? id : null;
}

function readInkPack(): InkPackId {
  const catalog = getColorCatalogFacade();
  const v = safeStorageGet(KEY_INK_PACK);
  if (v) {
    const matched = catalog.findInkPack(v);
    if (matched) return matched.id;
  }
  return catalog.inkPacks()[0].id;
}

interface ThemeState {
  colorMode: ColorMode;
  resolvedMode: "light" | "dark";

  styleKitId: StylePackId;
  tuningByStyleKit: Record<string, Record<string, StyleTuningValue>>;
  activeTuning: StyleTuningValues;
  isTuningCustomized: boolean;
  supportsWallpaper: boolean;
  supportsInkPack: boolean;

  presetId: ThemePresetId;
  activeCustomColorId: string | null;
  savedColorThemes: SavedCustomTheme[];
  inkPackId: InkPackId;

  setColorMode: (mode: ColorMode) => void;

  setStyleKitId: (id: StylePackId) => void;
  setStyleTuningValue: (key: string, value: StyleTuningValue) => void;
  resetStyleTuning: () => void;

  selectPresetColor: (presetId: ThemePresetId) => void;
  selectCustomColor: (id: string) => void;
  saveCustomColor: (entry: {
    id?: string;
    name: string;
    seedHex: string;
    variant: M3SchemeVariant;
  }) => SavedCustomTheme;
  importColorPresetJson: (rawJson: string) => ColorPresetImportResult;
  deleteCustomColor: (id: string) => void;
  setInkPackId: (inkPackId: InkPackId) => void;

  syncDocument: () => void;
  reloadFromStorage: () => void;
}

interface CoreThemeSnapshot {
  colorMode: ColorMode;
  styleKitId: StylePackId;
  tuningByStyleKit: Record<string, Record<string, StyleTuningValue>>;
  presetId: ThemePresetId;
  activeCustomColorId: string | null;
  savedColorThemes: SavedCustomTheme[];
  inkPackId: InkPackId;
}

function buildDerived(snap: CoreThemeSnapshot) {
  const pack = resolveStylePack(snap.styleKitId);
  const rawScoped = Object.prototype.hasOwnProperty.call(snap.tuningByStyleKit, pack.id)
    ? snap.tuningByStyleKit[pack.id]
    : undefined;
  const activeTuning = sanitizeTuningValues(pack.tuningSchema, rawScoped);
  return {
    ...snap,
    resolvedMode: resolveColorMode(snap.colorMode),
    activeTuning,
    isTuningCustomized: isTuningCustomized(pack.tuningSchema, activeTuning),
    supportsWallpaper: packSupportsCapability(pack, "wallpaper"),
    supportsInkPack: packSupportsCapability(pack, "ink_pack"),
  };
}

function syncDom(state: ReturnType<typeof buildDerived>) {
  const pack = resolveStylePack(state.styleKitId);
  const activeCustom = state.activeCustomColorId
    ? state.savedColorThemes.find((t) => t.id === state.activeCustomColorId) ?? null
    : null;
  const isDark = state.resolvedMode === "dark";
  const baseInput = getColorCatalogFacade().resolveBaseColorInput(
    state.presetId,
    isDark,
    activeCustom ? activeCustom.seedHex : null,
    activeCustom ? activeCustom.variant : "tonal_spot",
    state.inkPackId,
    activeCustom ? (isDark ? activeCustom.darkScheme : activeCustom.lightScheme) : null,
  );
  const { resolvedColors } = applyResolvedStylePackToDocument(pack, baseInput, state.activeTuning);
  const bgHex = resolvedColors.bg.trim();
  if (VALID_HEX_RE.test(bgHex)) {
    safeStorageSet(isDark ? KEY_BOOT_BG_DARK : KEY_BOOT_BG_LIGHT, bgHex);
  }
}

function loadInitial() {
  const savedColorThemes = readSavedColors();
  return buildDerived({
    colorMode: readMode(),
    styleKitId: readStyleKit(),
    tuningByStyleKit: readTuningByStyle(),
    presetId: readPresetId(),
    activeCustomColorId: readActiveCustomColorId(savedColorThemes),
    savedColorThemes,
    inkPackId: readInkPack(),
  });
}

function persistTuningMap(map: Record<string, Record<string, StyleTuningValue>>) {
  safeStorageSet(KEY_TUNING_BY_STYLE, JSON.stringify(map));
}

export const useThemeStore = create<ThemeState>((set, get) => {
  const initial = loadInitial();

  return {
    ...initial,

    setColorMode(colorMode) {
      safeStorageSet(KEY_MODE, colorMode);
      const next = buildDerived({ ...get(), colorMode });
      syncDom(next);
      set(next);
    },

    setStyleKitId(styleKitId) {
      pendingPersistedStyleKitId = null;
      const pack = resolveStylePack(styleKitId);
      safeStorageSet(KEY_STYLE_KIT, pack.id);
      const next = buildDerived({ ...get(), styleKitId: pack.id });
      syncDom(next);
      set(next);
    },

    setStyleTuningValue(key, value) {
      const s = get();
      const pack = resolveStylePack(s.styleKitId);
      if (FORBIDDEN_TUNING_KEYS.has(key) || !pack.tuningSchema.some((param) => param.key === key)) {
        return;
      }

      const sanitized = sanitizeTuningValues(pack.tuningSchema, {
        ...s.activeTuning,
        [key]: value,
      });
      const nextMap: Record<string, Record<string, StyleTuningValue>> = {
        ...s.tuningByStyleKit,
        [pack.id]: isTuningCustomized(pack.tuningSchema, sanitized) ? sanitized : {},
      };
      persistTuningMap(nextMap);
      const next = buildDerived({ ...s, tuningByStyleKit: nextMap });
      syncDom(next);
      set(next);
    },

    resetStyleTuning() {
      const s = get();
      const pack = resolveStylePack(s.styleKitId);
      const nextMap: Record<string, Record<string, StyleTuningValue>> = {
        ...s.tuningByStyleKit,
        [pack.id]: {},
      };
      persistTuningMap(nextMap);
      const next = buildDerived({ ...s, tuningByStyleKit: nextMap });
      syncDom(next);
      set(next);
    },

    selectPresetColor(presetId) {
      safeStorageSet(KEY_COLOR_PRESET, presetId);
      safeStorageRemove(KEY_ACTIVE_CUSTOM_COLOR);
      const next = buildDerived({ ...get(), presetId, activeCustomColorId: null });
      syncDom(next);
      set(next);
    },

    selectCustomColor(id) {
      const s = get();
      if (!s.savedColorThemes.some((t) => t.id === id)) return;
      safeStorageSet(KEY_ACTIVE_CUSTOM_COLOR, id);
      const next = buildDerived({ ...s, activeCustomColorId: id });
      syncDom(next);
      set(next);
    },

    saveCustomColor({ id, name, seedHex, variant }) {
      const upperHex = seedHex.trim().toUpperCase();
      if (!VALID_HEX_RE.test(upperHex)) {
        throw new Error(`Invalid #RRGGBB seedHex: "${seedHex}"`);
      }
      const s = get();
      const existingIdx = id ? s.savedColorThemes.findIndex((t) => t.id === id) : -1;
      const existing = existingIdx >= 0 ? s.savedColorThemes[existingIdx] : null;
      const resolvedId = existing ? existing.id : `m3-${Date.now()}`;
      const cleanName = name.trim() || upperHex;

      let entry: SavedCustomTheme;
      if (
        existing &&
        upperHex === existing.seedHex.trim().toUpperCase() &&
        variant === existing.variant
      ) {
        // 仅改名：100% 保留原有 frozen / spec2026 / fusion / spec2025 / contrastLevel 与明暗 48 槽
        entry = Object.freeze({
          ...existing,
          name: cleanName,
        });
      } else if (existing && existing.colorMode === "one") {
        // 单种子主题改色/改方案：保留其原有 spec 与 contrastLevel 重新烘焙
        entry = getColorCatalogFacade().bakeCustomTheme({
          id: resolvedId,
          name: cleanName,
          seedHex: upperHex,
          variant,
          colorMode: "one",
          spec: existing.spec,
          contrastLevel: existing.contrastLevel,
        });
      } else {
        entry = getColorCatalogFacade().bakeCustomTheme({
          id: resolvedId,
          name: cleanName,
          seedHex: upperHex,
          variant,
        });
      }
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
      syncDom(next);
      set(next);
      return entry;
    },

    importColorPresetJson(rawJson) {
      const result = getColorCatalogFacade().importColorPresetJson(rawJson);
      if (!result.ok) {
        return result;
      }
      const s = get();
      const entry = result.theme;
      const existingIdx = s.savedColorThemes.findIndex((t) => t.id === entry.id);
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
      syncDom(next);
      set(next);
      return result;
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
      syncDom(next);
      set(next);
    },

    setInkPackId(inkPackId) {
      safeStorageSet(KEY_INK_PACK, inkPackId);
      const next = buildDerived({ ...get(), inkPackId });
      syncDom(next);
      set(next);
    },

    syncDocument() {
      const next = buildDerived({ ...get() });
      syncDom(next);
      if (next.resolvedMode !== get().resolvedMode) {
        set({ resolvedMode: next.resolvedMode });
      }
    },

    reloadFromStorage() {
      const next = loadInitial();
      syncDom(next);
      set(next);
    },
  };
});

subscribeStylePackRegistry((event) => {
  const st = useThemeStore.getState();
  if (
    event.type === "unregister" &&
    (st.styleKitId === event.id || !isStylePackId(st.styleKitId))
  ) {
    const persisted = safeStorageGet(KEY_STYLE_KIT);
    if (typeof persisted === "string" && persisted.trim() === event.id) {
      pendingPersistedStyleKitId = event.id;
    }
    const next = buildDerived({ ...st, styleKitId: getPrimaryStylePackId() });
    syncDom(next);
    useThemeStore.setState(next);
    return;
  }

  if (event.type === "register") {
    const hasPendingEntry = Object.prototype.hasOwnProperty.call(st.tuningByStyleKit, event.id);
    const nextTuningMap = hasPendingEntry
      ? {
          ...st.tuningByStyleKit,
          [event.id]: sanitizeStoredEntryForPack(event.id, st.tuningByStyleKit[event.id]),
        }
      : st.tuningByStyleKit;

    if (st.styleKitId === event.id || pendingPersistedStyleKitId === event.id) {
      pendingPersistedStyleKitId = null;
      const next = buildDerived({
        ...st,
        styleKitId: event.id,
        tuningByStyleKit: nextTuningMap,
      });
      syncDom(next);
      useThemeStore.setState(next);
    } else if (hasPendingEntry) {
      useThemeStore.setState({ tuningByStyleKit: nextTuningMap });
    }
  }
});
