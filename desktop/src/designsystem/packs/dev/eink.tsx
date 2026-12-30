import { useMemo, type CSSProperties } from "react";
import type { BaseColorInput } from "../../core/colorCatalog";
import {
  buildSolidInkSlots,
  createPreferenceSuspensions,
  type CompiledPackSurface,
  type CssPinMap,
  type ResolvedStyleColors,
  type StylePack,
  type StylePackPreviewProps,
} from "../../core/stylePack";
import {
  readBooleanTuning,
  sanitizeTuningValues,
  type StyleTuningSchema,
  type StyleTuningValues,
} from "../../core/styleTuning";
import type { SurfaceSlotSpec } from "../../core/surfaceEngine";

/**
 * Dev 试金石风格包 #2：`dev_eink`（电子墨水屏 · `ColorPolicy: "locked"` · 纯 TS/TSX 零静态 CSS）：
 * - 全色板明/暗双模式与 `contrast_boost = false/true` 均采用确定性纯灰阶常量（严格 `R === G === B`），
 *   彻底独立于外部色源输入（切换任意种子色或墨水包均字节恒等）；
 * - `motion.paradigm = "instant"`（0ms 零动画、`colorTransitionMs = 0`）；
 * - 全部冲突外置特效非破坏性暂挂（壁纸 / 墨水包 / 头像涌动 / 消息气泡 / 颜色过渡）；
 * - 仅在 `vite dev` / Vitest 中通过异步桥接加载，生产构建物理 0 字节裁剪。
 */

const EINK_UI_FONT_STACK = '"Georgia", "Noto Serif SC", "Songti SC", "Times New Roman", serif';
const EINK_MONO_FONT_STACK = '"Cascadia Mono", "Consolas", ui-monospace, monospace';

export const EINK_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "boolean",
    key: "contrast_boost",
    label: "高对比墨水增强",
    description: "将纸底与描边推向极致黑白对比度，适合电子墨水阅读视角",
    defaultValue: false,
  },
] as const;

