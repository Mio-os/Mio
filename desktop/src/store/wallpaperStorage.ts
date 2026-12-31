import type {
  LockWallpaperMeta,
  NodeBackground,
  NodeBackgroundSlot,
} from "@/api/configTypes";
import { safeStorageGet, safeStorageRemove, safeStorageSet } from "./safeStorage";

/**
 * 壁纸二进制与轻量元数据持久化（IndexedDB + safeStorage，严格按 `nodeId` 物理键隔离）：
 * - 本机自定义覆盖壁纸：`bg_wallpaper::<nodeId>`（兼容历史单键 `"bg_wallpaper"` 仅限本机默认节点）；
 * - 节点云端双槽壁纸缓存：`node_bg::<nodeId>::{landscape,portrait}`（带 `version` 校验，启动 3ms 秒开、版本未变零回源）；
 * - 节点云端背景元数据：`mio.nodeBgMeta.v1::<nodeId>`；当前源锁屏壁纸提示：`mio.webLockWallpaper.v1`。
 */
const DB_NAME = "mio_desktop_assets_v1";
const STORE_NAME = "blobs";
const LEGACY_WALLPAPER_KEY = "bg_wallpaper";
const NODE_BG_META_PREFIX = "mio.nodeBgMeta.v1::";
const LOCK_WALLPAPER_KEY = "mio.webLockWallpaper.v1";

function keyForNode(nodeId?: string): string {
  const clean = (nodeId ?? "").trim() || "local";
  return `${LEGACY_WALLPAPER_KEY}::${clean}`;
}

function keyForNodeSlot(nodeId: string, slot: NodeBackgroundSlot): string {
  return `node_bg::${nodeId.trim() || "local"}::${slot}`;
}

function metaKeyForNode(nodeId: string): string {
  return `${NODE_BG_META_PREFIX}${nodeId.trim() || "local"}`;
}

function allowsLegacyFallback(nodeId?: string): boolean {
  const clean = (nodeId ?? "").trim();
  return clean === "local" || clean === "local-sidecar" || clean === "local-default";
}

interface StoredWallpaperRecord {
  blob: Blob;
  name: string;
  size: number;
  updatedAt: number;
}

export interface LoadedLocalWallpaper {
  objectUrl: string;
  name: string;
  size: number;
}

function openAssetsDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === "undefined") {
      reject(new Error("当前环境不支持 IndexedDB"));
      return;
    }
    const req = indexedDB.open(DB_NAME, 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_NAME)) {
        db.createObjectStore(STORE_NAME);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error("打开本地壁纸存储失败"));
    req.onblocked = () => reject(new Error("本地壁纸存储被其他标签页占用"));
  });
}

function readRecord(db: IDBDatabase, key: string): Promise<StoredWallpaperRecord | undefined> {
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readonly");
    const req = tx.objectStore(STORE_NAME).get(key);
    req.onsuccess = () => resolve(req.result as StoredWallpaperRecord | undefined);
    req.onerror = () => reject(req.error ?? new Error("读取本地壁纸失败"));
    tx.onabort = () => reject(tx.error ?? new Error("读取本地壁纸已中止"));
  });
}

export async function saveLocalWallpaperBlob(
  file: File,
  nodeId?: string,
): Promise<LoadedLocalWallpaper> {
  const db = await openAssetsDb();
  const key = keyForNode(nodeId);
  const record: StoredWallpaperRecord = {
    blob: file,
    name: file.name || "本地图片",
    size: file.size,
    updatedAt: Date.now(),
  };
  try {
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_NAME, "readwrite");
      tx.objectStore(STORE_NAME).put(record, key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error("写入本地壁纸失败"));
      tx.onabort = () => reject(tx.error ?? new Error("写入本地壁纸已中止"));
    });
  } finally {
    db.close();
  }
  return {
    objectUrl: URL.createObjectURL(file),
    name: record.name,
    size: record.size,
  };
}

