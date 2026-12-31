/**
 * Mio 桌面端设计系统唯一派发总出口（L2A 零默认纯契约与 UI 派发原语总入口）：
 * 铁律：
 * - 零 L1 色彩原料源（色板预设、M3 生成器、墨水包表、默认种子色等）导出，配置期只读目录仅通过 `getColorCatalogFacade()` 访问；
 * - 零 L2B 具体风格包实例与专属壳体导出，外部模块严禁穿透 `color/` 或 `packs/` 子路径；
 * - 零业务、`shell/`、`store/`、`features/`、`api/`、`@tauri-apps/*` 依赖。
 */

export {
  defaultTuningValues,
  sanitizeTuningValues,
  isTuningCustomized,
  readNumberTuning,
  readBooleanTuning,
  readStringTuning,
  type FloatRangeTuningParam,
  type BooleanTuningParam,
  type EnumTuningOption,
  type EnumTuningParam,
  type StyleTuningParam,
  type StyleTuningSchema,
  type StyleTuningSection,
  type StyleTuningValue,
  type StyleTuningValues,
  type StyleTuningVisibleWhen,
} from "./core/styleTuning";

export {
  APP_TEXT_COLOR_KEYS,
  CODE_HIGHLIGHT_KEYS,
  COLOR_SCHEME_48_KEYS,
  EXTEND_COLOR_KEYS,
  INK_SLOTS,
  M3_SCHEME_VARIANTS,
  SWATCH_FAN_OFFSETS_PX,
  StyleSystemNotInitializedError,
  camelToKebab,
  codeHighlightCssVarName,
  extendColorCssVarName,
  isColorSystemInitialized,
  getColorCatalogFacade,
  scheme48CssVarName,
  textColorCssVarName,
  type AppTextColorKey,
  type AppTextColors,
  type CodeHighlightKey,
  type ColorMode,
  type ColorPresetImportError,
  type ColorPresetImportErrorCode,
  type ColorPresetImportResult,
  type ColorScheme48,
  type ColorScheme48Key,
  type ExtendColorKey,
  type ExtendColors,
  type M3SchemeVariant,
  type MioPalette,
  type SavedCustomTheme,
  type ThemeColorMode,
  type ThemePresetDefinition,
  type ThemePresetId,
  type ThemeSpec,
  type InkPackId,
  type InkSlot,
  type InkPackSlotSpec,
  type InkFill,
  type InkPackDefinition,
  type BaseFlowColors,
  type ResolvedCodeHighlightColors,
  type BaseColorInput,
  type ThemeSwatchLayer,
  type ThemeSwatchDeck,
  type ColorSource,
  type ColorCatalogFacade,
} from "./core/colorCatalog";

export {
  COLOR_POLICIES,
  REQUIRED_STYLE_PACK_COMMON_PIN_KEYS,
  REQUIRED_STYLE_PACK_CSS_PIN_KEYS,
  REQUIRED_STYLE_PACK_MODE_PIN_KEYS,
  STYLE_CAPABILITIES,
  STYLE_PACK_CONTROL_KEYS,
  packSupportsCapability,
  resolveStyleBoolSetting,
  resolveInkSlots,
  buildSolidInkSlots,
  type ColorPolicy,
  type StyleCapability,
  type StylePackId,
  type GroupCardVariant,
  type CornerCurve,
  type StyleKitChrome,
  type StyleKitTypography,
  type StyleKitRadii,
  type StyleKitSpacing,
  type StyleKitIcons,
  type StyleKitControls,
  type StyleKitOverlays,
  type StyleKitBorders,
  type StylePackBaselines,
  type CssPinMap,
  type StylePackTypographyTokens,
  type MotionParadigm,
  type PressFeedbackMode,
  type PopoverTransitionMode,
  type StylePackMotionTokens,
  type StylePackChromeMeta,
  type StylePackTokens,
  type ResolvedStyleColors,
  type CompiledPackSurface,
  type StylePackPreviewProps,
  type StylePackIconPack,
  type StylePackControls,
  type StylePackChrome,
  type StylePackChatStage,
  type StylePack,
} from "./core/stylePack";

export {
  STYLE_PACK_COMPOSITE_KEYS,
  type StylePackCompositeKey,
  type StylePackComposites,
} from "./core/stylePackComposites";