export function resolveEinkColors(
  baseInput: BaseColorInput,
  rawTuning: StyleTuningValues,
): ResolvedStyleColors {
  const { isDark } = baseInput;
  const tuning = sanitizeTuningValues(EINK_TUNING_SCHEMA, rawTuning);
  const contrastBoost = readBooleanTuning(tuning, "contrast_boost", false);

  if (isDark) {
    const bg = contrastBoost ? "#000000" : "#0F0F0F";
    const surface = contrastBoost ? "#0A0A0A" : "#181818";
    const surfaceLow = contrastBoost ? "#050505" : "#131313";
    const surfaceContainer = contrastBoost ? "#141414" : "#202020";
    const surfaceElevated = contrastBoost ? "#1E1E1E" : "#292929";
    const border = contrastBoost ? "#FFFFFF" : "#A6A6A6";
    const ink = contrastBoost ? "#FFFFFF" : "#EAEAEA";
    const muted = contrastBoost ? "#CCCCCC" : "#A8A8A8";
    const accent = contrastBoost ? "#FFFFFF" : "#D9D9D9";
    const accentFg = "#000000";
    const accentSoft = contrastBoost ? "#242424" : "#2E2E2E";
    const danger = contrastBoost ? "#F0F0F0" : "#D4D4D4";
    const dangerSoft = contrastBoost ? "#1C1C1C" : "#262626";
    const success = contrastBoost ? "#E0E0E0" : "#C4C4C4";

    return {
      bg,
      surface,
      surfaceLow,
      surfaceContainer,
      surfaceElevated,
      border,
      outline: border,
      text: ink,
      textMuted: muted,
      accent,
      accentFg,
      accentSoft,
      accentSoftFg: ink,
      userBubble: surfaceContainer,
      userBubbleFg: ink,
      assistantBubble: surface,
      danger,
      dangerFg: accentFg,
      dangerSoft,
      success,
      scrim: "rgba(0, 0, 0, 0.65)",
      ambientGradientScrim: "rgba(0, 0, 0, 0.4)",
      ambientImageScrim: "rgba(0, 0, 0, 0.45)",
      switchThumb: accentFg,
      swatchRing: border,
      swatchInkFg: "#FFFFFF",
      previewScrim: "rgba(255, 255, 255, 0.1)",
      folderTrough: bg,
      flow: {
        active: ink,
        wait: muted,
        thinking: muted,
        subagent: ink,
        pinActiveShadow: "none",
      },
      ink: buildSolidInkSlots(ink, muted),
      codeHighlight: {
        fg: ink,
        comment: contrastBoost ? "#A8A8A8" : "#8F8F8F",
        keyword: contrastBoost ? "#FFFFFF" : "#F5F5F5",
        string: contrastBoost ? "#E0E0E0" : "#D4D4D4",
        number: contrastBoost ? "#EDEDED" : "#DCDCDC",
        function: contrastBoost ? "#F5F5F5" : "#E5E5E5",
        type: contrastBoost ? "#DCDCDC" : "#CCCCCC",
        operator: contrastBoost ? "#D0D0D0" : "#BDBDBD",
        punctuation: muted,
        property: contrastBoost ? "#EAEAEA" : "#D8D8D8",
        tag: contrastBoost ? "#FFFFFF" : "#EFEFEF",
        link: contrastBoost ? "#F0F0F0" : "#E0E0E0",
      },
      packVars: {
        "--mio-pack-eink-paper": bg,
        "--mio-pack-eink-surface": surface,
        "--mio-pack-eink-border": border,
        "--mio-pack-eink-ink": ink,
        "--mio-pack-eink-accent": accent,
        "--mio-pack-eink-accent-fg": accentFg,
      },
    };
  }

  const bg = contrastBoost ? "#FFFFFF" : "#F6F6F6";
  const surface = contrastBoost ? "#FFFFFF" : "#FAFAFA";
  const surfaceLow = contrastBoost ? "#F7F7F7" : "#F0F0F0";
  const surfaceContainer = contrastBoost ? "#EFEFEF" : "#E8E8E8";
  const surfaceElevated = contrastBoost ? "#E4E4E4" : "#DFDFDF";
  const border = contrastBoost ? "#000000" : "#5C5C5C";
  const ink = contrastBoost ? "#000000" : "#1A1A1A";
  const muted = contrastBoost ? "#2E2E2E" : "#555555";
  const accent = contrastBoost ? "#000000" : "#222222";
  const accentFg = "#FFFFFF";
  const accentSoft = contrastBoost ? "#E0E0E0" : "#E6E6E6";
  const danger = contrastBoost ? "#141414" : "#2B2B2B";
  const dangerSoft = contrastBoost ? "#E8E8E8" : "#ECECEC";
  const success = contrastBoost ? "#222222" : "#3B3B3B";

  return {
    bg,
    surface,
    surfaceLow,
    surfaceContainer,
    surfaceElevated,
    border,
    outline: border,
    text: ink,
    textMuted: muted,
    accent,
    accentFg,
    accentSoft,
    accentSoftFg: ink,
    userBubble: surfaceContainer,
    userBubbleFg: ink,
    assistantBubble: surface,
    danger,
    dangerFg: accentFg,
    dangerSoft,
    success,
    scrim: "rgba(0, 0, 0, 0.35)",
    ambientGradientScrim: "rgba(0, 0, 0, 0.16)",
    ambientImageScrim: "rgba(0, 0, 0, 0.2)",
    switchThumb: accentFg,
    swatchRing: border,
    swatchInkFg: "#FFFFFF",
    previewScrim: "rgba(0, 0, 0, 0.08)",
    folderTrough: bg,
    flow: {
      active: ink,
      wait: muted,
      thinking: muted,
      subagent: ink,
      pinActiveShadow: "none",
    },
    ink: buildSolidInkSlots(ink, muted),
    codeHighlight: {
      fg: ink,
      comment: contrastBoost ? "#4A4A4A" : "#666666",
      keyword: contrastBoost ? "#000000" : "#111111",
      string: contrastBoost ? "#242424" : "#3A3A3A",
      number: contrastBoost ? "#1A1A1A" : "#2E2E2E",
      function: contrastBoost ? "#0D0D0D" : "#1F1F1F",
      type: contrastBoost ? "#2E2E2E" : "#444444",
      operator: contrastBoost ? "#333333" : "#4D4D4D",
      punctuation: muted,
      property: contrastBoost ? "#1F1F1F" : "#333333",
      tag: contrastBoost ? "#000000" : "#141414",
      link: contrastBoost ? "#141414" : "#262626",
    },
    packVars: {
      "--mio-pack-eink-paper": bg,
      "--mio-pack-eink-surface": surface,
      "--mio-pack-eink-border": border,
      "--mio-pack-eink-ink": ink,
      "--mio-pack-eink-accent": accent,
      "--mio-pack-eink-accent-fg": accentFg,
    },
  };
}

