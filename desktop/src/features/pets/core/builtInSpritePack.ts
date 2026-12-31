import { resolvePetPackSpriteUrl } from "@/designsystem";
import { measureCanvasContentInsets } from "./builtInMioPack";
import {
  BUILTIN_GHOST_CAT_ID,
  BUILTIN_GHOST_CAT_NAME,
  BUILTIN_NEON_CAT_ID,
  BUILTIN_NEON_CAT_NAME,
  type LoadedPetClip,
  type LoadedPetFrame,
  type LoadedPetPack,
  type PetClipId,
  type PetPackEntry,
} from "./petPackSpec";

const SHEET_COLS = 12;
const SHEET_ROWS = 12;

const CLIP_ROWS: readonly [PetClipId, number, number, boolean][] = [
  ["idle", 12, 10, true],
  ["walk", 8, 12, true],
  ["climb", 6, 10, true],
  ["peek", 6, 6, true],
  ["drag", 6, 10, true],
  ["fall", 6, 10, true],
  ["poke", 6, 12, false],
  ["thinking", 8, 8, true],
  ["working", 8, 12, true],
  ["waiting", 6, 8, true],
  ["done", 8, 12, false],
  ["error", 6, 10, false],
];

const NEON_CAT_LINES: Partial<Record<PetClipId, string[]>> = {
  poke: ["喵呜~", "别压扁我啦！", "霓虹充能中~", "哼唧~"],
  thinking: ["正在思考中…", "让我瞄一眼…"],
  working: ["哒哒哒干活中~", "高速运转！"],
  waiting: ["等你点头喵~", "这边需要确认！"],
  done: ["搞定喵！", "漂亮收工~"],
  error: ["呜哇晕乎乎的…", "稍微翻车了一下…"],
};

const GHOST_CAT_LINES: Partial<Record<PetClipId, string[]>> = {
  poke: ["呜哇别戳我！", "吓得炸毛啦~", "飘走咯~", "我可是小幽灵哦~"],
  thinking: ["托腮想想…", "灵光一闪中…"],
  working: ["呼呼飘着干活~", "幽灵加速！"],
  waiting: ["等你确认喵…", "点一下我就继续~"],
  done: ["飘飘然搞定啦！", "大成功~"],
  error: ["呜呜吓塌耳朵了…", "稍微出点小状况…"],
};

function loadHtmlImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.decoding = "async";
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error(`无法加载内置桌宠精灵图：${url}`));
    img.src = url;
  });
}

async function loadBuiltInSpritePack(
  entry: PetPackEntry,
  assetFile: string,
  lines: Partial<Record<PetClipId, string[]>>,
  defaultFacing: "left" | "right",
): Promise<LoadedPetPack> {
  const url = resolvePetPackSpriteUrl(assetFile);
  const img = await loadHtmlImage(url);
  const cellW = Math.max(1, Math.floor(img.naturalWidth / SHEET_COLS));
  const cellH = Math.max(1, Math.floor(img.naturalHeight / SHEET_ROWS));

  const clips: Partial<Record<PetClipId, LoadedPetClip>> = {};
  CLIP_ROWS.forEach(([id, count, fps, loop], row) => {
    const frames: LoadedPetFrame[] = [];
    for (let col = 0; col < count; col++) {
      frames.push({
        source: img,
        rect: { x: col * cellW, y: row * cellH, w: cellW, h: cellH },
      });
    }
    clips[id] = { id, frames, fps, loop };
  });

  let contentInsets = { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 };
  const probe = document.createElement("canvas");
  probe.width = cellW;
  probe.height = cellH;
  const pctx = probe.getContext("2d");
  if (pctx) {
    pctx.drawImage(img, 0, 0, cellW, cellH, 0, 0, cellW, cellH);
    contentInsets = measureCanvasContentInsets(probe);
  }

  return {
    entry,
    frameWidth: cellW,
    frameHeight: cellH,
    anchor: { x: 0.5, y: 0.89 },
    defaultFacing,
    clips,
    declaredClips: CLIP_ROWS.map((r) => r[0]),
    lines,
    contentInsets,
    dispose: () => {
      img.src = "";
    },
  };
}

export function loadBuiltInNeonCatPack(): Promise<LoadedPetPack> {
  return loadBuiltInSpritePack(
    { id: BUILTIN_NEON_CAT_ID, name: BUILTIN_NEON_CAT_NAME, builtIn: true, clipCount: 12, format: "builtin" },
    "neon_cat.webp",
    NEON_CAT_LINES,
    "right",
  );
}

export function loadBuiltInGhostCatPack(): Promise<LoadedPetPack> {
  return loadBuiltInSpritePack(
    { id: BUILTIN_GHOST_CAT_ID, name: BUILTIN_GHOST_CAT_NAME, builtIn: true, clipCount: 12, format: "builtin" },
    "ghost_cat.webp",
    GHOST_CAT_LINES,
    "left",
  );
}
