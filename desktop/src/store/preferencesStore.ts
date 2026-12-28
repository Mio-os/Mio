import { useMemo, useSyncExternalStore } from "react";
import { create } from "zustand";
import { useShallow } from "zustand/react/shallow";
import type {
  LockWallpaperMeta,
  NodeBackground,
  NodeBackgroundPatch,
  NodeBackgroundSlot,
} from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import {
  getAllStylePacks,
  resolveStylePack,
  subscribeStylePackRegistry,
  type PreferenceSuspensions,
} from "@/designsystem";
import { optimizeImageForUpload } from "@/shared";
import { captureEpoch } from "./epochGuard";
import {
  buildLockWallpaperSeedPatch,
  commitUploadedSlotBlob,
  detectViewportSlot,
  EMPTY_NODE_BG,
  hydrateCachedNodeBackground,
  hydrateNodeSlotBlobs,
  revokeBlobUrl,
} from "./nodeBackgroundSync";
import { registerNodeScopeReset } from "./nodeScopeReset";
import { isSameOriginWebNode, useNodeStore } from "./nodeStore";
import {
  applyMessageVisualSuspensions,
  applyPreferencesToDocument,
  applyWallpaperSuspension,
  DEFAULT_PREFS,
  extractPreferencesData,
  loadPreferences,
  PREFERENCES_STORAGE_KEY,
  resolveEffectiveBgImage,
  resolveEffectiveBgView,
  resolveEffectiveVisualPrefs,
  type AssistantHeaderMode,
  type BgImageSource,
  type BgSourcePolicy,
  type ChatBgMode,
  type DesktopPreferences,
  type EffectiveBackgroundView,
  type EffectiveMessageVisualPrefs,
  type EffectiveVisualPrefs,
  type EffectiveVisualPrefsInput,
  type StartupPage,
} from "./preferencesResolve";
import { safeStorageGet, safeStorageSet } from "./safeStorage";
import {
  clearLocalWallpaperBlob,
  loadLocalWallpaperBlob,
  saveLocalWallpaperBlob,
} from "./wallpaperStorage";
import { useThemeStore } from "./themeStore";
import { useWebAuthStore } from "./webAuthStore";

export {
  applyPreferencesToDocument,
  PREFERENCES_STORAGE_KEY,
  resolveEffectiveBgImage,
  resolveEffectiveBgView,
  resolveEffectiveVisualPrefs,
  type AssistantHeaderMode,
  type BgImageSource,
  type BgSourcePolicy,
  type ChatBgMode,
  type DesktopPreferences,
  type EffectiveBackgroundView,
  type EffectiveMessageVisualPrefs,
  type EffectiveVisualPrefs,
  type EffectiveVisualPrefsInput,
  type StartupPage,
};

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
  seedFromLockWallpaper: (meta: LockWallpaperMeta | null) => void;
  setLocalWallpaper: (file: File, nodeId?: string) => Promise<void>;
  clearLocalWallpaper: (nodeId?: string) => Promise<void>;
  hydrateLocalWallpaper: (nodeId?: string) => Promise<void>;
  syncNodeBackground: (
    client: MioBackendClient | null,
    nodeId?: string,
    options?: { fromSse?: boolean },
  ) => Promise<void>;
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
let nodeBgScopeEpoch = 0;
let activeNodeBgMutations = 0;
let deferredSseSyncClient: MioBackendClient | null = null;

function applyDocFromState(s: PreferencesState) {
  applyPreferencesToDocument(
    extractPreferencesData(s),
    s.bgLocalObjectUrl,
    {
      nodeBg: s.nodeBg,
      nodeBgLandscapeUrl: s.nodeBgLandscapeUrl,
      nodeBgPortraitUrl: s.nodeBgPortraitUrl,
      viewportSlot: s.viewportSlot,
    },
    useThemeStore.getState().suspensions.suspendWallpaper,
  );
}

function flushDeferredSseSync(scopeEpoch: number, get: () => PreferencesState) {
  if (scopeEpoch === nodeBgScopeEpoch && activeNodeBgMutations === 0 && deferredSseSyncClient) {
    const trailing = deferredSseSyncClient;
    deferredSseSyncClient = null;
    void get().syncNodeBackground(trailing);
  }
}

