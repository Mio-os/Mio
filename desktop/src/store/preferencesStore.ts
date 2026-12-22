import { create } from "zustand";
import { useShallow } from "zustand/react/shallow";
import type {
  NodeBackground,
  NodeBackgroundPatch,
  NodeBackgroundSlot,
} from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import { isBrowserWebRuntime } from "@/api/webAuth";
import {
  DEFAULT_BG_GRADIENT_ID,
  DEFAULT_BG_SOLID_COLOR,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  DEFAULT_FONT_FAMILY_ID,
  resolveFontFamilyPreset,
} from "@/designsystem";
import { captureEpoch } from "./epochGuard";
import {
  detectViewportSlot,
  hydrateNodeSlotBlobs,
  revokeBlobUrl,
} from "./nodeBackgroundSync";
import { registerNodeScopeReset } from "./nodeScopeReset";
import { safeStorageGet, safeStorageSet } from "./safeStorage";
import {
  clearLocalWallpaperBlob,
  loadLocalWallpaperBlob,
  saveLocalWallpaperBlob,
} from "./wallpaperStorage";

export type ChatBgMode = "default" | "solid" | "gradient" | "image";
export type BgImageSource = "local" | "url";
export type BgSourcePolicy = "follow_node" | "local";
export type AssistantHeaderMode = "model" | "assistant" | "hidden";
export type StartupPage = "chat" | "home";

export interface DesktopPreferences {
  // 聊天背景（本机覆盖偏好 + 来源策略）
  bgSourcePolicy: BgSourcePolicy;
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
  // 动效与交互
  avatarSurge: boolean;
  autoScroll: boolean;
  pinUserMessage: boolean;
  showMessageNav: boolean;
  // 启动逻辑
  startupPage: StartupPage;
  autoReconnectLastNode: boolean;
}

const DEFAULT_PREFS: DesktopPreferences = {
  bgSourcePolicy: "follow_node",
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
    const parsed = JSON.parse(raw) as Partial<DesktopPreferences>;
    // 兼容老用户：此前已选过本机非默认背景且尚未写入 bgSourcePolicy 时，保留其本机覆盖不突兀重置
    const hasLegacyLocalBg =
      parsed.bgSourcePolicy === undefined &&
      !isBrowserWebRuntime() &&
      Boolean(parsed.bgMode && parsed.bgMode !== "default");
    return {
      ...DEFAULT_PREFS,
      ...parsed,
      bgSourcePolicy: hasLegacyLocalBg
        ? "local"
        : parsed.bgSourcePolicy === "local"
          ? "local"
          : "follow_node",
    };
  } catch (err) {
    console.warn("[preferencesStore] 读取本地偏好失败，回退默认配置:", err);
    return DEFAULT_PREFS;
  }
}

