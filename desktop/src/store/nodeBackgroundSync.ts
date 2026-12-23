import type {
  LockWallpaperMeta,
  NodeBackground,
  NodeBackgroundSlot,
} from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import { buildLockWallpaperUrl } from "@/api/webAuth";
import type { captureEpoch } from "./epochGuard";
import {
  clearCachedNodeWallpaperSlot,
  loadCachedNodeWallpaperBlob,
  readCachedNodeBackgroundMeta,
  saveCachedNodeWallpaperBlob,
  writeCachedNodeBackgroundMeta,
} from "./wallpaperStorage";

export interface NodeBgSlotSlice {
  nodeBg: NodeBackground | null;
  nodeBgSyncing: boolean;
  nodeBgLandscapeUrl: string;
  nodeBgLandscapeVer: string;
  nodeBgPortraitUrl: string;
  nodeBgPortraitVer: string;
}

export const EMPTY_NODE_BG: NodeBackground = {
  mode: "solid",
  solidColor: "",
  gradientId: "aurora",
  imageOpacity: 0.32,
  showOnLockScreen: false,
  hasLandscape: false,
  landscapeVersion: "",
  hasPortrait: false,
  portraitVersion: "",
  updatedAt: 0,
};

export function revokeBlobUrl(url: string) {
  if (url && url.startsWith("blob:")) {
    URL.revokeObjectURL(url);
  }
}

/**
 * 极速本地预热（0~3ms）：先同步恢复上次缓存的节点背景元数据，再并行读取 IndexedDB 中已缓存的壁纸 Blob，
 * 让浏览器刷新、自动重连、登录进入工作区在 `/health` / `/node-background` 返回前即可首帧出图。
 */
export async function hydrateCachedNodeBackground<S extends NodeBgSlotSlice>(
  nodeId: string,
  guard: ReturnType<typeof captureEpoch>,
  get: () => S,
  set: (partial: Partial<S>) => void,
  onCommitted: () => void,
) {
  const cleanNode = nodeId.trim();
  if (!cleanNode) return;
  const cachedMeta = readCachedNodeBackgroundMeta(cleanNode);
  if (cachedMeta && get().nodeBg === null) {
    set({ nodeBg: cachedMeta } as Partial<S>);
    onCommitted();
  }
  const wantLandVer = cachedMeta?.hasLandscape ? cachedMeta.landscapeVersion || undefined : undefined;
  const wantPortVer = cachedMeta?.hasPortrait ? cachedMeta.portraitVersion || undefined : undefined;
  const [landCached, portCached] = await Promise.all([
    !cachedMeta || cachedMeta.hasLandscape
      ? loadCachedNodeWallpaperBlob(cleanNode, "landscape", wantLandVer)
      : Promise.resolve(null),
    !cachedMeta || cachedMeta.hasPortrait
      ? loadCachedNodeWallpaperBlob(cleanNode, "portrait", wantPortVer)
      : Promise.resolve(null),
  ]);
  if (!guard.isFresh()) return;

  const cur = get();
  const patch: Partial<S> = {};
  let changed = false;

  const allowLand =
    Boolean(landCached) &&
    (!cur.nodeBg ||
      (cur.nodeBg.hasLandscape &&
        (!cur.nodeBg.landscapeVersion || cur.nodeBg.landscapeVersion === landCached!.version))) &&
    (!cur.nodeBgLandscapeUrl ||
      (!cur.nodeBgLandscapeUrl.startsWith("blob:") &&
        (!cur.nodeBgLandscapeVer || cur.nodeBgLandscapeVer === landCached!.version)));

  if (allowLand && landCached) {
    const prev = cur.nodeBgLandscapeUrl;
    patch.nodeBgLandscapeUrl = URL.createObjectURL(landCached.blob);
    patch.nodeBgLandscapeVer = landCached.version;
    changed = true;
    if (prev && prev !== patch.nodeBgLandscapeUrl) revokeBlobUrl(prev);
  }

  const allowPort =
    Boolean(portCached) &&
    (!cur.nodeBg ||
      (cur.nodeBg.hasPortrait &&
        (!cur.nodeBg.portraitVersion || cur.nodeBg.portraitVersion === portCached!.version))) &&
    (!cur.nodeBgPortraitUrl ||
      (!cur.nodeBgPortraitUrl.startsWith("blob:") &&
        (!cur.nodeBgPortraitVer || cur.nodeBgPortraitVer === portCached!.version)));

  if (allowPort && portCached) {
    const prev = cur.nodeBgPortraitUrl;
    patch.nodeBgPortraitUrl = URL.createObjectURL(portCached.blob);
    patch.nodeBgPortraitVer = portCached.version;
    changed = true;
    if (prev && prev !== patch.nodeBgPortraitUrl) revokeBlobUrl(prev);
  }
  if (changed) {
    set(patch);
    onCommitted();
  }
}

