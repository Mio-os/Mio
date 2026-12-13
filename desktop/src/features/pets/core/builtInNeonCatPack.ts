import { createProgressiveBuiltInPack } from "./builtInMioPack";
import {
  BUILTIN_NEON_CAT_ID,
  BUILTIN_NEON_CAT_NAME,
  type LoadedPetPack,
  type PetClipId,
} from "./petPackSpec";

const NEON_CAT_LINES: Partial<Record<PetClipId, string[]>> = {
  poke: ["喵呜~", "别摸胡须啦！", "霓虹充能中~", "哼唧~"],
  thinking: ["正在运算中…", "让我瞄一眼…"],
  working: ["高速运转中！", "哒哒哒干活~"],
  waiting: ["等你点头喵~", "这边需要确认！"],
  done: ["搞定喵！", "漂亮收工~"],
  error: ["哎呀断电了…", "稍微歪了一下…"],
};

function traceCatSilhouette(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  w: number,
  h: number,
  earLift: number,
) {
  const left = cx - w * 0.5;
  const right = cx + w * 0.5;
  const top = cy - h * 0.44;
  const bottom = cy + h * 0.5;

  const lEarOuterX = cx - w * 0.41;
  const lEarTipX = cx - w * (0.37 + earLift);
  const lEarTipY = cy - h * 0.74;
  const lEarInnerX = cx - w * 0.14;

  const rEarInnerX = cx + w * 0.12;
  const rEarTipX = cx + w * (0.35 + earLift);
  const rEarTipY = cy - h * 0.76;
  const rEarOuterX = cx + w * 0.42;

  ctx.beginPath();
  ctx.moveTo(cx, bottom);
  ctx.bezierCurveTo(left + w * 0.12, bottom, left - w * 0.03, bottom - h * 0.08, left, cy + h * 0.12);
  ctx.bezierCurveTo(left + w * 0.01, cy - h * 0.1, lEarOuterX - w * 0.04, cy - h * 0.24, lEarOuterX, cy - h * 0.34);
  ctx.quadraticCurveTo(lEarOuterX - w * 0.01, cy - h * 0.58, lEarTipX, lEarTipY);
  ctx.quadraticCurveTo(cx - w * 0.22, cy - h * 0.62, lEarInnerX, top + h * 0.02);
  ctx.quadraticCurveTo(cx, top - h * 0.04, rEarInnerX, top + h * 0.01);
  ctx.quadraticCurveTo(cx + w * 0.22, cy - h * 0.65, rEarTipX, rEarTipY);
  ctx.quadraticCurveTo(rEarOuterX + w * 0.03, cy - h * 0.56, rEarOuterX, cy - h * 0.32);
  ctx.bezierCurveTo(right + w * 0.05, cy - h * 0.16, right + w * 0.04, cy + h * 0.18, right - w * 0.03, bottom - h * 0.06);
  ctx.bezierCurveTo(right - w * 0.1, bottom, cx + w * 0.22, bottom, cx, bottom);
  ctx.closePath();
}

function createNeonStrokeStyle(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  w: number,
  angleRad: number,
  isError: boolean,
): CanvasGradient {
  const stops = isError
    ? ["#FF5F7E", "#FF9966", "#FF4D6D", "#C77DFF", "#FF5F7E"]
    : ["#FFE79E", "#FFB6E6", "#7CF4FF", "#8A7CFF", "#FF9CE6", "#FFF0B8", "#FFD97A", "#FFE79E"];

  if (typeof ctx.createConicGradient === "function") {
    const grad = ctx.createConicGradient(angleRad, cx, cy);
    stops.forEach((color, idx) => grad.addColorStop(idx / (stops.length - 1), color));
    return grad;
  }
  const fallback = ctx.createLinearGradient(cx - w * 0.6, cy, cx + w * 0.6, cy);
  stops.forEach((color, idx) => fallback.addColorStop(idx / (stops.length - 1), color));
  return fallback;
}

function drawStar(ctx: CanvasRenderingContext2D, cx: number, cy: number, r: number, color: string) {
  ctx.fillStyle = color;
  ctx.beginPath();
  ctx.moveTo(cx, cy - r);
  ctx.quadraticCurveTo(cx, cy, cx + r, cy);
  ctx.quadraticCurveTo(cx, cy, cx, cy + r);
  ctx.quadraticCurveTo(cx, cy, cx - r, cy);
  ctx.quadraticCurveTo(cx, cy, cx, cy - r);
  ctx.closePath();
  ctx.fill();
}

