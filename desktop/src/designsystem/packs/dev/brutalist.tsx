import { useMemo, type CSSProperties } from "react";
import type { BaseColorInput } from "../../core/colorCatalog";
import {
  buildSolidInkSlots,
  type CompiledPackSurface,
  type ResolvedStyleColors,
  type StylePack,
  type StylePackPreviewProps,
} from "../../core/stylePack";
import {
  readNumberTuning,
  sanitizeTuningValues,
  type StyleTuningSchema,
  type StyleTuningValues,
} from "../../core/styleTuning";
import type { SurfaceSlotSpec } from "../../core/surfaceEngine";
import {
  BRUTALIST_CONTROL_PINS,
  BRUTALIST_DARK_PINS,
  BRUTALIST_LIGHT_PINS,
} from "./brutalist/brutalistPins";
import { BRUTALIST_CHAT_STAGE } from "./brutalist/chatStage/BrutalistChatStage";
import { BRUTALIST_CHROME } from "./brutalist/chrome";
import { BRUTALIST_COMPOSITES } from "./brutalist/composites";
import { BRUTALIST_CONTROLS } from "./brutalist/controls";
import { BRUTALIST_ICON_PACK } from "./brutalist/icons";
import { buildBrutalistLockedBundle } from "./brutalistPalette";

/**
 * Dev 试金石风格包 #1：`dev_brutalist`（粗野主义 · `ColorPolicy: "locked"` · 纯 TS/TSX 零静态 CSS）：
 * - 0px 全直角、2–4px 粗黑硬边框、0–6px 0 模糊硬偏移阴影、等宽粗体 UI + 代码字体；
 * - 全部 148 槽色彩契约严格自有高对比常量域，完全独立于外部色源输入（切换任意种子色与墨水包字节恒等）；
 * - 仅在 `vite dev` / Vitest 中通过异步桥接加载，生产构建由 `mioStripDevStylePacksPlugin` 物理 0 字节裁剪。
 */

const BRUTALIST_FONT_STACK =
  '"JetBrains Mono", "Cascadia Mono", "Consolas", "Courier New", ui-monospace, monospace';

export const BRUTALIST_TUNING_SCHEMA: StyleTuningSchema = [
  {
    kind: "float_range",
    key: "border_width_px",
    label: "硬边框粗细",
    description: "调节全站粗野主义硬边框宽度（2–4px）",
    section: "surface",
    min: 2,
    max: 4,
    step: 1,
    defaultValue: 2,
    unit: "px",
  },
  {
    kind: "float_range",
    key: "shadow_offset_px",
    label: "硬阴影偏移",
    description: "调节 0 模糊硬偏移阴影的 X/Y 位移像素（0–6px）",
    section: "surface",
    min: 0,
    max: 6,
    step: 1,
    defaultValue: 4,
    unit: "px",
  },
] as const;

function buildHardShadow(offsetPx: number, ink: string): string {
  if (offsetPx <= 0) return "none";
  return `${offsetPx}px ${offsetPx}px 0 0 ${ink}`;
}

export function resolveBrutalistColors(
  baseInput: BaseColorInput,
  rawTuning: StyleTuningValues,
): ResolvedStyleColors {
  const { isDark } = baseInput;
  const tuning = sanitizeTuningValues(BRUTALIST_TUNING_SCHEMA, rawTuning);
  const borderWidth = readNumberTuning(tuning, "border_width_px", 2);
  const shadowOffset = readNumberTuning(tuning, "shadow_offset_px", 4);
  const smallOffset = shadowOffset > 0 ? Math.max(1, Math.round(shadowOffset / 2)) : 0;

  const ink = isDark ? "#F4F4F0" : "#000000";
  const textMuted = isDark ? "#C2C2BC" : "#333333";
  const paper = isDark ? "#111111" : "#FFFDF5";
  const surface = isDark ? "#1B1B1B" : "#FFFFFF";
  const surfaceLow = isDark ? "#151515" : "#F5F1E3";
  const surfaceContainer = isDark ? "#222222" : "#ECE7D4";
  const surfaceElevated = isDark ? "#2B2B2B" : "#FFF59D";
  const accent = isDark ? "#FFE600" : "#FF3B00";
  const accentFg = isDark ? "#000000" : "#FFFFFF";
  const accentSoft = isDark ? "#333000" : "#FFE600";
  const accentSoftFg = isDark ? "#FFE600" : "#000000";
  const danger = isDark ? "#FF4D6D" : "#D90429";
  const dangerFg = isDark ? "#000000" : "#FFFFFF";
  const dangerSoft = isDark ? "#3A1219" : "#FFD6DC";
  const success = isDark ? "#4ADE80" : "#008000";
  const hardShadow = buildHardShadow(shadowOffset, ink);
  const smallShadow = buildHardShadow(smallOffset, ink);
  const pressOffset = shadowOffset > 0 ? Math.min(2, shadowOffset) : 0;
  const locked = buildBrutalistLockedBundle(isDark);

  return {
    colorScheme: locked.colorScheme,
    textColors: locked.textColors,
    extendColors: locked.extendColors,
    bg: paper,
    surface,
    surfaceLow,
    surfaceContainer,
    surfaceElevated,
    border: ink,
    outline: ink,
    text: ink,
    textMuted,
    accent,
    accentFg,
    accentSoft,
    accentSoftFg,
    userBubble: surfaceElevated,
    userBubbleFg: ink,
    assistantBubble: surface,
    danger,
    dangerFg,
    dangerSoft,
    success,
    scrim: isDark ? "rgba(0, 0, 0, 0.65)" : "rgba(0, 0, 0, 0.45)",
    ambientGradientScrim: isDark ? "rgba(0, 0, 0, 0.36)" : "rgba(0, 0, 0, 0.16)",
    ambientImageScrim: isDark ? "rgba(0, 0, 0, 0.44)" : "rgba(0, 0, 0, 0.22)",
    switchThumb: isDark ? "#000000" : "#FFFFFF",
    swatchRing: ink,
    swatchInkFg: "#FFFFFF",
    previewScrim: isDark ? "rgba(255, 255, 255, 0.12)" : "rgba(0, 0, 0, 0.12)",
    folderTrough: paper,
    flow: locked.flow,
    ink: buildSolidInkSlots(ink, textMuted),
    codeHighlight: locked.codeHighlight,
    packVars: {
      "--mio-pack-brutalist-ink": ink,
      "--mio-pack-brutalist-paper": paper,
      "--mio-pack-brutalist-surface": surface,
      "--mio-pack-brutalist-border-w": `${borderWidth}px`,
      "--mio-pack-brutalist-press-offset": `${pressOffset}px`,
      "--mio-pack-brutalist-shadow": hardShadow,
      "--mio-pack-brutalist-shadow-sm": smallShadow,
    },
  };
}

