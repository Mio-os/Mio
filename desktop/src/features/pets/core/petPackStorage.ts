import { unzipSync } from "fflate";
import { buildBuiltInGhostCatPack } from "./builtInGhostCatPack";
import { buildBuiltInMioPack, measureCanvasContentInsets } from "./builtInMioPack";
import { buildBuiltInNeonCatPack } from "./builtInNeonCatPack";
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
  });
}

function isIgnoredZipMetadata(rawPath: string): boolean {
  const norm = rawPath.replace(/\\/g, "/");
  const segments = norm.split("/").filter(Boolean);
  if (segments.length === 0) return true;
  if (segments.some((seg) => seg === "__MACOSX")) return true;
  const base = segments[segments.length - 1];
  return base === ".DS_Store" || base.startsWith("._");
}

/** 解压并校验桌宠 ZIP 包（供导入与单元测试直接调用）：过滤 macOS 元数据并严格限制解压总预算 ≤ 64 MiB。 */
export function parsePetPackZipBuffer(buffer: ArrayBuffer): {
  manifest: PetPackManifest;
  files: Map<string, Uint8Array>;
} {
  if (buffer.byteLength > MAX_PET_ZIP_BYTES) {
    throw new Error("动画包体积超过 64 MiB 上限");
  }
  const rawEntries = unzipSync(new Uint8Array(buffer));

  const normalized = new Map<string, Uint8Array>();
  let totalUnpackedBytes = 0;
  for (const [k, bytes] of Object.entries(rawEntries)) {
    if (k.endsWith("/") || isIgnoredZipMetadata(k)) continue;
    if (normalized.size >= MAX_PET_ZIP_ENTRIES) {
      throw new Error(`动画包内文件数超过 ${MAX_PET_ZIP_ENTRIES} 上限`);
    }
    totalUnpackedBytes += bytes.byteLength;
    if (totalUnpackedBytes > MAX_PET_ZIP_BYTES) {
      throw new Error("动画包解压后总大小超过 64 MiB 安全上限");
    }
    const clean = normalizeZipEntryPath(k);
    normalized.set(clean, bytes);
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
    const db = await openPackDb();
    const stored = await new Promise<StoredZipPack[]>((resolve, reject) => {
      const tx = db.transaction(STORE_NAME, "readonly");
      const req = tx.objectStore(STORE_NAME).getAll();
      req.onsuccess = () => resolve((req.result as StoredZipPack[]) ?? []);
      req.onerror = () => reject(req.error);
    });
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

  const db = await openPackDb();
  await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    tx.objectStore(STORE_NAME).put(record);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error ?? new Error("保存动画包失败"));
  });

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
  const db = await openPackDb();
  await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readwrite");
    tx.objectStore(STORE_NAME).delete(packId);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export async function loadPetPack(packId: string): Promise<LoadedPetPack> {
  if (!packId || packId === BUILTIN_PACK_ID) {
    return buildBuiltInMioPack();
  }
  if (packId === BUILTIN_NEON_CAT_ID) {
    return buildBuiltInNeonCatPack();
  }
  if (packId === BUILTIN_GHOST_CAT_ID) {
    return buildBuiltInGhostCatPack();
  }
  const db = await openPackDb();
  const record = await new Promise<StoredZipPack | undefined>((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, "readonly");
    const req = tx.objectStore(STORE_NAME).get(packId);
    req.onsuccess = () => resolve(req.result as StoredZipPack | undefined);
    req.onerror = () => reject(req.error);
  });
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

  const clips: Partial<Record<PetClipId, LoadedPetClip>> = {};
  for (const [k, spec] of Object.entries(manifest.clips) as [PetClipId, NonNullable<PetPackManifest["clips"][PetClipId]>][]) {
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
}