export async function loadLocalWallpaperBlob(nodeId?: string): Promise<LoadedLocalWallpaper | null> {
  if (typeof indexedDB === "undefined" || !(nodeId ?? "").trim()) return null;
  try {
    const db = await openAssetsDb();
    let rec: StoredWallpaperRecord | undefined;
    try {
      rec = await readRecord(db, keyForNode(nodeId));
      if (!rec?.blob && allowsLegacyFallback(nodeId)) {
        rec = await readRecord(db, LEGACY_WALLPAPER_KEY);
      }
    } finally {
      db.close();
    }
    if (!rec?.blob) return null;
    return {
      objectUrl: URL.createObjectURL(rec.blob),
      name: rec.name || "本地图片",
      size: rec.size ?? rec.blob.size,
    };
  } catch (err) {
    console.warn("[wallpaperStorage] 读取本地壁纸失败:", err);
    return null;
  }
}

export async function clearLocalWallpaperBlob(nodeId?: string): Promise<void> {
  if (typeof indexedDB === "undefined" || !(nodeId ?? "").trim()) return;
  try {
    const db = await openAssetsDb();
    const scopedKey = keyForNode(nodeId);
    try {
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readwrite");
        const store = tx.objectStore(STORE_NAME);
        store.delete(scopedKey);
        if (allowsLegacyFallback(nodeId)) {
          store.delete(LEGACY_WALLPAPER_KEY);
        }
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error ?? new Error("清理本地壁纸失败"));
        tx.onabort = () => reject(tx.error ?? new Error("清理本地壁纸已中止"));
      });
    } finally {
      db.close();
    }
  } catch (err) {
    console.warn("[wallpaperStorage] 清理本地壁纸失败:", err);
  }
}

interface StoredNodeWallpaperRecord {
  blob: Blob;
  version: string;
  updatedAt: number;
}

export interface LoadedCachedNodeWallpaper {
  blob: Blob;
  version: string;
}

export async function saveCachedNodeWallpaperBlob(
  nodeId: string,
  slot: NodeBackgroundSlot,
  version: string,
  blob: Blob,
): Promise<void> {
  if (typeof indexedDB === "undefined" || !nodeId.trim() || !version.trim() || blob.size === 0) {
    return;
  }
  try {
    const db = await openAssetsDb();
    const record: StoredNodeWallpaperRecord = {
      blob,
      version: version.trim(),
      updatedAt: Date.now(),
    };
    try {
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readwrite");
        tx.objectStore(STORE_NAME).put(record, keyForNodeSlot(nodeId, slot));
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error ?? new Error("写入云端壁纸缓存失败"));
        tx.onabort = () => reject(tx.error ?? new Error("写入云端壁纸缓存已中止"));
      });
    } finally {
      db.close();
    }
  } catch (err) {
    console.warn("[wallpaperStorage] 写入云端壁纸缓存失败:", err);
  }
}

export async function loadCachedNodeWallpaperBlob(
  nodeId: string,
  slot: NodeBackgroundSlot,
  expectedVersion?: string,
): Promise<LoadedCachedNodeWallpaper | null> {
  if (typeof indexedDB === "undefined" || !nodeId.trim()) return null;
  try {
    const db = await openAssetsDb();
    let rec: StoredNodeWallpaperRecord | undefined;
    try {
      rec = await new Promise<StoredNodeWallpaperRecord | undefined>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readonly");
        const req = tx.objectStore(STORE_NAME).get(keyForNodeSlot(nodeId, slot));
        req.onsuccess = () => resolve(req.result as StoredNodeWallpaperRecord | undefined);
        req.onerror = () => reject(req.error ?? new Error("读取云端壁纸缓存失败"));
        tx.onabort = () => reject(tx.error ?? new Error("读取云端壁纸缓存已中止"));
      });
    } finally {
      db.close();
    }
    if (!rec?.blob || rec.blob.size === 0 || !rec.version) return null;
    if (expectedVersion && rec.version !== expectedVersion.trim()) return null;
    return { blob: rec.blob, version: rec.version };
  } catch (err) {
    console.warn("[wallpaperStorage] 读取云端壁纸缓存失败:", err);
    return null;
  }
}

