import { fluidPack } from "./packs/fluid";
import {
  buildLiquidGlassCssVars,
  deriveLiquidGlassPalette,
  liquidGlassPack,
} from "./packs/liquid_glass";
import {
  buildMonolithCssVars,
  deriveMonolithPalette,
  neumorphismPack,
} from "./packs/neumorphism";
import { buildStyleKitCssRule, isSafeStyleKitCssValue } from "./styleKitCssCompiler";
import {
  createPreferenceSuspensions,
  type CssPinMap,
  type StylePack,
} from "./stylePack";
import { syncActiveStylePackRef } from "./stylePackApplier";
import {
  getAllStylePacks,
  isBuiltinStylePackId,
  isSyntacticallySafeStyleKitId,
  registerStylePack,
  resolveStylePack,
  subscribeStylePackRegistry,
  syncDynamicStylePackSheet,
  unregisterStylePack,
} from "./stylePackRegistry";
import { resolveSemanticSurfaceVars } from "./surfaceBaseProfiles";
import {
  BUILTIN_SURFACE_RECIPES,
  buildSurfaceMaterialPack,
  composeSurfacePack,
  type BuiltinSurfacePackId,
  type SurfaceBaseKind,
  type SurfacePackRecipe,
  type SurfaceSlot,
} from "./surfaceEngine";

export { buildStyleKitCssRule, isSafeStyleKitCssValue };

/**
 * 桌面端全局界面骨相（StyleKit）过渡兼容层：
 * - 3 套内置风格的几何、圆角、字阶、动效真相源已统一迁入 `packs/{fluid,neumorphism,liquid_glass}/`；
 * - 本文件与 `stylePackRegistry.ts` 保持双向实时同步，确保尚未进入 Task D2/D4 的 `themeStore.ts`、
 *   `ShellFrameHost.tsx`、`PreferenceUiStyleCard.tsx` 与全部历史测试 100% 绿灯。
 */

export type BuiltinStyleKitId = "mio_fluid" | "mio_neumorphism" | "mio_liquid_glass";
/** 开放式 UI 风格标识：保留内置字面量类型提示，同时支持运行期动态注册/用户导入的自定义风格包 ID。 */
export type StyleKitId = BuiltinStyleKitId | (string & {});
export type ShellVariant = "folder_frame" | "monolith_slab" | "floating_islands";
export type SlotElevation = "none" | "inset" | "subtle" | "card" | "float" | "pill";
export type SlotTranslucency = "full" | "opaque";
export type GroupCardVariant = "split" | "single_etched" | "single_hairline_inset";
export type CornerCurve = "circular" | "squircle";
export type CanvasThemeMode = "standard" | "monolith_base" | "liquid_glass_oled";
export type ChromeBlurTarget = "none" | "background_only" | "live_content";

export interface SlotTopology {
  /** 空间投影层级（决定是否抬离画布及阴影档位，由骨相声明、合成器映射） */
  elevation: SlotElevation;
  /** 透光权限（full = 允许消费面料模糊与半透明；opaque = 强制实底零模糊） */
  translucency: SlotTranslucency;
}

export interface StyleKitChrome {
  topBarHeightPx: number;
  frameOuterRadiusPx: number;
}

export interface StyleKitRadii {
  xs: number;
  sm: number;
  md: number;
  lg: number;
  xl: number;
  pill: number;
}

export interface StyleKitTypography {
  "2xs": number;
  xs: number;
  sm: number;
  base: number;
  md: number;
  lg: number;
  xl: number;
  "2xl": number;
}

export interface StyleKitSpacing {
  "2xs": number;
  xs: number;
  sm: number;
  md: number;
  compact: number;
  base: number;
  lg: number;
  xl: number;
  "2xl": number;
}

export interface StyleKitIcons {
  xs: number;
  sm: number;
  md: number;
  lg: number;
  xl: number;
}

export interface StyleKitControls {
  xs: number;
  sm: number;
  md: number;
  lg: number;
}

export interface StyleKitOverlays {
  dialogIdealSm: number;
  dialogIdealMd: number;
  dialogIdealLg: number;
  dialogIdealMaxH: number;
  popoverIdealSm: number;
  popoverIdealMd: number;
  popoverIdealLg: number;
  popoverIdealMaxH: number;
}

export interface StyleKitBorders {
  hairline: number;
  strong: number;
}

