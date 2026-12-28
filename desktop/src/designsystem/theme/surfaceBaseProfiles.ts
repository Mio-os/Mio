import type { CanvasThemeMode } from "./styleKits";
import type {
  SurfaceBaseKind,
  SurfaceCanvasMode,
  SurfaceMaterialPack,
  SurfacePackRecipe,
} from "./surfaceEngine";
import type {
  SemanticSurfacePaletteInput,
  SemanticSurfaceVars,
} from "./surfaceLighting";
import { buildFluidGlassOpticalSlots } from "./packs/fluid/fluidSurface";
import {
  buildLiquidGlassSlotSpecs,
  deriveLiquidGlassPalette,
  LIQUID_GLASS_ELEVATION_SHADOW_MAP,
} from "./packs/liquid_glass/liquidGlassPalette";
import {
  buildMonolithSlotSpecs,
  deriveMonolithPalette,
  MONOLITH_ELEVATION_SHADOW_MAP,
} from "./packs/neumorphism/monolithPalette";

/**
 * 过渡期单基底声明式光学能力与编译描述表（供尚在 Task D2 迁出前的旧 `surfaceEngine` 与兼容单测使用）：
 * 具体风格色学与 9 槽编译器的唯一真相源均归属 `packs/{fluid,neumorphism,liquid_glass}/`，零双份公式复制。
 */
export interface SurfaceBaseProfile {
  readonly supportsBlur: boolean;
  readonly supportsGrain: boolean;
  readonly locksFullOpacity: boolean;
  readonly suspendsWallpaper: boolean;
  readonly canvasMode: SurfaceCanvasMode;
  readonly buildPack: (recipe: SurfacePackRecipe, isDark: boolean) => SurfaceMaterialPack;
}

function clamp(v: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, v));
}

function roundInt(v: number): number {
  return Math.round(v);
}

function mixPct(baseVar: string, opacity: number): string {
  const pct = roundInt(clamp(opacity, 0.25, 1) * 100);
  if (pct >= 100) return baseVar;
  return `color-mix(in srgb, ${baseVar} ${pct}%, transparent)`;
}

function resolveStroke(
  borderOpacity: number,
  isDark: boolean,
  lightPct: number,
  darkAlpha: number,
): string {
  if (borderOpacity <= 0.01) return "transparent";
  if (isDark) {
    const a = Math.round(darkAlpha * borderOpacity * 1000) / 1000;
    return `rgba(255, 255, 255, ${a})`;
  }
  const pct = roundInt(lightPct * borderOpacity);
  return `color-mix(in srgb, var(--mio-border) ${pct}%, transparent)`;
}

function resolveAccentStroke(borderOpacity: number, basePct: number): string {
  if (borderOpacity <= 0.01) return "transparent";
  return `color-mix(in srgb, var(--mio-accent) ${roundInt(basePct * borderOpacity)}%, transparent)`;
}

function buildSolidPack(r: SurfacePackRecipe, isDark: boolean): SurfaceMaterialPack {
  const stroke = resolveStroke(r.borderOpacity, isDark, 86, 0.075);
  const cardBase = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
  const panelFill = mixPct("var(--mio-surface-low)", r.opacity);
  const cardFill = mixPct(cardBase, r.opacity);
  const floatFill = mixPct("var(--mio-surface)", clamp(r.opacity + 0.04, 0.5, 1));
  const insetFill = mixPct("var(--mio-surface-container)", r.opacity);
  const assistantFill = mixPct("var(--mio-assistant-bubble)", r.opacity);
  const userFill = mixPct("var(--mio-user-bubble)", r.opacity);
  const pillFill = mixPct("var(--mio-surface-elevated)", r.opacity);
  return {
    id: r.id,
    label: r.name,
    canvasMode: "solid",
    suspendsWallpaper: false,
    frameBorder: stroke,
    slots: {
      panel: { bg: panelFill, opaqueBg: "var(--mio-surface-low)", blurPx: 0, border: stroke, grainOpacity: 0 },
      card: { bg: cardFill, opaqueBg: cardBase, blurPx: 0, border: stroke, grainOpacity: 0 },
      float: { bg: floatFill, opaqueBg: "var(--mio-surface)", blurPx: 0, border: stroke, grainOpacity: 0 },
      inset: { bg: insetFill, opaqueBg: insetFill, blurPx: 0, border: stroke, grainOpacity: 0 },
      assistantBubble: { bg: assistantFill, opaqueBg: "var(--mio-assistant-bubble)", blurPx: 0, border: stroke, grainOpacity: 0 },
      userBubble: { bg: userFill, opaqueBg: "var(--mio-user-bubble)", blurPx: 0, border: resolveAccentStroke(r.borderOpacity, 18), grainOpacity: 0 },
      pill: { bg: pillFill, opaqueBg: "var(--mio-surface-elevated)", blurPx: 0, border: stroke, grainOpacity: 0 },
      thinking: { bg: panelFill, opaqueBg: panelFill, blurPx: 0, border: stroke, grainOpacity: 0 },
      codeBlock: { bg: panelFill, opaqueBg: panelFill, blurPx: 0, border: stroke, grainOpacity: 0 },
    },
  };
}

