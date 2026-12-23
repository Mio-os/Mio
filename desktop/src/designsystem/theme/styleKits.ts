import { FRAME_OUTER_RADIUS_PX, TOP_BAR_HEIGHT_PX } from "./layers";
import {
  BUILTIN_SURFACE_RECIPES,
  type BuiltinSurfacePackId,
  type SurfaceBaseKind,
  type SurfacePackRecipe,
  type SurfaceSlot,
} from "./surfaceEngine";

/**
 * 桌面端全局界面骨相（StyleKit）唯一注册表（三层正交架构第 1 层：骨相 × 面料 × 色彩）：
 * 骨相负责窗口外壳形态、圆角刻度、动效物理参数与 9 个表面槽位的空间光影拓扑（浮空层级 + 透光权限）；
 * 严禁在此混入色彩值、光学模糊/颗粒配方或 `shell/` 实现组件（保持 `designsystem/` 零逆向依赖）。
 */

export type StyleKitId = "mio_fluid" | "mio_neumorphism" | "mio_liquid_glass";
export type ShellVariant = "folder_frame" | "monolith_slab" | "floating_islands";
export type SlotElevation = "none" | "inset" | "subtle" | "card" | "float" | "pill";
export type SlotTranslucency = "full" | "opaque";
export type GroupCardVariant = "split" | "single_etched" | "single_hairline_inset";
export type CornerCurve = "circular" | "squircle";
export type CanvasThemeMode = "standard" | "monolith_base" | "liquid_glass_oled";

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
}

export const DEFAULT_STYLE_KIT_ID: StyleKitId = "mio_fluid";

export const STYLE_KITS: Record<StyleKitId, StyleKitDefinition> = {
  mio_fluid: {
    id: "mio_fluid",
    label: "Mio 流体画框",
    description: "异形 S 曲线双凸耳画框、20px 柔和圆角与悬浮层级卡片",
    shellVariant: "folder_frame",
    groupCardVariant: "split",
    cornerCurve: "circular",
    canvasThemeMode: "standard",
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
    label: "iOS 液态玻璃",
    description: "无色光学水晶悬浮岛、超椭圆连续圆角、0.5px 缩进发丝线与高对比内容层",
    shellVariant: "floating_islands",
    groupCardVariant: "single_hairline_inset",
    cornerCurve: "squircle",
    canvasThemeMode: "liquid_glass_oled",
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
      hairline: 1,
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

export function isStyleKitId(value: string | null | undefined): value is StyleKitId {
  return typeof value === "string" && value in STYLE_KITS;
}

export function resolveStyleKit(id: string | null | undefined): StyleKitDefinition {
  if (isStyleKitId(id)) return STYLE_KITS[id];
  return STYLE_KITS[DEFAULT_STYLE_KIT_ID];
}

/** 获取指定 UI 风格的出厂默认表面材质配方。 */
export function defaultSurfaceRecipeForStyleKit(kit: StyleKitDefinition): SurfacePackRecipe {
  const found = BUILTIN_SURFACE_RECIPES.find((r) => r.id === kit.surfaceCapabilities.defaultPresetId);
  return { ...(found ?? BUILTIN_SURFACE_RECIPES[0]) };
}

/**
 * 切换当前激活 UI 风格：
 * 内置风格的 G1~G7 几何与动效槽位全部由 `kits/<style-kit>.css` 通过 `:root[data-style-kit="..."]` 原生级联接管，
 * 此处仅切换 DOM 属性（零闪烁、零主线程批量写 style），新增风格时只增补 CSS 槽位文件即可整站生效。
 */
export function applyStyleKitToDocument(kit: StyleKitDefinition) {
  const root = document.documentElement;
  root.dataset.styleKit = kit.id;
  root.dataset.shellVariant = kit.shellVariant;
  root.dataset.groupCard = kit.groupCardVariant;
  root.dataset.cornerCurve = kit.cornerCurve;
  root.dataset.canvasTheme = kit.canvasThemeMode;
}
