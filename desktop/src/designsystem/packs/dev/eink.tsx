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
  readBooleanTuning,
  sanitizeTuningValues,
  type StyleTuningSchema,
  type StyleTuningValues,
} from "../../core/styleTuning";
import type { SurfaceSlotSpec } from "../../core/surfaceEngine";
import { EINK_CONTROL_PINS, EINK_DARK_PINS, EINK_LIGHT_PINS } from "./eink/einkPins";
import { EINK_CHAT_STAGE } from "./eink/chatStage/EinkChatStage";
import { EINK_CHROME } from "./eink/chrome";
import { EINK_COMPOSITES } from "./eink/composites";
import { EINK_CONTROLS } from "./eink/controls";
import { EINK_ICON_PACK } from "./eink/icons";
import { buildEinkLockedBundle } from "./einkPalette";

/**
 * Dev 试金石风格包 #2：`dev_eink`（电子墨水屏 · `ColorPolicy: "locked"` · 纯 TS/TSX 零静态 CSS）：
 * - 全色板明/暗双模式与 `contrast_boost = false/true` 均采用确定性纯灰阶常量（严格 `R === G === B`），
 *   彻底独立于外部色源输入（切换任意种子色或墨水包均字节恒等）；
 * - `motion.paradigm = "instant"`（0ms 零动画、`colorTransitionMs = 0`）；
 * - 通过空 `capabilities`（无壁纸/墨水能力）与无气泡/涌动自治开关，天然呈现纯文档流电子墨水视图；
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
    section: "display",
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
  const locked = buildEinkLockedBundle(isDark, contrastBoost);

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
      colorScheme: locked.colorScheme,
      textColors: locked.textColors,
      extendColors: locked.extendColors,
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
      flow: locked.flow,
      ink: buildSolidInkSlots(ink, muted),
      codeHighlight: locked.codeHighlight,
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
    colorScheme: locked.colorScheme,
    textColors: locked.textColors,
    extendColors: locked.extendColors,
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
    flow: locked.flow,
    ink: buildSolidInkSlots(ink, muted),
    codeHighlight: locked.codeHighlight,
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
      assistantBubble: flatSlot(resolvedColors.surface),
      userBubble: flatSlot(resolvedColors.surfaceContainer),
      composer: flatSlot(resolvedColors.surface),
      thinking: flatSlot(resolvedColors.surfaceLow),
      summary: flatSlot(resolvedColors.surfaceLow),
      codeBlock: flatSlot(resolvedColors.surfaceContainer),
      details: flatSlot(resolvedColors.surfaceLow),
      imageBlock: flatSlot(resolvedColors.surfaceLow),
      snackbarSuccess: flatSlot(resolvedColors.surfaceElevated),
      snackbarError: flatSlot(resolvedColors.dangerSoft),
      bottomBar: flatSlot(resolvedColors.surface),
      foldedBox: flatSlot(resolvedColors.surfaceLow),
      foldedBoxDialog: flatSlot(resolvedColors.surface),
      pill: flatSlot(resolvedColors.surfaceElevated),
      card: flatSlot(resolvedColors.surface),
      cardSelected: flatSlot(resolvedColors.surfaceElevated),
      controlRaised: flatSlot(resolvedColors.surface),
      controlInset: flatSlot(resolvedColors.surfaceLow),
      dialogSurface: flatSlot(resolvedColors.surface),
      dialogInset: flatSlot(resolvedColors.surfaceLow),
      badge: flatSlot(resolvedColors.surfaceContainer),
    },
  };
}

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
  description: "高对比黑白灰阶色板、0ms 零动画直切与纯文档流极简模式",
  colorPolicy: "locked",
  capabilities: [],
  tuningSchema: EINK_TUNING_SCHEMA,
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
    baselines: {
      touchTargetMinPx: 44,
      dialogMinWidthPx: 280,
      pageSideInsetPx: 16,
      anchorGapPx: 6,
      viewportEdgeGapPx: 10,
      avatarSizePx: 40,
      chatAvatarSizePx: 24,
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
  lightPins: EINK_LIGHT_PINS,
  darkPins: EINK_DARK_PINS,
  resolveColors: resolveEinkColors,
  compileSurfaces: compileEinkSurface,
  iconPack: EINK_ICON_PACK,
  controls: EINK_CONTROLS,
  composites: EINK_COMPOSITES,
  chrome: EINK_CHROME,
  chatStage: EINK_CHAT_STAGE,
  PreviewCard: EinkPreviewCard,
};