export function compileEinkSurface(
  resolvedColors: ResolvedStyleColors,
  _isDark: boolean,
  _rawTuning: StyleTuningValues,
): CompiledPackSurface {
  const border = resolvedColors.border;
  const flatSlot = (bg: string): SurfaceSlotSpec => ({
    bg,
    opaqueBg: bg,
    blurPx: 0,
    border,
    shadow: "none",
    grainOpacity: 0,
  });

  return {
    canvasMode: "solid",
    frameBorder: border,
    userBubbleUsesAccentFill: false,
    slots: {
      panel: flatSlot(resolvedColors.surface),
      card: flatSlot(resolvedColors.surface),
      float: flatSlot(resolvedColors.surface),
      inset: flatSlot(resolvedColors.surfaceLow),
      assistantBubble: flatSlot(resolvedColors.surface),
      userBubble: flatSlot(resolvedColors.surfaceContainer),
      pill: flatSlot(resolvedColors.surfaceElevated),
      thinking: flatSlot(resolvedColors.surfaceLow),
      codeBlock: flatSlot(resolvedColors.surfaceContainer),
    },
  };
}

const EINK_CONTROL_PINS: CssPinMap = Object.freeze({
  "--mio-canvas-bg": "var(--mio-pack-eink-paper)",
  "--mio-hairline": "var(--mio-pack-eink-border)",
  "--mio-highlight-top": "none",
  "--mio-shadow-card": "none",
  "--mio-shadow-float": "none",
  "--mio-shadow-pill": "none",
  "--mio-shadow-control": "none",
  "--mio-shadow-icon": "none",
  "--mio-shadow-switch-track": "none",
  "--mio-shadow-switch-track-checked": "none",
  "--mio-shadow-switch-thumb": "none",
  "--mio-shadow-nav-parent": "none",
  "--mio-shadow-nav-child": "none",
  "--mio-surface-opaque-bg": "var(--mio-pack-eink-surface)",
  "--mio-surface-opaque-border": "var(--mio-pack-eink-border)",
  "--mio-surface-opaque-float-shadow": "none",
  "--mio-surface-opaque-pill-shadow": "none",
  "--mio-modal-bg": "var(--mio-pack-eink-surface)",
  "--mio-modal-border": "var(--mio-pack-eink-border)",
  "--mio-modal-shadow": "none",
  "--mio-modal-scrim-backdrop": "none",
  "--mio-lock-scrim-backdrop": "none",
  "--mio-lock-capsule-backdrop": "none",
  "--mio-lock-modal-backdrop": "none",
  "--mio-lock-capsule-bg": "var(--mio-pack-eink-surface)",
  "--mio-lock-capsule-border": "var(--mio-pack-eink-border)",
  "--mio-select-surface-shadow": "none",
  "--mio-btn-danger-solid-shadow": "none",
  "--mio-lock-orb-blur": "0px",
  "--mio-lock-capsule-shadow": "none",
  "--mio-lock-capsule-recessed-filter": "none",
  "--mio-lock-capsule-recessed-transform": "none",
  "--mio-lock-avatar-shadow": "none",
  "--mio-lock-cta-shadow": "none",
  "--mio-lock-cta-hover-shadow": "none",
  "--mio-lock-modal-shadow": "none",
  "--mio-hover-fill": "color-mix(in srgb, var(--mio-pack-eink-ink) 8%, transparent)",
  "--mio-hover-fill-strong": "color-mix(in srgb, var(--mio-pack-eink-ink) 14%, transparent)",
  "--mio-field-bg-hover": "var(--mio-pack-eink-surface)",
  "--mio-segment-track": "var(--mio-pack-eink-paper)",
  "--mio-segment-active": "var(--mio-pack-eink-surface)",
  "--mio-nav-guide": "var(--mio-pack-eink-border)",
  "--mio-nav-active-bg": "var(--mio-pack-eink-surface)",
  "--mio-nav-active-border": "var(--mio-pack-eink-border)",
  "--mio-swatch-deck-filter": "grayscale(1)",
  "--mio-swatch-deck-card-shadow": "none",
  "--mio-swatch-deck-pill-shadow": "none",
  "--mio-swatch-deck-pill-front-shadow": "none",
  "--mio-swatch-deck-dot-shadow": "none",
  "--mio-swatch-deck-wordmark-shadow": "none",
  "--mio-swatch-deck-wordmark-active-shadow": "none",
  "--mio-nav-active-shadow": "none",
  "--mio-btn-primary-bg": "var(--mio-pack-eink-accent)",
  "--mio-btn-primary-bg-hover": "var(--mio-pack-eink-accent)",
  "--mio-btn-primary-color": "var(--mio-pack-eink-accent-fg)",
  "--mio-btn-primary-border": "var(--mio-pack-eink-border)",
  "--mio-btn-primary-shadow": "none",
  "--mio-btn-primary-active-shadow": "none",
  "--mio-btn-secondary-bg": "var(--mio-pack-eink-surface)",
  "--mio-btn-secondary-border": "var(--mio-pack-eink-border)",
  "--mio-btn-secondary-color": "var(--mio-pack-eink-ink)",
  "--mio-btn-secondary-shadow": "none",
  "--mio-btn-secondary-active-shadow": "none",
  "--mio-field-bg": "var(--mio-pack-eink-surface)",
  "--mio-field-border": "var(--mio-pack-eink-border)",
  "--mio-field-focus-border": "var(--mio-pack-eink-accent)",
  "--mio-field-focus-shadow": "none",
  "--mio-switch-track-checked-bg": "var(--mio-pack-eink-accent)",
  "--mio-slider-thumb-bg": "var(--mio-pack-eink-accent)",
  "--mio-slider-thumb-shadow": "none",
  "--mio-mobile-nav-active-bg": "var(--mio-pack-eink-accent)",
  "--mio-mobile-nav-active-color": "var(--mio-pack-eink-accent-fg)",
  "--mio-mobile-nav-active-shadow": "none",
  "--mio-nav-parent-active-bg": "var(--mio-pack-eink-accent)",
  "--mio-nav-parent-active-fg": "var(--mio-pack-eink-accent-fg)",
  "--mio-chip-border": "var(--mio-pack-eink-border)",
  "--mio-chip-selected-border": "var(--mio-pack-eink-accent)",
  "--mio-seg-track-border": "var(--mio-pack-eink-border)",
  "--mio-seg-tab-active-bg": "var(--mio-pack-eink-accent)",
  "--mio-seg-tab-active-color": "var(--mio-pack-eink-accent-fg)",
  "--mio-seg-tab-active-shadow": "none",
});

