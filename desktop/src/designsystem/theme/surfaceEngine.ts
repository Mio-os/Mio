import type { SlotElevation, StyleKitDefinition } from "./styleKits";

/**
 * 桌面端全局表面材质引擎（三层正交架构第 2 层：面料 + 纯函数合成器）：
 * - 面料（SurfaceMaterialPack）只声明光学属性（填充色配方、模糊半径、饱和度、发丝描边、纸纹颗粒与画布模式），
 *   绝不私写空间投影或插手布局间距；
 * - 合成器（composeSurfacePack）纯函数合并「面料光学属性 × 骨相空间拓扑（elevation + translucency）」，
 *   零 `if (kit && pack)` 特判，并在 `translucency === "opaque"` 槽位强制零模糊。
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

export const BUILTIN_SURFACE_PACK_IDS = ["glass", "grain", "clean"] as const;
export type SurfacePackId = (typeof BUILTIN_SURFACE_PACK_IDS)[number];
export const DEFAULT_SURFACE_PACK_ID: SurfacePackId = "glass";

export type SurfaceCanvasMode = "ambient" | "grain" | "solid";

export interface SurfacePackMeta {
  id: SurfacePackId;
  label: string;
  description: string;
}

export const BUILTIN_SURFACE_PACK_LIST: readonly SurfacePackMeta[] = [
  { id: "glass", label: "毛玻璃", description: "分层高斯模糊与通透琉璃质感" },
  { id: "grain", label: "细颗粒", description: "温润纸纹噪点与柔和描边" },
  { id: "clean", label: "纯色", description: "利落无噪点实底表面" },
];

/** 纯光学单槽面料配方（零空间投影字段，投影完全归骨相拓扑决定）。 */
export interface SurfaceMaterialSlotSpec {
  /** 允许透光时的填充色配方（translucency === "full"） */
  bg: string;
  /** 实底/内嵌槽填充色配方（translucency === "opaque"，强制零模糊） */
  opaqueBg: string;
  /** 高斯模糊半径（px；opaque 槽由合成器强制归零） */
  blurPx: number;
  /** 饱和度增强百分比（仅 blurPx > 0 时生效） */
  saturatePct?: number;
  /** 1px 发丝描边色 */
  border: string;
  /** 纸纹细颗粒叠层透明度（0 表示不启用） */
  grainOpacity: number;
}

export interface SurfaceMaterialPack {
  id: SurfacePackId;
  label: string;
  canvasMode: SurfaceCanvasMode;
  frameBorder: string;
  slots: Record<SurfaceSlot, SurfaceMaterialSlotSpec>;
}

/** 合成后的最终渲染单槽说明书（面料 × 骨相拓扑）。 */
export interface SurfaceSlotSpec {
  bg: string;
  blurPx: number;
  saturatePct?: number;
  border: string;
  shadow: string;
  grainOpacity: number;
}

export interface ComposedSurfacePack {
  packId: SurfacePackId;
  styleKitId: StyleKitDefinition["id"];
  label: string;
  canvasMode: SurfaceCanvasMode;
  frameBorder: string;
  slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}

const ELEVATION_SHADOW_MAP: Record<SlotElevation, string> = {
  none: "none",
  subtle: "var(--mio-highlight-top)",
  card: "var(--mio-highlight-top), var(--mio-shadow-card)",
  float: "var(--mio-highlight-top), var(--mio-shadow-float)",
  pill: "var(--mio-highlight-top), var(--mio-shadow-pill)",
};

export function isSurfacePackId(value: string | null | undefined): value is SurfacePackId {
  return value === "glass" || value === "grain" || value === "clean";
}

