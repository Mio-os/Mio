/**
 * 本机壁纸二进制持久化（IndexedDB）：
 * 规避 localStorage 5MB 配额上限，支持高清本地 PNG/JPG/WebP/GIF 壁纸零压缩持久保存，
 * 便携模式下随 WebView2 profile 自动落盘在 `data/webview2/` 内。
 */
const DB_NAME = "mio_desktop_assets_v1";
const STORE_NAME = "blobs";
const WALLPAPER_KEY = "bg_wallpaper";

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

export async function saveLocalWallpaperBlob(file: File): Promise<LoadedLocalWallpaper> {
  const db = await openAssetsDb();
  const record: StoredWallpaperRecord = {
    blob: file,
    name: file.name || "本地图片",
    size: file.size,
    updatedAt: Date.now(),
  };
  try {
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_NAME, "readwrite");
      tx.objectStore(STORE_NAME).put(record, WALLPAPER_KEY);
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

export async function loadLocalWallpaperBlob(): Promise<LoadedLocalWallpaper | null> {
  try {
    const db = await openAssetsDb();
    let rec: StoredWallpaperRecord | undefined;
    try {
      rec = await new Promise<StoredWallpaperRecord | undefined>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readonly");
        const req = tx.objectStore(STORE_NAME).get(WALLPAPER_KEY);
        req.onsuccess = () => resolve(req.result as StoredWallpaperRecord | undefined);
        req.onerror = () => reject(req.error ?? new Error("读取本地壁纸失败"));
        tx.onabort = () => reject(tx.error ?? new Error("读取本地壁纸已中止"));
      });
    } finally {
      db.close();
    }
    if (!rec?.blob) return null;
    return {
      objectUrl: URL.createObjectURL(rec.blob),
      name: rec.name || "本地图片",
      size: rec.size ?? rec.blob.size,
    };
  } catch {
    return null;
  }
}

export async function clearLocalWallpaperBlob(): Promise<void> {
  try {
    const db = await openAssetsDb();
    try {
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readwrite");
        tx.objectStore(STORE_NAME).delete(WALLPAPER_KEY);
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error ?? new Error("清理本地壁纸失败"));
        tx.onabort = () => reject(tx.error ?? new Error("清理本地壁纸已中止"));
      });
    } finally {
      db.close();
    }
  } catch {
    // ignore storage unavailability
  }
}
