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

/** 严格左右镜像对称的圆滚滚猫团子轮廓（胖团子本体 + 平滑过渡软圆角猫耳）。 */
function traceSymmetricDangoCat(
  ctx: CanvasRenderingContext2D,
  cx: number,
  cy: number,
  w: number,
  h: number,
  earSpread: number,
) {
  const rx = w * 0.5;
  const topY = cy - h * 0.48;
  const botY = cy + h * 0.5;
  const earBaseOuterX = rx * 0.84;
  const earBaseOuterY = cy - h * 0.25;
  const earTipX = rx * (0.74 + earSpread);
  const earTipY = cy - h * 0.78;
  const earBaseInnerX = rx * 0.28;
  const earBaseInnerY = topY + h * 0.02;

  ctx.beginPath();
  ctx.moveTo(cx, botY);
  // 左下圆润团子腮帮与侧腰
  ctx.bezierCurveTo(cx - rx * 0.64, botY, cx - rx * 1.04, botY - h * 0.16, cx - rx, cy + h * 0.08);
  ctx.bezierCurveTo(cx - rx * 0.99, cy - h * 0.08, cx - earBaseOuterX - rx * 0.08, cy - h * 0.18, cx - earBaseOuterX, earBaseOuterY);
  // 左耳外缘 → 软圆角耳尖 → 左耳内缘
  ctx.bezierCurveTo(cx - rx * (0.86 + earSpread * 0.4), cy - h * 0.52, cx - earTipX - rx * 0.08, earTipY + h * 0.02, cx - earTipX, earTipY);
  ctx.bezierCurveTo(cx - earTipX + rx * 0.1, earTipY - h * 0.02, cx - rx * 0.46, cy - h * 0.62, cx - earBaseInnerX, earBaseInnerY);
  // 圆润对称头顶
  ctx.bezierCurveTo(cx - rx * 0.1, topY - h * 0.035, cx + rx * 0.1, topY - h * 0.035, cx + earBaseInnerX, earBaseInnerY);
  // 右耳内缘 → 软圆角耳尖 → 右耳外缘（与左耳严格对称）
  ctx.bezierCurveTo(cx + rx * 0.46, cy - h * 0.62, cx + earTipX - rx * 0.1, earTipY - h * 0.02, cx + earTipX, earTipY);
  ctx.bezierCurveTo(cx + earTipX + rx * 0.08, earTipY + h * 0.02, cx + rx * (0.86 + earSpread * 0.4), cy - h * 0.52, cx + earBaseOuterX, earBaseOuterY);
  // 右侧圆润侧腰与团子腮帮
  ctx.bezierCurveTo(cx + earBaseOuterX + rx * 0.08, cy - h * 0.18, cx + rx * 0.99, cy - h * 0.08, cx + rx, cy + h * 0.08);
  ctx.bezierCurveTo(cx + rx * 1.04, botY - h * 0.16, cx + rx * 0.64, botY, cx, botY);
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
    ? ["#FF5C7C", "#FF9966", "#FF477E", "#C77DFF", "#FF5C7C"]
    : ["#FFE48F", "#FFA6DF", "#6CF2FF", "#8A7CFF", "#FF9BE8", "#FFF0B8", "#FFD275", "#FFE48F"];

  if (typeof ctx.createConicGradient === "function") {
    const grad = ctx.createConicGradient(angleRad, cx, cy);
    stops.forEach((color, idx) => grad.addColorStop(idx / (stops.length - 1), color));
    return grad;
  }
  const fallback = ctx.createLinearGradient(cx - w * 0.6, cy, cx + w * 0.6, cy);
  stops.forEach((color, idx) => fallback.addColorStop(idx / (stops.length - 1), color));
  return fallback;
}