/**
 * 用锁屏页刚刚已解码在浏览器内存中的不可变 URL 预填冷启动首帧：
 * - 若服务端刚返回的 `/auth/status` 携带较新 `lockWallpaper`，优先于过期的本地 `localStorage` 缓存元数据；
 * - 若当前槽位已持有同版本 `blob:` URL，保留本地 Blob 不降级。
 */
export function buildLockWallpaperSeedPatch<S extends NodeBgSlotSlice>(
  meta: LockWallpaperMeta | null,
  cur: S,
): Partial<S> | null {
  if (!meta || (!meta.hasLandscape && !meta.hasPortrait)) return null;
  const landUrl =
    meta.hasLandscape && meta.landscapeVersion
      ? buildLockWallpaperUrl("landscape", meta.landscapeVersion)
      : "";
  const portUrl =
    meta.hasPortrait && meta.portraitVersion
      ? buildLockWallpaperUrl("portrait", meta.portraitVersion)
      : "";
  if (!landUrl && !portUrl) return null;

  const keepLandBlob =
    meta.hasLandscape &&
    cur.nodeBgLandscapeVer === meta.landscapeVersion &&
    cur.nodeBgLandscapeUrl.startsWith("blob:");
  const keepPortBlob =
    meta.hasPortrait &&
    cur.nodeBgPortraitVer === meta.portraitVersion &&
    cur.nodeBgPortraitUrl.startsWith("blob:");

  const nextLandUrl = !meta.hasLandscape ? "" : keepLandBlob ? cur.nodeBgLandscapeUrl : landUrl;
  const nextPortUrl = !meta.hasPortrait ? "" : keepPortBlob ? cur.nodeBgPortraitUrl : portUrl;

  const needsUpdate =
    !cur.nodeBg ||
    cur.nodeBg.mode !== "image" ||
    cur.nodeBgLandscapeUrl !== nextLandUrl ||
    cur.nodeBgPortraitUrl !== nextPortUrl ||
    cur.nodeBgLandscapeVer !== (meta.hasLandscape ? meta.landscapeVersion : "") ||
    cur.nodeBgPortraitVer !== (meta.hasPortrait ? meta.portraitVersion : "");
  if (!needsUpdate) return null;

  return {
    nodeBg: {
      mode: "image",
      solidColor: cur.nodeBg?.solidColor ?? "",
      gradientId: cur.nodeBg?.gradientId ?? "aurora",
      imageOpacity: meta.imageOpacity,
      showOnLockScreen: true,
      hasLandscape: meta.hasLandscape,
      landscapeVersion: meta.landscapeVersion,
      hasPortrait: meta.hasPortrait,
      portraitVersion: meta.portraitVersion,
      updatedAt: cur.nodeBg?.updatedAt ?? 0,
    },
    nodeBgLandscapeUrl: nextLandUrl,
    nodeBgLandscapeVer: meta.hasLandscape ? meta.landscapeVersion : "",
    nodeBgPortraitUrl: nextPortUrl,
    nodeBgPortraitVer: meta.hasPortrait ? meta.portraitVersion : "",
  } as Partial<S>;
}

/**
 * 上传成功后零回源立即落盘并更新预览：把本地刚压缩上传完的 Blob 直接绑定至 Store 与 IndexedDB，
 * 避免“刚传完图立刻又从云服务器下回来一遍”。
 */
export function commitUploadedSlotBlob<S extends NodeBgSlotSlice>(
  nodeId: string,
  slot: NodeBackgroundSlot,
  dto: NodeBackground,
  blob: Blob,
  get: () => S,
  set: (partial: Partial<S>) => void,
  onCommitted: () => void,
) {
  const cleanNode = nodeId.trim();
  const ver = slot === "landscape" ? dto.landscapeVersion : dto.portraitVersion;
  if (cleanNode) {
    writeCachedNodeBackgroundMeta(cleanNode, dto);
    if (ver) void saveCachedNodeWallpaperBlob(cleanNode, slot, ver, blob);
  }
  const cur = get();
  const objUrl = URL.createObjectURL(blob);
  const prevUrl = slot === "landscape" ? cur.nodeBgLandscapeUrl : cur.nodeBgPortraitUrl;
  set({
    nodeBg: dto,
    ...(slot === "landscape"
      ? { nodeBgLandscapeUrl: objUrl, nodeBgLandscapeVer: ver }
      : { nodeBgPortraitUrl: objUrl, nodeBgPortraitVer: ver }),
  } as Partial<S>);
  onCommitted();
  if (prevUrl && prevUrl !== objUrl) revokeBlobUrl(prevUrl);
}

