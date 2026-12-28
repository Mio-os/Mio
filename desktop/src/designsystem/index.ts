/**
 * Mio 桌面端设计系统唯一派发总出口（对齐安卓 `client:designsystem`）：
 * 铁律：本模块零业务、零 `shell/`、零 `store/`、零 `features/`、零 `api/`、零 `@tauri-apps/*` 依赖；
 * 外部模块一律从 `@/designsystem` 导入，禁止穿透内部子路径。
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
} from "./theme/styleTuning";

export {
  DEFAULT_STYLE_PACK_ID,
  DEFAULT_PREFERENCE_SUSPENSIONS,
  createPreferenceSuspensions,
  type BuiltinStylePackId,
  type StylePackId,
  type CssPinMap,
  type PreferenceSuspensions,
  type StylePackTypographyTokens,
  type MotionParadigm,
  type PressFeedbackMode,
  type PopoverTransitionMode,
  type StylePackMotionTokens,
  type StylePackChromeMeta,
  type StylePackTokens,
  type ResolvedPackPalette,
  type CompiledPackSurface,
  type StylePackPreviewProps,
  type StylePackIconPack,
  type StylePackControls,
  type StylePackChrome,
  type StylePackChatStage,
  type StylePackLegacyV3Migration,
  type StylePack,
} from "./theme/stylePack";

export {
  BUILTIN_STYLE_PACKS,
  STYLE_PACK_LIST,
  isSyntacticallySafeStyleKitId,
  isBuiltinStylePackId,
  isStylePackId,
  getAllStylePacks,
  resolveStylePack,
  registerStylePack,
  unregisterStylePack,
  subscribeStylePackRegistry,
  syncDynamicStylePackSheet,
  migrateLegacySurfaceV3Entry,
  type StylePackRegistryEvent,
} from "./theme/stylePackRegistry";

export {
  isDevStylePacksAvailable,
  areDevStylePacksEnabled,
  setDevStylePacksEnabled,
  subscribeDevStylePacks,
} from "./theme/devStylePackBridge";

export {
  applyResolvedStylePackToDocument,
  getActiveAppliedStylePack,
  subscribeActiveStylePack,
  SAFE_PACK_VAR_NAME_RE,
  type ActiveStylePackSnapshot,
} from "./theme/stylePackApplier";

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
} from "./theme/stylePackContext";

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
} from "./theme/shellContracts";

export {
  type ChatMessageRole,
  type ChatMessageBatchPosition,
  type ChatMessageFrameProps,
  type ChatComposerChromeProps,
  type ChatSidebarFrameProps,
  type ChatTurnProcessVariant,
  type ChatTurnProcessChromeProps,
} from "./theme/chatStageContracts";

export {
  fluidPack,
  FLUID_TUNING_SCHEMA,
  FluidDesktopShell,
  FluidPreviewCard,
  buildClippedCanvasPath,
  type CanvasClipGeometry,
  type ClipPillRect,
} from "./theme/packs/fluid";
export {
  neumorphismPack,
  MonolithDesktopShell,
  NEUMORPHISM_CONTROLS,
  NEUMORPHISM_TUNING_SCHEMA,
  NeumorphismPreviewCard,
  deriveMonolithPalette,
  buildMonolithCssVars,
  type MonolithTokens,
} from "./theme/packs/neumorphism";
export {
  liquidGlassPack,
  FloatingIslandsDesktopShell,
  LIQUID_GLASS_TUNING_SCHEMA,
  LiquidGlassPreviewCard,
  deriveLiquidGlassPalette,
  buildLiquidGlassCssVars,
  type LiquidGlassTokens,
} from "./theme/packs/liquid_glass";
export {
  DefaultChatComposerChrome,
  DefaultChatMessageFrame,
  DefaultChatSidebarFrame,
  DefaultChatTurnProcessChrome,
  DefaultMobileShell,
  DefaultLockscreenShell,
  WindowControlsCluster,
  type WindowControlsClusterProps,
} from "./theme/packs/shared";

export {
  DEFAULT_STYLE_KIT_ID,
  STYLE_KITS,
  STYLE_KIT_LIST,
  isBuiltinStyleKitId,
  isStyleKitId,
  getAllStyleKits,
  registerStyleKit,
  unregisterStyleKit,
  subscribeStyleKitRegistry,
  buildStyleKitCssRule,
  isSafeStyleKitCssValue,
  resolveStyleKit,
  defaultSurfaceRecipeForStyleKit,
  applyStyleKitToDocument,
  type StyleKitRegistryEvent,
  type BuiltinStyleKitId,
  type StyleKitId,
  type ShellVariant,
  type SlotElevation,
  type SlotTranslucency,
  type GroupCardVariant,
  type CornerCurve,
  type CanvasThemeMode,
  type ChromeBlurTarget,
  type SlotTopology,
  type StyleKitChrome,
  type StyleKitTypography,
  type StyleKitRadii,
  type StyleKitSpacing,
  type StyleKitIcons,
  type StyleKitControls,
  type StyleKitOverlays,
  type StyleKitBorders,
  type StyleKitMotion,
  type StyleKitSurfaceCapabilities,
  type StyleKitDefinition,
} from "./theme/styleKits";

export {
  SURFACE_SLOTS,
  BUILTIN_SURFACE_PACK_IDS,
  BUILTIN_SURFACE_RECIPES,
  SURFACE_BASE_KIND_OPTIONS,
  SURFACE_BASE_PROFILES,
  DEFAULT_SURFACE_PACK_ID,
  isBuiltinSurfacePackId,
  isSurfaceBaseKind,
  normalizeSurfacePackRecipe,
  resolveSurfacePackRecipe,
  isSurfaceRecipeEqual,
  surfaceRecipeSuspendsWallpaper,
  buildSurfaceMaterialPack,
  resolveSurfaceMaterialPack,
  composeSurfacePack,
  buildSlotGrainImage,
  buildCompiledPackSlotCssVars,
  buildComposedSlotCssVars,
  applyComposedSurfaceToDocument,
  type SurfaceBaseProfile,
  type SurfaceSlot,
  type BuiltinSurfacePackId,
  type SurfacePackId,
  type SurfaceBaseKind,
  type SurfaceCanvasMode,
  type SurfacePackRecipe,
  type SurfaceMaterialSlotSpec,
  type SurfaceMaterialPack,
  type SurfaceSlotSpec,
  type ComposedSurfacePack,
} from "./theme/surfaceEngine";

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
} from "./theme/surfaceLighting";

export {
  resolveSemanticSurfaceVars,
} from "./theme/surfaceBaseProfiles";

export {
  INK_PACK_LIST,
  INK_PACK_MAP,
  applyInkPackToDocument,
  type InkPackId,
  type InkSlot,
  type InkFill,
  type InkPackDefinition,
} from "./theme/inkEngine";

export {
  THEME_PRESETS,
  THEME_PRESET_LIST,
  resolveThemePalette,
  applyMioThemeToDocument,
  type ThemePresetId,
  type ColorMode,
  type MioPalette,
  type ThemePresetDefinition,
} from "./theme/presets";

export {
  M3_VARIANT_OPTIONS,
  generateM3Palette,
  previewM3Swatches,
  buildM3ChromaticRamp,
  type M3SchemeVariant,
  type SavedCustomTheme,
} from "./theme/m3Generator";

export {
  SWATCH_FAN_OFFSETS_PX,
  getHexLuminance,
  derivePaletteChromaticRamp,
  buildPresetSwatchDeck,
  buildM3SwatchDeck,
  type ThemeSwatchLayer,
  type ThemeSwatchDeck,
} from "./theme/swatchDeck";

export {
  FONT_WEIGHT_OPTIONS,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  type FontWeightOption,
} from "./theme/typography";

export {
  GRADIENT_PRESETS,
  DEFAULT_BG_GRADIENT_ID,
  DEFAULT_BG_SOLID_COLOR,
  DEFAULT_CUSTOM_SEED_HEX,
  resolveGradientPreset,
  type GradientPreset,
} from "./theme/gradients";

export {
  TOP_BAR_HEIGHT_PX,
  FRAME_OUTER_RADIUS_PX,
  VIEWPORT_EDGE_GAP_PX,
  ANCHOR_GAP_PX,
  Z_LAYER,
  Z_CLASS,
  type ZLayerName,
} from "./theme/layers";

export {
  resolveModelIconUrl,
  resolveProviderIconUrl,
  resolvePetPackSpriteUrl,
  resolveFaviconUrl,
} from "./assets/assetRegistry";

export { initKeyboardNavFocusGuard } from "./theme/focusRing";
export {
  runGpuCompositorWarmup,
  type GpuWarmupOptions,
  type GpuWarmupResult,
} from "./theme/gpuWarmup";

export {
  Surface,
  surfaceSlotClass,
  type SurfaceProps,
  type SurfaceTag,
  type SurfaceRadius,
} from "./components/Surface";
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
  Button,
  ButtonLabel,
  type ButtonProps,
  type ButtonLabelProps,
  type ButtonPressFeedback,
  type ButtonVariant,
  type ButtonSize,
} from "./components/Button";
export {
  FieldLabel,
  TextInput,
  TextArea,
  Select,
  SettingRow,
  NumberField,
  Slider,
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
