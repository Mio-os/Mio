import { createProgressiveBuiltInPack } from "./builtInMioPack";
import {
  BUILTIN_GHOST_CAT_ID,
  BUILTIN_GHOST_CAT_NAME,
  type LoadedPetPack,
  type PetClipId,
} from "./petPackSpec";

const GHOST_CAT_LINES: Partial<Record<PetClipId, string[]>> = {
  poke: ["呜哇别戳我！", "飘走啦~", "吓我一跳喵…", "我可是幽灵哦~"],
  thinking: ["飘着想想…", "灵光一闪中…"],
  working: ["呼呼干活中~", "幽灵加速！"],
  waiting: ["等你确认喵…", "点一下我就继续~"],
  done: ["飘飘然搞定啦！", "大成功~"],
  error: ["呜呜吓散架了…", "稍微出点小状况…"],
};

function withBlur(ctx: CanvasRenderingContext2D, blurPx: number, draw: () => void) {
  ctx.save();
  if ("filter" in ctx) {
    ctx.filter = `blur(${Math.max(0.5, blurPx).toFixed(1)}px)`;
  }
  draw();
  ctx.restore();
}

/** 沿两点间连续生成多撮柔软的弧线绒毛尖，彻底消除硬直线锯齿感。 */
function appendFluffyArcs(
  ctx: CanvasRenderingContext2D,
  x0: number,
  y0: number,
  x1: number,
  y1: number,
  tufts: readonly number[],
  outwardSign: number,
) {
  const dx = x1 - x0;
  const dy = y1 - y0;
  const len = Math.max(1, Math.hypot(dx, dy));
  const nx = (-dy / len) * outwardSign;
  const ny = (dx / len) * outwardSign;
  const n = tufts.length;
  for (let i = 0; i < n; i++) {
    const t0 = i / n;
    const tMid = (i + 0.52) / n;
    const t1 = (i + 1) / n;
    const h = tufts[i];
    const tipX = x0 + dx * tMid + nx * h;
    const tipY = y0 + dy * tMid + ny * h;
    const endX = x0 + dx * t1;
    const endY = y0 + dy * t1;
    const ctrl1X = x0 + dx * (t0 + 0.22 / n) + nx * (h * 0.48);
    const ctrl1Y = y0 + dy * (t0 + 0.22 / n) + ny * (h * 0.48);
    const ctrl2X = x0 + dx * (t1 - 0.16 / n) + nx * (h * 0.36);
    const ctrl2Y = y0 + dy * (t1 - 0.16 / n) + ny * (h * 0.36);
    ctx.quadraticCurveTo(ctrl1X, ctrl1Y, tipX, tipY);
    ctx.quadraticCurveTo(ctrl2X, ctrl2Y, endX, endY);
  }
}

