import { create } from "zustand";
import {
  applyMioThemeToDocument,
  DEFAULT_STYLE_PACK_ID,
  INK_PACK_MAP,
  isStylePackId,
  isSyntacticallySafeStyleKitId,
  isTuningCustomized,
  migrateLegacySurfaceV3Entry,
  resolveStylePack,
  sanitizeTuningValues,
  subscribeStylePackRegistry,
  type ColorMode,
  type InkPackId,
  type M3SchemeVariant,
  type PreferenceSuspensions,
  type SavedCustomTheme,
  type StylePackId,
  type StyleTuningValue,
  type StyleTuningValues,
  type ThemePresetId,
} from "@/designsystem";
import { safeStorageGet, safeStorageRemove, safeStorageSet } from "./safeStorage";

/**
 * 桌面端 4 层正交外观状态仓库（开放式 StylePack 架构）：
 * 1. 环境态（全局共用）：colorMode（跟随系统 / 浅色 / 深色）；
 * 2. UI 风格本体（各自独立）：styleKitId + tuningByStyleKit（每套风格按 `tuningSchema` 白名单独立记忆微调参数，
 *    零跨基底大类切换；旧 `surfaceByStyle.v3` 仅对尚未在 v4 显式存在的同基底条目做单条容错迁移）；
 * 3. 色彩系统（外置全风格共用）：presetId / activeCustomColorId / savedColorThemes / inkPackId；
 * 4. 个人习惯（壁纸与阅读字号/字重，独立存于 preferencesStore；字体家族由激活 StylePack 1:1 决定）。
 */

const KEY_MODE = "mio.desktop.theme.mode";
const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_TUNING_BY_STYLE = "mio.desktop.theme.tuningByStyle.v4";
const LEGACY_KEY_SURFACE_BY_STYLE = "mio.desktop.theme.surfaceByStyle.v3";
const KEY_COLOR_PRESET = "mio.desktop.theme.colorPreset.v3";
const KEY_ACTIVE_CUSTOM_COLOR = "mio.desktop.theme.activeCustomColor.v3";
const KEY_SAVED_COLORS = "mio.desktop.theme.savedColors.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

const FORBIDDEN_TUNING_KEYS = new Set(["__proto__", "constructor", "prototype"]);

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
  const raw = safeStorageGet(KEY_STYLE_KIT);
  if (typeof raw !== "string" || !isSyntacticallySafeStyleKitId(raw)) {
    pendingPersistedStyleKitId = null;
    return DEFAULT_STYLE_PACK_ID;
  }
  const v = raw.trim();
  if (isStylePackId(v)) {
    pendingPersistedStyleKitId = null;
    return v;
  }
  pendingPersistedStyleKitId = v;
  return DEFAULT_STYLE_PACK_ID;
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
  const explicitV4Keys = new Set<string>();

  const parsedV4 = parseJsonObjectSafe(safeStorageGet(KEY_TUNING_BY_STYLE));
  if (parsedV4) {
    for (const [key, val] of Object.entries(parsedV4)) {
      if (!isSyntacticallySafeStyleKitId(key)) continue;
      if (!val || typeof val !== "object" || Array.isArray(val)) continue;
      const cleanKey = key.trim();
      explicitV4Keys.add(cleanKey);
      out[cleanKey] = sanitizeStoredEntryForPack(cleanKey, val as Record<string, unknown>);
    }
  }

  // 单条容错迁移旧 v3：仅当该风格尚未在 v4 显式存在且旧条目与该风格基调一致时迁入浮点微调
  const parsedV3 = parseJsonObjectSafe(safeStorageGet(LEGACY_KEY_SURFACE_BY_STYLE));
  if (parsedV3) {
    for (const [key, val] of Object.entries(parsedV3)) {
      if (!isSyntacticallySafeStyleKitId(key)) continue;
      const cleanKey = key.trim();
      if (explicitV4Keys.has(cleanKey)) continue;
      const migrated = migrateLegacySurfaceV3Entry(cleanKey, val);
      if (!migrated) continue;
      const pack = resolveStylePack(cleanKey);
      if (isTuningCustomized(pack.tuningSchema, migrated)) {
        out[cleanKey] = migrated;
      }
    }
  }

  return out;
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
    const arr: unknown = JSON.parse(raw);
    if (!Array.isArray(arr)) return [];
    return arr.filter(
      (item): item is SavedCustomTheme =>
        Boolean(
          item &&
            typeof item === "object" &&
            typeof (item as SavedCustomTheme).id === "string" &&
            typeof (item as SavedCustomTheme).name === "string" &&
            typeof (item as SavedCustomTheme).seedHex === "string" &&
            /^#[0-9a-fA-F]{6}$/.test((item as SavedCustomTheme).seedHex),
        ),
    );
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
  const v = safeStorageGet(KEY_INK_PACK);
  if (v && INK_PACK_MAP.has(v as InkPackId)) return v as InkPackId;
  return "standard";
}

interface ThemeState {
  // 第 1 层：环境态（全局共用）
  colorMode: ColorMode;
  resolvedMode: "light" | "dark";

  // 第 2 层：UI 风格本体（按风格独立记忆声明式微调参数，零跨基底切换）
  styleKitId: StylePackId;
  tuningByStyleKit: Record<string, Record<string, StyleTuningValue>>;
  activeTuning: StyleTuningValues;
  isTuningCustomized: boolean;
  suspensions: PreferenceSuspensions;
  suspendsWallpaper: boolean;

  // 第 3 层：外置色彩系统（跨所有 UI 风格共用）
  presetId: ThemePresetId;
  activeCustomColorId: string | null;
  savedColorThemes: SavedCustomTheme[];
  inkPackId: InkPackId;

  // 第 1 层操作
  setColorMode: (mode: ColorMode) => void;

  // 第 2 层操作（仅影响当前 UI 风格，绝不改配色、明暗与外置偏好）
  setStyleKitId: (id: StylePackId) => void;
  setStyleTuningValue: (key: string, value: StyleTuningValue) => void;
  resetStyleTuning: () => void;

  // 第 3 层操作（全风格共用，绝不改 UI 风格与微调）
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
    suspensions: pack.suspensions,
    suspendsWallpaper: pack.suspensions.suspendWallpaper,
  };
}

function syncDom(state: ReturnType<typeof buildDerived>) {
  const activeCustom = state.activeCustomColorId
    ? state.savedColorThemes.find((t) => t.id === state.activeCustomColorId) ?? null
    : null;

  applyMioThemeToDocument(
    state.presetId,
    state.colorMode,
    state.activeTuning,
    activeCustom ? activeCustom.seedHex : null,
    activeCustom ? activeCustom.variant : "tonal_spot",
    state.inkPackId,
    state.styleKitId,
  );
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
      // 显式写入空对象接管标记，确保冷重启时绝不从旧 v3 存档复活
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
      syncDom(next);
      set(next);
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
    // 仅运行时回退至默认风格包，严禁覆写 localStorage 中的 KEY_STYLE_KIT（与 pendingPersistedStyleKitId 对称）
    const persisted = safeStorageGet(KEY_STYLE_KIT);
    if (typeof persisted === "string" && persisted.trim() === event.id) {
      pendingPersistedStyleKitId = event.id;
    }
    const next = buildDerived({ ...st, styleKitId: DEFAULT_STYLE_PACK_ID });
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
