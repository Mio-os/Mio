import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "./layers";
import { buildStyleKitCssRule, isSafeStyleKitCssValue } from "./styleKitCssCompiler";
import {
  BUILTIN_SURFACE_RECIPES,
  type BuiltinSurfacePackId,
  type SurfaceBaseKind,
  type SurfacePackRecipe,
  type SurfaceSlot,
} from "./surfaceEngine";

export { buildStyleKitCssRule, isSafeStyleKitCssValue };

/**
 * 桌面端全局界面骨相（StyleKit）唯一注册表（三层正交架构第 1 层：骨相 × 面料 × 色彩）：
 * 骨相负责窗口外壳形态、圆角刻度、动效物理参数与 9 个表面槽位的空间光影拓扑（浮空层级 + 透光权限）；
 * 严禁在此混入色彩值、光学模糊/颗粒配方或 `shell/` 实现组件（保持 `designsystem/` 零逆向依赖）。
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

/** 该 UI 风格所支持的表面材质契约（不同风格各自声明默认材质与允许微调的基底类型）。 */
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
  controlPins?: Readonly<Record<`--mio-${string}`, string>>;
}

export const DEFAULT_STYLE_KIT_ID: BuiltinStyleKitId = "mio_fluid";

export const STYLE_KITS: Record<BuiltinStyleKitId, StyleKitDefinition> = {
  mio_fluid: {
    id: "mio_fluid",
    label: "Mio 流体画框",
    description: "异形 S 曲线双凸耳画框、20px 柔和圆角与悬浮层级卡片",
    shellVariant: "folder_frame",
    groupCardVariant: "split",
    cornerCurve: "circular",
    canvasThemeMode: "standard",
    chromeBlurTarget: "background_only",
    density: 1,
    chrome: {
      topBarHeightPx: TOP_BAR_HEIGHT_PX,
      frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    },
    typography: {
      "2xs": 10.5,
      xs: 11.5,
      sm: 12.5,
      base: 13,
      md: 14.5,
      lg: 16,
      xl: 20,
      "2xl": 24,
    },
    radii: {
      xs: 6,
      sm: 9,
      md: 12,
      lg: 16,
      xl: 20,
      pill: 9999,
    },
    spacing: {
      "2xs": 2,
      xs: 4,
      sm: 6,
      md: 8,
      compact: 10,
      base: 12,
      lg: 16,
      xl: 20,
      "2xl": 24,
    },
    icons: {
      xs: 14,
      sm: 16,
      md: 18,
      lg: 20,
      xl: 22,
    },
    controls: {
      xs: 28,
      sm: 32,
      md: 36,
      lg: 40,
    },
    overlays: {
      dialogIdealSm: 376,
      dialogIdealMd: 460,
      dialogIdealLg: 600,
      dialogIdealMaxH: 720,
      popoverIdealSm: 260,
      popoverIdealMd: 300,
      popoverIdealLg: 360,
      popoverIdealMaxH: 420,
    },
    borders: {
      hairline: 1,
      strong: 2,
    },
    motion: {
      easeOut: "cubic-bezier(0.23, 1, 0.32, 1)",
      pressDurationMs: 160,
      pressScale: 0.97,
      viewFadeDurationMs: 165,
    },
    surfaceCapabilities: {
      defaultPresetId: "glass",
      supportedKinds: ["glass", "grain", "solid"],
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
  },
  mio_neumorphism: {
    id: "mio_neumorphism",
    label: "纯新拟态",
    description: "同色一体哑光母板、双影微浮雕、2px 物理蚀刻缝与 5px 指示灯",
    shellVariant: "monolith_slab",
    groupCardVariant: "single_etched",
    cornerCurve: "circular",
    canvasThemeMode: "monolith_base",
    chromeBlurTarget: "none",
    density: 1.08,
    chrome: {
      topBarHeightPx: TOP_BAR_HEIGHT_PX,
      frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    },
    typography: {
      "2xs": 10.5,
      xs: 11.5,
      sm: 12.5,
      base: 13,
      md: 14.5,
      lg: 16,
      xl: 20,
      "2xl": 24,
    },
    radii: {
      xs: 10,
      sm: 12,
      md: 15,
      lg: 18,
      xl: 20,
      pill: 9999,
    },
    spacing: {
      "2xs": 2,
      xs: 4,
      sm: 7,
      md: 9,
      compact: 11,
      base: 14,
      lg: 18,
      xl: 22,
      "2xl": 26,
    },
    icons: {
      xs: 14,
      sm: 16,
      md: 18,
      lg: 20,
      xl: 22,
    },
    controls: {
      xs: 28,
      sm: 34,
      md: 38,
      lg: 42,
    },
    overlays: {
      dialogIdealSm: 384,
      dialogIdealMd: 468,
      dialogIdealLg: 608,
      dialogIdealMaxH: 720,
      popoverIdealSm: 264,
      popoverIdealMd: 308,
      popoverIdealLg: 368,
      popoverIdealMaxH: 420,
    },
    borders: {
      hairline: 1,
      strong: 2,
    },
    motion: {
      easeOut: "cubic-bezier(0.23, 1, 0.32, 1)",
      pressDurationMs: 135,
      pressScale: 0.985,
      viewFadeDurationMs: 150,
    },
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
  },
  mio_liquid_glass: {
    id: "mio_liquid_glass",
    label: "液态玻璃",
    description: "无色光学水晶悬浮岛、超椭圆连续圆角、0.5px 缩进发丝线与高对比内容层",
    shellVariant: "floating_islands",
    groupCardVariant: "single_hairline_inset",
    cornerCurve: "squircle",
    canvasThemeMode: "liquid_glass_oled",
    chromeBlurTarget: "live_content",
    density: 0.96,
    chrome: {
      topBarHeightPx: 52,
      frameOuterRadiusPx: 18,
    },
    typography: {
      "2xs": 10.5,
      xs: 11.5,
      sm: 12.5,
      base: 13,
      md: 14.5,
      lg: 16,
      xl: 20,
      "2xl": 24,
    },
    radii: {
      xs: 6,
      sm: 10,
      md: 13,
      lg: 16,
      xl: 18,
      pill: 9999,
    },
    spacing: {
      "2xs": 2,
      xs: 4,
      sm: 6,
      md: 8,
      compact: 10,
      base: 12,
      lg: 16,
      xl: 20,
      "2xl": 24,
    },
    icons: {
      xs: 14,
      sm: 16,
      md: 18,
      lg: 20,
      xl: 22,
    },
    controls: {
      xs: 28,
      sm: 32,
      md: 36,
      lg: 40,
    },
    overlays: {
      dialogIdealSm: 376,
      dialogIdealMd: 460,
      dialogIdealLg: 600,
      dialogIdealMaxH: 720,
      popoverIdealSm: 260,
      popoverIdealMd: 300,
      popoverIdealLg: 360,
      popoverIdealMaxH: 420,
    },
    borders: {
      hairline: 0.5,
      strong: 2,
    },
    motion: {
      easeOut: "cubic-bezier(0.22, 1, 0.36, 1)",
      pressDurationMs: 140,
      pressScale: 0.97,
      viewFadeDurationMs: 160,
    },
    surfaceCapabilities: {
      defaultPresetId: "liquid_glass",
      supportedKinds: ["liquid_glass", "glass", "solid"],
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
  },
};

export const STYLE_KIT_LIST: readonly StyleKitDefinition[] = Object.values(STYLE_KITS);

const CUSTOM_STYLE_KITS = new Map<string, StyleKitDefinition>();
const DYNAMIC_STYLE_ELEMENT_ID = "mio-dynamic-style-kits";

export interface StyleKitRegistryEvent {
  type: "register" | "unregister";
  id: string;
}

type StyleKitRegistryListener = (event: StyleKitRegistryEvent) => void;
const STYLE_KIT_REGISTRY_LISTENERS = new Set<StyleKitRegistryListener>();
let cachedAllStyleKits: readonly StyleKitDefinition[] = STYLE_KIT_LIST;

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

function syncDynamicStyleKitSheet(transientKit?: StyleKitDefinition) {
  if (typeof document === "undefined" || !document.head) return;
  const rules: string[] = [];
  for (const kit of CUSTOM_STYLE_KITS.values()) {
    rules.push(buildStyleKitCssRule(kit));
  }
  if (
    transientKit &&
    !isBuiltinStyleKitId(transientKit.id) &&
    !CUSTOM_STYLE_KITS.has(transientKit.id)
  ) {
    rules.push(buildStyleKitCssRule(transientKit));
  }
  const existing = document.getElementById(DYNAMIC_STYLE_ELEMENT_ID) as HTMLStyleElement | null;
  if (rules.length === 0) {
    existing?.remove();
    return;
  }
  const el = existing ?? document.createElement("style");
  if (!existing) {
    el.id = DYNAMIC_STYLE_ELEMENT_ID;
    document.head.appendChild(el);
  }
  const cssText = rules.join("\n\n");
  if (el.textContent !== cssText) {
    el.textContent = cssText;
  }
}

/** 运行期动态注册自定义/用户导入的 `StyleKitDefinition`（无需新建静态 `kits/<id>.css` 文件即可整站生效）。 */
export function registerStyleKit(kit: StyleKitDefinition): void {
  const id = typeof kit.id === "string" ? kit.id.trim() : "";
  if (!id || isBuiltinStyleKitId(id) || /[\x00-\x1f\x7f]/.test(id)) return;
  const normalized = id === kit.id ? kit : { ...kit, id };
  CUSTOM_STYLE_KITS.set(id, normalized);
  rebuildAllStyleKitsSnapshot();
  syncDynamicStyleKitSheet();
  notifyStyleKitRegistry({ type: "register", id });
}

export function unregisterStyleKit(id: string): void {
  if (!CUSTOM_STYLE_KITS.delete(id)) return;
  rebuildAllStyleKitsSnapshot();
  syncDynamicStyleKitSheet();
  if (typeof document !== "undefined" && document.documentElement.dataset.styleKit === id) {
    applyStyleKitToDocument(STYLE_KITS[DEFAULT_STYLE_KIT_ID]);
  }
  notifyStyleKitRegistry({ type: "unregister", id });
}

/** 获取指定 UI 风格的出厂默认表面材质配方。 */
export function defaultSurfaceRecipeForStyleKit(kit: StyleKitDefinition): SurfacePackRecipe {
  const found = BUILTIN_SURFACE_RECIPES.find((r) => r.id === kit.surfaceCapabilities.defaultPresetId);
  return { ...(found ?? BUILTIN_SURFACE_RECIPES[0]) };
}

/**
 * 切换当前激活 UI 风格：
 * - 内置风格的 G1~G7 几何与动效槽位由 `kits/<style-kit>.css` 通过 `:root[data-style-kit="..."]` 原生级联接管；
 * - 动态注册或合成的用户自定义风格自动向 `<head>` 注入同等优先级的 `:root[data-style-kit="..."]` 规则表，
 *   始终保持 `documentElement.style` 零内联覆写污染。
 */
export function applyStyleKitToDocument(kit: StyleKitDefinition) {
  const root = document.documentElement;
  if (!isBuiltinStyleKitId(kit.id)) {
    syncDynamicStyleKitSheet(kit);
  }
  root.dataset.styleKit = kit.id;
  root.dataset.shellVariant = kit.shellVariant;
  root.dataset.groupCard = kit.groupCardVariant;
  root.dataset.cornerCurve = kit.cornerCurve;
  root.dataset.canvasTheme = kit.canvasThemeMode;
  root.dataset.chromeBlur = kit.chromeBlurTarget;
}