/** 密集毛茸茸的幽灵小猫主体轮廓：耳尖分叉毛、额头 5 撮炸毛、双颊密集绒毛、云朵卷尾摆。 */
function traceFluffyGhostBody(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  w: number,
  h: number,
  wave: number,
  tailWave: number,
) {
  const top = cy - h * 0.42;
  const bot = cy + h * 0.48;
  const sway = tailWave * h * 0.032;
  const earWiggle = wave * w * 0.018;

  const lTailX = cx - w * 0.58;
  const lTailY = cy + h * 0.1 + sway;
  const lCheekBotX = cx - w * 0.34;
  const lCheekBotY = cy - h * 0.04;
  const lEarOutX = cx - w * 0.36;
  const lEarOutY = cy - h * 0.36;
  const lEarTipX = cx - w * 0.24 + earWiggle;
  const lEarTipY = cy - h * 0.74;
  const lEarInX = cx - w * 0.11;
  const lEarInY = top + h * 0.02;

  const rEarInX = cx + w * 0.16;
  const rEarInY = top + h * 0.01;
  const rEarTipX = cx + w * 0.33 - earWiggle;
  const rEarTipY = cy - h * 0.72;
  const rEarOutX = cx + w * 0.41;
  const rEarOutY = cy - h * 0.34;
  const rCheekBotX = cx + w * 0.44;
  const rCheekBotY = cy + h * 0.05;

  ctx.beginPath();
  ctx.moveTo(cx + w * 0.06, bot);
  ctx.bezierCurveTo(cx - w * 0.24, bot, cx - w * 0.44, cy + h * 0.38, cx - w * 0.5, cy + h * 0.24 + sway * 0.6);
  appendFluffyArcs(ctx, cx - w * 0.5, cy + h * 0.24 + sway * 0.6, lTailX, lTailY - h * 0.06, [w * 0.055, w * 0.072, w * 0.05], -1);
  ctx.quadraticCurveTo(cx - w * 0.46, cy - h * 0.02 + sway * 0.4, lCheekBotX, lCheekBotY);
  appendFluffyArcs(ctx, lCheekBotX, lCheekBotY, lEarOutX, lEarOutY, [w * 0.052, w * 0.07, w * 0.058, w * 0.048], -1);
  appendFluffyArcs(ctx, lEarOutX, lEarOutY, lEarTipX, lEarTipY, [w * 0.04, w * 0.048, w * 0.044], -1);
  appendFluffyArcs(ctx, lEarTipX, lEarTipY, lEarInX, lEarInY, [w * 0.036, w * 0.028], -1);
  appendFluffyArcs(ctx, lEarInX, lEarInY, rEarInX, rEarInY, [h * 0.052, h * 0.072, h * 0.048, h * 0.068, h * 0.046], -1);
  appendFluffyArcs(ctx, rEarInX, rEarInY, rEarTipX, rEarTipY, [w * 0.03, w * 0.038], -1);
  appendFluffyArcs(ctx, rEarTipX, rEarTipY, rEarOutX, rEarOutY, [w * 0.044, w * 0.05, w * 0.04], -1);
  appendFluffyArcs(ctx, rEarOutX, rEarOutY, rCheekBotX, rCheekBotY, [w * 0.048, w * 0.066, w * 0.058, w * 0.07, w * 0.046], -1);
  ctx.bezierCurveTo(cx + w * 0.45, cy + h * 0.28, cx + w * 0.3, bot, cx + w * 0.06, bot);
  ctx.closePath();
}

/** 四周带细软小绒毛的独立浮空小尾巴尖。 */
function traceFluffyFloatingTail(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  rw: number,
  rh: number,
  tailWave: number,
) {
  const lift = tailWave * rh * 0.22;
  const xLeft = cx - rw * 0.9;
  const yLeft = cy - rh * 0.12 - lift;
  const xRight = cx + rw * 0.88;
  const yRight = cy + rh * 0.28 + lift * 0.4;
  ctx.beginPath();
  ctx.moveTo(xRight, yRight);
  appendFluffyArcs(ctx, xRight, yRight, xLeft, yLeft, [rh * 0.42, rh * 0.56, rh * 0.48], -1);
  appendFluffyArcs(ctx, xLeft, yLeft, xRight, yRight, [rh * 0.46, rh * 0.58, rh * 0.4], -1);
  ctx.closePath();
}