export interface StyleKitMotion {
  easeOut: string;
  pressDurationMs: number;
  pressScale: number;
  viewFadeDurationMs: number;
}

/** 该 UI 风格所支持的表面材质契约（过渡期保留，待 Task D2 切换至 StylePack.tuningSchema）。 */
export interface StyleKitSurfaceCapabilities {
  defaultPresetId: BuiltinSurfacePackId;
  supportedKinds: readonly SurfaceBaseKind[];
}

export interface StyleKitDefinition {
  id: StyleKitId;
  label: string;
  description: string;
  shellVariant: ShellVariant;
  groupCardVariant: GroupCardVariant;
  cornerCurve: CornerCurve;
  canvasThemeMode: CanvasThemeMode;
  chromeBlurTarget: ChromeBlurTarget;
  density: number;
  chrome: StyleKitChrome;
  typography: StyleKitTypography;
  radii: StyleKitRadii;
  spacing: StyleKitSpacing;
  icons: StyleKitIcons;
  controls: StyleKitControls;
  overlays: StyleKitOverlays;
  borders: StyleKitBorders;
  motion: StyleKitMotion;
  surfaceCapabilities: StyleKitSurfaceCapabilities;
  slotTopology: Record<SurfaceSlot, SlotTopology>;
  /** 可选声明式控件 CPU 引脚覆盖表（供无静态 CSS 文件的用户自定义/导入 StyleKit 直接投射控件引脚）。 */
  controlPins?: CssPinMap;
  lightPins?: CssPinMap;
  darkPins?: CssPinMap;
}

export const DEFAULT_STYLE_KIT_ID: BuiltinStyleKitId = "mio_fluid";

function buildStyleKitFromPack(
  pack: StylePack,
  meta: {
    canvasThemeMode: CanvasThemeMode;
    chromeBlurTarget: ChromeBlurTarget;
    surfaceCapabilities: StyleKitSurfaceCapabilities;
    slotTopology: Record<SurfaceSlot, SlotTopology>;
  },
): StyleKitDefinition {
  return {
    id: pack.id,
    label: pack.label,
    description: pack.description,
    shellVariant: pack.chromeMeta.shellVariant ?? "folder_frame",
    groupCardVariant: pack.tokens.groupCardVariant,
    cornerCurve: pack.tokens.cornerCurve,
    canvasThemeMode: meta.canvasThemeMode,
    chromeBlurTarget: meta.chromeBlurTarget,
    density: pack.tokens.density,
    chrome: {
      topBarHeightPx: pack.chromeMeta.topBarHeightPx,
      frameOuterRadiusPx: pack.chromeMeta.frameOuterRadiusPx,
    },
    typography: pack.tokens.typography.scale,
    radii: pack.tokens.radii,
    spacing: pack.tokens.spacing,
    icons: pack.tokens.icons,
    controls: pack.tokens.controls,
    overlays: pack.tokens.overlays,
    borders: pack.tokens.borders,
    motion: {
      easeOut: pack.tokens.motion.easeOut,
      pressDurationMs: pack.tokens.motion.pressDurationMs,
      pressScale: pack.tokens.motion.pressScale,
      viewFadeDurationMs: pack.tokens.motion.viewFadeDurationMs,
    },
    surfaceCapabilities: meta.surfaceCapabilities,
    slotTopology: meta.slotTopology,
    controlPins: pack.controlPins,
    lightPins: pack.lightPins,
    darkPins: pack.darkPins,
  };
}