/** 构建三套内置纯光学面料包（毛玻璃 glass / 细颗粒 grain / 极简纯色 clean）。 */
export function resolveSurfaceMaterialPack(
  packId: SurfacePackId,
  isDark: boolean,
): SurfaceMaterialPack {
  const glassStroke = isDark
    ? "rgba(255, 255, 255, 0.085)"
    : "color-mix(in srgb, var(--mio-border) 78%, transparent)";
  const softStroke = isDark
    ? "rgba(255, 255, 255, 0.055)"
    : "color-mix(in srgb, var(--mio-border) 72%, transparent)";
  const solidStroke = isDark
    ? "rgba(255, 255, 255, 0.075)"
    : "color-mix(in srgb, var(--mio-border) 86%, transparent)";

  if (packId === "clean") {
    const cardBg = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
    return {
      id: "clean",
      label: "纯色",
      canvasMode: "solid",
      frameBorder: solidStroke,
      slots: {
        panel: { bg: "var(--mio-surface-low)", opaqueBg: "var(--mio-surface-low)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
        card: { bg: cardBg, opaqueBg: cardBg, blurPx: 0, border: solidStroke, grainOpacity: 0 },
        float: { bg: "var(--mio-surface)", opaqueBg: "var(--mio-surface)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
        inset: { bg: "var(--mio-surface-container)", opaqueBg: "var(--mio-surface-container)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
        assistantBubble: { bg: "var(--mio-assistant-bubble)", opaqueBg: "var(--mio-assistant-bubble)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
        userBubble: { bg: "var(--mio-user-bubble)", opaqueBg: "var(--mio-user-bubble)", blurPx: 0, border: "color-mix(in srgb, var(--mio-accent) 18%, transparent)", grainOpacity: 0 },
        pill: { bg: "var(--mio-surface-elevated)", opaqueBg: "var(--mio-surface-elevated)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
        thinking: { bg: "var(--mio-surface-low)", opaqueBg: "var(--mio-surface-low)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
        codeBlock: { bg: "var(--mio-surface-low)", opaqueBg: "var(--mio-surface-low)", blurPx: 0, border: solidStroke, grainOpacity: 0 },
      },
    };
  }

  if (packId === "grain") {
    const grain = isDark ? 0.036 : 0.026;
    const baseSurface = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
    const panelBg = `color-mix(in srgb, ${baseSurface} 92%, transparent)`;
    const cardBg = `color-mix(in srgb, ${baseSurface} 94%, transparent)`;
    const floatBg = "color-mix(in srgb, var(--mio-surface) 96%, transparent)";
    const assistantBg = "color-mix(in srgb, var(--mio-assistant-bubble) 94%, transparent)";
    const userBg = "color-mix(in srgb, var(--mio-user-bubble) 94%, transparent)";
    return {
      id: "grain",
      label: "细颗粒",
      canvasMode: "grain",
      frameBorder: softStroke,
      slots: {
        panel: { bg: panelBg, opaqueBg: baseSurface, blurPx: 0, border: softStroke, grainOpacity: grain },
        card: { bg: cardBg, opaqueBg: baseSurface, blurPx: 0, border: softStroke, grainOpacity: grain },
        float: { bg: floatBg, opaqueBg: "var(--mio-surface)", blurPx: 0, border: softStroke, grainOpacity: grain },
        inset: { bg: "color-mix(in srgb, var(--mio-surface-container) 78%, transparent)", opaqueBg: "color-mix(in srgb, var(--mio-surface-container) 78%, transparent)", blurPx: 0, border: softStroke, grainOpacity: 0 },
        assistantBubble: { bg: assistantBg, opaqueBg: "var(--mio-assistant-bubble)", blurPx: 0, border: softStroke, grainOpacity: grain },
        userBubble: { bg: userBg, opaqueBg: "var(--mio-user-bubble)", blurPx: 0, border: "color-mix(in srgb, var(--mio-accent) 22%, transparent)", grainOpacity: grain },
        pill: { bg: "color-mix(in srgb, var(--mio-surface-container) 92%, transparent)", opaqueBg: "var(--mio-surface-container)", blurPx: 0, border: softStroke, grainOpacity: 0 },
        thinking: { bg: "color-mix(in srgb, var(--mio-surface-low) 88%, transparent)", opaqueBg: "color-mix(in srgb, var(--mio-surface-low) 88%, transparent)", blurPx: 0, border: softStroke, grainOpacity: 0 },
        codeBlock: { bg: "color-mix(in srgb, var(--mio-surface-low) 90%, transparent)", opaqueBg: "color-mix(in srgb, var(--mio-surface-low) 90%, transparent)", blurPx: 0, border: softStroke, grainOpacity: 0 },
      },
    };
  }

  const glassBase = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
  return {
    id: "glass",
    label: "毛玻璃",
    canvasMode: "ambient",
    frameBorder: glassStroke,
    slots: {
      panel: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 56 : 62}%, transparent)`,
        opaqueBg: "var(--mio-surface-low)",
        blurPx: 24,
        saturatePct: 160,
        border: glassStroke,
        grainOpacity: 0,
      },
      card: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 64 : 70}%, transparent)`,
        opaqueBg: glassBase,
        blurPx: 20,
        saturatePct: 150,
        border: glassStroke,
        grainOpacity: 0,
      },
      float: {
        bg: `color-mix(in srgb, var(--mio-surface) ${isDark ? 78 : 82}%, transparent)`,
        opaqueBg: "var(--mio-surface)",
        blurPx: 26,
        saturatePct: 165,
        border: glassStroke,
        grainOpacity: 0,
      },
      inset: {
        bg: `color-mix(in srgb, var(--mio-bg) ${isDark ? 36 : 46}%, transparent)`,
        opaqueBg: `color-mix(in srgb, var(--mio-bg) ${isDark ? 36 : 46}%, transparent)`,
        blurPx: 0,
        border: softStroke,
        grainOpacity: 0,
      },
      assistantBubble: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 66 : 74}%, transparent)`,
        opaqueBg: "var(--mio-assistant-bubble)",
        blurPx: 18,
        saturatePct: 148,
        border: glassStroke,
        grainOpacity: 0,
      },
      userBubble: {
        bg: `color-mix(in srgb, var(--mio-user-bubble) ${isDark ? 78 : 84}%, transparent)`,
        opaqueBg: "var(--mio-user-bubble)",
        blurPx: 14,
        saturatePct: 150,
        border: "color-mix(in srgb, var(--mio-accent) 26%, transparent)",
        grainOpacity: 0,
      },
      pill: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 72 : 78}%, transparent)`,
        opaqueBg: "var(--mio-surface-elevated)",
        blurPx: 16,
        saturatePct: 145,
        border: glassStroke,
        grainOpacity: 0,
      },
      thinking: {
        bg: `color-mix(in srgb, var(--mio-surface-low) ${isDark ? 48 : 56}%, transparent)`,
        opaqueBg: `color-mix(in srgb, var(--mio-surface-low) ${isDark ? 48 : 56}%, transparent)`,
        blurPx: 0,
        border: softStroke,
        grainOpacity: 0,
      },
      codeBlock: {
        bg: `color-mix(in srgb, var(--mio-bg) ${isDark ? 52 : 60}%, transparent)`,
        opaqueBg: `color-mix(in srgb, var(--mio-bg) ${isDark ? 52 : 60}%, transparent)`,
        blurPx: 0,
        border: softStroke,
        grainOpacity: 0,
      },
    },
  };
}

