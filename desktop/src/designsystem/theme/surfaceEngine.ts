import type { SlotElevation, StyleKitDefinition } from "./styleKits";
import {
  buildLiquidGlassSlotSpecs,
  buildMonolithSlotSpecs,
  buildSlotGrainImage,
  buildUserBubbleHighlightCssVars,
  LIQUID_GLASS_ELEVATION_SHADOW_MAP,
  MONOLITH_ELEVATION_SHADOW_MAP,
} from "./surfaceLighting";

export { buildSlotGrainImage };

/**
 * 桌面端全局表面材质引擎（单轨统一数据模型：内置包与自定义包共享同一份 `SurfacePackRecipe` 与同一条编译合成管线）：
 * - 内置 5 包（毛玻璃 glass / 细颗粒 grain / 纯色 clean / 一体压模 neumorphism / 液态玻璃 liquid_glass）本质上是 5 份填好默认参数的 `SurfacePackRecipe` 数据；
 * - 用户新建的自定义材质包产出完全同构的 `SurfacePackRecipe`，经唯一编译器 `buildSurfaceMaterialPack`
 *   生成纯光学包，再由零特判纯函数 `composeSurfacePack(materialPack, styleKit)` 合成空间投影与透光权限；
 * - 内嵌槽（inset / thinking / codeBlock）在编译期与合成期双道焊死零模糊，防止长列表滚动掉帧。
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

export const BUILTIN_SURFACE_PACK_IDS = [
  "glass",
  "grain",
  "clean",
  "neumorphism",
  "liquid_glass",
] as const;
export type BuiltinSurfacePackId = (typeof BUILTIN_SURFACE_PACK_IDS)[number];
/** 材质包 ID：内置 5 包沿用标准标识，自定义包使用 "custom-*"。 */
export type SurfacePackId = string;
export const DEFAULT_SURFACE_PACK_ID: BuiltinSurfacePackId = "glass";

export type SurfaceBaseKind = "solid" | "grain" | "glass" | "monolith" | "liquid_glass";
export type SurfaceCanvasMode = "ambient" | "grain" | "solid" | "monolith";

/**
 * 跨端同构标准材质包配方（与 Android `SurfacePackRecipe` 字段一一对应）：
 * 内置包与用户自定义包完全共用本结构，零双轨分支。
 */
export interface SurfacePackRecipe {
  id: string;
  name: string;
  baseKind: SurfaceBaseKind;
  /** 表面主体不透明度（0.45 ~ 1.0） */
  opacity: number;
  /** 高斯模糊强度（px，0 ~ 32；仅 baseKind === "glass" 或 "liquid_glass" 生效） */
  blurPx: number;
  /** 纸纹颗粒噪点透明度（0 ~ 0.08；仅 baseKind === "grain" 生效） */
  grainOpacity: number;
  /** 发丝描边强度（0 ~ 1.0；0 = 无描边） */
  borderOpacity: number;
  /** 出厂内置包标记（内置包不可删除，可一键复制改版） */
  builtIn?: boolean;
}

export const BUILTIN_SURFACE_RECIPES: readonly SurfacePackRecipe[] = [
  {
    id: "glass",
    name: "毛玻璃",
    baseKind: "glass",
    opacity: 0.7,
    blurPx: 20,
    grainOpacity: 0,
    borderOpacity: 1,
    builtIn: true,
  },
  {
    id: "grain",
    name: "细颗粒",
    baseKind: "grain",
    opacity: 0.94,
    blurPx: 0,
    grainOpacity: 0.032,
    borderOpacity: 0.9,
    builtIn: true,
  },
  {
    id: "clean",
    name: "纯色",
    baseKind: "solid",
    opacity: 1,
    blurPx: 0,
    grainOpacity: 0,
    borderOpacity: 1,
    builtIn: true,
  },
  {
    id: "neumorphism",
    name: "一体压模",
    baseKind: "monolith",
    opacity: 1,
    blurPx: 0,
    grainOpacity: 0,
    borderOpacity: 1,
    builtIn: true,
  },
  {
    id: "liquid_glass",
    name: "液态玻璃",
    baseKind: "liquid_glass",
    opacity: 0.68,
    blurPx: 22,
    grainOpacity: 0,
    borderOpacity: 1,
    builtIn: true,
  },
];