const EINK_DARK_PINS: CssPinMap = Object.freeze({
  "--mio-canvas-bg": "var(--mio-pack-eink-paper)",
  "--mio-hairline": "var(--mio-pack-eink-border)",
  "--mio-highlight-top": "none",
  "--mio-field-bg": "var(--mio-pack-eink-surface)",
  "--mio-field-bg-hover": "var(--mio-pack-eink-surface)",
  "--mio-segment-track": "var(--mio-pack-eink-paper)",
  "--mio-segment-active": "var(--mio-pack-eink-surface)",
  "--mio-nav-guide": "var(--mio-pack-eink-border)",
  "--mio-nav-active-bg": "var(--mio-pack-eink-surface)",
  "--mio-nav-active-border": "var(--mio-pack-eink-border)",
  "--mio-shadow-card": "none",
  "--mio-shadow-float": "none",
  "--mio-shadow-pill": "none",
  "--mio-shadow-nav-parent": "none",
  "--mio-shadow-nav-child": "none",
  "--mio-surface-opaque-bg": "var(--mio-pack-eink-surface)",
  "--mio-surface-opaque-border": "var(--mio-pack-eink-border)",
  "--mio-surface-opaque-float-shadow": "none",
  "--mio-surface-opaque-pill-shadow": "none",
});