export function compileBrutalistSurface(
  resolvedColors: ResolvedStyleColors,
  _isDark: boolean,
  rawTuning: StyleTuningValues,
): CompiledPackSurface {
  const tuning = sanitizeTuningValues(BRUTALIST_TUNING_SCHEMA, rawTuning);
  const shadowOffset = readNumberTuning(tuning, "shadow_offset_px", 4);
  const smallOffset = shadowOffset > 0 ? Math.max(1, Math.round(shadowOffset / 2)) : 0;
  const ink = resolvedColors.border;
  const hardShadow = buildHardShadow(shadowOffset, ink);
  const smallShadow = buildHardShadow(smallOffset, ink);

  const solidSlot = (bg: string, shadow: string): SurfaceSlotSpec => ({
    bg,
    opaqueBg: bg,
    blurPx: 0,
    border: ink,
    shadow,
    grainOpacity: 0,
  });

  return {
    canvasMode: "solid",
    frameBorder: ink,
    userBubbleUsesAccentFill: false,
    slots: {
      assistantBubble: solidSlot(resolvedColors.surface, hardShadow),
      userBubble: solidSlot(resolvedColors.surfaceElevated, hardShadow),
      composer: solidSlot(resolvedColors.surface, hardShadow),
      thinking: solidSlot(resolvedColors.surfaceContainer, "none"),
      summary: solidSlot(resolvedColors.surfaceLow, "none"),
      codeBlock: solidSlot(resolvedColors.surfaceContainer, "none"),
      details: solidSlot(resolvedColors.surfaceLow, "none"),
      imageBlock: solidSlot(resolvedColors.surfaceLow, "none"),
      snackbarSuccess: solidSlot(resolvedColors.surfaceElevated, hardShadow),
      snackbarError: solidSlot(resolvedColors.dangerSoft, hardShadow),
      bottomBar: solidSlot(resolvedColors.surface, hardShadow),
      foldedBox: solidSlot(resolvedColors.surfaceLow, smallShadow),
      foldedBoxDialog: solidSlot(resolvedColors.surface, hardShadow),
      pill: solidSlot(resolvedColors.surface, smallShadow),
      card: solidSlot(resolvedColors.surface, hardShadow),
      cardSelected: solidSlot(resolvedColors.surfaceElevated, hardShadow),
      controlRaised: solidSlot(resolvedColors.surface, hardShadow),
      controlInset: solidSlot(resolvedColors.surfaceLow, "none"),
      dialogSurface: solidSlot(resolvedColors.surface, hardShadow),
      dialogInset: solidSlot(resolvedColors.surfaceLow, "none"),
      badge: solidSlot(resolvedColors.surfaceContainer, smallShadow),
    },
  };
}

