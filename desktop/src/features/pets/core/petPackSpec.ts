export const MIO_PET_SCHEMA = "mio-pet-v1";
export const BUILTIN_PACK_ID = "builtin:mio_blob";
export const BUILTIN_PACK_NAME = "Mio 小团子";
export const BUILTIN_NEON_CAT_ID = "builtin:neon_cat";
export const BUILTIN_NEON_CAT_NAME = "霓虹黑猫";
export const BUILTIN_GHOST_CAT_ID = "builtin:ghost_cat";
export const BUILTIN_GHOST_CAT_NAME = "幽灵小猫";
export const MAX_PET_ZIP_BYTES = 64 * 1024 * 1024; // 64 MiB（对齐安卓）
export const MAX_PET_ZIP_ENTRIES = 512;
export const MAX_PET_CLIP_FRAMES = 256;

export const BUILTIN_PET_PACK_ENTRIES: readonly PetPackEntry[] = [
  { id: BUILTIN_PACK_ID, name: BUILTIN_PACK_NAME, builtIn: true, clipCount: 12, format: "builtin" },
  { id: BUILTIN_NEON_CAT_ID, name: BUILTIN_NEON_CAT_NAME, builtIn: true, clipCount: 12, format: "builtin" },
  { id: BUILTIN_GHOST_CAT_ID, name: BUILTIN_GHOST_CAT_NAME, builtIn: true, clipCount: 12, format: "builtin" },
];

export function isBuiltInPetPackId(packId: string | null | undefined): boolean {
  if (!packId) return true;
  return BUILTIN_PET_PACK_ENTRIES.some((entry) => entry.id === packId);
}

export type PetClipId =
  | "idle"
  | "walk"
  | "climb"
  | "peek"
  | "drag"
  | "fall"
  | "poke"
  | "thinking"
  | "working"
  | "waiting"
  | "done"
  | "error";

export const PET_CLIP_LABELS: Record<PetClipId, string> = {
  idle: "待机",
  walk: "走路",
  climb: "爬墙",
  peek: "探头",
  drag: "拎起",
  fall: "下落",
  poke: "互动",
  thinking: "思考",
  working: "工作",
  waiting: "等待",
  done: "开心",
  error: "委屈",
};

export const PET_CLIP_ORDER: readonly PetClipId[] = [
  "idle",
  "walk",
  "climb",
  "peek",
  "drag",
  "fall",
  "poke",
  "thinking",
  "working",
  "waiting",
  "done",
  "error",
];

export const PET_CLIP_FALLBACK: Record<PetClipId, readonly PetClipId[]> = {
  idle: ["idle"],
  walk: ["walk", "idle"],
  climb: ["climb", "walk", "idle"],
  peek: ["peek", "idle"],
  drag: ["drag", "fall", "idle"],
  fall: ["fall", "drag", "idle"],
  poke: ["poke", "done", "idle"],
  thinking: ["thinking", "working", "idle"],
  working: ["working", "thinking", "idle"],
  waiting: ["waiting", "thinking", "idle"],
  done: ["done", "poke", "idle"],
  error: ["error", "idle"],
};

export type PetFacing = "left" | "right";

export interface PetAnchorRatio {
  x: number;
  y: number;
}

export interface PetRect {
  x: number;
  y: number;
  w: number;
  h: number;
}