export const usePreferencesStore = create<PreferencesState>((set, get) => ({
  ...loadPreferences(),
  bgLocalObjectUrl: "",
  bgLocalSize: 0,
  activeBgNodeId: safeStorageGet("mio.desktop.activeNodeId.v1") || "local-default",
  nodeBg: null,
  nodeBgSyncing: false,
  nodeBgLandscapeUrl: "",
  nodeBgLandscapeVer: "",
  nodeBgPortraitUrl: "",
  nodeBgPortraitVer: "",
  viewportSlot: detectViewportSlot(),

  update(key, value) {
    set({ [key]: value } as Partial<PreferencesState>);
    safeStorageSet(PREFERENCES_STORAGE_KEY, JSON.stringify(extractPreferencesData(get())));
    applyDocFromState(get());
  },

  setViewportSlot(slot) {
    if (get().viewportSlot === slot) return;
    set({ viewportSlot: slot });
    applyDocFromState(get());
  },

  seedFromLockWallpaper(meta) {
    const cur = get();
    const patch = buildLockWallpaperSeedPatch(meta, cur);
    if (!patch) return;
    set(patch);
    applyDocFromState(get());
    if (cur.nodeBgLandscapeUrl && cur.nodeBgLandscapeUrl !== patch.nodeBgLandscapeUrl) {
      revokeBlobUrl(cur.nodeBgLandscapeUrl);
    }
    if (cur.nodeBgPortraitUrl && cur.nodeBgPortraitUrl !== patch.nodeBgPortraitUrl) {
      revokeBlobUrl(cur.nodeBgPortraitUrl);
    }
  },

  async setLocalWallpaper(file: File, nodeId?: string) {
    const targetNode = (nodeId ?? get().activeBgNodeId).trim();
    if (!targetNode) throw new Error("当前未选择节点，无法保存本机壁纸");
    wallpaperOpSeq += 1;
    const guard = captureEpoch(() => wallpaperOpSeq);
    const loaded = await saveLocalWallpaperBlob(file, targetNode);
    if (!guard.isFresh()) {
      revokeBlobUrl(loaded.objectUrl);
      return;
    }
    const prevUrl = get().bgLocalObjectUrl;
    if (prevUrl !== loaded.objectUrl) revokeBlobUrl(prevUrl);
    set({
      activeBgNodeId: targetNode,
      bgMode: "image",
      bgImageSource: "local",
      bgLocalName: loaded.name,
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalSize: loaded.size,
    });
    safeStorageSet(PREFERENCES_STORAGE_KEY, JSON.stringify(extractPreferencesData(get())));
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
    safeStorageSet(PREFERENCES_STORAGE_KEY, JSON.stringify(extractPreferencesData(get())));
    applyDocFromState(get());
    if (targetNode) await clearLocalWallpaperBlob(targetNode);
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
    if (prevUrl !== loaded.objectUrl) revokeBlobUrl(prevUrl);
    set({
      bgLocalObjectUrl: loaded.objectUrl,
      bgLocalName: loaded.name || get().bgLocalName,
      bgLocalSize: loaded.size,
    });
    applyDocFromState(get());
  },

  async syncNodeBackground(client, nodeId, options) {
    if (options?.fromSse && activeNodeBgMutations > 0) {
      deferredSseSyncClient = client;
      return;
    }
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    if (!client) {
      set({ nodeBgSyncing: false });
      return;
    }
    const targetNode = (nodeId ?? get().activeBgNodeId).trim();
    if (nodeId) set({ activeBgNodeId: targetNode });
    set({ nodeBgSyncing: true });
    let serverAuthoritative = false;
    if (targetNode && (!get().nodeBg || (!get().nodeBgLandscapeUrl && !get().nodeBgPortraitUrl))) {
      const cacheGuard = { isFresh: () => guard.isFresh() && !serverAuthoritative } as typeof guard;
      void hydrateCachedNodeBackground(targetNode, cacheGuard, get, set, () =>
        applyDocFromState(get()),
      );
    }
    try {
      const dto = await client.getNodeBackground();
      if (!guard.isFresh()) return;
      serverAuthoritative = true;
      set({ nodeBg: dto });
      if (isSameOriginWebNode(targetNode)) {
        useWebAuthStore.getState().syncLockWallpaperFromNodeBg(dto);
      }
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, targetNode, dto, guard, get, set, () =>
        applyDocFromState(get()),
      );
    } catch (err) {
      if (guard.isFresh()) console.warn("[preferencesStore] 同步节点云端背景失败:", err);
    } finally {
      if (guard.isFresh()) set({ nodeBgSyncing: false });
    }
  },

  async updateNodeBackground(client, patch) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    const scopeEpoch = nodeBgScopeEpoch;
    const targetNode = get().activeBgNodeId.trim();
    activeNodeBgMutations += 1;
    try {
      const dto = await client.updateNodeBackground(patch);
      if (!guard.isFresh()) return dto;
      set({ nodeBg: dto, nodeBgSyncing: Boolean(dto.hasLandscape || dto.hasPortrait) });
      if (isSameOriginWebNode(targetNode)) {
        useWebAuthStore.getState().syncLockWallpaperFromNodeBg(dto);
      }
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, targetNode, dto, guard, get, set, () =>
        applyDocFromState(get()),
      );
      return dto;
    } finally {
      if (scopeEpoch === nodeBgScopeEpoch) {
        activeNodeBgMutations = Math.max(0, activeNodeBgMutations - 1);
        if (guard.isFresh()) set({ nodeBgSyncing: false });
        flushDeferredSseSync(scopeEpoch, get);
      }
    }
  },

  async uploadNodeWallpaper(client, slot, file) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    const scopeEpoch = nodeBgScopeEpoch;
    const targetNode = get().activeBgNodeId.trim();
    activeNodeBgMutations += 1;
    try {
      const preset = slot === "portrait" ? "wallpaper_portrait" : "wallpaper_landscape";
      const prepared = await optimizeImageForUpload(file, preset);
      if (!guard.isFresh()) return get().nodeBg ?? EMPTY_NODE_BG;
      const dto = await client.uploadNodeBackgroundImage(slot, prepared.blob);
      if (!guard.isFresh()) return dto;
      commitUploadedSlotBlob(targetNode, slot, dto, prepared.blob, get, set, () =>
        applyDocFromState(get()),
      );
      if (isSameOriginWebNode(targetNode)) {
        useWebAuthStore.getState().syncLockWallpaperFromNodeBg(dto);
      }
      await hydrateNodeSlotBlobs(client, targetNode, dto, guard, get, set, () =>
        applyDocFromState(get()),
      );
      return dto;
    } finally {
      if (scopeEpoch === nodeBgScopeEpoch) {
        activeNodeBgMutations = Math.max(0, activeNodeBgMutations - 1);
        if (guard.isFresh()) set({ nodeBgSyncing: false });
        flushDeferredSseSync(scopeEpoch, get);
      }
    }
  },

  async deleteNodeWallpaper(client, slot) {
    nodeBgOpSeq += 1;
    const guard = captureEpoch(() => nodeBgOpSeq);
    const scopeEpoch = nodeBgScopeEpoch;
    const targetNode = get().activeBgNodeId.trim();
    activeNodeBgMutations += 1;
    try {
      const dto = await client.deleteNodeBackgroundImage(slot);
      if (!guard.isFresh()) return dto;
      set({ nodeBg: dto });
      if (isSameOriginWebNode(targetNode)) {
        useWebAuthStore.getState().syncLockWallpaperFromNodeBg(dto);
      }
      applyDocFromState(get());
      await hydrateNodeSlotBlobs(client, targetNode, dto, guard, get, set, () =>
        applyDocFromState(get()),
      );
      return dto;
    } finally {
      if (scopeEpoch === nodeBgScopeEpoch) {
        activeNodeBgMutations = Math.max(0, activeNodeBgMutations - 1);
        if (guard.isFresh()) set({ nodeBgSyncing: false });
        flushDeferredSseSync(scopeEpoch, get);
      }
    }
  },

  resetDefaults() {
    wallpaperOpSeq += 1;
    revokeBlobUrl(get().bgLocalObjectUrl);
    const targetNode = get().activeBgNodeId.trim();
    if (targetNode) void clearLocalWallpaperBlob(targetNode);
    set({ ...DEFAULT_PREFS, bgLocalObjectUrl: "", bgLocalSize: 0 });
    safeStorageSet(PREFERENCES_STORAGE_KEY, JSON.stringify(DEFAULT_PREFS));
    applyDocFromState(get());
  },

  syncDocument() {
    const activeNodeId = useNodeStore.getState().activeNodeId || get().activeBgNodeId;
    if (activeNodeId && activeNodeId !== get().activeBgNodeId) {
      set({ activeBgNodeId: activeNodeId });
    }
    applyDocFromState(get());
    void get().hydrateLocalWallpaper(activeNodeId);
  },
}));