export const SURFACE_BASE_KIND_OPTIONS: readonly { value: SurfaceBaseKind; label: string }[] = [
  { value: "solid", label: "纯色" },
  { value: "grain", label: "细颗粒" },
  { value: "glass", label: "毛玻璃" },
  { value: "monolith", label: "一体压模" },
  { value: "liquid_glass", label: "液态玻璃" },
];

/** 纯光学单槽面料配方（零空间投影字段，投影完全归骨相拓扑决定）。 */
export interface SurfaceMaterialSlotSpec {
  bg: string;
  opaqueBg: string;
  blurPx: number;
  saturatePct?: number;
  border: string;
  grainOpacity: number;
  /** 通道 4：外凸态零伪元素 135° 斜面微描边背景图（仅不透明母板使用） */
  raisedBgImage?: string;
  /** 通道 4：内凹态零伪元素反向斜面微描边背景图（仅不透明母板使用） */
  insetBgImage?: string;
}

export interface SurfaceMaterialPack {
  id: string;
  label: string;
  canvasMode: SurfaceCanvasMode;
  suspendsWallpaper: boolean;
  frameBorder: string;
  /** 按基底材质提供的 6 档阴影映射表（缺省回退默认单向微影，合成期零 kit×pack 特判） */
  elevationShadows?: Record<SlotElevation, string>;
  /** 可选覆盖用户气泡文字前景变量（例如新拟态用 --mio-text、液态玻璃用 --mio-accent-fg） */
  userBubbleFg?: string;
  /** 标准 CPU 能力位：用户气泡是否以主题强调色（--mio-accent）实底填充（自动翻转内部链接/代码/选区色） */
  userBubbleUsesAccentFill?: boolean;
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
  bgImage?: string;
}

export interface ComposedSurfacePack {
  packId: string;
  styleKitId: StyleKitDefinition["id"];
  label: string;
  canvasMode: SurfaceCanvasMode;
  suspendsWallpaper: boolean;
  frameBorder: string;
  userBubbleFg?: string;
  userBubbleUsesAccentFill: boolean;
  slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}

/** 能力插槽查询：判断当前材质配方是否要求暂挂自定义壁纸（非破坏性，绝不清空壁纸配置）。 */
export function surfaceRecipeSuspendsWallpaper(
  recipe: Pick<SurfacePackRecipe, "baseKind">,
): boolean {
  return recipe.baseKind === "monolith";
}

const ELEVATION_SHADOW_MAP: Record<SlotElevation, string> = {
  none: "none",
  inset: "none",
  subtle: "var(--mio-highlight-top)",
  card: "var(--mio-highlight-top), var(--mio-shadow-card)",
  float: "var(--mio-highlight-top), var(--mio-shadow-float)",
  pill: "var(--mio-highlight-top), var(--mio-shadow-pill)",
};

function clamp(v: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, v));
}

function roundInt(v: number): number {
  return Math.round(v);
}

