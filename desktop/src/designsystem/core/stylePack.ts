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
  type BaseColorInput,
  type BaseFlowColors,
  type InkFill,
  type InkPackDefinition,
  type InkSlot,
  type ResolvedCodeHighlightColors,
} from "./colorCatalog";
import type { LockscreenModel, ShellFrameModel, WindowControlsModel } from "./shellContracts";
import type { StyleTuningSchema, StyleTuningValues } from "./styleTuning";
import type { SurfaceCanvasMode, SurfaceSlot, SurfaceSlotSpec } from "./surfaceEngine";

/**
 * Mio 桌面端开放式 StylePack 零兜底强类型契约（归属 L2A `designsystem/core/`）：
 * - 零内置默认风格包 ID、零可选色彩回退槽位、零 `ShellVariant` 死字段；
 * - 色彩/流色/墨水全部经 `resolveColors(baseInput, tuning) -> ResolvedStyleColors` 必填闭环产出；
 * - 仅 `iconPack`/`controls`/`chrome`/`chatStage` 四类交互渲染器槽保留中性默认实现。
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

export interface PreferenceSuspensions {
  readonly suspendWallpaper: boolean;
  readonly suspendInkPack: boolean;
  readonly suspendAvatarSurge: boolean;
  readonly suspendMessageBubble: boolean;
  readonly suspendColorTransition: boolean;
}

export const DEFAULT_PREFERENCE_SUSPENSIONS: PreferenceSuspensions = Object.freeze({
  suspendWallpaper: false,
  suspendInkPack: false,
  suspendAvatarSurge: false,
  suspendMessageBubble: false,
  suspendColorTransition: false,
});

export function createPreferenceSuspensions(
  overrides?: Partial<PreferenceSuspensions>,
): PreferenceSuspensions {
  if (!overrides) return DEFAULT_PREFERENCE_SUSPENSIONS;
  return Object.freeze({
    ...DEFAULT_PREFERENCE_SUSPENSIONS,
    ...overrides,
  });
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
  readonly typography: StylePackTypographyTokens;
  readonly motion: StylePackMotionTokens;
  readonly cornerCurve: CornerCurve;
  readonly groupCardVariant: GroupCardVariant;
}

/**
 * 唯一对外色彩出口（全部 33 语义+流色+墨水字段 100% 必填，零 `?` 可选、零静默回退）：
 * - 27 项核心/外壳语义色槽 + 5 项 `flow` 实况拓扑色 + 4 槽 `ink` 文字墨水 + 包私有 `packVars`。
 */
export interface ResolvedStyleColors {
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
  readonly flow: BaseFlowColors;
  readonly ink: Readonly<Record<InkSlot, InkFill>>;
  readonly codeHighlight: ResolvedCodeHighlightColors;
  readonly packVars: CssPinMap;
}

/** 风格包单基调 9 槽表面编译结果（9 槽全部必填非空）。 */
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
  Partial<Record<AppIconKey, ComponentType<AppIconSlotProps>>>
>;

/** 可选控件 Renderer 覆盖表（未覆写自动回落 designsystem 中性默认组件实现） */
export interface StylePackControls {
  readonly Button?: ComponentType<ButtonProps>;
  readonly ButtonLabel?: ComponentType<ButtonLabelProps>;
  readonly IconButton?: ComponentType<IconButtonProps>;
  readonly Badge?: ComponentType<BadgeProps>;
  readonly TactileSwitch?: ComponentType<TactileSwitchProps>;
  readonly ChoiceChip?: ComponentType<ChoiceChipProps>;
  readonly SegmentedPill?: <T extends string>(props: SegmentedPillProps<T>) => ReactNode;
  readonly CardGroup?: ComponentType<CardGroupProps>;
  readonly EntityCard?: ComponentType<EntityCardProps>;
  readonly ListRow?: ComponentType<ListRowProps>;
  readonly OptionRow?: ComponentType<OptionRowProps>;
  readonly ModalDialog?: ComponentType<ModalDialogProps>;
  readonly SettingsSubTabs?: <T extends string>(props: SettingsSubTabsProps<T>) => ReactNode;
  readonly TextInput?: ComponentType<TextInputProps>;
  readonly TextArea?: ComponentType<TextAreaProps>;
  readonly NumberField?: ComponentType<NumberFieldProps>;
  readonly Select?: ComponentType<SelectProps>;
  readonly Checkbox?: ComponentType<CheckboxProps>;
  readonly Slider?: ComponentType<SliderProps>;
}

/** 可选壳体 Renderer 覆盖接口（全部纯 Props，未覆写自动回落中性默认壳体） */
export interface StylePackChrome {
  readonly DesktopShell?: ComponentType<ShellFrameModel>;
  readonly MobileShell?: ComponentType<ShellFrameModel>;
  readonly LockscreenShell?: ComponentType<LockscreenModel>;
  readonly WindowControls?: ComponentType<WindowControlsModel>;
}

/** 可选聊天主舞台 Renderer 覆盖接口（全部纯 Props，未覆写自动回落 DefaultChatStage） */
export interface StylePackChatStage {
  readonly MessageFrame?: ComponentType<ChatMessageFrameProps>;
  readonly ComposerChrome?: ComponentType<ChatComposerChromeProps>;
  readonly ChatSidebarFrame?: ComponentType<ChatSidebarFrameProps>;
  readonly TurnProcessChrome?: ComponentType<ChatTurnProcessChromeProps>;
}

/** 可选旧版 `surfaceByStyle.v3` 同基底单条迁移规格（由具体风格包自持，内核零包专属键名硬编码）。 */
export interface StylePackLegacyV3Migration {
  readonly expectedBaseKind: string;
  readonly fieldMap: Readonly<Record<string, string>>;
}

export interface StylePack {
  readonly id: StylePackId;
  readonly label: string;
  readonly description: string;
  readonly colorPolicy: ColorPolicy;
  readonly tuningSchema: StyleTuningSchema;
  readonly legacyV3Migration?: StylePackLegacyV3Migration;
  readonly suspensions: PreferenceSuspensions;
  readonly chromeMeta: StylePackChromeMeta;
  readonly tokens: StylePackTokens;
  readonly controlPins?: CssPinMap;
  readonly lightPins?: CssPinMap;
  readonly darkPins?: CssPinMap;
  readonly resolveColors: (
    baseInput: BaseColorInput,
    tuning: StyleTuningValues,
  ) => ResolvedStyleColors;
  readonly compileSurfaces: (
    resolvedColors: ResolvedStyleColors,
    isDark: boolean,
    tuning: StyleTuningValues,
  ) => CompiledPackSurface;
  readonly iconPack?: StylePackIconPack;
  readonly controls?: StylePackControls;
  readonly chrome?: StylePackChrome;
  readonly chatStage?: StylePackChatStage;
  readonly PreviewCard: ComponentType<StylePackPreviewProps>;
}