export const STYLE_KITS: Record<BuiltinStyleKitId, StyleKitDefinition> = {
  mio_fluid: buildStyleKitFromPack(fluidPack, {
    canvasThemeMode: "standard",
    chromeBlurTarget: "background_only",
    surfaceCapabilities: {
      defaultPresetId: "glass",
      supportedKinds: ["glass"],
    },
    slotTopology: {
      panel: { elevation: "subtle", translucency: "full" },
      card: { elevation: "card", translucency: "full" },
      float: { elevation: "float", translucency: "full" },
      inset: { elevation: "none", translucency: "opaque" },
      assistantBubble: { elevation: "card", translucency: "full" },
      userBubble: { elevation: "card", translucency: "full" },
      pill: { elevation: "pill", translucency: "full" },
      thinking: { elevation: "none", translucency: "opaque" },
      codeBlock: { elevation: "none", translucency: "opaque" },
    },
  }),
  mio_neumorphism: buildStyleKitFromPack(neumorphismPack, {
    canvasThemeMode: "monolith_base",
    chromeBlurTarget: "none",
    surfaceCapabilities: {
      defaultPresetId: "neumorphism",
      supportedKinds: ["monolith"],
    },
    slotTopology: {
      panel: { elevation: "subtle", translucency: "opaque" },
      card: { elevation: "card", translucency: "opaque" },
      float: { elevation: "float", translucency: "opaque" },
      inset: { elevation: "inset", translucency: "opaque" },
      assistantBubble: { elevation: "card", translucency: "opaque" },
      userBubble: { elevation: "card", translucency: "opaque" },
      pill: { elevation: "pill", translucency: "opaque" },
      thinking: { elevation: "inset", translucency: "opaque" },
      codeBlock: { elevation: "inset", translucency: "opaque" },
    },
  }),
  mio_liquid_glass: buildStyleKitFromPack(liquidGlassPack, {
    canvasThemeMode: "liquid_glass_oled",
    chromeBlurTarget: "live_content",
    surfaceCapabilities: {
      defaultPresetId: "liquid_glass",
      supportedKinds: ["liquid_glass"],
    },
    slotTopology: {
      panel: { elevation: "subtle", translucency: "full" },
      card: { elevation: "none", translucency: "opaque" },
      float: { elevation: "float", translucency: "full" },
      inset: { elevation: "inset", translucency: "opaque" },
      assistantBubble: { elevation: "card", translucency: "opaque" },
      userBubble: { elevation: "none", translucency: "opaque" },
      pill: { elevation: "pill", translucency: "full" },
      thinking: { elevation: "inset", translucency: "opaque" },
      codeBlock: { elevation: "inset", translucency: "opaque" },
    },
  }),
};

export const STYLE_KIT_LIST: readonly StyleKitDefinition[] = Object.values(STYLE_KITS);

const CUSTOM_STYLE_KITS = new Map<string, StyleKitDefinition>();

export interface StyleKitRegistryEvent {
  type: "register" | "unregister";
  id: string;
}

type StyleKitRegistryListener = (event: StyleKitRegistryEvent) => void;
const STYLE_KIT_REGISTRY_LISTENERS = new Set<StyleKitRegistryListener>();
let cachedAllStyleKits: readonly StyleKitDefinition[] = STYLE_KIT_LIST;
let isSyncingFromLegacyKit = false;

function rebuildAllStyleKitsSnapshot(): void {
  cachedAllStyleKits =
    CUSTOM_STYLE_KITS.size === 0
      ? STYLE_KIT_LIST
      : Object.freeze([...STYLE_KIT_LIST, ...CUSTOM_STYLE_KITS.values()]);
}

export function subscribeStyleKitRegistry(listener: StyleKitRegistryListener): () => void {
  STYLE_KIT_REGISTRY_LISTENERS.add(listener);
  return () => {
    STYLE_KIT_REGISTRY_LISTENERS.delete(listener);
  };
}

function notifyStyleKitRegistry(event: StyleKitRegistryEvent): void {
  for (const listener of STYLE_KIT_REGISTRY_LISTENERS) {
    try {
      listener(event);
    } catch {
      // 单个订阅方异常不得阻断其余视图同步
    }
  }
}

function adaptStylePackToStyleKit(pack: StylePack): StyleKitDefinition {
  const isMono = pack.suspensions.suspendWallpaper;
  const isLive = pack.chromeMeta.bleedsLiveContent;
  return buildStyleKitFromPack(pack, {
    canvasThemeMode: isMono ? "monolith_base" : isLive ? "liquid_glass_oled" : "standard",
    chromeBlurTarget: isLive ? "live_content" : isMono ? "none" : "background_only",
    surfaceCapabilities: isMono
      ? { defaultPresetId: "neumorphism", supportedKinds: ["monolith"] }
      : isLive
        ? { defaultPresetId: "liquid_glass", supportedKinds: ["liquid_glass"] }
        : { defaultPresetId: "glass", supportedKinds: ["glass"] },
    slotTopology: isMono
      ? STYLE_KITS.mio_neumorphism.slotTopology
      : isLive
        ? STYLE_KITS.mio_liquid_glass.slotTopology
        : STYLE_KITS.mio_fluid.slotTopology,
  });
}

