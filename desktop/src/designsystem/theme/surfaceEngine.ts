import type { SlotElevation, StyleKitDefinition } from "./styleKits";
import { isSurfaceBaseKind, SURFACE_BASE_PROFILES } from "./surfaceBaseProfiles";
import {
  buildSlotGrainImage,
  buildUserBubbleHighlightCssVars,
} from "./surfaceLighting";

export { buildSlotGrainImage, isSurfaceBaseKind, SURFACE_BASE_PROFILES };
export type { SurfaceBaseProfile } from "./surfaceBaseProfiles";

/**
 * 桌面端全局表面材质引擎（单轨统一数据模型：内置包与自定义包共享同一份 `SurfacePackRecipe` 与同一条编译合成管线）：
 * - 内置 5 包（毛玻璃 glass / 细颗粒 grain / 纯色 clean / 一体压模 neumorphism / 液态玻璃 liquid_glass）本质上是 5 份填好默认参数的 `SurfacePackRecipe` 数据；
 * - 用户新建的自定义材质包产出完全同构的 `SurfacePackRecipe`，经表驱动 `SURFACE_BASE_PROFILES`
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
  /** 高斯模糊强度（px，0 ~ 32；仅 supportsBlur 基底生效） */
  blurPx: number;
  /** 纸纹颗粒噪点透明度（0 ~ 0.08；仅 supportsGrain 基底生效） */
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
  /** 可选无壁纸降级细颗粒透明度（由 `glass` 基底声明，供 background_only 骨相无富背景时叠层替代实时模糊） */
  fallbackGrainOpacity?: number;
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
  opaqueBg: string;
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
  fallbackGrainOpacity?: number;
  frameBorder: string;
  userBubbleFg?: string;
  userBubbleUsesAccentFill: boolean;
  slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}

/** 能力插槽查询：由 `SURFACE_BASE_PROFILES` 表驱动判断当前材质配方是否要求暂挂自定义壁纸。 */
export function surfaceRecipeSuspendsWallpaper(
  recipe: Pick<SurfacePackRecipe, "baseKind">,
): boolean {
  return SURFACE_BASE_PROFILES[recipe.baseKind]?.suspendsWallpaper ?? false;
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

/** 入口归一校验：按 `SURFACE_BASE_PROFILES` 能力描述表钳位参数并归零无效光学通道。 */
export function normalizeSurfacePackRecipe(recipe: SurfacePackRecipe): SurfacePackRecipe {
  const baseKind: SurfaceBaseKind = isSurfaceBaseKind(recipe.baseKind) ? recipe.baseKind : "glass";
  const profile = SURFACE_BASE_PROFILES[baseKind];
  const rawOpacity = typeof recipe.opacity === "number" && Number.isFinite(recipe.opacity) ? recipe.opacity : 0.7;
  const rawBlur = typeof recipe.blurPx === "number" && Number.isFinite(recipe.blurPx) ? recipe.blurPx : 20;
  const rawGrain =
    typeof recipe.grainOpacity === "number" && Number.isFinite(recipe.grainOpacity)
      ? recipe.grainOpacity
      : 0;
  const rawBorder =
    typeof recipe.borderOpacity === "number" && Number.isFinite(recipe.borderOpacity)
      ? recipe.borderOpacity
      : 1;
  return {
    id: (typeof recipe.id === "string" ? recipe.id.trim() : "") || `custom-${Date.now()}`,
    name: (typeof recipe.name === "string" ? recipe.name.trim() : "") || "自定义材质",
    baseKind,
    opacity: profile.locksFullOpacity ? 1 : Math.round(clamp(rawOpacity, 0.45, 1) * 100) / 100,
    blurPx: profile.supportsBlur ? roundInt(clamp(rawBlur, 4, 32)) : 0,
    grainOpacity: profile.supportsGrain
      ? Math.round(clamp(rawGrain, 0.01, 0.08) * 1000) / 1000
      : 0,
    borderOpacity: Math.round(clamp(rawBorder, 0, 1) * 100) / 100,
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

/**
 * 单轨唯一材质编译器：经 `SURFACE_BASE_PROFILES` 表驱动派发，内置包与用户自定义包共享同一编译管线。
 */
export function buildSurfaceMaterialPack(
  rawRecipe: SurfacePackRecipe,
  isDark: boolean,
): SurfaceMaterialPack {
  const r = normalizeSurfacePackRecipe(rawRecipe);
  return SURFACE_BASE_PROFILES[r.baseKind].buildPack(r, isDark);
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
      opaqueBg: material.opaqueBg,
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
    fallbackGrainOpacity: materialPack.fallbackGrainOpacity,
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

/**
 * 将单槽说明书（支持 `ComposedSurfacePack` 与开放式 `CompiledPackSurface`）转为 CSS 变量：
 * 按槽独立计算背景层叠，保证纸纹平铺与 135° 斜面微边正交共存。
 */
export function buildCompiledPackSlotCssVars(compiled: {
  frameBorder: string;
  fallbackGrainOpacity?: number;
  userBubbleUsesAccentFill: boolean;
  slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}): Record<string, string> {
  const hasAnyBevel = SURFACE_SLOTS.some((s) => {
    const img = compiled.slots[s].bgImage;
    return Boolean(img && img !== "none");
  });
  const vars: Record<string, string> = {
    "--mio-frame-border": compiled.frameBorder,
    "--mio-fallback-grain-img":
      compiled.fallbackGrainOpacity && compiled.fallbackGrainOpacity > 0
        ? buildSlotGrainImage(compiled.fallbackGrainOpacity)
        : "none",
    "--mio-slot-bg-repeat": hasAnyBevel ? "no-repeat" : "repeat",
    "--mio-slot-bg-size": hasAnyBevel ? "100% 100%" : "140px 140px",
    "--mio-slot-bg-origin": hasAnyBevel ? "border-box" : "padding-box",
    "--mio-slot-bg-clip": hasAnyBevel ? "padding-box, border-box" : "border-box",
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
    vars[`--mio-slot-${key}-opaque-bg`] = spec.opaqueBg;
    vars[`--mio-slot-${key}-backdrop`] = backdrop;
    vars[`--mio-slot-${key}-border`] = spec.border;
    vars[`--mio-slot-${key}-shadow`] = spec.shadow;
    vars[`--mio-slot-${key}-grain-image`] = grainImg;
    vars[`--mio-slot-${key}-bg-image`] = bgImage;
    vars[`--mio-slot-${key}-bg-repeat`] = bgRepeat;
    vars[`--mio-slot-${key}-bg-size`] = bgSize;
    vars[`--mio-slot-${key}-bg-origin`] = bgOrigin;
    vars[`--mio-slot-${key}-bg-clip`] = bgClip;
  }
  return vars;
}

export function buildComposedSlotCssVars(composed: ComposedSurfacePack): Record<string, string> {
  return buildCompiledPackSlotCssVars(composed);
}

/** 将合成后的表面包一次性编译派发为 `:root` CSS 变量，全站组件零重渲染即时换装。 */
export function applyComposedSurfaceToDocument(composed: ComposedSurfacePack) {
  const root = document.documentElement;
  root.dataset.surfacePack = composed.packId;
  root.dataset.surfaceCanvas = composed.canvasMode;
  root.dataset.suspendsWallpaper = composed.suspendsWallpaper ? "true" : "false";
  const vars = buildComposedSlotCssVars(composed);
  for (const [k, v] of Object.entries(vars)) {
    root.style.setProperty(k, v);
  }
}