async function resolveSlotBlob(
  client: MioBackendClient,
  nodeId: string,
  slot: NodeBackgroundSlot,
  version: string,
): Promise<Blob | null> {
  if (nodeId && typeof indexedDB !== "undefined") {
    const cached = await loadCachedNodeWallpaperBlob(nodeId, slot, version);
    if (cached?.blob) return cached.blob;
  }
  const blob = await client.fetchNodeBackgroundBlob(slot, false, version).catch((err) => {
    console.warn(`[nodeBackgroundSync] 拉取节点${slot === "landscape" ? "横屏" : "竖屏"}壁纸失败:`, err);
    return null;
  });
  if (blob && blob.size > 0 && nodeId && typeof indexedDB !== "undefined") {
    void saveCachedNodeWallpaperBlob(nodeId, slot, version, blob);
  }
  return blob;
}

/**
 * 并发拉取缺失或版本变化的云端双槽壁纸（IndexedDB 命中零回源 + 带 `?v=` 命中浏览器不可变强缓存 + 零 ObjectURL 泄漏）：
 * 1. 先检查当前内存态版本是否已匹配且已有有效 URL（若只是锁屏预填 URL，仍异步落盘 IndexedDB 供离线/重启秒开）；
 * 2. 异步阶段只把新 Blob 拉进局部变量，绝不提前 revoke 仍在 Store/DOM 渲染中的旧 URL；
 * 3. 若等待期间代次过期，直接丢弃并不创建 ObjectURL；
 * 4. 提交时先写入新 URL 到 Store，再只释放被替换掉的旧 URL。
 */
export async function hydrateNodeSlotBlobs<S extends NodeBgSlotSlice>(
  client: MioBackendClient,
  nodeId: string,
  dto: NodeBackground,
  guard: ReturnType<typeof captureEpoch>,
  get: () => S,
  set: (partial: Partial<S>) => void,
  onCommitted: () => void,
) {
  const cleanNode = nodeId.trim();
  if (cleanNode) {
    writeCachedNodeBackgroundMeta(cleanNode, dto);
    if (!dto.hasLandscape || !dto.landscapeVersion) {
      void clearCachedNodeWallpaperSlot(cleanNode, "landscape");
    }
    if (!dto.hasPortrait || !dto.portraitVersion) {
      void clearCachedNodeWallpaperSlot(cleanNode, "portrait");
    }
  }

  const initial = get();
  const hasFreshLandBlob =
    initial.nodeBgLandscapeVer === dto.landscapeVersion &&
    initial.nodeBgLandscapeUrl.startsWith("blob:");
  const hasFreshPortBlob =
    initial.nodeBgPortraitVer === dto.portraitVersion &&
    initial.nodeBgPortraitUrl.startsWith("blob:");
  const needLand = dto.hasLandscape && Boolean(dto.landscapeVersion) && !hasFreshLandBlob;
  const needPort = dto.hasPortrait && Boolean(dto.portraitVersion) && !hasFreshPortBlob;

  if (needLand || needPort) {
    set({ nodeBgSyncing: true } as Partial<S>);
  }

  const [landBlob, portBlob] = await Promise.all([
    needLand
      ? resolveSlotBlob(client, cleanNode, "landscape", dto.landscapeVersion)
      : Promise.resolve(null),
    needPort
      ? resolveSlotBlob(client, cleanNode, "portrait", dto.portraitVersion)
      : Promise.resolve(null),
  ]);

  if (!guard.isFresh()) return;

  const cur = get();
  const prevLandUrl = cur.nodeBgLandscapeUrl;
  const prevPortUrl = cur.nodeBgPortraitUrl;

  let nextLandUrl = prevLandUrl;
  let nextLandVer = cur.nodeBgLandscapeVer;
  if (!dto.hasLandscape || !dto.landscapeVersion) {
    nextLandUrl = "";
    nextLandVer = "";
  } else if (landBlob) {
    nextLandUrl = URL.createObjectURL(landBlob);
    nextLandVer = dto.landscapeVersion;
  }

  let nextPortUrl = prevPortUrl;
  let nextPortVer = cur.nodeBgPortraitVer;
  if (!dto.hasPortrait || !dto.portraitVersion) {
    nextPortUrl = "";
    nextPortVer = "";
  } else if (portBlob) {
    nextPortUrl = URL.createObjectURL(portBlob);
    nextPortVer = dto.portraitVersion;
  }

  set({
    nodeBg: dto,
    nodeBgLandscapeUrl: nextLandUrl,
    nodeBgLandscapeVer: nextLandVer,
    nodeBgPortraitUrl: nextPortUrl,
    nodeBgPortraitVer: nextPortVer,
    nodeBgSyncing: false,
  } as Partial<S>);
  onCommitted();

  if (prevLandUrl && prevLandUrl !== nextLandUrl) {
    revokeBlobUrl(prevLandUrl);
  }
  if (prevPortUrl && prevPortUrl !== nextPortUrl) {
    revokeBlobUrl(prevPortUrl);
  }
}

export function detectViewportSlot(): NodeBackgroundSlot {
  if (typeof window === "undefined") return "landscape";
  return window.innerHeight > window.innerWidth ? "portrait" : "landscape";
}
