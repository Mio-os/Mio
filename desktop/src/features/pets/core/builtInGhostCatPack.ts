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

function traceGhostSilhouette(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  w: number,
  h: number,
  wave: number,
) {
  const top = cy - h * 0.42;
  const bottom = cy + h * 0.48;
  const tailBumpX = cx - w * 0.56;
  const tailBumpY = cy + h * 0.14 + wave * h * 0.03;

  ctx.beginPath();
  ctx.moveTo(cx + w * 0.06, bottom);
  ctx.bezierCurveTo(cx - w * 0.28, bottom, cx - w * 0.46, cy + h * 0.36, tailBumpX + w * 0.08, cy + h * 0.24);
  ctx.quadraticCurveTo(tailBumpX - w * 0.08, tailBumpY + h * 0.06, tailBumpX, tailBumpY - h * 0.04);
  ctx.quadraticCurveTo(cx - w * 0.44, cy - h * 0.02, cx - w * 0.34, cy - h * 0.08);
  ctx.lineTo(cx - w * 0.41, cy - h * 0.18);
  ctx.lineTo(cx - w * 0.34, cy - h * 0.24);
  ctx.lineTo(cx - w * 0.39, cy - h * 0.33);
  ctx.quadraticCurveTo(cx - w * 0.34, cy - h * 0.56, cx - w * 0.26, cy - h * 0.72);
  ctx.quadraticCurveTo(cx - w * 0.16, cy - h * 0.62, cx - w * 0.1, top + h * 0.02);
  ctx.lineTo(cx - w * 0.03, top - h * 0.04);
  ctx.lineTo(cx + w * 0.03, top + h * 0.02);
  ctx.lineTo(cx + w * 0.1, top - h * 0.03);
  ctx.lineTo(cx + w * 0.15, top + h * 0.02);
  ctx.quadraticCurveTo(cx + w * 0.24, cy - h * 0.62, cx + w * 0.34, cy - h * 0.7);
  ctx.quadraticCurveTo(cx + w * 0.42, cy - h * 0.52, cx + w * 0.41, cy - h * 0.32);
  ctx.lineTo(cx + w * 0.47, cy - h * 0.24);
  ctx.lineTo(cx + w * 0.42, cy - h * 0.14);
  ctx.lineTo(cx + w * 0.48, cy - h * 0.04);
  ctx.bezierCurveTo(cx + w * 0.46, cy + h * 0.24, cx + w * 0.32, bottom, cx + w * 0.06, bottom);
  ctx.closePath();
}