export {
  StylePackValidationError,
  SAFE_PACK_VAR_NAME_RE,
  SAFE_PIN_NAME_RE,
  isSyntacticallySafeStyleKitId,
  isSafeStyleKitCssValue,
  validateStylePackDefinition,
  validateResolvedStyleColors,
  validateCompiledPackSurface,
  type StylePackValidationIssue,
} from "./core/stylePackValidation";

export { buildStyleKitCssRule } from "./core/styleKitCssCompiler";

export {
  bootstrapStyleSystem,
  resetStyleSystemForTest,
  isStyleSystemInitialized,
  getPrimaryStylePackId,
  isStylePackId,
  getAllStylePacks,
  resolveStylePack,
  registerStylePack,
  unregisterStylePack,
  subscribeStylePackRegistry,
  syncDynamicStylePackSheet,
  type StyleSystemBootstrapConfig,
  type StylePackRegistryEvent,
} from "./core/stylePackRegistry";

export {
  isDevStylePacksAvailable,
  areDevStylePacksEnabled,
  setDevStylePacksEnabled,
  subscribeDevStylePacks,
} from "./core/devStylePackBridge";

export {
  applyResolvedStylePackToDocument,
  getActiveAppliedStylePack,
  getActiveAppliedStylePackSnapshot,
  subscribeActiveStylePack,
  subscribeActiveStylePackState,
  type ActiveStylePackSnapshot,
} from "./core/stylePackApplier";

export {
  StylePackProvider,
  useStylePackContext,
  useActiveStylePack,
  useStylePack,
  useStylePackBaseline,
  useStylePackTuning,
  useStylePackIcon,
  useStylePackControl,
  useStylePackComposite,
  useStylePackChatStage,
  useStylePackMotion,
  type StylePackContextValue,
  type StylePackProviderProps,
} from "./core/stylePackContext";

export {
  type ShellFluidMetrics,
  type ShellBackgroundMode,
  type ShellBackgroundState,
  type ShellNavItem,
  type WindowControlsSide,
  type WindowControlsButtonStyle,
  type WindowControlsIcons,
  type WindowControlsModel,
  type ShellWindowChromeActions,
  type ShellFrameModel,
  type LockscreenPhase,
  type LockscreenStatusSnapshot,
  type LockscreenIcons,
  type LockscreenModel,
} from "./core/shellContracts";

export {
  type ChatMessageRole,
  type ChatMessageBatchPosition,
  type ChatMessageFrameProps,
  type ChatComposerChromeProps,
  type ChatSidebarFrameProps,
  type ChatTurnProcessVariant,
  type ChatTurnProcessChromeProps,
} from "./core/chatStageContracts";

export {
  SURFACE_SLOTS,
  OPAQUE_BG_SLOTS,
  buildSlotGrainImage,
  buildCompiledPackSlotCssVars,
  type SurfaceSlot,
  type SurfaceCanvasMode,
  type SurfaceSlotSpec,
} from "./core/surfaceEngine";

export {
  parseHexRgb,
  rgbToHex,
  mixRgb,
  rgbaStr,
  srgbPerceptualLuma,
  clampLuma,
  type Rgb,
  type OpticalPaletteInput,
  type SemanticSurfacePaletteInput,
  type SemanticSurfaceVars,
} from "./core/surfaceLighting";

export {
  FONT_WEIGHT_OPTIONS,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  type FontWeightOption,
} from "./core/typography";

export {
  GRADIENT_PRESETS,
  DEFAULT_BG_GRADIENT_ID,
  DEFAULT_BG_SOLID_COLOR,
  resolveGradientPreset,
  type GradientPreset,
} from "./core/gradients";

export {
  TOP_BAR_HEIGHT_PX,
  FRAME_OUTER_RADIUS_PX,
  Z_LAYER,
  Z_CLASS,
  type ZLayerName,
} from "./core/layers";

export {
  resolveModelIconUrl,
  resolveProviderIconUrl,
  resolvePetPackSpriteUrl,
  resolveFaviconUrl,
} from "./assets/assetRegistry";

export { initKeyboardNavFocusGuard } from "./core/focusRing";
export {
  runGpuCompositorWarmup,
  type GpuWarmupOptions,
  type GpuWarmupResult,
} from "./core/gpuWarmup";