/**
 * 唯一权威非破坏性有效视觉偏好 Hook：
 * 融合用户持久化的背景/墨水/头像涌动/气泡设置与当前激活 `StylePack.suspensions`，
 * 仅在读取侧投影暂挂态，绝不修改 `preferencesStore` / `themeStore` / `localStorage` 原始配置。
 */
export function useEffectiveVisualPrefs(): EffectiveVisualPrefs {
  const registeredPacks = useSyncExternalStore(
    subscribeStylePackRegistry,
    getAllStylePacks,
    getAllStylePacks,
  );
  const themeSlice = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      suspensions: s.suspensions,
      inkPackId: s.inkPackId,
    })),
  );
  const prefSlice = usePreferencesStore(
    useShallow((s) => ({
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
      avatarSurge: s.avatarSurge,
      showMessageBubble: s.showMessageBubble,
    })),
  );

  return useMemo(() => {
    const pack = resolveStylePack(themeSlice.styleKitId, registeredPacks);
    const background = resolveEffectiveBgView(prefSlice);
    return resolveEffectiveVisualPrefs(
      {
        background,
        inkPackId: themeSlice.inkPackId,
        avatarSurge: prefSlice.avatarSurge,
        showMessageBubble: prefSlice.showMessageBubble,
        colorTransitionMs: pack.tokens.motion.colorTransitionMs,
      },
      themeSlice.suspensions,
    );
  }, [prefSlice, registeredPacks, themeSlice]);
}