function withBlur(ctx: CanvasRenderingContext2D, blurPx: number, draw: () => void) {
  ctx.save();
  if ("filter" in ctx) {
    ctx.filter = `blur(${Math.max(0.5, blurPx).toFixed(1)}px)`;
  }
  draw();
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
  else if (clip === "poke") bounce = frame === 1 || frame === 2 ? -s * 0.032 : s * 0.015;

  let sx = 1;
  let sy = 1;
  if (clip === "drag") {
    sx = 0.89;
    sy = 1.12;
  } else if (clip === "poke") {
    sx = frame === 1 || frame === 2 ? 1.13 : 0.98;
    sy = frame === 1 || frame === 2 ? 0.87 : 1.02;
  } else if (clip === "idle") {
    sx = 1 + wave * 0.022;
    sy = 1 - wave * 0.022;
  } else if (clip === "walk") {
    sx = 1 - absWave * 0.04;
    sy = 1 + absWave * 0.04;
  }

  const cx = s * 0.5;
  const baseBottom = s * 0.855 - bounce;
  const bodyW = s * 0.55 * sx;
  const bodyH = s * 0.49 * sy;
  const cy = baseBottom - bodyH * 0.5;

  // 底部柔焦彩虹漫反射光晕
  if (clip !== "drag" && clip !== "fall" && clip !== "climb" && clip !== "peek") {
    const factor = Math.max(0.45, Math.min(1, 1 - bounce / (s * 0.2)));
    const halfW = bodyW * 0.66 * factor;
    const groundY = s * 0.865;
    const g = ctx.createLinearGradient(cx - halfW, groundY, cx + halfW, groundY);
    g.addColorStop(0, "rgba(88, 234, 255, 0)");
    g.addColorStop(0.24, "rgba(96, 236, 255, 0.55)");
    g.addColorStop(0.5, "rgba(255, 224, 178, 0.65)");
    g.addColorStop(0.76, "rgba(255, 168, 224, 0.55)");
    g.addColorStop(1, "rgba(255, 168, 224, 0)");
    withBlur(ctx, s * 0.02, () => {
      ctx.globalAlpha = 0.65 * factor;
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.ellipse(cx, groundY, halfW, s * 0.023, 0, 0, Math.PI * 2);
      ctx.fill();
    });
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
    ctx.translate(s * 0.07, 0);
  }

  const earSpread = clip === "fall" || clip === "error" ? 0.055 : wave * 0.014;
  const glowAngle = clip === "working" || clip === "done" ? phase : (wave * 20 * Math.PI) / 180;
  const neonGrad = createNeonStrokeStyle(ctx, cx, cy, bodyW, glowAngle, clip === "error");

  ctx.lineCap = "round";
  ctx.lineJoin = "round";

  // 1. 多层真正柔焦外发光光晕（广域柔雾 → 中层光晕 → 近身彩虹带）
  for (const [width, blurPx, alpha] of [
    [s * 0.054, s * 0.052, 0.38],
    [s * 0.034, s * 0.028, 0.62],
    [s * 0.02, s * 0.012, 0.88],
  ] as const) {
    withBlur(ctx, blurPx, () => {
      ctx.globalAlpha = alpha;
      ctx.strokeStyle = neonGrad;
      ctx.lineWidth = width;
      traceSymmetricDangoCat(ctx, cx, cy, bodyW, bodyH, earSpread);
      ctx.stroke();
    });
  }

  // 2. 墨黑丝绒机身 + 内部柔和彩虹反光
  const bodyGrad = ctx.createRadialGradient(cx, cy - bodyH * 0.14, 0, cx, cy - bodyH * 0.14, bodyW * 0.72);
  bodyGrad.addColorStop(0, "#181326");
  bodyGrad.addColorStop(0.68, "#0B0914");
  bodyGrad.addColorStop(1, "#06050B");
  ctx.fillStyle = bodyGrad;
  traceSymmetricDangoCat(ctx, cx, cy, bodyW, bodyH, earSpread);
  ctx.fill();

  ctx.save();
  traceSymmetricDangoCat(ctx, cx, cy, bodyW, bodyH, earSpread);
  ctx.clip();
  withBlur(ctx, s * 0.032, () => {
    ctx.globalAlpha = 0.45;
    ctx.strokeStyle = neonGrad;
    ctx.lineWidth = s * 0.036;
    traceSymmetricDangoCat(ctx, cx, cy, bodyW, bodyH, earSpread);
    ctx.stroke();
  });
  const bottomY = cy + bodyH * 0.5;
  for (const [sxPos, rad, rgba] of [
    [cx - bodyW * 0.28, bodyW * 0.42, "rgba(96, 236, 255, 0.58)"],
    [cx, bodyW * 0.44, "rgba(255, 224, 172, 0.46)"],
    [cx + bodyW * 0.28, bodyW * 0.42, "rgba(255, 168, 224, 0.56)"],
  ] as const) {
    const g = ctx.createRadialGradient(sxPos, bottomY, 0, sxPos, bottomY, rad);
    g.addColorStop(0, rgba);
    g.addColorStop(1, "rgba(0, 0, 0, 0)");
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(sxPos, bottomY, rad, 0, Math.PI * 2);
    ctx.fill();
  }
  ctx.restore();

  // 3. 锐利霓虹主灯带 + 亮白灯芯
  ctx.strokeStyle = neonGrad;
  ctx.lineWidth = Math.max(2.3, s * 0.017);
  traceSymmetricDangoCat(ctx, cx, cy, bodyW, bodyH, earSpread);
  ctx.stroke();

  ctx.strokeStyle = "rgba(255, 252, 255, 0.92)";
  ctx.lineWidth = Math.max(1.2, s * 0.008);
  traceSymmetricDangoCat(ctx, cx, cy, bodyW, bodyH, earSpread);
  ctx.stroke();

  // 4. 严格左右对称内耳
  const rx = bodyW * 0.5;
  const earGrad = ctx.createLinearGradient(cx, cy - bodyH * 0.72, cx, cy - bodyH * 0.34);
  earGrad.addColorStop(0, "#F8CEE3");
  earGrad.addColorStop(1, "#5A4266");
  ctx.fillStyle = earGrad;
  for (const dir of [-1, 1] as const) {
    ctx.beginPath();
    ctx.moveTo(cx + dir * rx * 0.72, cy - bodyH * 0.36);
    ctx.quadraticCurveTo(
      cx + dir * rx * (0.72 + earSpread * 0.6),
      cy - bodyH * 0.56,
      cx + dir * rx * (0.66 + earSpread * 0.7),
      cy - bodyH * 0.66,
    );
    ctx.quadraticCurveTo(cx + dir * rx * 0.48, cy - bodyH * 0.56, cx + dir * rx * 0.38, cy - bodyH * 0.42);
    ctx.closePath();
    ctx.fill();
  }

  // 5. 严格左右对称细白胡须
  const twitch = clip === "poke" || clip === "error" ? wave * bodyH * 0.045 : wave * bodyH * 0.012;
  ctx.strokeStyle = "rgba(246, 242, 255, 0.85)";
  ctx.lineWidth = Math.max(1.2, s * 0.0085);
  for (const dir of [-1, 1] as const) {
    for (const [dyStart, dyEnd] of [
      [-0.07, -0.1],
      [0.0, 0.01],
      [0.07, 0.12],
    ] as const) {
      ctx.beginPath();
      ctx.moveTo(cx + dir * bodyW * 0.43, cy - bodyH * 0.02 + bodyH * dyStart);
      ctx.quadraticCurveTo(
        cx + dir * bodyW * 0.56,
        cy - bodyH * 0.03 + bodyH * dyStart + twitch * dir,
        cx + dir * bodyW * 0.65,
        cy - bodyH * 0.01 + bodyH * dyEnd + twitch * dir,
      );
      ctx.stroke();
    }
  }

  // 6. 五官
  const lookX =
    clip === "walk" || clip === "working"
      ? bodyW * 0.048
      : clip === "peek"
        ? bodyW * 0.07
        : clip === "thinking"
          ? wave * bodyW * 0.035
          : 0;
  const lookY = clip === "thinking" ? -bodyH * 0.05 : 0;
  const eyeY = cy - bodyH * 0.08 + lookY;
  const eyeSep = bodyW * 0.175;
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
        withBlur(ctx, s * 0.014, () => {
          ctx.fillStyle = "rgba(215, 242, 255, 0.48)";
          ctx.beginPath();
          ctx.arc(ex, eyeY, eyeR * 1.28, 0, Math.PI * 2);
          ctx.fill();
        });
        ctx.fillStyle = "#FFFFFF";
        ctx.beginPath();
        ctx.arc(ex, eyeY, eyeR, 0, Math.PI * 2);
        ctx.fill();
      }
    }
  }

  const mouthY = eyeY + bodyH * 0.055;
  ctx.lineWidth = Math.max(1.9, s * 0.015);
  ctx.beginPath();
  if (clip === "drag" || clip === "fall") {
    ctx.arc(cx + lookX, mouthY + bodyH * 0.02, s * 0.018, 0, Math.PI * 2);
  } else if (clip === "error") {
    ctx.moveTo(cx - bodyW * 0.07, mouthY + bodyH * 0.03);
    ctx.quadraticCurveTo(cx, mouthY - bodyH * 0.04, cx + bodyW * 0.07, mouthY + bodyH * 0.03);
  } else {
    ctx.moveTo(cx + lookX - bodyW * 0.068, mouthY);
    ctx.quadraticCurveTo(cx + lookX - bodyW * 0.034, mouthY + bodyH * 0.058, cx + lookX, mouthY + bodyH * 0.01);
    ctx.quadraticCurveTo(cx + lookX + bodyW * 0.034, mouthY + bodyH * 0.058, cx + lookX + bodyW * 0.068, mouthY);
  }
  ctx.stroke();

  // 7. 状态道具
  const topY = cy - bodyH * 0.62;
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