/** 角色透明留白比例（0~0.45），消除物理碰撞与贴边的空气墙。 */
export interface PetContentInsets {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export const PET_FORMAT_LABELS: Record<PetPackEntry["format"], string> = {
  builtin: "内置",
  "mio-pet-v1": "Mio 动画包",
  codex: "Codex 精灵图",
};

const ONE_SHOT_CLIPS = new Set<PetClipId>(["poke", "done", "error"]);

function resolveDefaultLoop(clipId: PetClipId, rawLoop: unknown): boolean {
  if (typeof rawLoop === "boolean") return rawLoop;
  return !ONE_SHOT_CLIPS.has(clipId);
}

export interface PetPackEntry {
  id: string;
  name: string;
  builtIn: boolean;
  clipCount: number;
  format: "builtin" | "mio-pet-v1" | "codex";
}

export type PetClipSpec =
  | {
      kind: "spritesheet";
      file: string;
      cols: number;
      rows: number;
      frames: number;
      startRow: number;
      fps: number;
      loop: boolean;
    }
  | {
      kind: "frames";
      files: string[];
      fps: number;
      loop: boolean;
    };

export interface PetPackManifest {
  id: string;
  name: string;
  format: "mio-pet-v1" | "codex";
  frameWidth: number;
  frameHeight: number;
  anchor: PetAnchorRatio;
  defaultFacing: PetFacing;
  clips: Partial<Record<PetClipId, PetClipSpec>>;
  lines: Partial<Record<PetClipId, string[]>>;
}

export interface LoadedPetFrame {
  source: CanvasImageSource;
  rect: PetRect;
}

export interface LoadedPetClip {
  id: PetClipId;
  frames: LoadedPetFrame[];
  fps: number;
  loop: boolean;
}

export interface LoadedPetPack {
  entry: PetPackEntry;
  frameWidth: number;
  frameHeight: number;
  anchor: PetAnchorRatio;
  defaultFacing: PetFacing;
  clips: Partial<Record<PetClipId, LoadedPetClip>>;
  /** 该动画包声明的全部动作 ID（含尚未完成空闲分帧预热的内置动作）。 */
  declaredClips?: readonly PetClipId[];
  /** 按需即时生成指定动作帧（避免首次进入页面一次性绘制几十张 Canvas 卡死主线程）。 */
  ensureClip?: (clipId: PetClipId) => void;
  lines: Partial<Record<PetClipId, string[]>>;
  contentInsets: PetContentInsets;
  dispose: () => void;
}

export function normalizeZipEntryPath(raw: string): string {
  const clean = raw.replace(/\\/g, "/").replace(/^\.\//, "").replace(/^\/+/, "");
  if (!clean || clean.includes("..") || clean.includes("\0")) {
    throw new Error(`非法动画包路径：${raw}`);
  }
  return clean;
}

function asClipId(key: string): PetClipId | null {
  const low = key.trim().toLowerCase() as PetClipId;
  return low in PET_CLIP_LABELS ? low : null;
}

/** 解析 Mio 原生 `manifest.json`（`mio-pet-v1`）。 */
export function parseMioPetManifest(
  rawText: string,
  availableFiles: ReadonlySet<string>,
): PetPackManifest {
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawText);
  } catch {
    throw new Error("manifest.json 格式无效");
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("manifest.json 格式无效");
  }
  const root = parsed as Record<string, unknown>;
  const name = String(root.name || root.id || "").trim();
  if (!name) throw new Error("manifest.json 缺少 name 或 id");
  const id = String(root.id || name).trim();

  const rawClips = (root.clips ?? {}) as Record<string, Record<string, unknown>>;
  const clips: Partial<Record<PetClipId, PetClipSpec>> = {};

  for (const [k, spec] of Object.entries(rawClips)) {
    const clipId = asClipId(k);
    if (!clipId || !spec || typeof spec !== "object") continue;
    const fps = Math.max(1, Number(spec.fps) || 8);
    const loop = resolveDefaultLoop(clipId, spec.loop);
    // 兼容安卓 mio-pet-v1 规范字段 `files` 与历史别名 `frames` 数组
    const rawFiles = Array.isArray(spec.files)
      ? spec.files
      : Array.isArray(spec.frames)
        ? spec.frames
        : null;
    if (rawFiles && rawFiles.length > 0) {
      if (rawFiles.length > MAX_PET_CLIP_FRAMES) {
        throw new Error(`动作 ${clipId} 的帧数超过 ${MAX_PET_CLIP_FRAMES} 上限`);
      }
      const files = rawFiles.map((f) => normalizeZipEntryPath(String(f)));
      for (const f of files) {
        if (!availableFiles.has(f)) throw new Error(`动画帧文件缺失：${f}`);
      }
      clips[clipId] = { kind: "frames", files, fps, loop };
    } else if (typeof spec.file === "string" || typeof spec.spritesheet === "string") {
      const file = normalizeZipEntryPath(String(spec.file || spec.spritesheet));
      if (!availableFiles.has(file)) throw new Error(`精灵图文件缺失：${file}`);
      const cols = spec.cols === undefined ? 1 : Number(spec.cols);
      if (
        (spec.cols !== undefined && typeof spec.cols !== "number") ||
        !Number.isInteger(cols) ||
        cols < 1 ||
        cols > MAX_PET_CLIP_FRAMES
      ) {
        throw new Error(`动作 ${clipId} 的 cols 必须为 1~${MAX_PET_CLIP_FRAMES} 的整数`);
      }
      const rows = spec.rows === undefined ? 1 : Number(spec.rows);
      if (
        (spec.rows !== undefined && typeof spec.rows !== "number") ||
        !Number.isInteger(rows) ||
        rows < 1 ||
        rows > MAX_PET_CLIP_FRAMES
      ) {
        throw new Error(`动作 ${clipId} 的 rows 必须为 1~${MAX_PET_CLIP_FRAMES} 的整数`);
      }
      const frames = spec.frames === undefined ? cols : Number(spec.frames);
      if (
        (spec.frames !== undefined && typeof spec.frames !== "number") ||
        !Number.isInteger(frames) ||
        frames < 1 ||
        frames > MAX_PET_CLIP_FRAMES
      ) {
        throw new Error(`动作 ${clipId} 的 frames 必须为 1~${MAX_PET_CLIP_FRAMES} 的整数`);
      }
      const startRow = spec.startRow === undefined ? 0 : Number(spec.startRow);
      if (
        (spec.startRow !== undefined && typeof spec.startRow !== "number") ||
        !Number.isInteger(startRow) ||
        startRow < 0 ||
        startRow >= rows
      ) {
        throw new Error(`动作 ${clipId} 的 startRow 超出有效范围`);
      }
      const maxAvailableFrames = (rows - startRow) * cols;
      if (frames > maxAvailableFrames) {
        throw new Error(
          `动作 ${clipId} 的 frames (${frames}) 超出精灵图可用格数 (${maxAvailableFrames})`,
        );
      }
      clips[clipId] = { kind: "spritesheet", file, cols, rows, frames, startRow, fps, loop };
    }
  }

