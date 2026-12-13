import type { SurfaceStyle } from "./presets";

/**
 * 桌面端全局材质槽位（演化自安卓 `client:designsystem/.../SurfaceSpecPacks.kt`）：
 * 全站所有面板、卡片、气泡、弹窗与内嵌凹槽严禁私写背景色/模糊度，一律按语义认领唯一槽位。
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

/** 可序列化单槽材质说明书（为后续用户自定义「材质包」预留纯数据契约）。 */
export interface SurfaceSlotSpec {
  /** 背景配方（纯色/混色 CSS 或渐变 CSS，支持未来图片贴图扩展） */
  bg: string;
  /** 高斯模糊半径（px；内嵌槽一律 0，严格遵守嵌套不叠双层毛玻璃原则） */
  blurPx: number;
  /** 饱和度增强百分比（仅 blurPx > 0 时生效） */
  saturatePct?: number;
  /** 1px 发丝描边色 */
  border: string;
  /** 物理光影层次 */
  shadow: string;
  /** 纸纹细颗粒叠层透明度（0 表示不启用） */
  grainOpacity: number;
}

export interface SurfacePack {
  id: string;
  label: string;
  /** 异形画框外壳外轮廓 1px 描边色（由材质引擎统一派发，外壳不再私写硬编码描边） */
  frameBorder: string;
  slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}

const SHADOW_NONE = "none";
/** 常驻贴边侧栏专用：仅留顶部发丝高光，零外部黑灰重阴影（杜绝侧栏右侧/右下角外溢脏边） */
const SHADOW_PANEL = "var(--mio-highlight-top)";
const SHADOW_CARD = "var(--mio-highlight-top), var(--mio-shadow-card)";
const SHADOW_FLOAT = "var(--mio-highlight-top), var(--mio-shadow-float)";
const SHADOW_PILL = "var(--mio-highlight-top), 0 2px 10px -2px rgba(20, 18, 15, 0.08)";