/** 柔焦幽紫光晕 + 通透雾紫到冰蓝白发光身体（彻底去掉死板硬边框）。 */
function paintGhostShape(
  ctx: CanvasRenderingContext2D,
  trace: () => void,
  s: number,
  cx: number,
  cy: number,
  h: number,
) {
  ctx.lineJoin = "round";
  ctx.lineCap = "round";

  // 1. 广域柔焦幽紫光晕
  withBlur(ctx, s * 0.034, () => {
    ctx.strokeStyle = "rgba(134, 126, 212, 0.46)";
    ctx.lineWidth = s * 0.042;
    trace();
    ctx.stroke();
  });

  // 2. 紧贴轮廓的极轻雾紫柔光边
  withBlur(ctx, s * 0.008, () => {
    ctx.strokeStyle = "rgba(118, 122, 178, 0.48)";
    ctx.lineWidth = Math.max(1.8, s * 0.016);
    trace();
    ctx.stroke();
  });

  // 3. 通透雾紫到冰蓝白渐变填充
  const grad = ctx.createLinearGradient(cx, cy - h * 0.72, cx, cy + h * 0.5);
  grad.addColorStop(0, "rgba(122, 122, 166, 0.91)");
  grad.addColorStop(0.5, "rgba(174, 186, 226, 0.94)");
  grad.addColorStop(1, "rgba(238, 249, 255, 0.98)");
  ctx.fillStyle = grad;
  trace();
  ctx.fill();

  // 4. 机身底部内部柔和冰白荧光
  ctx.save();
  trace();
  ctx.clip();
  const inner = ctx.createRadialGradient(cx, cy + h * 0.36, 0, cx, cy + h * 0.36, h * 0.58);
  inner.addColorStop(0, "rgba(245, 252, 255, 0.58)");
  inner.addColorStop(1, "rgba(245, 252, 255, 0)");
  ctx.fillStyle = inner;
  ctx.beginPath();
  ctx.arc(cx, cy + h * 0.36, h * 0.58, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();

  // 5. 轻盈冰白发光细边
  ctx.strokeStyle = "rgba(246, 252, 255, 0.92)";
  ctx.lineWidth = Math.max(1.5, s * 0.011);
  trace();
  ctx.stroke();
}

function drawCheekFluff(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  dir: -1 | 1,
  len: number,
  thick: number,
) {
  ctx.save();
  ctx.translate(x, y);
  ctx.fillStyle = "rgba(250, 253, 255, 0.95)";
  ctx.rotate((dir * -20 * Math.PI) / 180);
  ctx.beginPath();
  ctx.ellipse(dir * len * 0.45, -thick * 0.2, len * 0.55, thick * 0.76, 0, 0, Math.PI * 2);
  ctx.fill();
  ctx.rotate((dir * 38 * Math.PI) / 180);
  ctx.beginPath();
  ctx.ellipse(dir * len * 0.38, 0, len * 0.48, thick * 0.66, 0, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();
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

function drawGhostCatFrame(
  ctx: CanvasRenderingContext2D,
  s: number,
  clip: PetClipId,
  frame: number,
  total: number,
) {
  const phase = (frame / Math.max(1, total)) * Math.PI * 2;
  const wave = Math.sin(phase);
  const absWave = Math.abs(wave);
  const tailWave = Math.cos(phase);

  let hoverOffset = wave * s * 0.032 + s * 0.05;
  if (clip === "walk") hoverOffset = absWave * s * 0.055 + s * 0.042;
  else if (clip === "done") hoverOffset = absWave * s * 0.095 + s * 0.052;
  else if (clip === "working") hoverOffset = wave * s * 0.035 + s * 0.052;
  else if (clip === "poke") hoverOffset = frame === 1 || frame === 2 ? s * 0.015 : s * 0.052;

  let sx = 1 + wave * 0.02;
  let sy = 1 - wave * 0.02;
  if (clip === "drag") {
    sx = 0.89;
    sy = 1.12;
  } else if (clip === "poke") {
    sx = frame === 1 || frame === 2 ? 1.13 : 0.98;
    sy = frame === 1 || frame === 2 ? 0.87 : 1.02;
  } else if (clip === "walk") {
    sx = 1.03;
    sy = 1;
  }

  const cx = s * 0.54;
  const bodyW = s * 0.5 * sx;
  const bodyH = s * 0.5 * sy;
  const cy = s * 0.835 - hoverOffset - bodyH * 0.5;

  // 地面柔焦冷色阴影
  if (clip !== "drag" && clip !== "fall" && clip !== "climb" && clip !== "peek") {
    const sr = bodyW * Math.max(0.24, Math.min(0.45, 0.43 - (hoverOffset / s) * 0.65));
    withBlur(ctx, s * 0.016, () => {
      ctx.fillStyle = "rgba(86, 108, 146, 0.26)";
      ctx.beginPath();
      ctx.ellipse(cx, s * 0.89, sr, s * 0.032, 0, 0, Math.PI * 2);
      ctx.fill();
    });
  }

  ctx.save();
  if (clip === "drag") {
    ctx.translate(cx, cy - bodyH * 0.4);
    ctx.rotate((wave * 8 * Math.PI) / 180);
    ctx.translate(-cx, -(cy - bodyH * 0.4));
  } else if (clip === "climb") {
    ctx.translate(cx, cy);
    ctx.rotate((-12 * Math.PI) / 180);
    ctx.translate(-cx, -cy);
  } else if (clip === "walk") {
    ctx.translate(cx, cy);
    ctx.rotate(((5 + wave * 3) * Math.PI) / 180);
    ctx.translate(-cx, -cy);
  } else if (clip === "peek") {
    ctx.translate(s * 0.07, 0);
  } else if (clip === "error" || clip === "poke") {
    ctx.translate(wave * s * 0.014, 0);
  }

  // 毛茸茸浮空小尾巴 + 密集绒毛主体
  const tailCx = cx - bodyW * 0.72;
  const tailCy = cy + bodyH * 0.07 + tailWave * s * 0.028;
  paintGhostShape(
    ctx,
    () => traceFluffyFloatingTail(ctx, tailCx, tailCy, bodyW * 0.26, bodyH * 0.145, tailWave),
    s,
    tailCx,
    tailCy,
    bodyH * 0.42,
  );
  paintGhostShape(
    ctx,
    () => traceFluffyGhostBody(ctx, cx, cy, bodyW, bodyH, wave, tailWave),
    s,
    cx,
    cy,
    bodyH,
  );

  // 耳内 m 形小绒毛
  ctx.strokeStyle = "rgba(244, 248, 255, 0.9)";
  ctx.lineWidth = Math.max(1.6, s * 0.013);
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  const earDy = wave * bodyH * 0.01;
  for (const [ex, ey] of [
    [cx - bodyW * 0.2, cy - bodyH * 0.45 + earDy],
    [cx + bodyW * 0.27, cy - bodyH * 0.44 - earDy],
  ] as const) {
    ctx.beginPath();
    ctx.moveTo(ex - bodyW * 0.055, ey + bodyH * 0.04);
    ctx.quadraticCurveTo(ex - bodyW * 0.025, ey - bodyH * 0.06, ex, ey + bodyH * 0.01);
    ctx.quadraticCurveTo(ex + bodyW * 0.025, ey - bodyH * 0.06, ex + bodyW * 0.055, ey + bodyH * 0.04);
    ctx.stroke();
  }

  // 五官
  const faceCx = cx + bodyW * 0.05;
  const faceCy = cy - bodyH * 0.04;
  const lookX =
    clip === "walk" || clip === "working"
      ? bodyW * 0.045
      : clip === "peek"
        ? bodyW * 0.065
        : clip === "thinking"
          ? wave * bodyW * 0.03
          : 0;
  const lookY = clip === "thinking" ? -bodyH * 0.05 : 0;
  const eyeY = faceCy - bodyH * 0.06 + lookY;
  const eyeSep = bodyW * 0.168;
  const eyeRx = bodyW * 0.06;
  const eyeRy = bodyH * 0.088;

  // 柔焦晕染粉腮红
  withBlur(ctx, s * 0.013, () => {
    ctx.fillStyle = "rgba(255, 172, 196, 0.78)";
    ctx.beginPath();
    ctx.ellipse(faceCx - bodyW * 0.22, eyeY + bodyH * 0.095, bodyW * 0.08, bodyH * 0.055, 0, 0, Math.PI * 2);
    ctx.ellipse(faceCx + bodyW * 0.22, eyeY + bodyH * 0.095, bodyW * 0.08, bodyH * 0.055, 0, 0, Math.PI * 2);
    ctx.fill();
  });

  drawCheekFluff(ctx, faceCx - bodyW * 0.28, eyeY + bodyH * 0.06, -1, bodyW * 0.125, bodyH * 0.042);
  drawCheekFluff(ctx, faceCx + bodyW * 0.28, eyeY + bodyH * 0.06, 1, bodyW * 0.125, bodyH * 0.042);

  ctx.strokeStyle = "#6E74A6";
  ctx.fillStyle = "#FFFFFF";
  ctx.lineWidth = Math.max(2.0, s * 0.017);

  if (clip === "poke") {
    ctx.beginPath();
    ctx.moveTo(faceCx - eyeSep - eyeRx, eyeY - eyeRx * 0.7);
    ctx.lineTo(faceCx - eyeSep + eyeRx * 0.6, eyeY);
    ctx.lineTo(faceCx - eyeSep - eyeRx, eyeY + eyeRx * 0.7);
    ctx.moveTo(faceCx + eyeSep + eyeRx, eyeY - eyeRx * 0.7);
    ctx.lineTo(faceCx + eyeSep - eyeRx * 0.6, eyeY);
    ctx.lineTo(faceCx + eyeSep + eyeRx, eyeY + eyeRx * 0.7);
    ctx.stroke();
  } else if (clip === "done") {
    for (const ex of [faceCx - eyeSep + lookX, faceCx + eyeSep + lookX]) {
      ctx.beginPath();
      ctx.arc(ex, eyeY + eyeRx * 0.2, eyeRx, Math.PI * 1.12, Math.PI * 1.88);
      ctx.stroke();
    }
  } else if (clip === "error") {
    for (const ex of [faceCx - eyeSep, faceCx + eyeSep]) {
      ctx.beginPath();
      ctx.moveTo(ex - eyeRx * 0.75, eyeY - eyeRx * 0.75);
      ctx.lineTo(ex + eyeRx * 0.75, eyeY + eyeRx * 0.75);
      ctx.moveTo(ex + eyeRx * 0.75, eyeY - eyeRx * 0.75);
      ctx.lineTo(ex - eyeRx * 0.75, eyeY + eyeRx * 0.75);
      ctx.stroke();
    }
  } else {
    const blink = clip === "idle" && frame === 4;
    for (const ex of [faceCx - eyeSep + lookX, faceCx + eyeSep + lookX]) {
      if (blink) {
        ctx.beginPath();
        ctx.moveTo(ex - eyeRx, eyeY);
        ctx.lineTo(ex + eyeRx, eyeY);
        ctx.stroke();
      } else {
        ctx.beginPath();
        ctx.ellipse(ex, eyeY, eyeRx, eyeRy, 0, 0, Math.PI * 2);
        ctx.fill();
        ctx.stroke();
      }
    }
  }

  // 波浪小嘴
  const mouthY = eyeY + bodyH * 0.088;
  ctx.strokeStyle = "#6A709E";
  ctx.lineWidth = Math.max(1.8, s * 0.015);
  ctx.beginPath();
  if (clip === "drag" || clip === "fall") {
    ctx.arc(faceCx + lookX, mouthY + bodyH * 0.01, s * 0.018, 0, Math.PI * 2);
  } else if (clip === "done") {
    ctx.moveTo(faceCx + lookX - bodyW * 0.075, mouthY - bodyH * 0.01);
    ctx.quadraticCurveTo(faceCx + lookX - bodyW * 0.035, mouthY + bodyH * 0.055, faceCx + lookX, mouthY + bodyH * 0.01);
    ctx.quadraticCurveTo(faceCx + lookX + bodyW * 0.035, mouthY + bodyH * 0.055, faceCx + lookX + bodyW * 0.075, mouthY - bodyH * 0.01);
  } else {
    ctx.moveTo(faceCx + lookX - bodyW * 0.085, mouthY + bodyH * 0.015);
    ctx.quadraticCurveTo(faceCx + lookX - bodyW * 0.042, mouthY - bodyH * 0.04, faceCx + lookX, mouthY + bodyH * 0.015);
    ctx.quadraticCurveTo(faceCx + lookX + bodyW * 0.042, mouthY + bodyH * 0.055, faceCx + lookX + bodyW * 0.085, mouthY + bodyH * 0.005);
  }
  ctx.stroke();

  // 抖动小折线
  const showAlways =
    clip === "poke" || clip === "drag" || clip === "fall" || clip === "error" || clip === "waiting";
  if (showAlways || frame % 2 === 0) {
    ctx.strokeStyle = showAlways ? "rgba(146, 156, 212, 0.8)" : "rgba(146, 156, 212, 0.52)";
    ctx.lineWidth = Math.max(1.3, s * 0.0095);
    const jitter = wave * s * 0.009;
    const rx = cx + bodyW * 0.59 + jitter;
    ctx.beginPath();
    ctx.moveTo(rx, cy - bodyH * 0.28);
    ctx.lineTo(rx + s * 0.014, cy - bodyH * 0.16);
    ctx.lineTo(rx - s * 0.008, cy - bodyH * 0.05);
    ctx.lineTo(rx + s * 0.012, cy + bodyH * 0.05);
    ctx.stroke();

    const ty = cy - bodyH * 0.59 + jitter;
    ctx.beginPath();
    ctx.moveTo(cx - bodyW * 0.04, ty);
    ctx.lineTo(cx + bodyW * 0.02, ty - s * 0.014);
    ctx.lineTo(cx + bodyW * 0.08, ty + s * 0.006);
    ctx.stroke();
  }

  // 状态道具
  const topY = cy - bodyH * 0.64;
  if (clip === "thinking") {
    const activeDot = frame % 3;
    ctx.fillStyle = "#9C8CFF";
    for (let i = 0; i < 3; i++) {
      ctx.beginPath();
      ctx.arc(cx + s * (0.14 + i * 0.052), topY - s * (0.04 + i * 0.026), s * (i === activeDot ? 0.025 : 0.016), 0, Math.PI * 2);
      ctx.fill();
    }
  } else if (clip === "working" || clip === "done") {
    const dy = wave * s * 0.022;
    drawStar(ctx, cx + s * 0.25, topY + s * 0.01 + dy, s * 0.04, "#8CE4FF");
    drawStar(ctx, cx - s * 0.25, topY + s * 0.05 - dy, s * 0.032, "#9C8CFF");
  } else if (clip === "waiting") {
    const badgeY = topY - s * 0.05 + wave * s * 0.018;
    ctx.fillStyle = "#FFD266";
    ctx.beginPath();
    ctx.arc(cx + s * 0.22, badgeY, s * 0.048, 0, Math.PI * 2);
    ctx.fill();
    ctx.fillStyle = "#FFFFFF";
    ctx.fillRect(cx + s * 0.209, badgeY - s * 0.027, s * 0.022, s * 0.034);
    ctx.beginPath();
    ctx.arc(cx + s * 0.22, badgeY + s * 0.022, s * 0.011, 0, Math.PI * 2);
    ctx.fill();
  } else if (clip === "error") {
    ctx.fillStyle = "#FF7A90";
    ctx.beginPath();
    ctx.arc(cx + s * 0.22, topY - s * 0.02 + wave * s * 0.02, s * 0.036, 0, Math.PI * 2);
    ctx.fill();
  }

  ctx.restore();
}

export function buildBuiltInGhostCatPack(edgePx = 224): LoadedPetPack {
  return createProgressiveBuiltInPack(
    {
      id: BUILTIN_GHOST_CAT_ID,
      name: BUILTIN_GHOST_CAT_NAME,
      builtIn: true,
      clipCount: 12,
      format: "builtin",
    },
    GHOST_CAT_LINES,
    drawGhostCatFrame,
    0.9,
    edgePx,
  );
}