export interface EffectiveBackgroundView {
  bgMode: ChatBgMode;
  bgSolidColor: string;
  bgGradientId: string;
  bgOpacity: number;
  activeImageUrl: string;
  isNodeManaged: boolean;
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

export function resolveEffectiveBgView(state: {
  bgSourcePolicy: BgSourcePolicy;
  bgMode: ChatBgMode;
  bgSolidColor: string;
  bgGradientId: string;
  bgImageSource: BgImageSource;
  bgLocalObjectUrl: string;
  bgImageUrl: string;
  bgOpacity: number;
  nodeBg: NodeBackground | null;
  nodeBgLandscapeUrl: string;
  nodeBgPortraitUrl: string;
  viewportSlot: NodeBackgroundSlot;
}): EffectiveBackgroundView {
  const forceNode = isBrowserWebRuntime();
  if (forceNode && state.nodeBg === null) {
    return {
      bgMode: "default",
      bgSolidColor: state.bgSolidColor,
      bgGradientId: state.bgGradientId,
      bgOpacity: state.bgOpacity,
      activeImageUrl: "",
      isNodeManaged: true,
    };
  }
  const useNode = (forceNode || state.bgSourcePolicy === "follow_node") && state.nodeBg !== null;
  if (useNode && state.nodeBg) {
    const nb = state.nodeBg;
    const mode: ChatBgMode =
      nb.mode === "image"
        ? "image"
        : nb.mode === "gradient"
          ? "gradient"
          : nb.solidColor.trim()
            ? "solid"
            : "default";
    const activeImageUrl =
      mode === "image"
        ? state.viewportSlot === "portrait"
          ? state.nodeBgPortraitUrl || state.nodeBgLandscapeUrl
          : state.nodeBgLandscapeUrl || state.nodeBgPortraitUrl
        : "";
    return {
      bgMode: mode,
      bgSolidColor: nb.solidColor.trim() || state.bgSolidColor,
      bgGradientId: nb.gradientId || state.bgGradientId,
      bgOpacity: nb.imageOpacity,
      activeImageUrl,
      isNodeManaged: true,
    };
  }
  const activeImageUrl =
    state.bgMode === "image"
      ? resolveEffectiveBgImage({
          bgImageSource: state.bgImageSource,
          bgLocalObjectUrl: state.bgLocalObjectUrl,
          bgImageUrl: state.bgImageUrl,
        })
      : "";
  return {
    bgMode: state.bgMode,
    bgSolidColor: state.bgSolidColor,
    bgGradientId: state.bgGradientId,
    bgOpacity: state.bgOpacity,
    activeImageUrl,
    isNodeManaged: false,
  };
}

export function applyPreferencesToDocument(
  prefs: DesktopPreferences,
  bgLocalObjectUrl = "",
  nodeSlice?: {
    nodeBg: NodeBackground | null;
    nodeBgLandscapeUrl: string;
    nodeBgPortraitUrl: string;
    viewportSlot: NodeBackgroundSlot;
  },
) {
  const root = document.documentElement;
  const font = resolveFontFamilyPreset(prefs.fontFamilyId);
  root.style.setProperty("--mio-chat-font-family", font.css);
  root.style.setProperty("--mio-chat-font-size", `${prefs.fontSize}px`);
  root.style.setProperty("--mio-chat-font-weight", String(prefs.fontWeight));
  const resolved = resolveEffectiveBgView({
    ...prefs,
    bgLocalObjectUrl,
    nodeBg: nodeSlice?.nodeBg ?? null,
    nodeBgLandscapeUrl: nodeSlice?.nodeBgLandscapeUrl ?? "",
    nodeBgPortraitUrl: nodeSlice?.nodeBgPortraitUrl ?? "",
    viewportSlot: nodeSlice?.viewportSlot ?? detectViewportSlot(),
  });
  const hasRichBg =
    resolved.bgMode === "gradient" ||
    (resolved.bgMode === "image" && Boolean(resolved.activeImageUrl));
  root.dataset.richBg = hasRichBg ? "true" : "false";
}

interface PreferencesState extends DesktopPreferences {
  bgLocalObjectUrl: string;
  bgLocalSize: number;
  activeBgNodeId: string;
  nodeBg: NodeBackground | null;
  nodeBgSyncing: boolean;
  nodeBgLandscapeUrl: string;
  nodeBgLandscapeVer: string;
  nodeBgPortraitUrl: string;
  nodeBgPortraitVer: string;
  viewportSlot: NodeBackgroundSlot;
  update: <K extends keyof DesktopPreferences>(key: K, value: DesktopPreferences[K]) => void;
  setViewportSlot: (slot: NodeBackgroundSlot) => void;
  setLocalWallpaper: (file: File, nodeId?: string) => Promise<void>;
  clearLocalWallpaper: (nodeId?: string) => Promise<void>;
  hydrateLocalWallpaper: (nodeId?: string) => Promise<void>;
  syncNodeBackground: (client: MioBackendClient | null, nodeId?: string) => Promise<void>;
  updateNodeBackground: (
    client: MioBackendClient,
    patch: NodeBackgroundPatch,
  ) => Promise<NodeBackground>;
  uploadNodeWallpaper: (
    client: MioBackendClient,
    slot: NodeBackgroundSlot,
    file: Blob,
  ) => Promise<NodeBackground>;
  deleteNodeWallpaper: (
    client: MioBackendClient,
    slot: NodeBackgroundSlot,
  ) => Promise<NodeBackground>;
  resetDefaults: () => void;
  syncDocument: () => void;
}

let wallpaperOpSeq = 0;
let nodeBgOpSeq = 0;

function applyDocFromState(s: PreferencesState) {
  applyPreferencesToDocument(extractData(s), s.bgLocalObjectUrl, {
    nodeBg: s.nodeBg,
    nodeBgLandscapeUrl: s.nodeBgLandscapeUrl,
    nodeBgPortraitUrl: s.nodeBgPortraitUrl,
    viewportSlot: s.viewportSlot,
  });
}

export const usePreferencesStore = create<PreferencesState>((set, get) => ({
  ...loadPreferences(),
  bgLocalObjectUrl: "",
  bgLocalSize: 0,
  activeBgNodeId: "local",
  nodeBg: null,
  nodeBgSyncing: false,
  nodeBgLandscapeUrl: "",
  nodeBgLandscapeVer: "",
  nodeBgPortraitUrl: "",
  nodeBgPortraitVer: "",
  viewportSlot: detectViewportSlot(),

  update(key, value) {
    set({ [key]: value } as Partial<PreferencesState>);
    const next = extractData(get());
    safeStorageSet(STORAGE_KEY, JSON.stringify(next));
    applyDocFromState(get());
  },

  setViewportSlot(slot) {
    if (get().viewportSlot === slot) return;
    set({ viewportSlot: slot });
    applyDocFromState(get());
  },

  async setLocalWallpaper(file: File, nodeId?: string) {
    const targetNode = (nodeId ?? get().activeBgNodeId).trim();
    if (!targetNode) {
      throw new Error("当前未选择节点，无法保存本机壁纸");
    }
    wallpaperOpSeq += 1;
    const guard = captureEpoch(() => wallpaperOpSeq);
    const loaded = await saveLocalWallpaperBlob(file, targetNode);
    if (!guard.isFresh()) {
      revokeBlobUrl(loaded.objectUrl);
      return;
    }
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl !== loaded.objectUrl) {
      revokeBlobUrl(prevUrl);
    }
    set({
      activeBgNodeId: targetNode,
      bgMode: "image",
      bgImageSource: "local",
      bgLocalName: loaded.name,
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalSize: loaded.size,
    });
    const next = extractData(get());
    safeStorageSet(STORAGE_KEY, JSON.stringify(next));
    applyDocFromState(get());
  },

  async clearLocalWallpaper(nodeId?: string) {
    const targetNode = (nodeId ?? get().activeBgNodeId).trim();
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
    applyDocFromState(get());
    if (targetNode) {
      await clearLocalWallpaperBlob(targetNode);
    }
    if (!guard.isFresh()) return;
  },

  async hydrateLocalWallpaper(nodeId?: string) {
    const targetNode = (nodeId ?? get().activeBgNodeId).trim();
    wallpaperOpSeq += 1;
    if (!targetNode) {
      const prevUrl = get().bgLocalObjectUrl;
      if (prevUrl || get().bgLocalName) {
        revokeBlobUrl(prevUrl);
        set({ bgLocalObjectUrl: "", bgLocalName: "", bgLocalSize: 0 });
        applyDocFromState(get());
      }
      return;
    }
    const guard = captureEpoch(() => wallpaperOpSeq);
    const loaded = await loadLocalWallpaperBlob(targetNode);
    if (!guard.isFresh()) {
      if (loaded) revokeBlobUrl(loaded.objectUrl);
      return;
    }
    const prevUrl = get().bgLocalObjectUrl;
    if (!loaded) {
      if (prevUrl || get().bgLocalName) {
        revokeBlobUrl(prevUrl);
        set({ bgLocalObjectUrl: "", bgLocalName: "", bgLocalSize: 0 });
        applyDocFromState(get());
      }
      return;
    }
    if (prevUrl !== loaded.objectUrl) {
      revokeBlobUrl(prevUrl);
    }
    set({
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalName: loaded.name || get().bgLocalName,
      bgLocalSize: loaded.size,
    });
    applyDocFromState(get());
  },

  async syncNodeBackground(client, nodeId) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    if (!client) {
      set({ nodeBgSyncing: false });
      return;
    }
    if (nodeId) {
      set({ activeBgNodeId: nodeId });
    }
    set({ nodeBgSyncing: true });
    try {
      const dto = await client.getNodeBackground();
      if (!guard.isFresh()) return;
      set({ nodeBg: dto });
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, dto, guard, get, set, () => applyDocFromState(get()));
    } catch (err) {
      if (guard.isFresh()) {
        console.warn("[preferencesStore] 同步节点云端背景失败:", err);
      }
    } finally {
      if (guard.isFresh()) set({ nodeBgSyncing: false });
    }
  },

