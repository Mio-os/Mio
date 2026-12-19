import { Unzip, UnzipInflate } from "fflate";
import { buildBuiltInMioPack, measureCanvasContentInsets } from "./builtInMioPack";
import { loadBuiltInGhostCatPack, loadBuiltInNeonCatPack } from "./builtInSpritePack";
import {
  BUILTIN_GHOST_CAT_ID,
  BUILTIN_NEON_CAT_ID,
  BUILTIN_PACK_ID,
  BUILTIN_PET_PACK_ENTRIES,
  isBuiltInPetPackId,
  MAX_PET_ZIP_BYTES,
  MAX_PET_ZIP_ENTRIES,
  normalizeZipEntryPath,
  parseCodexPetManifest,
  parseMioPetManifest,
  type LoadedPetClip,
  type LoadedPetFrame,
  type LoadedPetPack,
  type PetClipId,
  type PetPackEntry,
  type PetPackManifest,
} from "./petPackSpec";

const DB_NAME = "mio_desktop_pet_packs_v1";
const STORE_NAME = "packs";
const STREAM_CHUNK_BYTES = 4096;

interface StoredZipPack {
  id: string;
  name: string;
  format: "mio-pet-v1" | "codex";
  clipCount: number;
  zipBytes: ArrayBuffer;
  createdAt: number;
}

function openPackDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_NAME)) {
        db.createObjectStore(STORE_NAME, { keyPath: "id" });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error("无法打开本地动画包数据库"));
    req.onblocked = () => reject(new Error("本地动画包数据库被其他标签页占用"));
  });
}

async function withPackDb<T>(fn: (db: IDBDatabase) => Promise<T>): Promise<T> {
  const db = await openPackDb();
  try {
    return await fn(db);
  } finally {
    db.close();
  }
}

function isIgnoredZipMetadata(rawPath: string): boolean {
  const norm = rawPath.replace(/\\/g, "/");
  const segments = norm.split("/").filter(Boolean);
  if (segments.length === 0) return true;
  if (segments.some((seg) => seg === "__MACOSX")) return true;
  const base = segments[segments.length - 1];
  return base === ".DS_Store" || base.startsWith("._");
}

function mergeChunks(chunks: readonly Uint8Array[], totalBytes: number): Uint8Array {
  if (chunks.length === 0) return new Uint8Array(0);
  if (chunks.length === 1) return chunks[0];
  const merged = new Uint8Array(totalBytes);
  let pos = 0;
  for (const chunk of chunks) {
    merged.set(chunk, pos);
    pos += chunk.byteLength;
  }
  return merged;
}

/**
 * 流式解压并校验桌宠 ZIP 包（供导入与单元测试直接调用）：
 * 过滤 macOS 元数据，在解压过程内实时强制文件数 ≤ 512 与总解压预算 ≤ 64 MiB，
 * 命中 ZIP 炸弹时在膨胀入内存前立即熔断中止。
 */