function drawNeonCatFrame(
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
  if (clip === "walk") bounce = absWave * s * 0.055;
  else if (clip === "done") bounce = absWave * s * 0.105;
  else if (clip === "working") bounce = absWave * s * 0.04;
  else if (clip === "poke") bounce = frame === 1 || frame === 2 ? -s * 0.035 : s * 0.015;

  let sx = 1;
  let sy = 1;
  if (clip === "drag") {
    sx = 0.88;
    sy = 1.13;
  } else if (clip === "poke") {
    sx = frame === 1 || frame === 2 ? 1.15 : 0.98;
    sy = frame === 1 || frame === 2 ? 0.85 : 1.02;
  } else if (clip === "idle") {
    sx = 1 + wave * 0.022;
    sy = 1 - wave * 0.022;
  } else if (clip === "walk") {
    sx = 1 - absWave * 0.04;
    sy = 1 + absWave * 0.04;
  }

  const cx = s * 0.5;
  const baseBottom = s * 0.86 - bounce;
  const bodyW = s * 0.54 * sx;
  const bodyH = s * 0.48 * sy;
  const cy = baseBottom - bodyH * 0.5;

  // 底部柔和彩虹微光
  if (clip !== "drag" && clip !== "fall" && clip !== "climb" && clip !== "peek") {
    const factor = Math.max(0.45, Math.min(1, 1 - bounce / (s * 0.2)));
    const halfW = bodyW * 0.68 * factor;
    const groundY = s * 0.865;
    const g = ctx.createLinearGradient(cx - halfW, groundY, cx + halfW, groundY);
    g.addColorStop(0, "rgba(80, 230, 255, 0)");
    g.addColorStop(0.25, "rgba(96, 236, 255, 0.48)");
    g.addColorStop(0.52, "rgba(255, 224, 178, 0.58)");
    g.addColorStop(0.78, "rgba(255, 168, 224, 0.48)");
    g.addColorStop(1, "rgba(255, 168, 224, 0)");
    ctx.save();
    ctx.globalAlpha = 0.55 * factor;
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.ellipse(cx, groundY, halfW, s * 0.03, 0, 0, Math.PI * 2);
    ctx.fill();
    ctx.globalAlpha = 0.85 * factor;
    ctx.beginPath();
    ctx.ellipse(cx, groundY, halfW * 0.72, s * 0.011, 0, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();
  }

  ctx.save();
  if (clip === "drag") {
    ctx.translate(cx, cy - bodyH * 0.45);
    ctx.rotate((wave * 7 * Math.PI) / 180);
    ctx.translate(-cx, -(cy - bodyH * 0.45));
  } else if (clip === "climb") {
    ctx.translate(cx, cy);
    ctx.rotate((-12 * Math.PI) / 180);
    ctx.translate(-cx, -cy);
  } else if (clip === "peek") {
    ctx.translate(s * 0.08, 0);
  }

  const earLift = clip === "fall" || clip === "error" ? 0.07 : wave * 0.018;
  const glowAngle = clip === "working" || clip === "done" ? phase : (wave * 18 * Math.PI) / 180;
  const neonGrad = createNeonStrokeStyle(ctx, cx, cy, bodyW, glowAngle, clip === "error");

  // 多层彩虹发光轮廓
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  for (const [width, alpha] of [
    [s * 0.072, 0.16],
    [s * 0.044, 0.38],
    [s * 0.024, 0.84],
  ] as const) {
    ctx.save();
    ctx.globalAlpha = alpha;
    ctx.strokeStyle = neonGrad;
    ctx.lineWidth = width;
    traceCatSilhouette(ctx, cx, cy, bodyW, bodyH, earLift);
    ctx.stroke();
    ctx.restore();
  }

  // 高光白芯描边
  ctx.strokeStyle = "rgba(255, 252, 255, 0.92)";
  ctx.lineWidth = Math.max(1.8, s * 0.01);
  traceCatSilhouette(ctx, cx, cy, bodyW, bodyH, earLift);
  ctx.stroke();

  // 墨黑身体填充 + 底部微光内反射
  ctx.fillStyle = "#0D0B16";
  traceCatSilhouette(ctx, cx, cy, bodyW, bodyH, earLift);
  ctx.fill();

  ctx.save();
  traceCatSilhouette(ctx, cx, cy, bodyW, bodyH, earLift);
  ctx.clip();
  const bottomY = cy + bodyH * 0.5;
  const leftReflect = ctx.createRadialGradient(cx - bodyW * 0.24, bottomY, 0, cx - bodyW * 0.24, bottomY, bodyW * 0.42);
  leftReflect.addColorStop(0, "rgba(92, 232, 255, 0.56)");
  leftReflect.addColorStop(1, "rgba(92, 232, 255, 0)");
  ctx.fillStyle = leftReflect;
  ctx.beginPath();
  ctx.arc(cx - bodyW * 0.24, bottomY, bodyW * 0.42, 0, Math.PI * 2);
  ctx.fill();

  const rightReflect = ctx.createRadialGradient(cx + bodyW * 0.22, bottomY, 0, cx + bodyW * 0.22, bottomY, bodyW * 0.44);
  rightReflect.addColorStop(0, "rgba(255, 196, 178, 0.54)");
  rightReflect.addColorStop(1, "rgba(255, 196, 178, 0)");
  ctx.fillStyle = rightReflect;
  ctx.beginPath();
  ctx.arc(cx + bodyW * 0.22, bottomY, bodyW * 0.44, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();

  // 内耳粉紫渐变
  const earGrad = ctx.createLinearGradient(cx, cy - bodyH * 0.7, cx, cy - bodyH * 0.38);
  earGrad.addColorStop(0, "#F5CDE0");
  earGrad.addColorStop(1, "#6D5270");
  ctx.fillStyle = earGrad;
  ctx.beginPath();
  ctx.moveTo(cx - bodyW * 0.35, cy - bodyH * 0.4);
  ctx.lineTo(cx - bodyW * (0.34 + earLift * 0.7), cy - bodyH * 0.64);
  ctx.lineTo(cx - bodyW * 0.19, cy - bodyH * 0.45);
  ctx.closePath();
  ctx.fill();

  ctx.beginPath();
  ctx.moveTo(cx + bodyW * 0.17, cy - bodyH * 0.46);
  ctx.lineTo(cx + bodyW * (0.32 + earLift * 0.7), cy - bodyH * 0.66);
  ctx.lineTo(cx + bodyW * 0.36, cy - bodyH * 0.4);
  ctx.closePath();
  ctx.fill();

  // 细白胡须
  const twitch = clip === "poke" || clip === "error" ? wave * bodyH * 0.05 : wave * bodyH * 0.015;
  ctx.strokeStyle = "rgba(244, 240, 255, 0.85)";
  ctx.lineWidth = Math.max(1.3, s * 0.009);
  for (const [dyStart, dyEnd] of [
    [-0.07, -0.02],
    [0.0, 0.05],
    [0.07, 0.13],
  ] as const) {
    ctx.beginPath();
    ctx.moveTo(cx - bodyW * 0.42, cy - bodyH * 0.02 + bodyH * dyStart);
    ctx.quadraticCurveTo(
      cx - bodyW * 0.56,
      cy - bodyH * 0.03 + bodyH * dyStart + twitch,
      cx - bodyW * 0.66,
      cy + bodyH * dyEnd + twitch,
    );
    ctx.stroke();
  }
  for (const [dyStart, dyEnd] of [
    [-0.1, -0.16],
    [-0.04, -0.06],
    [0.02, 0.04],
  ] as const) {
    ctx.beginPath();
    ctx.moveTo(cx + bodyW * 0.39, cy - bodyH * 0.06 + bodyH * dyStart);
    ctx.quadraticCurveTo(
      cx + bodyW * 0.53,
      cy - bodyH * 0.09 + bodyH * dyStart - twitch,
      cx + bodyW * 0.63,
      cy - bodyH * 0.04 + bodyH * dyEnd - twitch,
    );
    ctx.stroke();
  }

  // 五官
  const lookX =
    clip === "walk" || clip === "working"
      ? bodyW * 0.055
      : clip === "peek"
        ? bodyW * 0.08
        : clip === "thinking"
          ? wave * bodyW * 0.035
          : bodyW * 0.015;
  const lookY = clip === "thinking" ? -bodyH * 0.05 : 0;
  const eyeY = cy - bodyH * 0.12 + lookY;
  const eyeSep = bodyW * 0.17;
  const eyeR = bodyW * 0.062;

  ctx.strokeStyle = "#FFFFFF";
  ctx.fillStyle = "#FFFFFF";
  ctx.lineWidth = Math.max(2.1, s * 0.017);

  if (clip === "poke") {
    ctx.beginPath();
    ctx.moveTo(cx - eyeSep - eyeR, eyeY - eyeR * 0.7);
    ctx.lineTo(cx - eyeSep + eyeR * 0.6, eyeY);
    ctx.lineTo(cx - eyeSep - eyeR, eyeY + eyeR * 0.7);
    ctx.moveTo(cx + eyeSep + eyeR, eyeY - eyeR * 0.7);
    ctx.lineTo(cx + eyeSep - eyeR * 0.6, eyeY);
    ctx.lineTo(cx + eyeSep + eyeR, eyeY + eyeR * 0.7);
    ctx.stroke();
  } else if (clip === "done") {
    for (const ex of [cx - eyeSep + lookX, cx + eyeSep + lookX]) {
      ctx.beginPath();
      ctx.arc(ex, eyeY + eyeR * 0.2, eyeR, Math.PI * 1.12, Math.PI * 1.88);
      ctx.stroke();
    }
  } else if (clip === "error") {
    for (const ex of [cx - eyeSep, cx + eyeSep]) {
      ctx.beginPath();
      ctx.moveTo(ex - eyeR * 0.75, eyeY - eyeR * 0.75);
      ctx.lineTo(ex + eyeR * 0.75, eyeY + eyeR * 0.75);
      ctx.moveTo(ex + eyeR * 0.75, eyeY - eyeR * 0.75);
      ctx.lineTo(ex - eyeR * 0.75, eyeY + eyeR * 0.75);
      ctx.stroke();
    }
  } else {
    const blink = clip === "idle" && frame === 4;
    for (const ex of [cx - eyeSep + lookX, cx + eyeSep + lookX]) {
      if (blink) {
        ctx.beginPath();
        ctx.moveTo(ex - eyeR, eyeY);
        ctx.lineTo(ex + eyeR, eyeY);
        ctx.stroke();
      } else {
        ctx.fillStyle = "rgba(220, 240, 255, 0.28)";
        ctx.beginPath();
        ctx.arc(ex, eyeY, eyeR * 1.35, 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "#FFFFFF";
        ctx.beginPath();
        ctx.arc(ex, eyeY, eyeR, 0, Math.PI * 2);
        ctx.fill();
      }
    }
  }

  // 猫嘴
  const mouthY = eyeY + bodyH * 0.04;
  ctx.lineWidth = Math.max(1.9, s * 0.015);
  ctx.beginPath();
  if (clip === "drag" || clip === "fall") {
    ctx.arc(cx + lookX, mouthY + bodyH * 0.02, s * 0.018, 0, Math.PI * 2);
  } else if (clip === "error") {
    ctx.moveTo(cx - bodyW * 0.07, mouthY + bodyH * 0.03);
    ctx.quadraticCurveTo(cx, mouthY - bodyH * 0.04, cx + bodyW * 0.07, mouthY + bodyH * 0.03);
  } else {
    ctx.moveTo(cx + lookX - bodyW * 0.065, mouthY);
    ctx.quadraticCurveTo(cx + lookX - bodyW * 0.032, mouthY + bodyH * 0.055, cx + lookX, mouthY + bodyH * 0.01);
    ctx.quadraticCurveTo(cx + lookX + bodyW * 0.032, mouthY + bodyH * 0.055, cx + lookX + bodyW * 0.065, mouthY);
  }
  ctx.stroke();

  // 状态道具
  const topY = cy - bodyH * 0.58;
  if (clip === "thinking") {
    const activeDot = frame % 3;
    const dotColors = ["#6CF0FF", "#FF9CE6", "#FFD966"];
    for (let i = 0; i < 3; i++) {
      ctx.fillStyle = dotColors[i];
      ctx.beginPath();
      ctx.arc(cx + s * (0.13 + i * 0.055), topY - s * (0.04 + i * 0.028), s * (i === activeDot ? 0.026 : 0.016), 0, Math.PI * 2);
      ctx.fill();
    }
  } else if (clip === "working" || clip === "done") {
    const dy = wave * s * 0.022;
    drawStar(ctx, cx + s * 0.26, topY + s * 0.01 + dy, s * 0.042, "#FFD966");
    drawStar(ctx, cx - s * 0.27, topY + s * 0.05 - dy, s * 0.032, "#6CF0FF");
  } else if (clip === "waiting") {
    const badgeY = topY - s * 0.04 + wave * s * 0.018;
    ctx.fillStyle = "#FFD966";
    ctx.beginPath();
    ctx.arc(cx + s * 0.22, badgeY, s * 0.048, 0, Math.PI * 2);
    ctx.fill();
    ctx.fillStyle = "#1A1328";
    ctx.fillRect(cx + s * 0.209, badgeY - s * 0.027, s * 0.022, s * 0.034);
    ctx.beginPath();
    ctx.arc(cx + s * 0.22, badgeY + s * 0.022, s * 0.011, 0, Math.PI * 2);
    ctx.fill();
  } else if (clip === "error") {
    ctx.fillStyle = "#FF5F7E";
    ctx.beginPath();
    ctx.arc(cx + s * 0.22, topY - s * 0.02 + wave * s * 0.02, s * 0.036, 0, Math.PI * 2);
    ctx.fill();
  }

  ctx.restore();
}

export function buildBuiltInNeonCatPack(edgePx = 224): LoadedPetPack {
  return createProgressiveBuiltInPack(
    {
      id: BUILTIN_NEON_CAT_ID,
      name: BUILTIN_NEON_CAT_NAME,
      builtIn: true,
      clipCount: 12,
      format: "builtin",
    },
    NEON_CAT_LINES,
    drawNeonCatFrame,
    0.88,
    edgePx,
  );
}