function adaptStyleKitToStylePack(kit: StyleKitDefinition): StylePack {
  const defaultRecipe = defaultSurfaceRecipeForStyleKit(kit);
  const isMono = defaultRecipe.baseKind === "monolith" || kit.canvasThemeMode === "monolith_base";
  const isLg =
    defaultRecipe.baseKind === "liquid_glass" || kit.canvasThemeMode === "liquid_glass_oled";
  const basePack = isMono ? neumorphismPack : isLg ? liquidGlassPack : fluidPack;
  const shellPack =
    kit.shellVariant === "monolith_slab"
      ? neumorphismPack
      : kit.shellVariant === "floating_islands"
        ? liquidGlassPack
        : fluidPack;

  return {
    id: kit.id,
    label: kit.label,
    description: kit.description,
    tuningSchema: basePack.tuningSchema,
    suspensions: createPreferenceSuspensions({ suspendWallpaper: isMono }),
    chromeMeta: {
      topBarHeightPx: kit.chrome.topBarHeightPx,
      frameOuterRadiusPx: kit.chrome.frameOuterRadiusPx,
      bleedsLiveContent: kit.chromeBlurTarget === "live_content",
      shellVariant: kit.shellVariant,
    },
    tokens: {
      density: kit.density,
      radii: kit.radii,
      spacing: kit.spacing,
      icons: kit.icons,
      controls: kit.controls,
      overlays: kit.overlays,
      borders: kit.borders,
      typography: {
        fontFamily: basePack.tokens.typography.fontFamily,
        monoFontFamily: basePack.tokens.typography.monoFontFamily,
        scale: kit.typography,
      },
      motion: {
        paradigm: basePack.tokens.motion.paradigm,
        pressFeedback: basePack.tokens.motion.pressFeedback,
        popoverTransition: basePack.tokens.motion.popoverTransition,
        colorTransitionMs: basePack.tokens.motion.colorTransitionMs,
        easeOut: kit.motion.easeOut,
        pressDurationMs: kit.motion.pressDurationMs,
        pressScale: kit.motion.pressScale,
        viewFadeDurationMs: kit.motion.viewFadeDurationMs,
      },
      cornerCurve: kit.cornerCurve,
      groupCardVariant: kit.groupCardVariant,
    },
    controlPins: kit.controlPins,
    lightPins: kit.lightPins,
    darkPins: kit.darkPins,
    paletteTransform: (basePalette, isDark) => {
      const sem = resolveSemanticSurfaceVars(
        basePalette,
        isDark,
        isMono ? "monolith" : "ambient",
        kit.canvasThemeMode,
      );
      const packVars: CssPinMap = isMono
        ? buildMonolithCssVars(deriveMonolithPalette(basePalette, isDark))
        : isLg
          ? buildLiquidGlassCssVars(deriveLiquidGlassPalette(basePalette, isDark), isDark)
          : {};
      return { ...sem, packVars };
    },
    compileSurfaces: (_resolved, isDark, tuning) => {
      const recipe: SurfacePackRecipe = {
        ...defaultRecipe,
        opacity:
          typeof tuning.surface_opacity === "number"
            ? tuning.surface_opacity
            : typeof tuning.glass_opacity === "number"
              ? tuning.glass_opacity
              : defaultRecipe.opacity,
        blurPx:
          typeof tuning.surface_blur === "number"
            ? tuning.surface_blur
            : typeof tuning.glass_blur === "number"
              ? tuning.glass_blur
              : defaultRecipe.blurPx,
        borderOpacity:
          typeof tuning.border_strength === "number"
            ? tuning.border_strength
            : typeof tuning.rim_strength === "number"
              ? tuning.rim_strength
              : typeof tuning.bevel_strength === "number"
                ? tuning.bevel_strength
                : defaultRecipe.borderOpacity,
      };
      const composed = composeSurfacePack(buildSurfaceMaterialPack(recipe, isDark), kit);
      return {
        canvasMode: composed.canvasMode,
        frameBorder: composed.frameBorder,
        userBubbleFg: composed.userBubbleFg,
        userBubbleUsesAccentFill: composed.userBubbleUsesAccentFill,
        fallbackGrainOpacity: composed.fallbackGrainOpacity,
        slots: composed.slots,
      };
    },
    chrome: shellPack.chrome,
    PreviewCard: basePack.PreviewCard,
  };
}

