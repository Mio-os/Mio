import {
  BUILTIN_PACK_ID,
  BUILTIN_PACK_NAME,
  type LoadedPetClip,
  type LoadedPetPack,
  type PetClipId,
  type PetContentInsets,
  type PetPackEntry,
} from "./petPackSpec";

const DEFAULT_LINES: Partial<Record<PetClipId, string[]>> = {
  poke: ["在呢~", "别戳啦！", "喵呜~", "干嘛呀~"],
  thinking: ["思考中…", "让我想想…"],
  working: ["干活中…", "马不停蹄！"],
  waiting: ["等你确认~", "需要你点个头！"],
  done: ["搞定啦！", "完成~"],
  error: ["呜哇，出错了…", "稍微翻车了…"],
};

export function measureCanvasContentInsets(canvas: HTMLCanvasElement): PetContentInsets {
  const ctx = canvas.getContext("2d", { willReadFrequently: true });
  if (!ctx) return { left: 0.14, top: 0.14, right: 0.14, bottom: 0.08 };
  const { width, height } = canvas;
  const data = ctx.getImageData(0, 0, width, height).data;
  let minX = width;
  let minY = height;
  let maxX = -1;
  let maxY = -1;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (data[(y * width + x) * 4 + 3] > 20) {
        if (x < minX) minX = x;
        if (x > maxX) maxX = x;
        if (y < minY) minY = y;
        if (y > maxY) maxY = y;
      }
    }
  }
  if (maxX < minX || maxY < minY) {
    return { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 };
  }
  return {
    left: Math.min(0.42, minX / width),
    top: Math.min(0.42, minY / height),
    right: Math.min(0.42, (width - 1 - maxX) / width),
    bottom: Math.min(0.42, (height - 1 - maxY) / height),
  };
}

