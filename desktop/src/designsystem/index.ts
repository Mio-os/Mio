/**
 * Mio 桌面端设计系统唯一派发总出口（L2A 契约、中性默认实现与 UI 原语总入口）：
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
  type StyleTuningValue,
  type StyleTuningValues,
} from "./core/styleTuning";

export {
  CODE_HIGHLIGHT_KEYS,
  INK_SLOTS,
  SWATCH_FAN_OFFSETS_PX,
  StyleSystemNotInitializedError,
  isColorSystemInitialized,
  getColorCatalogFacade,
  type ThemePresetId,
  type ColorMode,
  type M3SchemeVariant,
  type SavedCustomTheme,
  type MioPalette,
  type ThemePresetDefinition,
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
  DEFAULT_PREFERENCE_SUSPENSIONS,
  createPreferenceSuspensions,
  resolveInkSlots,
  buildSolidInkSlots,
  type ColorPolicy,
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
  type CssPinMap,
  type PreferenceSuspensions,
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
  type StylePackLegacyV3Migration,
  type StylePack,
} from "./core/stylePack";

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

export {
  validateExternalStylePackPayload,
  type ExternalStylePackValidationResult,
} from "./core/externalStylePackValidator";

export { buildStyleKitCssRule, getNeutralPreviewShadowPins } from "./core/styleKitCssCompiler";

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
  migrateLegacySurfaceV3Entry,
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
  useStylePackTuning,
  useStylePackIcon,
  useStylePackControl,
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
  DefaultChatComposerChrome,
  DefaultChatMessageFrame,
  DefaultChatSidebarFrame,
  DefaultChatTurnProcessChrome,
  DefaultDesktopShell,
  DefaultMobileShell,
  DefaultLockscreenShell,
  WindowControlsCluster,
  type WindowControlsClusterProps,
} from "./core/defaults";

export {
  SURFACE_SLOTS,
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
  VIEWPORT_EDGE_GAP_PX,
  ANCHOR_GAP_PX,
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
  DefaultOptionRow,
  OptionRow,
  OptionSectionHeader,
  MenuDivider,
  MenuSubHeader,
  type OptionRowProps,
  type OptionSectionHeaderProps,
  type MenuSubHeaderProps,
} from "./components/OptionRow";
export { ChoiceChip, type ChoiceChipProps } from "./components/ChoiceChip";
export {
  SectionLabel,
  ReadOnlyFieldRow,
  CornerCountBadge,
  type SectionLabelProps,
  type ReadOnlyFieldRowProps,
  type CornerCountBadgeProps,
} from "./components/SemanticPrimitives";
export { EntityCard, type EntityCardProps } from "./components/EntityCard";
export { EntityIcon, type EntityIconShape, type EntityBrandType } from "./components/EntityIcon";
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
  FieldLabel,
  TextInput,
  TextArea,
  Select,
  SettingRow,
  DefaultNumberField,
  NumberField,
  Slider,
  DefaultCheckbox,
  Checkbox,
  SwitchRow,
  StatusBanner,
  type SelectOption,
  type SelectProps,
  type SelectVariant,
  type SelectChangeEvent,
  type SettingRowProps,
  type NumberFieldProps,
  type StatusBannerProps,
  type SliderProps,
  type CheckboxProps,
  type TextInputProps,
  type TextAreaProps,
} from "./components/FormControls";
export { ModalDialog, type ModalDialogProps } from "./components/ModalDialog";
export { ConfirmDialog, type ConfirmDialogProps } from "./components/ConfirmDialog";
export { Popover } from "./components/Popover";
export { pushEscapeHandler, hasActiveEscapeLayer } from "./components/escapeStack";
export { ToastHost, showToast, dismissToast, type ToastTone, type ToastItem } from "./components/ToastHost";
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
export {
  ShimmerBox,
  LoadableContent,
  type ShimmerBoxProps,
  type LoadableContentProps,
} from "./components/LoadableContent";
export { IconButton, type IconButtonProps } from "./components/IconButton";
export { ErrorBoundary } from "./components/ErrorBoundary";
export { ContentReveal, type ContentRevealProps } from "./components/ContentReveal";
export { ResizeHandle } from "./components/ResizeHandle";
export {
  ColumnResizeHandles,
  type ColumnResizeHandlesProps,
} from "./components/ColumnResizeHandles";
export {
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