/** 入口归一校验：将任意外部/本地存储的配方钳位到安全可读区间，并按基底类型归零无效光学通道。 */
export function normalizeSurfacePackRecipe(recipe: SurfacePackRecipe): SurfacePackRecipe {
  const baseKind: SurfaceBaseKind =
    recipe.baseKind === "solid" ||
    recipe.baseKind === "grain" ||
    recipe.baseKind === "glass" ||
    recipe.baseKind === "monolith" ||
    recipe.baseKind === "liquid_glass"
      ? recipe.baseKind
      : "glass";
  const supportsBlur = baseKind === "glass" || baseKind === "liquid_glass";
  return {
    id: recipe.id.trim() || `custom-${Date.now()}`,
    name: recipe.name.trim() || "自定义材质",
    baseKind,
    opacity: baseKind === "monolith" ? 1 : Math.round(clamp(recipe.opacity, 0.45, 1) * 100) / 100,
    blurPx: supportsBlur ? roundInt(clamp(recipe.blurPx, 4, 32)) : 0,
    grainOpacity:
      baseKind === "grain" ? Math.round(clamp(recipe.grainOpacity, 0.01, 0.08) * 1000) / 1000 : 0,
    borderOpacity: Math.round(clamp(recipe.borderOpacity, 0, 1) * 100) / 100,
    builtIn: Boolean(recipe.builtIn),
  };
}

export function isBuiltinSurfacePackId(value: string | null | undefined): value is BuiltinSurfacePackId {
  return (
    typeof value === "string" &&
    (BUILTIN_SURFACE_PACK_IDS as readonly string[]).includes(value)
  );
}

/** 比较两份材质配方的光学参数是否等价（用于判断当前 UI 风格材质是否偏离默认）。 */
export function isSurfaceRecipeEqual(a: SurfacePackRecipe, b: SurfacePackRecipe): boolean {
  return (
    a.baseKind === b.baseKind &&
    Math.abs(a.opacity - b.opacity) <= 0.001 &&
    a.blurPx === b.blurPx &&
    Math.abs(a.grainOpacity - b.grainOpacity) <= 0.0005 &&
    Math.abs(a.borderOpacity - b.borderOpacity) <= 0.001
  );
}