export function parsePetPackZipBuffer(buffer: ArrayBuffer): {
  manifest: PetPackManifest;
  files: Map<string, Uint8Array>;
} {
  if (buffer.byteLength > MAX_PET_ZIP_BYTES) {
    throw new Error("动画包体积超过 64 MiB 上限");
  }

  const normalized = new Map<string, Uint8Array>();
  let totalUnpackedBytes = 0;
  let entryCount = 0;
  let abortError: Error | null = null;
  const inflightEntries = new Set<string>();

  const unzipper = new Unzip((file) => {
    if (abortError) return;
    if (file.name.endsWith("/") || isIgnoredZipMetadata(file.name)) return;

    let cleanPath: string;
    try {
      cleanPath = normalizeZipEntryPath(file.name);
    } catch (err) {
      abortError = err instanceof Error ? err : new Error(String(err));
      return;
    }

    entryCount += 1;
    if (entryCount > MAX_PET_ZIP_ENTRIES) {
      abortError = new Error(`动画包内文件数超过 ${MAX_PET_ZIP_ENTRIES} 上限`);
      return;
    }

    if (
      typeof file.originalSize === "number" &&
      (file.originalSize > MAX_PET_ZIP_BYTES ||
        totalUnpackedBytes + file.originalSize > MAX_PET_ZIP_BYTES)
    ) {
      abortError = new Error("动画包解压后总大小超过 64 MiB 安全上限");
      return;
    }

    if (file.compression !== 0 && file.compression !== 8) {
      abortError = new Error(`不支持的动画包压缩格式（${file.compression}）`);
      return;
    }

    const chunks: Uint8Array[] = [];
    let entryBytes = 0;
    inflightEntries.add(cleanPath);

    file.ondata = (err, chunk, final) => {
      if (abortError) return;
      if (err) {
        abortError = err instanceof Error ? err : new Error(String(err));
        chunks.length = 0;
        return;
      }
      if (chunk && chunk.byteLength > 0) {
        totalUnpackedBytes += chunk.byteLength;
        if (totalUnpackedBytes > MAX_PET_ZIP_BYTES) {
          abortError = new Error("动画包解压后总大小超过 64 MiB 安全上限");
          chunks.length = 0;
          normalized.clear();
          return;
        }
        entryBytes += chunk.byteLength;
        chunks.push(chunk);
      }
      if (final) {
        inflightEntries.delete(cleanPath);
        normalized.set(cleanPath, mergeChunks(chunks, entryBytes));
        chunks.length = 0;
      }
    };

    file.start();
  });
  unzipper.register(UnzipInflate);

  const raw = new Uint8Array(buffer);
  if (raw.byteLength === 0) {
    unzipper.push(raw, true);
  } else {
    for (let offset = 0; offset < raw.byteLength; offset += STREAM_CHUNK_BYTES) {
      const end = Math.min(raw.byteLength, offset + STREAM_CHUNK_BYTES);
      unzipper.push(raw.subarray(offset, end), end >= raw.byteLength);
      if (abortError) {
        normalized.clear();
        throw abortError;
      }
    }
  }
  if (abortError) {
    normalized.clear();
    throw abortError;
  }
  if (inflightEntries.size > 0) {
    normalized.clear();
    throw new Error("动画包 ZIP 数据不完整");
  }

  // 支持清单位于根目录或单层子目录（常见打包习惯）
  let descriptorPath: string | null = null;
  let descriptorKind: "manifest.json" | "pet.json" | null = null;
  for (const p of normalized.keys()) {
    const base = p.split("/").pop()?.toLowerCase();
    if (base === "manifest.json") {
      descriptorPath = p;
      descriptorKind = "manifest.json";
      break;
    }
    if (base === "pet.json" && !descriptorPath) {
      descriptorPath = p;
      descriptorKind = "pet.json";
    }
  }
  if (!descriptorPath || !descriptorKind) {
    throw new Error("ZIP 内未找到 manifest.json（mio-pet-v1）或 pet.json（Codex/DSH）");
  }

  const prefix = descriptorPath.includes("/")
    ? descriptorPath.slice(0, descriptorPath.lastIndexOf("/") + 1)
    : "";
  const relativeFiles = new Map<string, Uint8Array>();
  for (const [p, bytes] of normalized.entries()) {
    if (!prefix || p.startsWith(prefix)) {
      const rel = prefix ? p.slice(prefix.length) : p;
      if (rel) relativeFiles.set(rel, bytes);
    }
  }

  const rawText = new TextDecoder("utf-8").decode(normalized.get(descriptorPath)!);
  const fileSet = new Set(relativeFiles.keys());
  const manifest =
    descriptorKind === "manifest.json"
      ? parseMioPetManifest(rawText, fileSet)
      : parseCodexPetManifest(rawText, fileSet);

  return { manifest, files: relativeFiles };
}

async function decodeImage(bytes: Uint8Array, path: string): Promise<ImageBitmap> {
  const low = path.toLowerCase();
  const mime = low.endsWith(".webp")
    ? "image/webp"
    : low.endsWith(".jpg") || low.endsWith(".jpeg")
      ? "image/jpeg"
      : "image/png";
  const copy = new Uint8Array(bytes.byteLength);
  copy.set(bytes);
  const blob = new Blob([copy], { type: mime });
  return await createImageBitmap(blob);
}

export async function listPetPacks(): Promise<PetPackEntry[]> {
  const builtIns: PetPackEntry[] = [...BUILTIN_PET_PACK_ENTRIES];
  if (typeof indexedDB === "undefined") return builtIns;
  try {
    const stored = await withPackDb(
      (db) =>
        new Promise<StoredZipPack[]>((resolve, reject) => {
          const tx = db.transaction(STORE_NAME, "readonly");
          const req = tx.objectStore(STORE_NAME).getAll();
          req.onsuccess = () => resolve((req.result as StoredZipPack[]) ?? []);
          req.onerror = () => reject(req.error);
          tx.onabort = () => reject(tx.error ?? new Error("读取动画包列表已中止"));
        }),
    );
    const custom: PetPackEntry[] = stored
      .sort((a, b) => a.name.localeCompare(b.name, "zh-CN"))
      .map((s) => ({
        id: s.id,
        name: s.name,
        builtIn: false,
        clipCount: s.clipCount,
        format: s.format,
      }));
    return [...builtIns, ...custom];
  } catch {
    return builtIns;
  }
}