export async function clearCachedNodeWallpaperSlot(
  nodeId: string,
  slot: NodeBackgroundSlot,
): Promise<void> {
  if (typeof indexedDB === "undefined" || !nodeId.trim()) return;
  try {
    const db = await openAssetsDb();
    try {
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readwrite");
        tx.objectStore(STORE_NAME).delete(keyForNodeSlot(nodeId, slot));
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error ?? new Error("清理云端壁纸槽位失败"));
        tx.onabort = () => reject(tx.error ?? new Error("清理云端壁纸槽位已中止"));
      });
    } finally {
      db.close();
    }
  } catch (err) {
    console.warn("[wallpaperStorage] 清理云端壁纸槽位失败:", err);
  }
}

export function readCachedNodeBackgroundMeta(nodeId: string): NodeBackground | null {
  if (!nodeId.trim()) return null;
  try {
    const raw = safeStorageGet(metaKeyForNode(nodeId));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<NodeBackground>;
    if (!parsed || typeof parsed.mode !== "string") return null;
    return {
      mode: parsed.mode === "image" || parsed.mode === "gradient" ? parsed.mode : "solid",
      solidColor: typeof parsed.solidColor === "string" ? parsed.solidColor : "",
      gradientId: typeof parsed.gradientId === "string" ? parsed.gradientId : "aurora",
      imageOpacity: typeof parsed.imageOpacity === "number" ? parsed.imageOpacity : 0.32,
      showOnLockScreen: Boolean(parsed.showOnLockScreen),
      hasLandscape: Boolean(parsed.hasLandscape),
      landscapeVersion: typeof parsed.landscapeVersion === "string" ? parsed.landscapeVersion : "",
      hasPortrait: Boolean(parsed.hasPortrait),
      portraitVersion: typeof parsed.portraitVersion === "string" ? parsed.portraitVersion : "",
      updatedAt: typeof parsed.updatedAt === "number" ? parsed.updatedAt : 0,
    };
  } catch {
    return null;
  }
}

export function writeCachedNodeBackgroundMeta(nodeId: string, dto: NodeBackground): void {
  if (!nodeId.trim()) return;
  safeStorageSet(metaKeyForNode(nodeId), JSON.stringify(dto));
}

export function clearCachedNodeBackgroundMeta(nodeId: string): void {
  if (!nodeId.trim()) return;
  safeStorageRemove(metaKeyForNode(nodeId));
}

export async function clearAllCachedNodeWallpapers(nodeId: string): Promise<void> {
  clearCachedNodeBackgroundMeta(nodeId);
  await Promise.all([
    clearCachedNodeWallpaperSlot(nodeId, "landscape"),
    clearCachedNodeWallpaperSlot(nodeId, "portrait"),
  ]);
}

export function readCachedLockWallpaper(): LockWallpaperMeta | null {
  try {
    const raw = safeStorageGet(LOCK_WALLPAPER_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<LockWallpaperMeta>;
    if (!parsed || (!parsed.hasLandscape && !parsed.hasPortrait)) return null;
    return {
      hasLandscape: Boolean(parsed.hasLandscape),
      landscapeVersion: typeof parsed.landscapeVersion === "string" ? parsed.landscapeVersion : "",
      hasPortrait: Boolean(parsed.hasPortrait),
      portraitVersion: typeof parsed.portraitVersion === "string" ? parsed.portraitVersion : "",
      imageOpacity: typeof parsed.imageOpacity === "number" ? parsed.imageOpacity : 0.32,
    };
  } catch {
    return null;
  }
}

export function writeCachedLockWallpaper(meta: LockWallpaperMeta | null): void {
  if (!meta || (!meta.hasLandscape && !meta.hasPortrait)) {
    safeStorageRemove(LOCK_WALLPAPER_KEY);
    return;
  }
  safeStorageSet(LOCK_WALLPAPER_KEY, JSON.stringify(meta));
}
