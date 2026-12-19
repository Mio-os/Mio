import { create } from "zustand";
import {
  DEFAULT_BG_GRADIENT_ID,
  DEFAULT_BG_SOLID_COLOR,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  DEFAULT_FONT_FAMILY_ID,
  resolveFontFamilyPreset,
} from "@/designsystem";
import {
  clearLocalWallpaperBlob,
  loadLocalWallpaperBlob,
  saveLocalWallpaperBlob,
} from "./wallpaperStorage";
import { captureEpoch } from "./epochGuard";
import { safeStorageGet, safeStorageSet } from "./safeStorage";

export type ChatBgMode = "default" | "solid" | "gradient" | "image";
export type BgImageSource = "local" | "url";
export type AssistantHeaderMode = "model" | "assistant" | "hidden";
export type StartupPage = "chat" | "home";

export interface DesktopPreferences {
  // 聊天背景
  bgMode: ChatBgMode;
  bgSolidColor: string;
  bgGradientId: string;
  bgImageSource: BgImageSource;
  bgImageUrl: string;
  bgLocalName: string;
  bgOpacity: number;
  // 字体
  fontFamilyId: string;
  fontSize: number;
  fontWeight: number;
  // 内容渲染
  renderMarkdown: boolean;
  renderLatex: boolean;
  // 消息展示
  showUserAvatar: boolean;
  assistantHeaderMode: AssistantHeaderMode;
  showMessageBubble: boolean;
  showDateTime: boolean;
  showTokenStats: boolean;
  // 动效与交互（已按桌面端裁掉安卓回弹、触觉反馈、通知流体云）
  avatarSurge: boolean;
  autoScroll: boolean;
  pinUserMessage: boolean;
  showMessageNav: boolean;
  // 启动逻辑
  startupPage: StartupPage;
  autoReconnectLastNode: boolean;
}

const DEFAULT_PREFS: DesktopPreferences = {
  bgMode: "default",
  bgSolidColor: DEFAULT_BG_SOLID_COLOR,
  bgGradientId: DEFAULT_BG_GRADIENT_ID,
  bgImageSource: "local",
  bgImageUrl: "",
  bgLocalName: "",
  bgOpacity: 0.45,
  fontFamilyId: DEFAULT_FONT_FAMILY_ID,
  fontSize: DEFAULT_CHAT_FONT_SIZE,
  fontWeight: DEFAULT_CHAT_FONT_WEIGHT,
  renderMarkdown: true,
  renderLatex: true,
  showUserAvatar: false,
  assistantHeaderMode: "model",
  showMessageBubble: true,
  showDateTime: false,
  showTokenStats: true,
  avatarSurge: true,
  autoScroll: true,
  pinUserMessage: false,
  showMessageNav: false,
  startupPage: "chat",
  autoReconnectLastNode: true,
};

const STORAGE_KEY = "mio.desktop.preferences.v1";

function loadPreferences(): DesktopPreferences {
  try {
    const raw = safeStorageGet(STORAGE_KEY);
    if (!raw) return DEFAULT_PREFS;
    return { ...DEFAULT_PREFS, ...(JSON.parse(raw) as Partial<DesktopPreferences>) };
  } catch {
    return DEFAULT_PREFS;
  }
}

export function applyPreferencesToDocument(
  prefs: DesktopPreferences,
  bgLocalObjectUrl = "",
) {
  const root = document.documentElement;
  const font = resolveFontFamilyPreset(prefs.fontFamilyId);
  root.style.setProperty("--mio-chat-font-family", font.css);
  root.style.setProperty("--mio-chat-font-size", `${prefs.fontSize}px`);
  root.style.setProperty("--mio-chat-font-weight", String(prefs.fontWeight));
  const hasRichBg =
    prefs.bgMode === "gradient" ||
    (prefs.bgMode === "image" &&
      Boolean(
        resolveEffectiveBgImage({
          bgImageSource: prefs.bgImageSource,
          bgLocalObjectUrl,
          bgImageUrl: prefs.bgImageUrl,
        }),
      ));
  root.dataset.richBg = hasRichBg ? "true" : "false";
}

interface PreferencesState extends DesktopPreferences {
  /** 运行期由 IndexedDB 水合的本地壁纸 ObjectURL（不落盘到 localStorage）。 */
  bgLocalObjectUrl: string;
  bgLocalSize: number;
  update: <K extends keyof DesktopPreferences>(key: K, value: DesktopPreferences[K]) => void;
  setLocalWallpaper: (file: File) => Promise<void>;
  clearLocalWallpaper: () => Promise<void>;
  hydrateLocalWallpaper: () => Promise<void>;
  resetDefaults: () => void;
  syncDocument: () => void;
}