export async function importPetPackZip(file: File): Promise<PetPackEntry> {
  if (file.size > MAX_PET_ZIP_BYTES) {
    throw new Error("动画包体积超过 64 MiB 上限");
  }
  const buffer = await file.arrayBuffer();
  const { manifest } = parsePetPackZipBuffer(buffer);
  const clipCount = Object.keys(manifest.clips).length;
  const id = `pack-${manifest.id.replace(/[^a-zA-Z0-9_-]/g, "_")}-${Date.now().toString(36)}`;
  const record: StoredZipPack = {
    id,
    name: manifest.name,
    format: manifest.format,
    clipCount,
    zipBytes: buffer,
    createdAt: Date.now(),
  };

  await withPackDb(
    (db) =>
      new Promise<void>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readwrite");
        tx.objectStore(STORE_NAME).put(record);
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error ?? new Error("保存动画包失败"));
        tx.onabort = () => reject(tx.error ?? new Error("保存动画包已中止"));
      }),
  );

  return {
    id: record.id,
    name: record.name,
    builtIn: false,
    clipCount: record.clipCount,
    format: record.format,
  };
}

export async function deletePetPack(packId: string): Promise<void> {
  if (isBuiltInPetPackId(packId)) return;
  await withPackDb(
    (db) =>
      new Promise<void>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readwrite");
        tx.objectStore(STORE_NAME).delete(packId);
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
        tx.onabort = () => reject(tx.error ?? new Error("删除动画包已中止"));
      }),
  );
}

export async function loadPetPack(packId: string): Promise<LoadedPetPack> {
  if (!packId || packId === BUILTIN_PACK_ID) {
    return buildBuiltInMioPack();
  }
  if (packId === BUILTIN_NEON_CAT_ID) {
    return await loadBuiltInNeonCatPack();
  }
  if (packId === BUILTIN_GHOST_CAT_ID) {
    return await loadBuiltInGhostCatPack();
  }
  const record = await withPackDb(
    (db) =>
      new Promise<StoredZipPack | undefined>((resolve, reject) => {
        const tx = db.transaction(STORE_NAME, "readonly");
        const req = tx.objectStore(STORE_NAME).get(packId);
        req.onsuccess = () => resolve(req.result as StoredZipPack | undefined);
        req.onerror = () => reject(req.error);
        tx.onabort = () => reject(tx.error ?? new Error("读取动画包已中止"));
      }),
  );
  if (!record) return buildBuiltInMioPack();

  const { manifest, files } = parsePetPackZipBuffer(record.zipBytes);
  const bitmapCache = new Map<string, ImageBitmap>();

  async function getBitmap(path: string): Promise<ImageBitmap> {
    const existing = bitmapCache.get(path);
    if (existing) return existing;
    const raw = files.get(path);
    if (!raw) throw new Error(`找不到精灵资源：${path}`);
    const bmp = await decodeImage(raw, path);
    bitmapCache.set(path, bmp);
    return bmp;
  }

  try {
    const clips: Partial<Record<PetClipId, LoadedPetClip>> = {};
    for (const [k, spec] of Object.entries(manifest.clips) as [
      PetClipId,
      NonNullable<PetPackManifest["clips"][PetClipId]>,
    ][]) {
      const frames: LoadedPetFrame[] = [];
      if (spec.kind === "frames") {
        for (const f of spec.files) {
          const bmp = await getBitmap(f);
          frames.push({ source: bmp, rect: { x: 0, y: 0, w: bmp.width, h: bmp.height } });
        }
      } else {
        const bmp = await getBitmap(spec.file);
        const cellW = bmp.width / spec.cols;
        const cellH = bmp.height / spec.rows;
        for (let i = 0; i < spec.frames; i++) {
          const col = i % spec.cols;
          const row = spec.startRow + Math.floor(i / spec.cols);
          frames.push({
            source: bmp,
            rect: { x: col * cellW, y: row * cellH, w: cellW, h: cellH },
          });
        }
      }
      clips[k] = { id: k, frames, fps: spec.fps, loop: spec.loop };
    }

    // 自动扫描 idle 首帧透明留白，彻底消除碰撞空气墙
    let contentInsets = { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 };
    const idleFirst = clips.idle?.frames[0];
    if (idleFirst) {
      const probe = document.createElement("canvas");
      probe.width = Math.max(32, Math.min(256, Math.round(idleFirst.rect.w)));
      probe.height = Math.max(32, Math.min(256, Math.round(idleFirst.rect.h)));
      const pctx = probe.getContext("2d");
      if (pctx) {
        const r = idleFirst.rect;
        pctx.drawImage(idleFirst.source, r.x, r.y, r.w, r.h, 0, 0, probe.width, probe.height);
        contentInsets = measureCanvasContentInsets(probe);
      }
    }

    return {
      entry: {
        id: record.id,
        name: record.name,
        builtIn: false,
        clipCount: Object.keys(clips).length,
        format: record.format,
      },
      frameWidth: manifest.frameWidth,
      frameHeight: manifest.frameHeight,
      anchor: manifest.anchor,
      defaultFacing: manifest.defaultFacing,
      clips,
      lines: manifest.lines,
      contentInsets,
      dispose: () => {
        for (const bmp of bitmapCache.values()) bmp.close();
        bitmapCache.clear();
      },
    };
  } catch (err) {
    for (const bmp of bitmapCache.values()) bmp.close();
    bitmapCache.clear();
    throw err;
  }
}