  if (!clips.idle) throw new Error("manifest.json 缺少必填动作 idle");

  const lines: Partial<Record<PetClipId, string[]>> = {};
  if (root.lines && typeof root.lines === "object") {
    for (const [k, arr] of Object.entries(root.lines as Record<string, unknown>)) {
      const clipId = asClipId(k);
      if (clipId && Array.isArray(arr)) {
        lines[clipId] = arr.map((x) => String(x).trim()).filter(Boolean);
      }
    }
  }

  const anchorObj = (root.anchor ?? {}) as Record<string, unknown>;
  return {
    id,
    name,
    format: "mio-pet-v1",
    frameWidth: Math.max(32, Number(root.frameWidth) || 192),
    frameHeight: Math.max(32, Number(root.frameHeight) || 192),
    anchor: {
      x: typeof anchorObj.x === "number" ? anchorObj.x : 0.5,
      y: typeof anchorObj.y === "number" ? anchorObj.y : 0.92,
    },
    defaultFacing: String(root.defaultFacing || "right").toLowerCase() === "left" ? "left" : "right",
    clips,
    lines,
  };
}

/** 解析 Codex / Petdex / DSH 通用精灵图包 `pet.json`（v1 8×9 / v2 8×11，对齐安卓 `CodexPetAdapter.kt`）。 */
export function parseCodexPetManifest(
  rawText: string,
  availableFiles: ReadonlySet<string>,
): PetPackManifest {
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawText);
  } catch {
    throw new Error("pet.json 格式无效");
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("pet.json 格式无效");
  }
  const root = parsed as Record<string, unknown>;
  const id = String(root.id || "").trim();
  const name = String(root.displayName || root.name || id).trim();
  if (!name) throw new Error("pet.json 缺少 displayName 或 id");

  const declared = String(root.spritesheetPath || root.spritesheet || "").trim();
  const candidate = declared
    ? normalizeZipEntryPath(declared)
    : availableFiles.has("spritesheet.webp")
      ? "spritesheet.webp"
      : availableFiles.has("spritesheet.png")
        ? "spritesheet.png"
        : "spritesheet.webp";

  if (!availableFiles.has(candidate)) {
    throw new Error(`pet.json 指向的精灵图缺失：${candidate}`);
  }

  const version = Number(root.spriteVersionNumber) || 1;
  const rows = version >= 2 ? 11 : 9;
  const cols = 8;

  const rowClip = (startRow: number, frames: number, fps: number, loop: boolean): PetClipSpec => ({
    kind: "spritesheet",
    file: candidate,
    cols,
    rows,
    frames,
    startRow,
    fps,
    loop,
  });

  return {
    id: id || name,
    name,
    format: "codex",
    frameWidth: 192,
    frameHeight: 208,
    anchor: { x: 0.5, y: 0.92 },
    defaultFacing: "right",
    clips: {
      idle: rowClip(0, 6, 6, true),
      walk: rowClip(1, 8, 8, true),
      poke: rowClip(3, 4, 8, false),
      drag: rowClip(8, 6, 6, true),
      fall: rowClip(5, 8, 8, true),
      done: rowClip(4, 5, 10, false),
      error: rowClip(5, 8, 8, false),
      waiting: rowClip(6, 6, 6, true),
      working: rowClip(7, 6, 10, true),
      thinking: rowClip(8, 6, 6, true),
    },
    lines: {},
  };
}

export function resolveClipWithFallback(
  pack: LoadedPetPack,
  clipId: PetClipId,
): LoadedPetClip | null {
  for (const cand of PET_CLIP_FALLBACK[clipId]) {
    if (!pack.clips[cand] && pack.ensureClip) {
      pack.ensureClip(cand);
    }
    const found = pack.clips[cand];
    if (found && found.frames.length > 0) return found;
  }
  const first = Object.values(pack.clips).find((c) => c && c.frames.length > 0);
  return first ?? null;
}

export function pickRandomLine(pack: LoadedPetPack, clipId: PetClipId): string | null {
  const list = pack.lines[clipId];
  if (!list || list.length === 0) return null;
  return list[Math.floor(Math.random() * list.length)] ?? null;
}