/** 墨水屏纯 Props 缩略预览卡（全黑白灰阶，实时响应 `contrast_boost`）。 */
export function EinkPreviewCard({ baseInput, tuning }: StylePackPreviewProps) {
  const { resolved, contrastBoost } = useMemo(() => {
    const clean = sanitizeTuningValues(EINK_TUNING_SCHEMA, tuning);
    return {
      resolved: resolveEinkColors(baseInput, clean),
      contrastBoost: readBooleanTuning(clean, "contrast_boost", false),
    };
  }, [baseInput, tuning]);

  const frameStyle: CSSProperties = {
    borderWidth: contrastBoost ? "2px" : "1px",
    borderStyle: "solid",
    borderColor: resolved.border,
    borderRadius: "4px",
    backgroundColor: resolved.bg,
  };

  return (
    <div
      aria-hidden="true"
      data-style-pack-preview="dev_eink"
      data-mode={baseInput.isDark ? "dark" : "light"}
      data-contrast-boost={String(contrastBoost)}
      style={frameStyle}
      className="relative flex h-[112px] w-full flex-col justify-between overflow-hidden p-mio-sm"
    >
      <div
        style={{
          borderBottomWidth: "1px",
          borderBottomStyle: "solid",
          borderBottomColor: resolved.border,
        }}
        className="flex h-4 shrink-0 items-center justify-between pb-1"
      >
        <span style={{ backgroundColor: resolved.text }} className="h-1.5 w-12" />
        <span style={{ backgroundColor: resolved.textMuted }} className="h-1.5 w-6" />
      </div>

      <div className="flex flex-1 flex-col justify-center gap-1.5 py-1">
        <span style={{ backgroundColor: resolved.text }} className="block h-1.5 w-4/5" />
        <span style={{ backgroundColor: resolved.textMuted }} className="block h-1.5 w-full" />
        <span style={{ backgroundColor: resolved.textMuted }} className="block h-1.5 w-3/4" />
        <div
          style={{
            borderWidth: "1px",
            borderStyle: "solid",
            borderColor: resolved.border,
            backgroundColor: resolved.surfaceContainer,
          }}
          className="mt-1 h-4 w-full"
        />
      </div>
    </div>
  );
}

export const devEinkPack: StylePack = {
  id: "dev_eink",
  label: "墨水屏（Dev 试金石）",
  description: "高对比黑白灰阶色板、0ms 零动画直切与非破坏性全特效暂挂",
  colorPolicy: "locked",
  tuningSchema: EINK_TUNING_SCHEMA,
  suspensions: createPreferenceSuspensions({
    suspendWallpaper: true,
    suspendInkPack: true,
    suspendAvatarSurge: true,
    suspendMessageBubble: true,
    suspendColorTransition: true,
  }),
  chromeMeta: {
    topBarHeightPx: 50,
    frameOuterRadiusPx: 6,
    bleedsLiveContent: false,
  },
  tokens: {
    density: 1,
    radii: {
      xs: 2,
      sm: 4,
      md: 4,
      lg: 6,
      xl: 6,
      pill: 4,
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
      dialogIdealSm: 380,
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
    typography: {
      fontFamily: EINK_UI_FONT_STACK,
      monoFontFamily: EINK_MONO_FONT_STACK,
      scale: {
        "2xs": 10.5,
        xs: 11.5,
        sm: 12.5,
        base: 13.5,
        md: 15,
        lg: 16.5,
        xl: 20,
        "2xl": 24,
      },
    },
    motion: {
      paradigm: "instant",
      pressFeedback: "invert_flash",
      popoverTransition: "instant",
      colorTransitionMs: 0,
      easeOut: "linear",
      pressDurationMs: 0,
      pressScale: 1,
      viewFadeDurationMs: 0,
      fastMs: 0,
      normalMs: 0,
      slowMs: 0,
    },
    cornerCurve: "circular",
    groupCardVariant: "split",
  },
  controlPins: EINK_CONTROL_PINS,
  darkPins: EINK_DARK_PINS,
  resolveColors: resolveEinkColors,
  compileSurfaces: compileEinkSurface,
  PreviewCard: EinkPreviewCard,
};