/** 构建三套内置全局材质包（毛玻璃 Glass / 细颗粒 Grain / 极简纯色 Clean）。 */
export function resolveSurfacePack(mode: SurfaceStyle, isDark: boolean): SurfacePack {
  const glassStroke = isDark
    ? "rgba(255, 255, 255, 0.085)"
    : "color-mix(in srgb, var(--mio-border) 78%, transparent)";
  const softStroke = isDark
    ? "rgba(255, 255, 255, 0.055)"
    : "color-mix(in srgb, var(--mio-border) 72%, transparent)";
  const solidStroke = isDark
    ? "rgba(255, 255, 255, 0.075)"
    : "color-mix(in srgb, var(--mio-border) 86%, transparent)";

  if (mode === "clean") {
    const cardBg = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
    return {
      id: "clean",
      label: "极简纯色",
      frameBorder: solidStroke,
      slots: {
        panel: { bg: "var(--mio-surface-low)", blurPx: 0, border: solidStroke, shadow: SHADOW_PANEL, grainOpacity: 0 },
        card: { bg: cardBg, blurPx: 0, border: solidStroke, shadow: SHADOW_CARD, grainOpacity: 0 },
        float: { bg: "var(--mio-surface)", blurPx: 0, border: solidStroke, shadow: SHADOW_FLOAT, grainOpacity: 0 },
        inset: { bg: "var(--mio-surface-container)", blurPx: 0, border: solidStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
        assistantBubble: { bg: "var(--mio-assistant-bubble)", blurPx: 0, border: solidStroke, shadow: SHADOW_CARD, grainOpacity: 0 },
        userBubble: { bg: "var(--mio-user-bubble)", blurPx: 0, border: "color-mix(in srgb, var(--mio-accent) 18%, transparent)", shadow: SHADOW_CARD, grainOpacity: 0 },
        pill: { bg: "var(--mio-surface-elevated)", blurPx: 0, border: solidStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
        thinking: { bg: "var(--mio-surface-low)", blurPx: 0, border: solidStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
        codeBlock: { bg: "var(--mio-surface-low)", blurPx: 0, border: solidStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
      },
    };
  }

  if (mode === "grain") {
    const grain = isDark ? 0.036 : 0.026;
    const baseSurface = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
    return {
      id: "grain",
      label: "细颗粒",
      frameBorder: softStroke,
      slots: {
        panel: { bg: `color-mix(in srgb, ${baseSurface} 92%, transparent)`, blurPx: 0, border: softStroke, shadow: SHADOW_PANEL, grainOpacity: grain },
        card: { bg: `color-mix(in srgb, ${baseSurface} 94%, transparent)`, blurPx: 0, border: softStroke, shadow: SHADOW_CARD, grainOpacity: grain },
        float: { bg: `color-mix(in srgb, var(--mio-surface) 96%, transparent)`, blurPx: 0, border: softStroke, shadow: SHADOW_FLOAT, grainOpacity: grain },
        inset: { bg: "color-mix(in srgb, var(--mio-surface-container) 78%, transparent)", blurPx: 0, border: softStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
        assistantBubble: { bg: `color-mix(in srgb, var(--mio-assistant-bubble) 94%, transparent)`, blurPx: 0, border: softStroke, shadow: SHADOW_CARD, grainOpacity: grain },
        userBubble: { bg: "color-mix(in srgb, var(--mio-user-bubble) 94%, transparent)", blurPx: 0, border: "color-mix(in srgb, var(--mio-accent) 22%, transparent)", shadow: SHADOW_CARD, grainOpacity: grain },
        pill: { bg: "color-mix(in srgb, var(--mio-surface-container) 92%, transparent)", blurPx: 0, border: softStroke, shadow: SHADOW_PILL, grainOpacity: 0 },
        thinking: { bg: "color-mix(in srgb, var(--mio-surface-low) 88%, transparent)", blurPx: 0, border: softStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
        codeBlock: { bg: "color-mix(in srgb, var(--mio-surface-low) 90%, transparent)", blurPx: 0, border: softStroke, shadow: SHADOW_NONE, grainOpacity: 0 },
      },
    };
  }

  // 默认：全局统一毛玻璃材质包（侧栏、卡片、气泡、弹窗同属一套分层通透琉璃体系）
  const glassBase = isDark ? "var(--mio-surface-container)" : "var(--mio-surface)";
  const glassHigh = isDark ? "var(--mio-surface)" : "var(--mio-surface)";
  return {
    id: "glass",
    label: "毛玻璃",
    frameBorder: glassStroke,
    slots: {
      panel: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 56 : 62}%, transparent)`,
        blurPx: 24,
        saturatePct: 160,
        border: glassStroke,
        shadow: SHADOW_PANEL,
        grainOpacity: 0,
      },
      card: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 64 : 70}%, transparent)`,
        blurPx: 20,
        saturatePct: 150,
        border: glassStroke,
        shadow: SHADOW_CARD,
        grainOpacity: 0,
      },
      float: {
        bg: `color-mix(in srgb, ${glassHigh} ${isDark ? 78 : 82}%, transparent)`,
        blurPx: 26,
        saturatePct: 165,
        border: glassStroke,
        shadow: SHADOW_FLOAT,
        grainOpacity: 0,
      },
      inset: {
        bg: `color-mix(in srgb, var(--mio-bg) ${isDark ? 36 : 46}%, transparent)`,
        blurPx: 0,
        border: softStroke,
        shadow: SHADOW_NONE,
        grainOpacity: 0,
      },
      assistantBubble: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 66 : 74}%, transparent)`,
        blurPx: 18,
        saturatePct: 148,
        border: glassStroke,
        shadow: SHADOW_CARD,
        grainOpacity: 0,
      },
      userBubble: {
        bg: `color-mix(in srgb, var(--mio-user-bubble) ${isDark ? 78 : 84}%, transparent)`,
        blurPx: 14,
        saturatePct: 150,
        border: "color-mix(in srgb, var(--mio-accent) 26%, transparent)",
        shadow: SHADOW_CARD,
        grainOpacity: 0,
      },
      pill: {
        bg: `color-mix(in srgb, ${glassBase} ${isDark ? 72 : 78}%, transparent)`,
        blurPx: 16,
        saturatePct: 145,
        border: glassStroke,
        shadow: SHADOW_PILL,
        grainOpacity: 0,
      },
      thinking: {
        bg: `color-mix(in srgb, var(--mio-surface-low) ${isDark ? 48 : 56}%, transparent)`,
        blurPx: 0,
        border: softStroke,
        shadow: SHADOW_NONE,
        grainOpacity: 0,
      },
      codeBlock: {
        bg: `color-mix(in srgb, var(--mio-bg) ${isDark ? 52 : 60}%, transparent)`,
        blurPx: 0,
        border: softStroke,
        shadow: SHADOW_NONE,
        grainOpacity: 0,
      },
    },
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

/** 将材质包一次性编译派发为 `:root` CSS 变量，全站组件零重渲染即时换装。 */
export function applySurfacePackToDocument(mode: SurfaceStyle, isDark: boolean) {
  const root = document.documentElement;
  const pack = resolveSurfacePack(mode, isDark);
  root.dataset.surfacePack = pack.id;
  root.style.setProperty("--mio-frame-border", pack.frameBorder);

  for (const slot of SURFACE_SLOTS) {
    const spec = pack.slots[slot];
    const key = CSS_SLOT_KEYS[slot];
    const backdrop =
      spec.blurPx > 0
        ? `blur(${spec.blurPx}px) saturate(${spec.saturatePct ?? 150}%)`
        : "none";
    root.style.setProperty(`--mio-slot-${key}-bg`, spec.bg);
    root.style.setProperty(`--mio-slot-${key}-backdrop`, backdrop);
    root.style.setProperty(`--mio-slot-${key}-border`, spec.border);
    root.style.setProperty(`--mio-slot-${key}-shadow`, spec.shadow);
    root.style.setProperty(`--mio-slot-${key}-grain`, String(spec.grainOpacity));
  }
}
