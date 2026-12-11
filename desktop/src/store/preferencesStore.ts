import { create } from "zustand";
import {
  clearLocalWallpaperBlob,
  loadLocalWallpaperBlob,
  saveLocalWallpaperBlob,
} from "./wallpaperStorage";

export type ChatBgMode = "default" | "solid" | "gradient" | "image";
export type BgImageSource = "local" | "url";
export type AssistantHeaderMode = "model" | "assistant" | "hidden";
export type StartupPage = "chat" | "home";

export interface FontFamilyPreset {
  id: string;
  label: string;
  css: string;
}

export const FONT_FAMILY_PRESETS: readonly FontFamilyPreset[] = [
  {
    id: "system",
    label: "系统默认",
    css: '"Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, sans-serif',
  },
  {
    id: "yahei",
    label: "微软雅黑",
    css: '"Microsoft YaHei UI", "Microsoft YaHei", sans-serif',
  },
  {
    id: "serif",
    label: "明朝 / 宋体",
    css: '"Noto Serif SC", "Source Han Serif SC", "Songti SC", Georgia, serif',
  },
  {
    id: "kaiti",
    label: "楷体 / 文学",
    css: '"LXGW WenKai", "Kaiti SC", "STKaiti", KaiTi, serif',
  },
  {
    id: "mono",
    label: "等宽极客",
    css: '"Cascadia Code", "JetBrains Mono", Consolas, monospace',
  },
];

export const FONT_WEIGHT_OPTIONS: readonly { value: number; label: string }[] = [
  { value: 300, label: "细体 (300)" },
  { value: 400, label: "常规 (400)" },
  { value: 500, label: "中等 (500)" },
  { value: 600, label: "半粗 (600)" },
  { value: 700, label: "粗体 (700)" },
];

export interface GradientPreset {
  id: string;
  label: string;
  lightCss: string;
  darkCss: string;
}

export const GRADIENT_PRESETS: readonly GradientPreset[] = [
  {
    id: "warm_paper",
    label: "暖纸晨曦",
    lightCss: "linear-gradient(145deg, #fbf7f0 0%, #f4e6d8 52%, #f8f2ea 100%)",
    darkCss: "linear-gradient(145deg, #1f1c1a 0%, #2a211c 52%, #1d1b1a 100%)",
  },
  {
    id: "mist_pine",
    label: "松烟雾蓝",
    lightCss: "linear-gradient(145deg, #f2f7f5 0%, #dcebe5 50%, #edf4f8 100%)",
    darkCss: "linear-gradient(145deg, #161d1b 0%, #1b2824 52%, #161c22 100%)",
  },
  {
    id: "sakura_cloud",
    label: "樱云浅紫",
    lightCss: "linear-gradient(145deg, #fff6f9 0%, #f5e2ee 50%, #ece6f8 100%)",
    darkCss: "linear-gradient(145deg, #1d171b 0%, #291d26 50%, #1d1a27 100%)",
  },
  {
    id: "aurora_dusk",
    label: "暮光极光",
    lightCss: "linear-gradient(135deg, #eef4ff 0%, #f5ecff 50%, #fff0e8 100%)",
    darkCss: "linear-gradient(135deg, #161b26 0%, #221b2c 50%, #261c18 100%)",
  },
];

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
  renderMermaid: boolean;
  renderHtml: boolean;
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
  bgSolidColor: "#FAF9F5",
  bgGradientId: "warm_paper",
  bgImageSource: "local",
  bgImageUrl: "",
  bgLocalName: "",
  bgOpacity: 0.45,
  fontFamilyId: "system",
  fontSize: 14.5,
  fontWeight: 400,
  renderMarkdown: true,
  renderLatex: true,
  renderMermaid: true,
  renderHtml: false,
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
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return DEFAULT_PREFS;
    return { ...DEFAULT_PREFS, ...(JSON.parse(raw) as Partial<DesktopPreferences>) };
  } catch {
    return DEFAULT_PREFS;
  }
}

export function applyPreferencesToDocument(prefs: DesktopPreferences) {
  const root = document.documentElement;
  const font = FONT_FAMILY_PRESETS.find((f) => f.id === prefs.fontFamilyId) ?? FONT_FAMILY_PRESETS[0];
  root.style.setProperty("--mio-chat-font-family", font.css);
  root.style.setProperty("--mio-chat-font-size", `${prefs.fontSize}px`);
  root.style.setProperty("--mio-chat-font-weight", String(prefs.fontWeight));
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

export const usePreferencesStore = create<PreferencesState>((set, get) => ({
  ...loadPreferences(),
  bgLocalObjectUrl: "",
  bgLocalSize: 0,

  update(key, value) {
    set({ [key]: value } as Partial<PreferencesState>);
    const next = extractData(get());
    localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    applyPreferencesToDocument(next);
  },

  async setLocalWallpaper(file: File) {
    const prevUrl = get().bgLocalObjectUrl;
    const loaded = await saveLocalWallpaperBlob(file);
    if (prevUrl && prevUrl.startsWith("blob:")) {
      URL.revokeObjectURL(prevUrl);
    }
    set({
      bgMode: "image",
      bgImageSource: "local",
      bgLocalName: loaded.name,
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalSize: loaded.size,
    });
    const next = extractData(get());
    localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
  },

  async clearLocalWallpaper() {
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl && prevUrl.startsWith("blob:")) {
      URL.revokeObjectURL(prevUrl);
    }
    await clearLocalWallpaperBlob();
    set({
      bgLocalName: "",
      bgLocalObjectUrl: "",
      bgLocalSize: 0,
      bgImageSource: get().bgImageUrl.trim() ? "url" : "local",
    });
    const next = extractData(get());
    localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
  },

  async hydrateLocalWallpaper() {
    const loaded = await loadLocalWallpaperBlob();
    if (!loaded) return;
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl && prevUrl.startsWith("blob:")) {
      URL.revokeObjectURL(prevUrl);
    }
    set({
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalName: loaded.name || get().bgLocalName,
      bgLocalSize: loaded.size,
    });
  },

  resetDefaults() {
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl && prevUrl.startsWith("blob:")) {
      URL.revokeObjectURL(prevUrl);
    }
    void clearLocalWallpaperBlob();
    set({ ...DEFAULT_PREFS, bgLocalObjectUrl: "", bgLocalSize: 0 });
    localStorage.setItem(STORAGE_KEY, JSON.stringify(DEFAULT_PREFS));
    applyPreferencesToDocument(DEFAULT_PREFS);
  },

  syncDocument() {
    applyPreferencesToDocument(extractData(get()));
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
    renderMermaid: s.renderMermaid,
    renderHtml: s.renderHtml,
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