function drawMioBlobFrame(
  ctx: CanvasRenderingContext2D,
  s: number,
  clip: PetClipId,
  frame: number,
  total: number,
) {
  const phase = (frame / Math.max(1, total)) * Math.PI * 2;
  const wave = Math.sin(phase);
  const absWave = Math.abs(wave);

  let bounce = 0;
  let sx = 1;
  let sy = 1;
  switch (clip) {
    case "walk":
      bounce = absWave * s * 0.06;
      sx = 1 - absWave * 0.04;
      sy = 1 + absWave * 0.04;
      break;
    case "done":
      bounce = absWave * s * 0.11;
      break;
    case "working":
      bounce = absWave * s * 0.045;
      break;
    case "poke": {
      const squished = frame === 1 || frame === 2;
      bounce = squished ? -s * 0.04 : s * 0.02;
      sx = squished ? 1.14 : 0.98;
      sy = squished ? 0.88 : 1.02;
      break;
    }
    case "drag":
      sx = 0.88;
      sy = 1.12;
      break;
    case "idle":
      sx = 1 + wave * 0.025;
      sy = 1 - wave * 0.025;
      break;
    case "fall":
      sx = 0.92;
      sy = 1.09;
      break;
  }

  const cx = clip === "peek" ? s * 0.36 : s * 0.5;
  const baseY = s * 0.86;
  const bodyR = s * 0.3;

  // 地面柔影（悬浮/拎起/爬墙时不画）
  if (clip !== "drag" && clip !== "fall" && clip !== "climb" && clip !== "peek") {
    ctx.save();
    ctx.fillStyle = "rgba(42, 32, 24, 0.16)";
    ctx.beginPath();
    ctx.ellipse(cx, baseY + s * 0.03, bodyR * (0.84 - bounce / s), s * 0.045, 0, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();
  }

  ctx.save();
  ctx.translate(cx, baseY - bounce);
  ctx.scale(sx, sy);
  if (clip === "climb") ctx.rotate(-0.18 + wave * 0.08);
  else if (clip === "drag") ctx.rotate(wave * 0.09);

  // 猫耳/小团子尖耳
  const drawEar = (dir: -1 | 1) => {
    ctx.beginPath();
    ctx.moveTo(dir * bodyR * 0.34, -bodyR * 1.48);
    ctx.quadraticCurveTo(dir * bodyR * 0.78, -bodyR * 2.08, dir * bodyR * 0.86, -bodyR * 1.18);
    ctx.closePath();
    ctx.fillStyle = "#FFF7EE";
    ctx.fill();
    ctx.lineWidth = Math.max(2.5, s * 0.018);
    ctx.strokeStyle = "#4A3A32";
    ctx.stroke();

    ctx.beginPath();
    ctx.moveTo(dir * bodyR * 0.46, -bodyR * 1.46);
    ctx.quadraticCurveTo(dir * bodyR * 0.7, -bodyR * 1.82, dir * bodyR * 0.74, -bodyR * 1.28);
    ctx.closePath();
    ctx.fillStyle = "#F5B89E";
    ctx.fill();
  };
  drawEar(-1);
  drawEar(1);

  // 团子主体（暖奶油渐变 + Mio 陶红轮廓）
  const grad = ctx.createRadialGradient(
    -bodyR * 0.28,
    -bodyR * 1.18,
    bodyR * 0.12,
    0,
    -bodyR * 0.82,
    bodyR * 1.25,
  );
  grad.addColorStop(0, "#FFFDF9");
  grad.addColorStop(0.75, "#FCEFE2");
  grad.addColorStop(1, "#F3DEC9");

  ctx.beginPath();
  ctx.ellipse(0, -bodyR * 0.86, bodyR * 1.06, bodyR * 0.94, 0, 0, Math.PI * 2);
  ctx.fillStyle = grad;
  ctx.fill();
  ctx.lineWidth = Math.max(2.5, s * 0.019);
  ctx.strokeStyle = "#4A3A32";
  ctx.stroke();

  // 小爪子（走路/爬墙/工作摆动）
  const pawSwing = clip === "walk" || clip === "working" ? wave * bodyR * 0.16 : 0;
  ctx.fillStyle = "#FCE6D4";
  for (const dir of [-1, 1] as const) {
    ctx.beginPath();
    ctx.ellipse(
      dir * bodyR * 0.44,
      -bodyR * 0.08 + dir * pawSwing * 0.5,
      bodyR * 0.22,
      bodyR * 0.14,
      0,
      0,
      Math.PI * 2,
    );
    ctx.fill();
    ctx.stroke();
  }

  // 腮红
  ctx.fillStyle = "rgba(228, 128, 102, 0.36)";
  ctx.beginPath();
  ctx.ellipse(-bodyR * 0.48, -bodyR * 0.72, bodyR * 0.19, bodyR * 0.11, 0, 0, Math.PI * 2);
  ctx.ellipse(bodyR * 0.48, -bodyR * 0.72, bodyR * 0.19, bodyR * 0.11, 0, 0, Math.PI * 2);
  ctx.fill();

  // 表情（按状态变化）
  ctx.strokeStyle = "#3E2F28";
  ctx.fillStyle = "#3E2F28";
  ctx.lineWidth = Math.max(2.4, s * 0.018);
  ctx.lineCap = "round";

  const eyeY = -bodyR * 0.92;
  const eyeX = bodyR * 0.34;
  if (clip === "done" || clip === "poke") {
    // 弯弯笑眼 ^_^
    for (const dir of [-1, 1] as const) {
      ctx.beginPath();
      ctx.arc(dir * eyeX, eyeY + bodyR * 0.05, bodyR * 0.13, Math.PI * 1.1, Math.PI * 1.9);
      ctx.stroke();
    }
  } else if (clip === "error") {
    // 委屈 >< 眼
    for (const dir of [-1, 1] as const) {
      ctx.beginPath();
      ctx.moveTo(dir * (eyeX - bodyR * 0.1), eyeY - bodyR * 0.08);
      ctx.lineTo(dir * (eyeX + bodyR * 0.08), eyeY);
      ctx.lineTo(dir * (eyeX - bodyR * 0.1), eyeY + bodyR * 0.08);
      ctx.stroke();
    }
  } else {
    // 亮晶晶豆豆眼（待机第 4 帧眨眼）
    const blink = clip === "idle" && frame === 4;
    for (const dir of [-1, 1] as const) {
      if (blink) {
        ctx.beginPath();
        ctx.moveTo(dir * eyeX - bodyR * 0.11, eyeY);
        ctx.lineTo(dir * eyeX + bodyR * 0.11, eyeY);
        ctx.stroke();
      } else {
        ctx.beginPath();
        ctx.arc(dir * eyeX, eyeY, bodyR * 0.11, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "#FFFFFF";
        ctx.beginPath();
        ctx.arc(dir * eyeX - bodyR * 0.035, eyeY - bodyR * 0.04, bodyR * 0.04, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "#3E2F28";
      }
    }
  }

  // 小嘴
  const mouthY = -bodyR * 0.68;
  ctx.beginPath();
  if (clip === "error" || clip === "drag") {
    ctx.arc(0, mouthY + bodyR * 0.08, bodyR * 0.1, Math.PI * 1.15, Math.PI * 1.85);
  } else if (clip === "thinking" || clip === "waiting") {
    ctx.arc(0, mouthY, bodyR * 0.07, 0, Math.PI * 2);
  } else {
    // 经典猫猫嘴 w
    ctx.moveTo(-bodyR * 0.14, mouthY - bodyR * 0.02);
    ctx.quadraticCurveTo(-bodyR * 0.07, mouthY + bodyR * 0.09, 0, mouthY);
    ctx.quadraticCurveTo(bodyR * 0.07, mouthY + bodyR * 0.09, bodyR * 0.14, mouthY - bodyR * 0.02);
  }
  ctx.stroke();

  // 状态头顶小配饰（思考点点 / 工作星光 / 开心爱心）
  if (clip === "thinking") {
    ctx.fillStyle = "#C96442";
    for (let i = 0; i < 3; i++) {
      const a = (frame + i) % 3 === 0 ? 1 : 0.35;
      ctx.globalAlpha = a;
      ctx.beginPath();
      ctx.arc(bodyR * (0.45 + i * 0.22), -bodyR * (1.72 + i * 0.12), bodyR * (0.06 + i * 0.02), 0, Math.PI * 2);
      ctx.fill();
    }
    ctx.globalAlpha = 1;
  } else if (clip === "done" || clip === "working") {
    ctx.fillStyle = "#E4906E";
    const starY = -bodyR * 1.88 - absWave * bodyR * 0.16;
    ctx.beginPath();
    ctx.arc(bodyR * 0.65, starY, bodyR * 0.1, 0, Math.PI * 2);
    ctx.fill();
  }

  ctx.restore();
}

export type BuiltInFrameDrawer = (
  ctx: CanvasRenderingContext2D,
  size: number,
  clip: PetClipId,
  frame: number,
  total: number,
) => void;

const BUILTIN_CLIP_SPECS: readonly [PetClipId, number, number, boolean][] = [
  ["idle", 6, 6, true],
  ["walk", 6, 10, true],
  ["climb", 4, 8, true],
  ["peek", 4, 4, true],
  ["drag", 4, 8, true],
  ["fall", 4, 10, true],
  ["poke", 5, 10, false],
  ["thinking", 6, 6, true],
  ["working", 6, 10, true],
  ["waiting", 4, 5, true],
  ["done", 6, 10, false],
  ["error", 4, 8, false],
];

/**
 * 通用离屏渐进内置桌宠生成器：
 * - 首帧仅同步绘制 `idle` 6 帧，彻底消除主线程卡顿；
 * - 其余 11 套动作在浏览器空闲时间分帧预热，未预热到就被点播时自动按需瞬时补绘。
 */
export function createProgressiveBuiltInPack(
  entry: PetPackEntry,
  lines: Partial<Record<PetClipId, string[]>>,
  drawFrame: BuiltInFrameDrawer,
  anchorY = 0.9,
  edgePx = 224,
): LoadedPetPack {
  const size = Math.max(160, Math.min(280, edgePx));
  const specMap = new Map(BUILTIN_CLIP_SPECS.map((sp) => [sp[0], sp] as const));
  const clips: Partial<Record<PetClipId, LoadedPetClip>> = {};
  let firstIdleCanvas: HTMLCanvasElement | null = null;
  let disposed = false;
  let idleHandle: number | null = null;
  let timerHandle: number | null = null;

  const ensureClip = (clipId: PetClipId) => {
    if (clips[clipId]) return;
    const sp = specMap.get(clipId);
    if (!sp) return;
    const [id, count, fps, loop] = sp;
    const frames = [];
    for (let i = 0; i < count; i++) {
      const canvas = document.createElement("canvas");
      canvas.width = size;
      canvas.height = size;
      const ctx = canvas.getContext("2d");
      if (ctx) drawFrame(ctx, size, id, i, count);
      if (id === "idle" && i === 0) firstIdleCanvas = canvas;
      frames.push({ source: canvas, rect: { x: 0, y: 0, w: size, h: size } });
    }
    clips[id] = { id, frames, fps, loop };
  };

  ensureClip("idle");

  const remaining = BUILTIN_CLIP_SPECS.slice(1).map((sp) => sp[0]);
  let cursor = 0;
  const scheduleNext = () => {
    if (disposed || cursor >= remaining.length) return;
    const step = () => {
      idleHandle = null;
      timerHandle = null;
      if (disposed) return;
      while (cursor < remaining.length && clips[remaining[cursor]]) {
        cursor += 1;
      }
      if (cursor < remaining.length) {
        ensureClip(remaining[cursor]);
        cursor += 1;
        scheduleNext();
      }
    };
    if (typeof window !== "undefined" && typeof window.requestIdleCallback === "function") {
      idleHandle = window.requestIdleCallback(step, { timeout: 1200 });
    } else if (typeof window !== "undefined") {
      timerHandle = window.setTimeout(step, 24);
    }
  };
  scheduleNext();

  return {
    entry,
    frameWidth: size,
    frameHeight: size,
    anchor: { x: 0.5, y: anchorY },
    defaultFacing: "right",
    clips,
    declaredClips: BUILTIN_CLIP_SPECS.map((sp) => sp[0]),
    ensureClip,
    lines,
    contentInsets: firstIdleCanvas
      ? measureCanvasContentInsets(firstIdleCanvas)
      : { left: 0.14, top: 0.14, right: 0.14, bottom: 0.08 },
    dispose: () => {
      disposed = true;
      if (idleHandle !== null && typeof window !== "undefined" && "cancelIdleCallback" in window) {
        window.cancelIdleCallback(idleHandle);
      }
      if (timerHandle !== null && typeof window !== "undefined") {
        window.clearTimeout(timerHandle);
      }
    },
  };
}

/** 离屏渐进生成内置默认宠「Mio 小团子」12 套状态帧。 */
export function buildBuiltInMioPack(edgePx = 224): LoadedPetPack {
  return createProgressiveBuiltInPack(
    {
      id: BUILTIN_PACK_ID,
      name: BUILTIN_PACK_NAME,
      builtIn: true,
      clipCount: BUILTIN_CLIP_SPECS.length,
      format: "builtin",
    },
    DEFAULT_LINES,
    drawMioBlobFrame,
    0.9,
    edgePx,
  );
}