export {
  Surface,
  surfaceSlotClass,
  type SurfaceProps,
  type SurfaceTag,
  type SurfaceRadius,
} from "./components/Surface";
export {
  InteractiveSurfaceCard,
  type InteractiveSurfaceCardProps,
} from "./components/InteractiveSurfaceCard";
export { CardGroup, type CardGroupProps } from "./components/CardGroup";
export {
  StyleTuningPanel,
  type StyleTuningPanelProps,
} from "./components/StyleTuningPanel";
export { ListRow, type ListRowProps } from "./components/ListRow";
export {
  OptionRow,
  OptionSectionHeader,
  MenuDivider,
  MenuSubHeader,
  type OptionRowProps,
  type OptionSectionHeaderProps,
  type MenuDividerProps,
  type MenuSubHeaderProps,
} from "./components/OptionRow";
export { ChoiceChip, type ChoiceChipProps } from "./components/ChoiceChip";
export { EntityCard, type EntityCardProps } from "./components/EntityCard";
export {
  EntityIcon,
  type EntityIconProps,
  type EntityIconShape,
  type EntityBrandType,
} from "./components/EntityIcon";
export {
  ImageWithFallback,
  type ImageWithFallbackProps,
} from "./components/ImageWithFallback";
export {
  Badge,
  StatusDot,
  type BadgeProps,
  type BadgeTone,
  type BadgeSize,
  type StatusDotProps,
  type StatusDotTone,
} from "./components/Badge";
export {
  NativeButton,
} from "./components/buttonBase";
export {
  Button,
  ButtonLabel,
  type ButtonProps,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonSurfaceSlot,
  type ButtonVariant,
  type ButtonSize,
} from "./components/Button";
export {
  TextInput,
  TextArea,
  Select,
  NumberField,
  Slider,
  Checkbox,
  type SelectOption,
  type SelectProps,
  type SelectVariant,
  type SelectChangeEvent,
  type NumberFieldProps,
  type SliderProps,
  type CheckboxProps,
  type TextInputProps,
  type TextAreaProps,
} from "./components/FormControls";
export {
  FieldLabel,
  SettingRow,
  SwitchRow,
  StatusBanner,
  type FieldLabelProps,
  type SettingRowProps,
  type SwitchRowProps,
  type StatusBannerProps,
} from "./components/FormComposites";
export { ModalDialog, type ModalDialogProps } from "./components/ModalDialog";
export { ConfirmDialog, type ConfirmDialogProps } from "./components/ConfirmDialog";
export { Popover, type PopoverProps } from "./components/Popover";
export { pushEscapeHandler, hasActiveEscapeLayer } from "./components/escapeStack";
export {
  ToastHost,
  showToast,
  dismissToast,
  type ToastTone,
  type ToastItem,
  type ToastHostSlotProps,
} from "./components/ToastHost";
export {
  SegmentedPill,
  type SegmentedOption,
  type SegmentedPillProps,
} from "./components/SegmentedPill";
export { MasterDetailLayout, type MasterDetailLayoutProps } from "./components/MasterDetailLayout";
export { DetailPanelHeader, type DetailPanelHeaderProps } from "./components/DetailPanelHeader";
export { SettingsSubTabs, type SettingsSubTabsProps } from "./components/SettingsSubTabs";
export {
  SettingsCreateActionProvider,
  useSettingsCreateAction,
  type SettingsCreateActionPayload,
} from "./components/SettingsActionContext";
export { TactileSwitch, type TactileSwitchProps } from "./components/TactileSwitch";
export { EmptyState, type EmptyStateProps } from "./components/EmptyState";
export { ShimmerBox, type ShimmerBoxProps } from "./components/ShimmerBox";
export { IconButton, type IconButtonProps } from "./components/IconButton";
export { ErrorBoundary } from "./components/ErrorBoundary";
export { ContentReveal, type ContentRevealProps } from "./components/ContentReveal";
export { ResizeHandle, type ResizeHandleProps } from "./components/ResizeHandle";
export {
  ColumnResizeHandles,
  type ColumnResizeHandlesProps,
} from "./components/ColumnResizeHandles";
export {
  APP_ICON_KEYS,
  AppIcons,
  type AppIconKey,
  type AppIconName,
  type AppIconSlotProps,
  type AppIconComponent,
} from "./icons/AppIcons";
export { AppIcon, type AppIconProps, type AppIconSize } from "./icons/AppIcon";
export {
  BrandSpriteHost,
  brandSymbolId,
  BRAND_SPRITE_FINGERPRINT,
  BRAND_SPRITE_IDS,
} from "./icons/BrandSpriteHost";
export {
  ModelBrandIcon,
  modelFallbackLetter,
  resolveModelBrandAsset,
} from "./icons/ModelBrandIcon";
export { resolveProviderBrandAsset, type ProviderBrandAsset } from "./icons/providerBrandAssets";