export function resolveEffectiveBgImage(state: {
  bgImageSource: BgImageSource;
  bgLocalObjectUrl: string;
  bgImageUrl: string;
}): string {
  if (state.bgImageSource === "local" && state.bgLocalObjectUrl) {
    return state.bgLocalObjectUrl;
  }
  if (state.bgImageSource === "url" && state.bgImageUrl.trim()) {
    return state.bgImageUrl.trim();
  }
  return state.bgLocalObjectUrl || state.bgImageUrl.trim();
}

let wallpaperOpSeq = 0;

function revokeBlobUrl(url: string) {
  if (url && url.startsWith("blob:")) {
    URL.revokeObjectURL(url);
  }
}

export const usePreferencesStore = create<PreferencesState>((set, get) => ({
  ...loadPreferences(),
  bgLocalObjectUrl: "",
  bgLocalSize: 0,

  update(key, value) {
    set({ [key]: value } as Partial<PreferencesState>);
    const next = extractData(get());
    safeStorageSet(STORAGE_KEY, JSON.stringify(next));
    applyPreferencesToDocument(next, get().bgLocalObjectUrl);
  },

  async setLocalWallpaper(file: File) {
    wallpaperOpSeq += 1;
    const guard = captureEpoch(() => wallpaperOpSeq);
    const loaded = await saveLocalWallpaperBlob(file);
    if (!guard.isFresh()) {
      revokeBlobUrl(loaded.objectUrl);
      return;
    }
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl !== loaded.objectUrl) {
      revokeBlobUrl(prevUrl);
    }
    set({
      bgMode: "image",
      bgImageSource: "local",
      bgLocalName: loaded.name,
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalSize: loaded.size,
    });
    const next = extractData(get());
    safeStorageSet(STORAGE_KEY, JSON.stringify(next));
    applyPreferencesToDocument(next, loaded.objectUrl);
  },

  async clearLocalWallpaper() {
    wallpaperOpSeq += 1;
    const guard = captureEpoch(() => wallpaperOpSeq);
    revokeBlobUrl(get().bgLocalObjectUrl);
    set({
      bgLocalName: "",
      bgLocalObjectUrl: "",
      bgLocalSize: 0,
      bgImageSource: get().bgImageUrl.trim() ? "url" : "local",
    });
    const next = extractData(get());
    safeStorageSet(STORAGE_KEY, JSON.stringify(next));
    applyPreferencesToDocument(next, "");
    await clearLocalWallpaperBlob();
    if (!guard.isFresh()) return;
  },

  async hydrateLocalWallpaper() {
    wallpaperOpSeq += 1;
    const guard = captureEpoch(() => wallpaperOpSeq);
    const loaded = await loadLocalWallpaperBlob();
    if (!loaded) return;
    if (!guard.isFresh()) {
      revokeBlobUrl(loaded.objectUrl);
      return;
    }
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl !== loaded.objectUrl) {
      revokeBlobUrl(prevUrl);
    }
    set({
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalName: loaded.name || get().bgLocalName,
      bgLocalSize: loaded.size,
    });
    applyPreferencesToDocument(extractData(get()), loaded.objectUrl);
  },

  resetDefaults() {
    wallpaperOpSeq += 1;
    revokeBlobUrl(get().bgLocalObjectUrl);
    void clearLocalWallpaperBlob();
    set({ ...DEFAULT_PREFS, bgLocalObjectUrl: "", bgLocalSize: 0 });
    safeStorageSet(STORAGE_KEY, JSON.stringify(DEFAULT_PREFS));
    applyPreferencesToDocument(DEFAULT_PREFS, "");
  },

  syncDocument() {
    applyPreferencesToDocument(extractData(get()), get().bgLocalObjectUrl);
    void get().hydrateLocalWallpaper();
  },
}));

function extractData(s: PreferencesState): DesktopPreferences {
  return {
    bgMode: s.bgMode,
    bgSolidColor: s.bgSolidColor,
    bgGradientId: s.bgGradientId,
    bgImageSource: s.bgImageSource,
    bgImageUrl: s.bgImageUrl,
    bgLocalName: s.bgLocalName,
    bgOpacity: s.bgOpacity,
    fontFamilyId: s.fontFamilyId,
    fontSize: s.fontSize,
    fontWeight: s.fontWeight,
    renderMarkdown: s.renderMarkdown,
    renderLatex: s.renderLatex,
    showUserAvatar: s.showUserAvatar,
    assistantHeaderMode: s.assistantHeaderMode,
    showMessageBubble: s.showMessageBubble,
    showDateTime: s.showDateTime,
    showTokenStats: s.showTokenStats,
    avatarSurge: s.avatarSurge,
    autoScroll: s.autoScroll,
    pinUserMessage: s.pinUserMessage,
    showMessageNav: s.showMessageNav,
    startupPage: s.startupPage,
    autoReconnectLastNode: s.autoReconnectLastNode,
  };
}