/** 粗野主义纯 Props 缩略预览卡（全量取自 `resolved`，彻底杜绝 `baseInput.palette.primary` 泄漏）。 */
export function BrutalistPreviewCard({ baseInput, tuning }: StylePackPreviewProps) {
  const { resolved, borderWidth, shadowOffset } = useMemo(() => {
    const clean = sanitizeTuningValues(BRUTALIST_TUNING_SCHEMA, tuning);
    return {
      resolved: resolveBrutalistColors(baseInput, clean),
      borderWidth: readNumberTuning(clean, "border_width_px", 2),
      shadowOffset: readNumberTuning(clean, "shadow_offset_px", 4),
    };
  }, [baseInput, tuning]);

  const ink = resolved.border;
  const miniShadow = buildHardShadow(Math.min(4, shadowOffset), ink);
  const boxStyle: CSSProperties = {
    borderWidth: `${borderWidth}px`,
    borderStyle: "solid",
    borderColor: ink,
    borderRadius: "0px",
    boxShadow: miniShadow,
    backgroundColor: resolved.surface,
  };

  return (
    <div
      aria-hidden="true"
      data-style-pack-preview="dev_brutalist"
      data-mode={baseInput.isDark ? "dark" : "light"}
      data-border-width={String(borderWidth)}
      data-shadow-offset={String(shadowOffset)}
      style={{
        borderWidth: `${borderWidth}px`,
        borderStyle: "solid",
        borderColor: ink,
        borderRadius: "0px",
        backgroundColor: resolved.bg,
      }}
      className="relative flex h-[112px] w-full flex-col gap-mio-xs overflow-hidden rounded-none p-mio-sm"
    >
      <div
        style={{
          borderBottomWidth: `${borderWidth}px`,
          borderBottomStyle: "solid",
          borderBottomColor: ink,
        }}
        className="flex h-5 shrink-0 items-center justify-between pb-1"
      >
        <span style={{ backgroundColor: ink }} className="h-2.5 w-12" />
        <span style={{ backgroundColor: resolved.accent }} className="h-2.5 w-6" />
      </div>

      <div className="flex min-h-0 flex-1 gap-mio-sm pt-0.5">
        <div style={boxStyle} className="flex w-[32%] shrink-0 flex-col justify-between p-1.5">
          <span style={{ backgroundColor: ink }} className="h-2 w-4/5" />
          <span style={{ backgroundColor: resolved.accent }} className="h-2 w-3/5" />
          <span style={{ backgroundColor: ink }} className="h-1.5 w-4/5" />
        </div>
        <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5">
          <div style={boxStyle} className="flex-1 p-1.5">
            <span style={{ backgroundColor: ink }} className="block h-1.5 w-4/5" />
            <span
              style={{ backgroundColor: resolved.surfaceContainer }}
              className="mt-1 block h-2.5 w-full"
            />
          </div>
          <div
            style={{ ...boxStyle, backgroundColor: resolved.surfaceElevated }}
            className="h-4 w-full"
          />
        </div>
      </div>
    </div>
  );
}

export const devBrutalistPack: StylePack = {
  id: "dev_brutalist",
  label: "粗野主义（Dev 试金石）",
  description: "0px 全直角、粗黑硬边框、0 模糊硬偏移阴影与等宽粗体文档流",
  colorPolicy: "locked",
  capabilities: [],
  tuningSchema: BRUTALIST_TUNING_SCHEMA,
  chromeMeta: {
    topBarHeightPx: 52,
    frameOuterRadiusPx: 0,
    bleedsLiveContent: false,
  },
  tokens: {
    density: 1,
    radii: {
      xs: 0,
      sm: 0,
      md: 0,
      lg: 0,
      xl: 0,
      pill: 0,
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
      dialogIdealSm: 384,
      dialogIdealMd: 468,
      dialogIdealLg: 608,
      dialogIdealMaxH: 720,
      popoverIdealSm: 260,
      popoverIdealMd: 300,
      popoverIdealLg: 360,
      popoverIdealMaxH: 420,
    },
    borders: {
      hairline: 2,
      strong: 3,
    },
    baselines: {
      touchTargetMinPx: 44,
      dialogMinWidthPx: 280,
      pageSideInsetPx: 12,
      anchorGapPx: 4,
      viewportEdgeGapPx: 8,
      avatarSizePx: 38,
      chatAvatarSizePx: 24,
    },
    typography: {
      fontFamily: BRUTALIST_FONT_STACK,
      monoFontFamily: BRUTALIST_FONT_STACK,
      scale: {
        "2xs": 10.5,
        xs: 11.5,
        sm: 12.5,
        base: 13,
        md: 14.5,
        lg: 16,
        xl: 20,
        "2xl": 24,
      },
    },
    motion: {
      paradigm: "stepped",
      pressFeedback: "hard_offset",
      popoverTransition: "instant",
      colorTransitionMs: 0,
      easeOut: "steps(2, end)",
      pressDurationMs: 60,
      pressScale: 1,
      viewFadeDurationMs: 60,
      fastMs: 60,
      normalMs: 90,
      slowMs: 120,
    },
    cornerCurve: "circular",
    groupCardVariant: "split",
  },
  controlPins: BRUTALIST_CONTROL_PINS,
  lightPins: BRUTALIST_LIGHT_PINS,
  darkPins: BRUTALIST_DARK_PINS,
  resolveColors: resolveBrutalistColors,
  compileSurfaces: compileBrutalistSurface,
  iconPack: BRUTALIST_ICON_PACK,
  controls: BRUTALIST_CONTROLS,
  composites: BRUTALIST_COMPOSITES,
  chrome: BRUTALIST_CHROME,
  chatStage: BRUTALIST_CHAT_STAGE,
  PreviewCard: BrutalistPreviewCard,
};
