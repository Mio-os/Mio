import type { ComponentType, ReactNode } from "react";
import type { BadgeProps } from "../components/Badge";
import type { ButtonLabelProps, ButtonProps } from "../components/Button";
import type { CardGroupProps } from "../components/CardGroup";
import type { ChoiceChipProps } from "../components/ChoiceChip";
import type { EntityCardProps } from "../components/EntityCard";
import type {
  CheckboxProps,
  NumberFieldProps,
  SliderProps,
  TextAreaProps,
  TextInputProps,
} from "../components/FormControls";
import type { IconButtonProps } from "../components/IconButton";
import type { ListRowProps } from "../components/ListRow";
import type { ModalDialogProps } from "../components/ModalDialog";
import type { OptionRowProps } from "../components/OptionRow";
import type { SegmentedPillProps } from "../components/SegmentedPill";
import type { SelectProps } from "../components/Select";
import type { SettingsSubTabsProps } from "../components/SettingsSubTabs";
import type { TactileSwitchProps } from "../components/TactileSwitch";
import type { AppIconKey, AppIconSlotProps } from "../icons/AppIcons";
import type {
  ChatComposerChromeProps,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "./chatStageContracts";
import {
  INK_SLOTS,
  type AppTextColors,
  type BaseColorInput,
  type BaseFlowColors,
  type ColorScheme48,
  type ExtendColors,
  type InkFill,
  type InkPackDefinition,
  type InkSlot,
  type ResolvedCodeHighlightColors,
} from "./colorCatalog";
import type { LockscreenModel, ShellFrameModel, WindowControlsModel } from "./shellContracts";
import type { StylePackComposites } from "./stylePackComposites";
import type { BooleanTuningParam, StyleTuningSchema, StyleTuningValues } from "./styleTuning";
import type { SurfaceCanvasMode, SurfaceSlot, SurfaceSlotSpec } from "./surfaceEngine";

/**
 * Mio 桌面端开放式 StylePack 零兜底强类型契约（归属 L2A `designsystem/core/`）：
 * - 统一双端 148 槽色彩超集出口：`colorScheme`(48) + `textColors`(8) + `extendColors`(68)
 *   + `codeHighlight`(15) + `flow`(5 纯色槽) + `ink`(4) = 148 槽 100% 必填非空；
 * - 仅承载运行时 148 槽风格包渲染契约，外部配色 JSON 校验完全归口 L1 `designsystem/color/`。
 */

export type StylePackId = string;
export type ColorPolicy = "full" | "accent_and_tint" | "locked";
export const COLOR_POLICIES: readonly ColorPolicy[] = Object.freeze([
  "full",
  "accent_and_tint",
  "locked",
]);

export type GroupCardVariant = "split" | "single_etched" | "single_hairline_inset";
export type CornerCurve = "circular" | "squircle";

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

export type CssPinMap = Readonly<Record<`--mio-${string}`, string>>;

/**
 * 桌面端风格包必填的 94 条通用控件/光影/锁屏/色卡 CSS 引脚键名唯一真源（供校验器与门禁共享）。
 */
export const REQUIRED_STYLE_PACK_COMMON_PIN_KEYS = Object.freeze([
  "--mio-group-etch-dark",
  "--mio-group-etch-light",
  "--mio-shell-header-border",
  "--mio-shell-header-border-image",
  "--mio-shell-wordmark-shadow",
  "--mio-nav-parent-active-bg",
  "--mio-nav-parent-active-fg",
  "--mio-nav-parent-active-border",
  "--mio-nav-active-shadow",
  "--mio-action-orb-bg",
  "--mio-action-orb-bg-image",
  "--mio-action-orb-border",
  "--mio-action-orb-shadow",
  "--mio-shadow-switch-track",
  "--mio-shadow-switch-track-checked",
  "--mio-shadow-switch-thumb",
  "--mio-indicator-dot-size",
  "--mio-press-offset-x",
  "--mio-press-offset-y",
  "--mio-btn-bg-origin",
  "--mio-btn-bg-clip",
  "--mio-btn-primary-bg",
  "--mio-btn-primary-bg-image",
  "--mio-btn-primary-bg-hover",
  "--mio-btn-primary-hover-filter",
  "--mio-btn-primary-color",
  "--mio-btn-primary-border",
  "--mio-btn-primary-shadow",
  "--mio-btn-primary-active-bg-image",
  "--mio-btn-primary-active-shadow",
  "--mio-btn-secondary-bg",
  "--mio-btn-secondary-bg-image",
  "--mio-btn-secondary-bg-hover",
  "--mio-btn-secondary-border",
  "--mio-btn-secondary-border-hover",
  "--mio-btn-secondary-color",
  "--mio-btn-secondary-shadow",
  "--mio-btn-secondary-active-bg-image",
  "--mio-btn-secondary-active-shadow",
  "--mio-field-border",
  "--mio-field-shadow",
  "--mio-field-focus-border",
  "--mio-field-focus-shadow",
  "--mio-switch-w",
  "--mio-switch-h",
  "--mio-switch-pad",
  "--mio-switch-thumb-size",
  "--mio-switch-track-bg",
  "--mio-switch-track-checked-bg",
  "--mio-seg-track-bg",
  "--mio-seg-track-border",
  "--mio-seg-track-radius",
  "--mio-seg-track-pad",
  "--mio-seg-track-shadow",
  "--mio-seg-tab-radius",
  "--mio-seg-tab-active-bg",
  "--mio-seg-tab-active-color",
  "--mio-seg-tab-active-weight",
  "--mio-seg-tab-active-shadow",
  "--mio-chip-bg",
  "--mio-chip-border",
  "--mio-chip-shadow",
  "--mio-chip-selected-border",
  "--mio-chip-selected-shadow",
  "--mio-win-btn-hover-bg",
  "--mio-win-btn-hover-bg-image",
  "--mio-win-btn-hover-color",
  "--mio-modal-scrim-backdrop",
  "--mio-mobile-nav-active-bg",
  "--mio-mobile-nav-active-color",
  "--mio-mobile-nav-active-shadow",
  "--mio-slider-track-bg",
  "--mio-slider-track-shadow",
  "--mio-slider-thumb-bg",
  "--mio-slider-thumb-border",
  "--mio-slider-thumb-shadow",
  "--mio-select-surface-shadow",
  "--mio-btn-danger-solid-shadow",
  "--mio-lock-orb-blur",
  "--mio-lock-capsule-backdrop",
  "--mio-lock-modal-backdrop",
  "--mio-lock-scrim-backdrop",
  "--mio-lock-capsule-recessed-filter",
  "--mio-lock-capsule-recessed-transform",
  "--mio-lock-avatar-shadow",
  "--mio-lock-cta-shadow",
  "--mio-lock-cta-hover-shadow",
  "--mio-swatch-deck-filter",
  "--mio-swatch-deck-card-shadow",
  "--mio-swatch-deck-pill-shadow",
  "--mio-swatch-deck-pill-front-shadow",
  "--mio-swatch-deck-dot-shadow",
  "--mio-swatch-deck-wordmark-shadow",
  "--mio-swatch-deck-wordmark-active-shadow",
] as const);

/**
 * 桌面端风格包必填的 27 条明暗模式敏感 CSS 引脚键名唯一真源（供校验器与门禁共享）。
 */
export const REQUIRED_STYLE_PACK_MODE_PIN_KEYS = Object.freeze([
  "--mio-highlight-top",
  "--mio-hairline",
  "--mio-field-bg",
  "--mio-field-bg-hover",
  "--mio-segment-track",
  "--mio-segment-active",
  "--mio-hover-fill",
  "--mio-hover-fill-strong",
  "--mio-nav-guide",
  "--mio-nav-active-bg",
  "--mio-nav-active-border",
  "--mio-shadow-card",
  "--mio-shadow-float",
  "--mio-shadow-pill",
  "--mio-shadow-control",
  "--mio-shadow-icon",
  "--mio-surface-opaque-float-shadow",
  "--mio-surface-opaque-pill-shadow",
  "--mio-shadow-nav-parent",
  "--mio-shadow-nav-child",
  "--mio-canvas-bg",
  "--mio-surface-opaque-bg",
  "--mio-surface-opaque-border",
  "--mio-lock-capsule-bg",
  "--mio-lock-capsule-border",
  "--mio-lock-capsule-shadow",
  "--mio-lock-modal-shadow",
] as const);

/** 桌面端风格包明/暗双态各自必须完整覆盖的 121 条 CSS 引脚键名全集（94 通用 + 27 明暗）。 */
export const REQUIRED_STYLE_PACK_CSS_PIN_KEYS = Object.freeze([
  ...REQUIRED_STYLE_PACK_COMMON_PIN_KEYS,
  ...REQUIRED_STYLE_PACK_MODE_PIN_KEYS,
] as const);

export type StyleCapability = "wallpaper" | "ink_pack";
export const STYLE_CAPABILITIES: readonly StyleCapability[] = Object.freeze([
  "wallpaper",
  "ink_pack",
]);

export interface StylePackBaselines {
  readonly touchTargetMinPx: number;
  readonly dialogMinWidthPx: number;
  readonly pageSideInsetPx: number;
  readonly anchorGapPx: number;
  readonly viewportEdgeGapPx: number;
  readonly avatarSizePx: number;
  readonly chatAvatarSizePx: number;
}

export interface StylePackTypographyTokens {
  readonly fontFamily: string;
  readonly monoFontFamily: string;
  readonly scale: StyleKitTypography;
}

export type MotionParadigm = "smooth" | "expressive" | "stepped" | "instant";
export type PressFeedbackMode = "scale" | "flip_inset" | "hard_offset" | "invert_flash" | "none";
export type PopoverTransitionMode = "morph_spring" | "fade" | "instant";

export interface StylePackMotionTokens {
  readonly paradigm: MotionParadigm;
  readonly pressFeedback: PressFeedbackMode;
  readonly popoverTransition: PopoverTransitionMode;
  readonly colorTransitionMs: number;
  readonly easeOut: string;
  readonly pressDurationMs: number;
  readonly pressScale: number;
  readonly viewFadeDurationMs: number;
  readonly fastMs: number;
  readonly normalMs: number;
  readonly slowMs: number;
}

export interface StylePackChromeMeta {
  readonly topBarHeightPx: number;
  readonly frameOuterRadiusPx: number;
  readonly bleedsLiveContent: boolean;
}

export interface StylePackTokens {
  readonly density: number;
  readonly radii: StyleKitRadii;
  readonly spacing: StyleKitSpacing;
  readonly icons: StyleKitIcons;
  readonly controls: StyleKitControls;
  readonly overlays: StyleKitOverlays;
  readonly borders: StyleKitBorders;
  readonly baselines: StylePackBaselines;
  readonly typography: StylePackTypographyTokens;
  readonly motion: StylePackMotionTokens;
  readonly cornerCurve: CornerCurve;
  readonly groupCardVariant: GroupCardVariant;
}

/**
 * 唯一对外色彩出口（双端统一 148 槽颜色超集 + 桌面壳语义投影 + 包私有 `packVars`，100% 必填零静默回退）：
 * - 148 槽权威超集：`colorScheme`(48) + `textColors`(8) + `extendColors`(68) + `codeHighlight`(15) + `flow`(5 纯色) + `ink`(4)；
 * - 28 项桌面壳表面语义投影字段保证既有风格包视觉无回归。
 */
export interface ResolvedStyleColors {
  readonly colorScheme: ColorScheme48;
  readonly textColors: AppTextColors;
  readonly extendColors: ExtendColors;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly flow: BaseFlowColors;
  readonly ink: Readonly<Record<InkSlot, InkFill>>;
  readonly bg: string;
  readonly surface: string;
  readonly surfaceLow: string;
  readonly surfaceContainer: string;
  readonly surfaceElevated: string;
  readonly border: string;
  readonly outline: string;
  readonly text: string;
  readonly textMuted: string;
  readonly accent: string;
  readonly accentFg: string;
  readonly accentSoft: string;
  readonly accentSoftFg: string;
  readonly userBubble: string;
  readonly userBubbleFg: string;
  readonly assistantBubble: string;
  readonly danger: string;
  readonly dangerFg: string;
  readonly dangerSoft: string;
  readonly success: string;
  readonly scrim: string;
  readonly ambientGradientScrim: string;
  readonly ambientImageScrim: string;
  readonly switchThumb: string;
  readonly swatchRing: string;
  readonly swatchInkFg: string;
  readonly previewScrim: string;
  readonly folderTrough: string;
  readonly packVars: CssPinMap;
}

/** 风格包单基调 21 槽表面编译结果（21 槽全部必填非空）。 */
export interface CompiledPackSurface {
  readonly canvasMode: SurfaceCanvasMode;
  readonly frameBorder: string;
  readonly userBubbleUsesAccentFill: boolean;
  readonly fallbackGrainOpacity?: number;
  readonly slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}

/** 将 L1 `InkPackDefinition` 解析为当前风格包专属的 4 槽 `InkFill`（fallback 严格绑定本包 `text`/`textMuted`）。 */
export function resolveInkSlots(
  inkPack: InkPackDefinition,
  isDark: boolean,
  textColor: string,
  textMutedColor: string,
  forceSolid: boolean,
): Record<InkSlot, InkFill> {
  const modeSpecs = isDark ? inkPack.dark : inkPack.light;
  const out = {} as Record<InkSlot, InkFill>;
  for (const slot of INK_SLOTS) {
    const spec = modeSpecs[slot];
    const resolvedToneColor = spec.tone === "muted" ? textMutedColor : textColor;
    if (forceSolid || spec.kind === "solid") {
      out[slot] = { kind: "solid", color: resolvedToneColor };
    } else {
      out[slot] = { kind: "gradient", css: spec.css, fallback: resolvedToneColor };
    }
  }
  return out;
}

/** 纯色单调墨水构造器（供 `ColorPolicy: "locked"` 风格包确定性输出，完全独立于 `baseInput.ink`）。 */
export function buildSolidInkSlots(
  textColor: string,
  textMutedColor: string,
): Record<InkSlot, InkFill> {
  return {
    heading: { kind: "solid", color: textColor },
    metric: { kind: "solid", color: textColor },
    assistant: { kind: "solid", color: textColor },
    thinking: { kind: "solid", color: textMutedColor },
  };
}

export interface StylePackPreviewProps {
  readonly baseInput: BaseColorInput;
  readonly tuning?: StyleTuningValues;
}

export type StylePackIconPack = Readonly<
  Record<AppIconKey, ComponentType<AppIconSlotProps>>
>;

/** 必填基础控件 Renderer 契约（19 槽 100% 编译期强制非可选，零 L2A 默认实现回退）。 */
export interface StylePackControls {
  readonly Button: ComponentType<ButtonProps>;
  readonly ButtonLabel: ComponentType<ButtonLabelProps>;
  readonly IconButton: ComponentType<IconButtonProps>;
  readonly Badge: ComponentType<BadgeProps>;
  readonly TactileSwitch: ComponentType<TactileSwitchProps>;
  readonly ChoiceChip: ComponentType<ChoiceChipProps>;
  readonly SegmentedPill: <T extends string>(props: SegmentedPillProps<T>) => ReactNode;
  readonly CardGroup: ComponentType<CardGroupProps>;
  readonly EntityCard: ComponentType<EntityCardProps>;
  readonly ListRow: ComponentType<ListRowProps>;
  readonly OptionRow: ComponentType<OptionRowProps>;
  readonly ModalDialog: ComponentType<ModalDialogProps>;
  readonly SettingsSubTabs: <T extends string>(props: SettingsSubTabsProps<T>) => ReactNode;
  readonly TextInput: ComponentType<TextInputProps>;
  readonly TextArea: ComponentType<TextAreaProps>;
  readonly NumberField: ComponentType<NumberFieldProps>;
  readonly Select: ComponentType<SelectProps>;
  readonly Checkbox: ComponentType<CheckboxProps>;
  readonly Slider: ComponentType<SliderProps>;
}

/** 运行时权威 19 槽基础控件键名常量（供校验器与静态门禁单源消费）。 */
export const STYLE_PACK_CONTROL_KEYS = Object.freeze([
  "Button",
  "ButtonLabel",
  "IconButton",
  "Badge",
  "TactileSwitch",
  "ChoiceChip",
  "SegmentedPill",
  "CardGroup",
  "EntityCard",
  "ListRow",
  "OptionRow",
  "ModalDialog",
  "SettingsSubTabs",
  "TextInput",
  "TextArea",
  "NumberField",
  "Select",
  "Checkbox",
  "Slider",
] as const satisfies readonly (keyof StylePackControls)[]);

/** 必填壳体 Renderer 契约（4 槽 100% 编译期强制非可选，全部纯 Props，零 L2A 默认壳体回退）。 */
export interface StylePackChrome {
  readonly DesktopShell: ComponentType<ShellFrameModel>;
  readonly MobileShell: ComponentType<ShellFrameModel>;
  readonly LockscreenShell: ComponentType<LockscreenModel>;
  readonly WindowControls: ComponentType<WindowControlsModel>;
}

/** 必填聊天主舞台 Renderer 契约（4 槽 100% 编译期强制非可选，全部纯 Props，零 L2A 默认实现回退）。 */
export interface StylePackChatStage {
  readonly MessageFrame: ComponentType<ChatMessageFrameProps>;
  readonly ComposerChrome: ComponentType<ChatComposerChromeProps>;
  readonly ChatSidebarFrame: ComponentType<ChatSidebarFrameProps>;
  readonly TurnProcessChrome: ComponentType<ChatTurnProcessChromeProps>;
}

export interface StylePack {
  readonly id: StylePackId;
  readonly label: string;
  readonly description: string;
  readonly colorPolicy: ColorPolicy;
  readonly capabilities: readonly StyleCapability[];
  readonly tuningSchema: StyleTuningSchema;
  readonly chromeMeta: StylePackChromeMeta;
  readonly tokens: StylePackTokens;
  readonly controlPins: CssPinMap;
  readonly lightPins: CssPinMap;
  readonly darkPins: CssPinMap;
  readonly resolveColors: (
    baseInput: BaseColorInput,
    tuning: StyleTuningValues,
  ) => ResolvedStyleColors;
  readonly compileSurfaces: (
    resolvedColors: ResolvedStyleColors,
    isDark: boolean,
    tuning: StyleTuningValues,
  ) => CompiledPackSurface;
  readonly iconPack: StylePackIconPack;
  readonly controls: StylePackControls;
  readonly composites: StylePackComposites;
  readonly chrome: StylePackChrome;
  readonly chatStage: StylePackChatStage;
  readonly PreviewCard: ComponentType<StylePackPreviewProps>;
}

/** 唯一权威能力判断纯函数：检查指定 StylePack 是否声明了目标系统能力（零副作用、零具体风格 ID）。 */
export function packSupportsCapability(
  pack: StylePack,
  capability: StyleCapability,
): boolean {
  return pack.capabilities.includes(capability);
}

/**
 * 唯一权威 OS 自治布尔开关解析纯函数（0.0.2 Clean Break，零旧全局回落）：
 * - 若当前 OS 未在 `tuningSchema` 声明该布尔键，无条件返回 `false`；
 * - 若已声明，仅取自有属性布尔值或该 OS 的 schema `defaultValue`（防御原型污染）。
 */
export function resolveStyleBoolSetting(
  pack: StylePack,
  tuningValues: StyleTuningValues | Record<string, unknown> | null | undefined,
  key: string,
): boolean {
  const param = pack.tuningSchema.find(
    (entry): entry is BooleanTuningParam => entry.kind === "boolean" && entry.key === key,
  );
  if (!param) return false;
  if (
    tuningValues &&
    typeof tuningValues === "object" &&
    Object.prototype.hasOwnProperty.call(tuningValues, key)
  ) {
    const raw = (tuningValues as Record<string, unknown>)[key];
    if (typeof raw === "boolean") return raw;
  }
  return param.defaultValue;
}