/** 窄订阅：仅订阅当前激活风格包的 `PreferenceSuspensions` 声明（设置页横幅提示专用，零跨领域重渲染）。 */
export function useStyleSuspensions(): PreferenceSuspensions {
  return useThemeStore((s) => s.suspensions);
}

/** 窄订阅：仅订阅消息气泡与头像涌动 4 个布尔字段，隔离壁纸/墨水变更避免 60Hz 全历史气泡重渲染。 */
export function useEffectiveMessageVisualPrefs(): EffectiveMessageVisualPrefs {
  const showMessageBubble = usePreferencesStore((s) => s.showMessageBubble);
  const avatarSurge = usePreferencesStore((s) => s.avatarSurge);
  const suspendMessageBubble = useThemeStore((s) => s.suspensions.suspendMessageBubble);
  const suspendAvatarSurge = useThemeStore((s) => s.suspensions.suspendAvatarSurge);

  return useMemo(
    () =>
      applyMessageVisualSuspensions(
        { showMessageBubble, avatarSurge },
        { suspendMessageBubble, suspendAvatarSurge },
      ),
    [showMessageBubble, avatarSurge, suspendMessageBubble, suspendAvatarSurge],
  );
}

/** 窄订阅：仅订阅背景解析后的 6 项字段与 `suspendWallpaper`，隔离头像涌动与墨水变更避免壳体误重渲染。 */
export function useEffectiveBackground(): EffectiveBackgroundView {
  const suspendWallpaper = useThemeStore((s) => s.suspensions.suspendWallpaper);
  const resolved = usePreferencesStore(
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
  return useMemo(
    () => applyWallpaperSuspension(resolved, suspendWallpaper),
    [resolved, suspendWallpaper],
  );
}

let lastSuspendWallpaperForRichBg = useThemeStore.getState().suspensions.suspendWallpaper;
useThemeStore.subscribe((state) => {
  const next = state.suspensions.suspendWallpaper;
  if (next !== lastSuspendWallpaperForRichBg) {
    lastSuspendWallpaperForRichBg = next;
    applyDocFromState(usePreferencesStore.getState());
  }
});

registerNodeScopeReset((nextNodeId) => {
  nodeBgOpSeq += 1;
  nodeBgScopeEpoch += 1;
  wallpaperOpSeq += 1;
  activeNodeBgMutations = 0;
  deferredSseSyncClient = null;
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
    const hydrateGuard = captureEpoch(() => nodeBgOpSeq);
    void usePreferencesStore.getState().hydrateLocalWallpaper(resolvedNodeId);
    void hydrateCachedNodeBackground(
      resolvedNodeId,
      hydrateGuard,
      usePreferencesStore.getState,
      usePreferencesStore.setState,
      () => applyDocFromState(usePreferencesStore.getState()),
    );
  }
  applyDocFromState(usePreferencesStore.getState());
});
