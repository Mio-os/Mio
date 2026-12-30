import {
  buildSlotGrainImage,
  buildUserBubbleHighlightCssVars,
} from "./surfaceLighting";

export { buildSlotGrainImage };

/**
 * 桌面端 9 槽表面变量编译器（由各 StylePack 的 `compileSurfaces` 提供单槽说明书，本模块仅负责通用 CSS 变量生成）。
 */
export const SURFACE_SLOTS = [
  "panel",
  "card",
  "float",
  "inset",
  "assistantBubble",
  "userBubble",
  "pill",
  "thinking",
  "codeBlock",
] as const;

export type SurfaceSlot = (typeof SURFACE_SLOTS)[number];
export type SurfaceCanvasMode = "ambient" | "grain" | "solid" | "monolith";

/** 单槽渲染说明书（由 StylePack 编译器输出）。 */
export interface SurfaceSlotSpec {
  bg: string;
  opaqueBg: string;
  blurPx: number;
  saturatePct?: number;
  border: string;
  shadow: string;
  grainOpacity: number;
  bgImage?: string;
}

const CSS_SLOT_KEYS: Record<SurfaceSlot, string> = {
  panel: "panel",
  card: "card",
  float: "float",
  inset: "inset",
  assistantBubble: "assistant-bubble",
  userBubble: "user-bubble",
  pill: "pill",
  thinking: "thinking",
  codeBlock: "code-block",
};

const OPAQUE_BG_SLOTS: ReadonlySet<SurfaceSlot> = new Set([
  "panel",
  "card",
  "float",
  "assistantBubble",
  "userBubble",
  "pill",
]);

/**
 * 将 `CompiledPackSurface` 的 9 槽说明书转为 CSS 变量：
 * 按槽独立计算背景层叠，保证纸纹平铺与 135° 斜面微边正交共存（零 Write-Only 死变量）。
 */
export function buildCompiledPackSlotCssVars(compiled: {
  frameBorder: string;
  fallbackGrainOpacity?: number;
  userBubbleUsesAccentFill: boolean;
  slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}): Record<string, string> {
  const vars: Record<string, string> = {
    "--mio-frame-border": compiled.frameBorder,
    "--mio-fallback-grain-img":
      compiled.fallbackGrainOpacity && compiled.fallbackGrainOpacity > 0
        ? buildSlotGrainImage(compiled.fallbackGrainOpacity)
        : "none",
    ...buildUserBubbleHighlightCssVars(compiled.userBubbleUsesAccentFill),
  };
  for (const slot of SURFACE_SLOTS) {
    const spec = compiled.slots[slot];
    const key = CSS_SLOT_KEYS[slot];
    const backdrop =
      spec.blurPx > 0
        ? `blur(${spec.blurPx}px) saturate(${spec.saturatePct ?? 150}%)`
        : "none";
    const grainImg = buildSlotGrainImage(spec.grainOpacity);
    const hasGrain = grainImg !== "none";
    const hasBevel = Boolean(spec.bgImage && spec.bgImage !== "none");

    let bgImage = grainImg;
    let bgRepeat = "repeat";
    let bgSize = "140px 140px";
    let bgOrigin = "padding-box";
    let bgClip = "border-box";

    if (hasBevel && hasGrain) {
      bgImage = `${grainImg}, ${spec.bgImage!}`;
      bgRepeat = "repeat, no-repeat, no-repeat";
      bgSize = "140px 140px, 100% 100%, 100% 100%";
      bgOrigin = "padding-box, padding-box, border-box";
      bgClip = "padding-box, padding-box, border-box";
    } else if (hasBevel) {
      bgImage = spec.bgImage!;
      bgRepeat = "no-repeat";
      bgSize = "100% 100%";
      bgOrigin = "border-box";
      bgClip = "padding-box, border-box";
    }

    vars[`--mio-slot-${key}-bg`] = spec.bg;
    if (OPAQUE_BG_SLOTS.has(slot)) {
      vars[`--mio-slot-${key}-opaque-bg`] = spec.opaqueBg;
    }
    vars[`--mio-slot-${key}-backdrop`] = backdrop;
    vars[`--mio-slot-${key}-border`] = spec.border;
    vars[`--mio-slot-${key}-shadow`] = spec.shadow;
    vars[`--mio-slot-${key}-bg-image`] = bgImage;
    vars[`--mio-slot-${key}-bg-repeat`] = bgRepeat;
    vars[`--mio-slot-${key}-bg-size`] = bgSize;
    vars[`--mio-slot-${key}-bg-origin`] = bgOrigin;
    vars[`--mio-slot-${key}-bg-clip`] = bgClip;
  }
  return vars;
}