/**
 * 纯函数合成器：面料光学配方 × 骨相空间拓扑 → 最终渲染表面包。
 * 严禁出现 `if (kit === ... && pack === ...)` 特判分支；
 * 任一槽位声明 `translucency === "opaque"` 时强制零模糊并使用 `opaqueBg`。
 */
export function composeSurfacePack(
  materialPack: SurfaceMaterialPack,
  styleKit: StyleKitDefinition,
): ComposedSurfacePack {
  const slots = {} as Record<SurfaceSlot, SurfaceSlotSpec>;
  for (const slot of SURFACE_SLOTS) {
    const material = materialPack.slots[slot];
    const topology = styleKit.slotTopology[slot];
    const isOpaque = topology.translucency === "opaque";
    const blurPx = isOpaque ? 0 : material.blurPx;
    slots[slot] = {
      bg: isOpaque ? material.opaqueBg : material.bg,
      blurPx,
      saturatePct: blurPx > 0 ? material.saturatePct : undefined,
      border: material.border,
      shadow: ELEVATION_SHADOW_MAP[topology.elevation],
      grainOpacity: material.grainOpacity,
    };
  }
  return {
    packId: materialPack.id,
    styleKitId: styleKit.id,
    label: materialPack.label,
    canvasMode: materialPack.canvasMode,
    frameBorder: materialPack.frameBorder,
    slots,
  };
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

function buildSlotGrainImage(opacity: number): string {
  if (opacity <= 0) return "none";
  const clamped = Math.min(1, Math.max(0, Math.round(opacity * 1000) / 1000));
  return `url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='140' height='140' viewBox='0 0 140 140'%3E%3Cfilter id='g'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='0.88' numOctaves='2' stitchTiles='stitch'/%3E%3CfeColorMatrix type='saturate' values='0'/%3E%3C/filter%3E%3Crect width='140' height='140' filter='url(%23g)' opacity='${clamped}'/%3E%3C/svg%3E")`;
}

/** 将合成后的表面包一次性编译派发为 `:root` CSS 变量，全站组件零重渲染即时换装。 */
export function applyComposedSurfaceToDocument(composed: ComposedSurfacePack) {
  const root = document.documentElement;
  root.dataset.surfacePack = composed.packId;
  root.dataset.surfaceCanvas = composed.canvasMode;
  root.style.setProperty("--mio-frame-border", composed.frameBorder);

  for (const slot of SURFACE_SLOTS) {
    const spec = composed.slots[slot];
    const key = CSS_SLOT_KEYS[slot];
    const backdrop =
      spec.blurPx > 0
        ? `blur(${spec.blurPx}px) saturate(${spec.saturatePct ?? 150}%)`
        : "none";
    root.style.setProperty(`--mio-slot-${key}-bg`, spec.bg);
    root.style.setProperty(`--mio-slot-${key}-backdrop`, backdrop);
    root.style.setProperty(`--mio-slot-${key}-border`, spec.border);
    root.style.setProperty(`--mio-slot-${key}-shadow`, spec.shadow);
    root.style.setProperty(`--mio-slot-${key}-grain-image`, buildSlotGrainImage(spec.grainOpacity));
  }
}