function traceFloatingTail(ctx: CanvasRenderingContext2D, cx: number, cy: number, rw: number, rh: number) {
  ctx.beginPath();
  ctx.moveTo(cx + rw * 0.9, cy + rh * 0.4);
  ctx.quadraticCurveTo(cx + rw * 0.1, cy + rh * 0.9, cx - rw * 0.85, cy - rh * 0.1);
  ctx.quadraticCurveTo(cx - rw * 0.95, cy - rh * 0.75, cx - rw * 0.2, cy - rh * 0.65);
  ctx.quadraticCurveTo(cx + rw * 0.5, cy - rh * 0.45, cx + rw * 0.95, cy + rh * 0.05);
  ctx.closePath();
}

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

  // 外层柔紫幽光
  ctx.strokeStyle = "rgba(152, 138, 232, 0.2)";
  ctx.lineWidth = s * 0.052;
  trace();
  ctx.stroke();

  // 浅色背景保护柔边
  ctx.strokeStyle = "rgba(114, 118, 166, 0.54)";
  ctx.lineWidth = Math.max(2.5, s * 0.024);
  trace();
  ctx.stroke();

  // 通透雾紫到冰蓝白渐变填充
  const grad = ctx.createLinearGradient(cx, cy - h * 0.72, cx, cy + h * 0.5);
  grad.addColorStop(0, "rgba(126, 126, 164, 0.91)");
  grad.addColorStop(0.52, "rgba(178, 188, 224, 0.94)");
  grad.addColorStop(1, "rgba(236, 248, 255, 0.97)");
  ctx.fillStyle = grad;
  trace();
  ctx.fill();

  // 冰白亮边
  ctx.strokeStyle = "rgba(246, 252, 255, 0.95)";
  ctx.lineWidth = Math.max(1.9, s * 0.014);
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
  ctx.fillStyle = "rgba(250, 253, 255, 0.94)";
  ctx.rotate((dir * -20 * Math.PI) / 180);
  ctx.beginPath();
  ctx.ellipse(dir * len * 0.45, -thick * 0.2, len * 0.55, thick * 0.78, 0, 0, Math.PI * 2);
  ctx.fill();
  ctx.rotate((dir * 38 * Math.PI) / 180);
  ctx.beginPath();
  ctx.ellipse(dir * len * 0.38, 0, len * 0.48, thick * 0.68, 0, 0, Math.PI * 2);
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

  let hoverOffset = wave * s * 0.028 + s * 0.048;
  if (clip === "walk") hoverOffset = absWave * s * 0.055 + s * 0.04;
  else if (clip === "done") hoverOffset = absWave * s * 0.095 + s * 0.05;
  else if (clip === "working") hoverOffset = wave * s * 0.035 + s * 0.05;
  else if (clip === "poke") hoverOffset = frame === 1 || frame === 2 ? s * 0.015 : s * 0.05;

  let sx = 1 + wave * 0.018;
  let sy = 1 - wave * 0.018;
  if (clip === "drag") {
    sx = 0.89;
    sy = 1.12;
  } else if (clip === "poke") {
    sx = frame === 1 || frame === 2 ? 1.12 : 0.98;
    sy = frame === 1 || frame === 2 ? 0.88 : 1.02;
  } else if (clip === "walk") {
    sx = 1.03;
    sy = 1;
  }

  const cx = s * 0.53;
  const bodyW = s * 0.5 * sx;
  const bodyH = s * 0.5 * sy;
  const cy = s * 0.84 - hoverOffset - bodyH * 0.5;

  // 地面冷色柔影
  if (clip !== "drag" && clip !== "fall" && clip !== "climb" && clip !== "peek") {
    const sr = bodyW * Math.max(0.24, Math.min(0.44, 0.42 - (hoverOffset / s) * 0.65));
    ctx.fillStyle = "rgba(86, 108, 146, 0.24)";
    ctx.beginPath();
    ctx.ellipse(cx, s * 0.89, sr, s * 0.035, 0, 0, Math.PI * 2);
    ctx.fill();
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

  // 独立浮空小尾巴 + 主体
  const tailCx = cx - bodyW * 0.72;
  const tailCy = cy + bodyH * 0.06 + tailWave * s * 0.025;
  paintGhostShape(
    ctx,
    () => traceFloatingTail(ctx, tailCx, tailCy, bodyW * 0.25, bodyH * 0.14),
    s,
    tailCx,
    cy,
    bodyH * 0.35,
  );
  paintGhostShape(ctx, () => traceGhostSilhouette(ctx, cx, cy, bodyW, bodyH, wave), s, cx, cy, bodyH);

  // 耳内 m 形小绒毛
  ctx.strokeStyle = "rgba(244, 248, 255, 0.88)";
  ctx.lineWidth = Math.max(1.7, s * 0.013);
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  for (const [ex, ey] of [
    [cx - bodyW * 0.21, cy - bodyH * 0.44],
    [cx + bodyW * 0.26, cy - bodyH * 0.43],
  ] as const) {
    ctx.beginPath();
    ctx.moveTo(ex - bodyW * 0.055, ey + bodyH * 0.04);
    ctx.quadraticCurveTo(ex - bodyW * 0.025, ey - bodyH * 0.06, ex, ey + bodyH * 0.01);
    ctx.quadraticCurveTo(ex + bodyW * 0.025, ey - bodyH * 0.06, ex + bodyW * 0.055, ey + bodyH * 0.04);
    ctx.stroke();
  }

  // 五官
  const faceCx = cx + bodyW * 0.04;
  const faceCy = cy - bodyH * 0.03;
  const lookX =
    clip === "walk" || clip === "working"
      ? bodyW * 0.05
      : clip === "peek"
        ? bodyW * 0.07
        : clip === "thinking"
          ? wave * bodyW * 0.03
          : 0;
  const lookY = clip === "thinking" ? -bodyH * 0.05 : 0;
  const eyeY = faceCy - bodyH * 0.06 + lookY;
  const eyeSep = bodyW * 0.17;
  const eyeRx = bodyW * 0.062;
  const eyeRy = bodyH * 0.088;

  // 粉嫩腮红 + 白色毛须
  ctx.fillStyle = "rgba(255, 178, 198, 0.78)";
  ctx.beginPath();
  ctx.ellipse(faceCx - bodyW * 0.225, eyeY + bodyH * 0.095, bodyW * 0.075, bodyH * 0.055, 0, 0, Math.PI * 2);
  ctx.ellipse(faceCx + bodyW * 0.225, eyeY + bodyH * 0.095, bodyW * 0.075, bodyH * 0.055, 0, 0, Math.PI * 2);
  ctx.fill();

  drawCheekFluff(ctx, faceCx - bodyW * 0.29, eyeY + bodyH * 0.06, -1, bodyW * 0.12, bodyH * 0.045);
  drawCheekFluff(ctx, faceCx + bodyW * 0.29, eyeY + bodyH * 0.06, 1, bodyW * 0.12, bodyH * 0.045);

  ctx.strokeStyle = "#6E74A6";
  ctx.fillStyle = "#FFFFFF";
  ctx.lineWidth = Math.max(2.1, s * 0.018);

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
  const mouthY = eyeY + bodyH * 0.085;
  ctx.strokeStyle = "#6A709E";
  ctx.lineWidth = Math.max(1.9, s * 0.016);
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
    ctx.strokeStyle = showAlways ? "rgba(142, 152, 204, 0.82)" : "rgba(142, 152, 204, 0.54)";
    ctx.lineWidth = Math.max(1.4, s * 0.01);
    const jitter = wave * s * 0.008;
    const rx = cx + bodyW * 0.56 + jitter;
    ctx.beginPath();
    ctx.moveTo(rx, cy - bodyH * 0.28);
    ctx.lineTo(rx + s * 0.014, cy - bodyH * 0.16);
    ctx.lineTo(rx - s * 0.008, cy - bodyH * 0.05);
    ctx.lineTo(rx + s * 0.012, cy + bodyH * 0.05);
    ctx.stroke();

    const ty = cy - bodyH * 0.56 + jitter;
    ctx.beginPath();
    ctx.moveTo(cx - bodyW * 0.04, ty);
    ctx.lineTo(cx + bodyW * 0.02, ty - s * 0.014);
    ctx.lineTo(cx + bodyW * 0.08, ty + s * 0.006);
    ctx.stroke();
  }

  // 状态道具
  const topY = cy - bodyH * 0.6;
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
