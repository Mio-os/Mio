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

export type StyleKitId = "mio_fluid";
export type ShellVariant = "folder_frame";
export type SlotElevation = "none" | "subtle" | "card" | "float" | "pill";
export type SlotTranslucency = "full" | "opaque";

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
  chrome: StyleKitChrome;
  radii: StyleKitRadii;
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
    chrome: {
      topBarHeightPx: TOP_BAR_HEIGHT_PX,
      frameOuterRadiusPx: FRAME_OUTER_RADIUS_PX,
    },
    radii: {
      xs: 6,
      sm: 9,
      md: 12,
      lg: 16,
      xl: 20,
      pill: 9999,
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

/** 将骨相几何与动效刻度编译派发为 `:root` CSS 变量，全站原语即时响应。 */
export function applyStyleKitToDocument(kit: StyleKitDefinition) {
  const root = document.documentElement;
  root.dataset.styleKit = kit.id;
  root.dataset.shellVariant = kit.shellVariant;

  root.style.setProperty("--mio-top-bar-inset", `${kit.chrome.topBarHeightPx}px`);
  root.style.setProperty("--mio-frame-outer-radius", `${kit.chrome.frameOuterRadiusPx}px`);

  root.style.setProperty("--mio-radius-xs", `${kit.radii.xs}px`);
  root.style.setProperty("--mio-radius-sm", `${kit.radii.sm}px`);
  root.style.setProperty("--mio-radius-md", `${kit.radii.md}px`);
  root.style.setProperty("--mio-radius-lg", `${kit.radii.lg}px`);
  root.style.setProperty("--mio-radius-xl", `${kit.radii.xl}px`);
  root.style.setProperty("--mio-radius-pill", `${kit.radii.pill}px`);

  root.style.setProperty("--mio-ease-out", kit.motion.easeOut);
  root.style.setProperty("--mio-press-duration", `${kit.motion.pressDurationMs}ms`);
  root.style.setProperty("--mio-press-scale", String(kit.motion.pressScale));
  root.style.setProperty("--mio-view-fade-duration", `${kit.motion.viewFadeDurationMs}ms`);
}