export function resolveSurfacePackRecipe(
  packId: string | null | undefined,
  customPacks: readonly SurfacePackRecipe[] = [],
): SurfacePackRecipe {
  if (packId) {
    const builtin = BUILTIN_SURFACE_RECIPES.find((p) => p.id === packId);
    if (builtin) return builtin;
    const custom = customPacks.find((p) => p.id === packId);
    if (custom) return normalizeSurfacePackRecipe({ ...custom, builtIn: false });
  }
  return BUILTIN_SURFACE_RECIPES[0];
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

/**
 * 单轨唯一材质编译器：内置包与用户自定义包共同走此函数，零硬编码特判分支。
 * 保证 3 套出厂配方与原版毛玻璃/细颗粒/纯色逐像素对齐，同时任意用户自定义滑条组合自动保持明暗可读。
 */
export function buildSurfaceMaterialPack(
  rawRecipe: SurfacePackRecipe,
  isDark: boolean,
): SurfaceMaterialPack {
  const r = normalizeSurfacePackRecipe(rawRecipe);
  const darkShift = isDark ? -0.06 : 0;

  if (r.baseKind === "monolith") {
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

  if (r.baseKind === "liquid_glass") {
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

  if (r.baseKind === "solid") {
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

  if (r.baseKind === "grain") {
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

  // glass 基底：按主模糊值与主不透明度等比例派生 9 槽层次，内嵌槽强制零模糊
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
      inset: {
        bg: insetBg,
        opaqueBg: insetBg,
        blurPx: 0,
        border: softStroke,
        grainOpacity: 0,
      },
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
      thinking: {
        bg: thinkingBg,
        opaqueBg: thinkingBg,
        blurPx: 0,
        border: softStroke,
        grainOpacity: 0,
      },
      codeBlock: {
        bg: codeBg,
        opaqueBg: codeBg,
        blurPx: 0,
        border: softStroke,
        grainOpacity: 0,
      },
    },
  };
}

/** 便捷入口：按材质包 ID（内置或自定义）与明暗态解析并编译为纯光学包。 */
export function resolveSurfaceMaterialPack(
  packId: SurfacePackId,
  isDark: boolean,
  customPacks: readonly SurfacePackRecipe[] = [],
): SurfaceMaterialPack {
  return buildSurfaceMaterialPack(resolveSurfacePackRecipe(packId, customPacks), isDark);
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
  const shadowMap = materialPack.elevationShadows ?? ELEVATION_SHADOW_MAP;
  const slots = {} as Record<SurfaceSlot, SurfaceSlotSpec>;
  for (const slot of SURFACE_SLOTS) {
    const material = materialPack.slots[slot];
    const topology = styleKit.slotTopology[slot];
    const isOpaque = topology.translucency === "opaque";
    const blurPx = isOpaque ? 0 : material.blurPx;
    const bgImage =
      topology.elevation === "inset"
        ? material.insetBgImage
        : topology.elevation === "none"
          ? undefined
          : material.raisedBgImage;
    slots[slot] = {
      bg: isOpaque ? material.opaqueBg : material.bg,
      blurPx,
      saturatePct: blurPx > 0 ? material.saturatePct : undefined,
      border: material.border,
      shadow: shadowMap[topology.elevation],
      grainOpacity: material.grainOpacity,
      bgImage,
    };
  }
  const userBubbleUsesAccentFill =
    materialPack.userBubbleUsesAccentFill ??
    (slots.userBubble.bg === "var(--mio-accent)");
  return {
    packId: materialPack.id,
    styleKitId: styleKit.id,
    label: materialPack.label,
    canvasMode: materialPack.canvasMode,
    suspendsWallpaper: materialPack.suspendsWallpaper,
    frameBorder: materialPack.frameBorder,
    userBubbleFg: materialPack.userBubbleFg,
    userBubbleUsesAccentFill,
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

/** 将合成后的单槽说明书转为内联 CSS 变量，供实时预览卡片复用同一套合成结果。 */
export function buildComposedSlotCssVars(composed: ComposedSurfacePack): Record<string, string> {
  const hasBevel = SURFACE_SLOTS.some((s) => {
    const img = composed.slots[s].bgImage;
    return Boolean(img && img !== "none");
  });
  const vars: Record<string, string> = {
    "--mio-frame-border": composed.frameBorder,
    "--mio-slot-bg-repeat": hasBevel ? "no-repeat" : "repeat",
    "--mio-slot-bg-size": hasBevel ? "100% 100%" : "140px 140px",
    "--mio-slot-bg-origin": hasBevel ? "border-box" : "padding-box",
    "--mio-slot-bg-clip": hasBevel ? "padding-box, border-box" : "border-box",
    ...buildUserBubbleHighlightCssVars(composed.userBubbleUsesAccentFill),
  };
  for (const slot of SURFACE_SLOTS) {
    const spec = composed.slots[slot];
    const key = CSS_SLOT_KEYS[slot];
    const backdrop =
      spec.blurPx > 0
        ? `blur(${spec.blurPx}px) saturate(${spec.saturatePct ?? 150}%)`
        : "none";
    const grainImg = buildSlotGrainImage(spec.grainOpacity);
    vars[`--mio-slot-${key}-bg`] = spec.bg;
    vars[`--mio-slot-${key}-backdrop`] = backdrop;
    vars[`--mio-slot-${key}-border`] = spec.border;
    vars[`--mio-slot-${key}-shadow`] = spec.shadow;
    vars[`--mio-slot-${key}-grain-image`] = grainImg;
    vars[`--mio-slot-${key}-bg-image`] = spec.bgImage ?? grainImg;
  }
  return vars;
}

/** 将合成后的表面包一次性编译派发为 `:root` CSS 变量，全站组件零重渲染即时换装。 */
export function applyComposedSurfaceToDocument(composed: ComposedSurfacePack) {
  const root = document.documentElement;
  root.dataset.surfacePack = composed.packId;
  root.dataset.surfaceCanvas = composed.canvasMode;
  const vars = buildComposedSlotCssVars(composed);
  for (const [k, v] of Object.entries(vars)) {
    root.style.setProperty(k, v);
  }
}