// 双向同步：`registerStylePack` / `unregisterStylePack` 自动同步到过渡期 `StyleKit` 注册表
subscribeStylePackRegistry((event) => {
  if (event.type === "register") {
    if (!isSyncingFromLegacyKit) {
      const pack = resolveStylePack(event.id, getAllStylePacks());
      if (!isBuiltinStylePackId(pack.id)) {
        CUSTOM_STYLE_KITS.set(pack.id, adaptStylePackToStyleKit(pack));
        rebuildAllStyleKitsSnapshot();
      }
    }
    notifyStyleKitRegistry(event);
  } else {
    if (CUSTOM_STYLE_KITS.delete(event.id)) {
      rebuildAllStyleKitsSnapshot();
    }
    notifyStyleKitRegistry(event);
  }
});

export function isBuiltinStyleKitId(value: string | null | undefined): value is BuiltinStyleKitId {
  return typeof value === "string" && Object.prototype.hasOwnProperty.call(STYLE_KITS, value);
}

export function isStyleKitId(value: string | null | undefined): value is StyleKitId {
  return (
    typeof value === "string" &&
    (isBuiltinStyleKitId(value) || CUSTOM_STYLE_KITS.has(value))
  );
}

export function getAllStyleKits(): readonly StyleKitDefinition[] {
  return cachedAllStyleKits;
}

export function resolveStyleKit(
  id: string | null | undefined,
  extraKits?: readonly StyleKitDefinition[],
): StyleKitDefinition {
  if (typeof id === "string" && id) {
    if (isBuiltinStyleKitId(id)) return STYLE_KITS[id];
    const registered = CUSTOM_STYLE_KITS.get(id);
    if (registered) return registered;
    const extra = extraKits?.find((k) => k.id === id);
    if (extra) return extra;
  }
  return STYLE_KITS[DEFAULT_STYLE_KIT_ID];
}

/** 运行期动态注册自定义/用户导入的 `StyleKitDefinition`（经语法安全校验并双向同步至 `StylePackRegistry`）。 */
export function registerStyleKit(kit: StyleKitDefinition): void {
  if (!isSyntacticallySafeStyleKitId(kit.id)) return;
  const id = kit.id.trim();
  if (isBuiltinStyleKitId(id)) return;
  const normalized = id === kit.id ? kit : { ...kit, id };
  CUSTOM_STYLE_KITS.set(id, normalized);
  rebuildAllStyleKitsSnapshot();
  isSyncingFromLegacyKit = true;
  try {
    registerStylePack(adaptStyleKitToStylePack(normalized));
  } finally {
    isSyncingFromLegacyKit = false;
  }
}

export function unregisterStyleKit(id: string): void {
  const existedInKits = CUSTOM_STYLE_KITS.delete(id);
  if (existedInKits) {
    rebuildAllStyleKitsSnapshot();
  }
  unregisterStylePack(id);
}

/** 获取指定 UI 风格的出厂默认表面材质配方。 */
export function defaultSurfaceRecipeForStyleKit(kit: StyleKitDefinition): SurfacePackRecipe {
  const found = BUILTIN_SURFACE_RECIPES.find((r) => r.id === kit.surfaceCapabilities.defaultPresetId);
  return { ...(found ?? BUILTIN_SURFACE_RECIPES[0]) };
}

/**
 * 切换当前激活 UI 风格：
 * - 内置风格的几何、动效与明暗引脚由静态 CSS 规则按 `:root[data-style-kit="..."]` 原生级联接管；
 * - 动态注册或瞬时自定义风格自动向 `<head>` 注入同等优先级的规则表，保持 `documentElement.style` 零几何污染。
 */
export function applyStyleKitToDocument(kit: StyleKitDefinition) {
  const root = document.documentElement;
  if (!isBuiltinStyleKitId(kit.id)) {
    syncDynamicStylePackSheet(kit);
  }
  root.dataset.styleKit = kit.id;
  root.dataset.shellVariant = kit.shellVariant;
  root.dataset.groupCard = kit.groupCardVariant;
  root.dataset.cornerCurve = kit.cornerCurve;
  root.dataset.canvasTheme = kit.canvasThemeMode;
  root.dataset.chromeBlur = kit.chromeBlurTarget;
  syncActiveStylePackRef(resolveStylePack(kit.id));
}