function buildGrainPack(r: SurfacePackRecipe, isDark: boolean): SurfaceMaterialPack {
  const stroke = resolveStroke(r.borderOpacity, isDark, 80, 0.061);
  const grain = Math.round(clamp(r.grainOpacity * (isDark ? 1.125 : 0.8125), 0.008, 0.1) * 1000) / 1000;
  const baseSurface = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
  const panelFill = mixPct(baseSurface, clamp(r.opacity - 0.02, 0.45, 1));
  const cardFill = mixPct(baseSurface, r.opacity);
  const floatFill = mixPct("var(--mio-surface)", clamp(r.opacity + 0.02, 0.5, 1));
  const insetFill = mixPct("var(--mio-surface-container)", clamp(r.opacity - 0.16, 0.45, 0.95));
  const assistantFill = mixPct("var(--mio-assistant-bubble)", r.opacity);
  const userFill = mixPct("var(--mio-user-bubble)", r.opacity);
  const pillFill = mixPct("var(--mio-surface-container)", clamp(r.opacity - 0.02, 0.45, 1));
  const thinkingFill = mixPct("var(--mio-surface-low)", clamp(r.opacity - 0.06, 0.45, 0.96));
  const codeFill = mixPct("var(--mio-surface-low)", clamp(r.opacity - 0.04, 0.45, 0.96));
  return {
    id: r.id,
    label: r.name,
    canvasMode: "grain",
    suspendsWallpaper: false,
    frameBorder: stroke,
    slots: {
      panel: { bg: panelFill, opaqueBg: baseSurface, blurPx: 0, border: stroke, grainOpacity: grain },
      card: { bg: cardFill, opaqueBg: baseSurface, blurPx: 0, border: stroke, grainOpacity: grain },
      float: { bg: floatFill, opaqueBg: "var(--mio-surface)", blurPx: 0, border: stroke, grainOpacity: grain },
      inset: { bg: insetFill, opaqueBg: insetFill, blurPx: 0, border: stroke, grainOpacity: 0 },
      assistantBubble: { bg: assistantFill, opaqueBg: "var(--mio-assistant-bubble)", blurPx: 0, border: stroke, grainOpacity: grain },
      userBubble: { bg: userFill, opaqueBg: "var(--mio-user-bubble)", blurPx: 0, border: resolveAccentStroke(r.borderOpacity, 24), grainOpacity: grain },
      pill: { bg: pillFill, opaqueBg: "var(--mio-surface-container)", blurPx: 0, border: stroke, grainOpacity: 0 },
      thinking: { bg: thinkingFill, opaqueBg: thinkingFill, blurPx: 0, border: stroke, grainOpacity: 0 },
      codeBlock: { bg: codeFill, opaqueBg: codeFill, blurPx: 0, border: stroke, grainOpacity: 0 },
    },
  };
}

function buildGlassPack(r: SurfacePackRecipe, isDark: boolean): SurfaceMaterialPack {
  const optical = buildFluidGlassOpticalSlots(r.opacity, r.blurPx, r.borderOpacity, isDark);
  return {
    id: r.id,
    label: r.name,
    canvasMode: "ambient",
    suspendsWallpaper: false,
    fallbackGrainOpacity: optical.fallbackGrainOpacity,
    frameBorder: optical.frameBorder,
    slots: optical.slots,
  };
}