  async updateNodeBackground(client, patch) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    try {
      const dto = await client.updateNodeBackground(patch);
      if (!guard.isFresh()) return dto;
      set({ nodeBg: dto, nodeBgSyncing: Boolean(dto.hasLandscape || dto.hasPortrait) });
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, dto, guard, get, set, () => applyDocFromState(get()));
      return dto;
    } finally {
      if (guard.isFresh()) set({ nodeBgSyncing: false });
    }
  },

  async uploadNodeWallpaper(client, slot, file) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    try {
      const dto = await client.uploadNodeBackgroundImage(slot, file);
      if (!guard.isFresh()) return dto;
      set({ nodeBg: dto, nodeBgSyncing: Boolean(dto.hasLandscape || dto.hasPortrait) });
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, dto, guard, get, set, () => applyDocFromState(get()));
      return dto;
    } finally {
      if (guard.isFresh()) set({ nodeBgSyncing: false });
    }
  },

  async deleteNodeWallpaper(client, slot) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    try {
      const dto = await client.deleteNodeBackgroundImage(slot);
      if (!guard.isFresh()) return dto;
      set({ nodeBg: dto });
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, dto, guard, get, set, () => applyDocFromState(get()));
      return dto;
    } finally {
      if (guard.isFresh()) set({ nodeBgSyncing: false });
    }
  },

  resetDefaults() {
    wallpaperOpSeq += 1;
    revokeBlobUrl(get().bgLocalObjectUrl);
    const targetNode = get().activeBgNodeId.trim();
    if (targetNode) {
      void clearLocalWallpaperBlob(targetNode);
    }
    set({ ...DEFAULT_PREFS, bgLocalObjectUrl: "", bgLocalSize: 0 });
    safeStorageSet(STORAGE_KEY, JSON.stringify(DEFAULT_PREFS));
    applyDocFromState(get());
  },

  syncDocument() {
    applyDocFromState(get());
    void get().hydrateLocalWallpaper(get().activeBgNodeId);
  },
}));

