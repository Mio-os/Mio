import type { ComponentType, ReactNode } from "react";
import type { BadgeProps } from "../components/Badge";
import type { ButtonLabelProps, ButtonProps } from "../components/Button";
import type { CardGroupProps } from "../components/CardGroup";
import type { ChoiceChipProps } from "../components/ChoiceChip";
import type { EntityCardProps } from "../components/EntityCard";
import type { IconButtonProps } from "../components/IconButton";
import type { ListRowProps } from "../components/ListRow";
import type { ModalDialogProps } from "../components/ModalDialog";
import type { SegmentedPillProps } from "../components/SegmentedPill";
import type { SettingsSubTabsProps } from "../components/SettingsSubTabs";
import type { TactileSwitchProps } from "../components/TactileSwitch";
import type { AppIconKey, AppIconSlotProps } from "../icons/AppIcons";
import type {
  ChatComposerChromeProps,
  ChatMessageFrameProps,
  ChatSidebarFrameProps,
  ChatTurnProcessChromeProps,
} from "./chatStageContracts";
import type { MioPalette } from "./presets";
import type { LockscreenModel, ShellFrameModel, WindowControlsModel } from "./shellContracts";
import type { StyleTuningSchema, StyleTuningValues } from "./styleTuning";
import type { SurfaceCanvasMode, SurfaceSlot, SurfaceSlotSpec } from "./surfaceEngine";

/**
 * Mio 桌面端开放式 StylePack 7+2 内核契约（内核零具体风格硬编码）：
 * 1. 标识与说明（id / label / description）
 * 2. 微调参数表（tuningSchema：参数白名单 + 设置 UI 同源声明）
 * 3. 全局偏好挂起表（suspensions：声明该风格暂挂哪些外置偏好而不破坏存档）
 * 4. 外壳元信息（chromeMeta：顶栏高度、画框圆角、内容是否穿透顶栏）
 * 5. 设计 Token 刻度（tokens：密度、圆角、间距、图标、控件、弹层、描边、排版、动效、曲率、分组卡）
 * 6. 声明式引脚表（controlPins / lightPins / darkPins：编译为原生 CSS 规则）
 * 7. 色彩派生与 9 槽单基调表面编译器（paletteTransform + compileSurfaces）
 * + 扩展槽 1（iconPack / controls / chrome / chatStage：预留 React Renderer 覆盖点）
 * + 扩展槽 2（PreviewCard：纯 Props 缩略图，零 store 依赖）
 */

export type BuiltinStylePackId = "mio_fluid" | "mio_neumorphism" | "mio_liquid_glass";
export type StylePackId = BuiltinStylePackId | (string & {});
export const DEFAULT_STYLE_PACK_ID: BuiltinStylePackId = "mio_fluid";

export type ShellVariant = "folder_frame" | "monolith_slab" | "floating_islands";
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
  /** UI 与正文主字体栈（派发至 --mio-font-ui） */
  readonly fontFamily: string;
  /** 等宽字体栈（派发至 --mio-font-mono） */
  readonly monoFontFamily: string;
  /** G1 排版字阶刻度（px） */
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
  readonly fastMs?: number;
  readonly normalMs?: number;
  readonly slowMs?: number;
}

export interface StylePackChromeMeta {
  readonly topBarHeightPx: number;
  readonly frameOuterRadiusPx: number;
  readonly bleedsLiveContent: boolean;
  /** 过渡期外壳标识（供 Task D4 前 `ShellFrameHost` 兼容派发） */
  readonly shellVariant?: ShellVariant;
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

/** 风格包色板派生结果：覆写后的语义表面色（含可选全色板语义通道）+ 本包自持 CSS 变量（切包时由内核按集合差值彻底清除）。 */
export interface ResolvedPackPalette {
  readonly bg: string;
  readonly surface: string;
  readonly surfaceLow: string;
  readonly surfaceContainer: string;
  readonly surfaceElevated: string;
  readonly border: string;
  readonly outline?: string;
  readonly text?: string;
  readonly textMuted?: string;
  readonly accent?: string;
  readonly accentFg?: string;
  readonly accentSoft?: string;
  readonly accentSoftFg?: string;
  readonly userBubble?: string;
  readonly danger?: string;
  readonly dangerFg?: string;
  readonly dangerSoft?: string;
  readonly success?: string;
  readonly packVars: CssPinMap;
}

/** 风格包单基调 9 槽表面编译结果。 */
export interface CompiledPackSurface {
  readonly canvasMode: SurfaceCanvasMode;
  readonly frameBorder: string;
  readonly userBubbleFg?: string;
  readonly userBubbleUsesAccentFill: boolean;
  readonly fallbackGrainOpacity?: number;
  readonly slots: Record<SurfaceSlot, SurfaceSlotSpec>;
}

export interface StylePackPreviewProps {
  readonly palette: MioPalette;
  readonly isDark: boolean;
  readonly tuning?: StyleTuningValues;
}

export type StylePackIconPack = Readonly<
  Partial<Record<AppIconKey, ComponentType<AppIconSlotProps>>>
>;

/** 可选控件 Renderer 覆盖表（全部可选，未覆写自动回落 designsystem 默认组件实现） */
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
  readonly ModalDialog?: ComponentType<ModalDialogProps>;
  readonly SettingsSubTabs?: <T extends string>(props: SettingsSubTabsProps<T>) => ReactNode;
}

/** 可选壳体 Renderer 覆盖接口（全部纯 Props，零 store/Tauri 依赖，未覆写自动回落默认壳体） */
export interface StylePackChrome {
  readonly DesktopShell?: ComponentType<ShellFrameModel>;
  readonly MobileShell?: ComponentType<ShellFrameModel>;
  readonly LockscreenShell?: ComponentType<LockscreenModel>;
  readonly WindowControls?: ComponentType<WindowControlsModel>;
}

/** 可选聊天主舞台 Renderer 覆盖接口（全部纯 Props，零 store/Tauri 依赖，未覆写自动回落 DefaultChatStage） */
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
  readonly tuningSchema: StyleTuningSchema;
  readonly legacyV3Migration?: StylePackLegacyV3Migration;
  readonly suspensions: PreferenceSuspensions;
  readonly chromeMeta: StylePackChromeMeta;
  readonly tokens: StylePackTokens;
  readonly controlPins?: CssPinMap;
  readonly lightPins?: CssPinMap;
  readonly darkPins?: CssPinMap;
  readonly paletteTransform: (
    basePalette: MioPalette,
    isDark: boolean,
    tuning: StyleTuningValues,
  ) => ResolvedPackPalette;
  readonly compileSurfaces: (
    resolvedPalette: ResolvedPackPalette,
    isDark: boolean,
    tuning: StyleTuningValues,
  ) => CompiledPackSurface;
  readonly iconPack?: StylePackIconPack;
  readonly controls?: StylePackControls;
  readonly chrome?: StylePackChrome;
  readonly chatStage?: StylePackChatStage;
  readonly PreviewCard: ComponentType<StylePackPreviewProps>;
}
