import type { CanvasThemeMode } from "./styleKits";
import type {
  SurfaceBaseKind,
  SurfaceCanvasMode,
  SurfaceMaterialPack,
  SurfacePackRecipe,
} from "./surfaceEngine";
import type {
  OpticalPaletteInput,
  SemanticSurfacePaletteInput,
  SemanticSurfaceVars,
} from "./surfaceLighting";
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
 * 具体风格色学与 9 槽编译器的唯一真相源已迁入 `packs/{fluid,neumorphism,liquid_glass}/`。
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
  const darkShift = isDark ? -0.06 : 0;
  const stroke = resolveStroke(r.borderOpacity, isDark, 78, 0.085);
  const softStroke = resolveStroke(r.borderOpacity, isDark, 72, 0.055);
  const glassBase = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
  const panelBlur = roundInt(r.blurPx * 1.2);
  const cardBlur = roundInt(r.blurPx);
  const floatBlur = roundInt(r.blurPx * 1.3);
  const assistantBlur = roundInt(r.blurPx * 0.9);
  const userBlur = roundInt(r.blurPx * 0.7);
  const pillBlur = roundInt(r.blurPx * 0.8);
  const insetBg = mixPct("var(--mio-bg)", clamp(r.opacity - 0.24 + (isDark ? -0.1 : 0), 0.3, 0.88));
  const thinkingBg = mixPct("var(--mio-surface-low)", clamp(r.opacity - 0.14 + (isDark ? -0.08 : 0), 0.35, 0.92));
  const codeBg = mixPct("var(--mio-bg)", clamp(r.opacity - 0.1 + (isDark ? -0.08 : 0), 0.35, 0.92));

  return {
    id: r.id,
    label: r.name,
    canvasMode: "ambient",
    suspendsWallpaper: false,
    fallbackGrainOpacity: 0.028,
    frameBorder: stroke,
    slots: {
      panel: {
        bg: mixPct(glassBase, clamp(r.opacity - 0.08 + darkShift, 0.35, 0.96)),
        opaqueBg: "var(--mio-surface-low)",
        blurPx: panelBlur,
        saturatePct: 160,
        border: stroke,
        grainOpacity: 0,
      },
      card: {
        bg: mixPct(glassBase, clamp(r.opacity + darkShift, 0.38, 0.98)),
        opaqueBg: glassBase,
        blurPx: cardBlur,
        saturatePct: 150,
        border: stroke,
        grainOpacity: 0,
      },
      float: {
        bg: mixPct("var(--mio-surface)", clamp(r.opacity + 0.12 + (isDark ? -0.04 : 0), 0.48, 0.98)),
        opaqueBg: "var(--mio-surface)",
        blurPx: floatBlur,
        saturatePct: 165,
        border: stroke,
        grainOpacity: 0,
      },
      inset: { bg: insetBg, opaqueBg: insetBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      assistantBubble: {
        bg: mixPct(glassBase, clamp(r.opacity + 0.04 + (isDark ? -0.08 : 0), 0.4, 0.98)),
        opaqueBg: "var(--mio-assistant-bubble)",
        blurPx: assistantBlur,
        saturatePct: 148,
        border: stroke,
        grainOpacity: 0,
      },
      userBubble: {
        bg: mixPct("var(--mio-user-bubble)", clamp(r.opacity + 0.14 + darkShift, 0.48, 0.98)),
        opaqueBg: "var(--mio-user-bubble)",
        blurPx: userBlur,
        saturatePct: 150,
        border: resolveAccentStroke(r.borderOpacity, 26),
        grainOpacity: 0,
      },
      pill: {
        bg: mixPct(glassBase, clamp(r.opacity + 0.08 + darkShift, 0.42, 0.98)),
        opaqueBg: "var(--mio-surface-elevated)",
        blurPx: pillBlur,
        saturatePct: 145,
        border: stroke,
        grainOpacity: 0,
      },
      thinking: { bg: thinkingBg, opaqueBg: thinkingBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
      codeBlock: { bg: codeBg, opaqueBg: codeBg, blurPx: 0, border: softStroke, grainOpacity: 0 },
    },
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

/**
 * 已废弃的兼容占位导出：严禁再无条件向 `documentElement.style` 写入 27 个未激活风格变量；
 * 新管线统一走 `applyResolvedStylePackToDocument` 按当前激活包精确派发并在切包时零残留清除。
 */
export function applyOpticalTokensToDocument(
  _palette: OpticalPaletteInput,
  _isDark: boolean,
): void {
  // 故意空实现：阻止历史调用方无条件污染 documentElement.style
}