/** 统一订阅当前生效的聊天/舞台背景（自动融合节点云端双槽壁纸与本机覆盖，零重复判断）。 */
export function useEffectiveBackground(): EffectiveBackgroundView {
  return usePreferencesStore(
    useShallow((s) =>
      resolveEffectiveBgView({
        bgSourcePolicy: s.bgSourcePolicy,
        bgMode: s.bgMode,
        bgSolidColor: s.bgSolidColor,
        bgGradientId: s.bgGradientId,
        bgImageSource: s.bgImageSource,
        bgLocalObjectUrl: s.bgLocalObjectUrl,
        bgImageUrl: s.bgImageUrl,
        bgOpacity: s.bgOpacity,
        nodeBg: s.nodeBg,
        nodeBgLandscapeUrl: s.nodeBgLandscapeUrl,
        nodeBgPortraitUrl: s.nodeBgPortraitUrl,
        viewportSlot: s.viewportSlot,
      }),
    ),
  );
}

registerNodeScopeReset((nextNodeId) => {
  nodeBgOpSeq += 1;
  wallpaperOpSeq += 1;
  const st = usePreferencesStore.getState();
  revokeBlobUrl(st.nodeBgLandscapeUrl);
  revokeBlobUrl(st.nodeBgPortraitUrl);
  revokeBlobUrl(st.bgLocalObjectUrl);
  const resolvedNodeId = nextNodeId?.trim() || "";
  usePreferencesStore.setState({
    activeBgNodeId: resolvedNodeId,
    bgLocalObjectUrl: "",
    bgLocalName: "",
    bgLocalSize: 0,
    nodeBg: null,
    nodeBgSyncing: false,
    nodeBgLandscapeUrl: "",
    nodeBgLandscapeVer: "",
    nodeBgPortraitUrl: "",
    nodeBgPortraitVer: "",
  });
  if (resolvedNodeId) {
    void usePreferencesStore.getState().hydrateLocalWallpaper(resolvedNodeId);
  }
  applyDocFromState(usePreferencesStore.getState());
});

function extractData(s: PreferencesState): DesktopPreferences {
  return {
    bgSourcePolicy: s.bgSourcePolicy,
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