function buildMonolithPack(r: SurfacePackRecipe): SurfaceMaterialPack {
  return {
    id: r.id,
    label: r.name,
    canvasMode: "monolith",
    suspendsWallpaper: true,
    frameBorder: "var(--mio-neu-rim-dark)",
    elevationShadows: MONOLITH_ELEVATION_SHADOW_MAP,
    userBubbleFg: "var(--mio-text)",
    slots: buildMonolithSlotSpecs(r.borderOpacity),
  };
}

function buildLiquidGlassPack(r: SurfacePackRecipe, isDark: boolean): SurfaceMaterialPack {
  return {
    id: r.id,
    label: r.name,
    canvasMode: "ambient",
    suspendsWallpaper: false,
    frameBorder: "var(--mio-lg-glass-border)",
    elevationShadows: LIQUID_GLASS_ELEVATION_SHADOW_MAP,
    userBubbleFg: "var(--mio-accent-fg)",
    slots: buildLiquidGlassSlotSpecs(r.opacity, r.blurPx, r.borderOpacity, isDark),
  };
}

export const SURFACE_BASE_PROFILES: Readonly<Record<SurfaceBaseKind, SurfaceBaseProfile>> = {
  solid: {
    supportsBlur: false,
    supportsGrain: false,
    locksFullOpacity: false,
    suspendsWallpaper: false,
    canvasMode: "solid",
    buildPack: buildSolidPack,
  },
  grain: {
    supportsBlur: false,
    supportsGrain: true,
    locksFullOpacity: false,
    suspendsWallpaper: false,
    canvasMode: "grain",
    buildPack: buildGrainPack,
  },
  glass: {
    supportsBlur: true,
    supportsGrain: false,
    locksFullOpacity: false,
    suspendsWallpaper: false,
    canvasMode: "ambient",
    buildPack: buildGlassPack,
  },
  monolith: {
    supportsBlur: false,
    supportsGrain: false,
    locksFullOpacity: true,
    suspendsWallpaper: true,
    canvasMode: "monolith",
    buildPack: (r) => buildMonolithPack(r),
  },
  liquid_glass: {
    supportsBlur: true,
    supportsGrain: false,
    locksFullOpacity: false,
    suspendsWallpaper: false,
    canvasMode: "ambient",
    buildPack: buildLiquidGlassPack,
  },
};

export function isSurfaceBaseKind(value: unknown): value is SurfaceBaseKind {
  return typeof value === "string" && Object.prototype.hasOwnProperty.call(SURFACE_BASE_PROFILES, value);
}

/**
 * 过渡期语义表面色校准器（供尚在 Task D2 迁出前的旧预览组件与历史正交单测复用）：
 * 优先级：monolith 材质 > 骨相 canvasThemeMode。
 */
export function resolveSemanticSurfaceVars(
  palette: SemanticSurfacePaletteInput,
  isDark: boolean,
  canvasMode: SurfaceCanvasMode,
  canvasThemeMode: CanvasThemeMode,
): SemanticSurfaceVars {
  if (canvasMode === "monolith") {
    const neu = deriveMonolithPalette(palette, isDark);
    return {
      bg: neu.base,
      surface: neu.base,
      surfaceLow: neu.base,
      surfaceContainer: neu.base,
      surfaceElevated: neu.base,
      border: neu.etchDark,
    };
  }
  if (canvasThemeMode === "liquid_glass_oled") {
    const lg = deriveLiquidGlassPalette(palette, isDark);
    return {
      bg: lg.canvas,
      surface: lg.sheet,
      surfaceLow: lg.codeBg,
      surfaceContainer: lg.codeBg,
      surfaceElevated: lg.knob,
      border: lg.separator,
    };
  }
  return {
    bg: palette.bg,
    surface: palette.surface,
    surfaceLow: palette.surfaceLow,
    surfaceContainer: palette.surfaceContainer,
    surfaceElevated: palette.surfaceHigh,
    border: palette.border,
  };
}
