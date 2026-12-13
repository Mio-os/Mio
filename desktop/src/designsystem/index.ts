/**
 * Mio 桌面端设计系统唯一派发总出口（对齐安卓 `client:designsystem`）：
 * 铁律：本模块零业务、零 `shell/`、零 `store/`、零 `features/`、零 `api/`、零 `@tauri-apps/*` 依赖。
 */

export {
  SURFACE_SLOTS,
  resolveSurfacePack,
  applySurfacePackToDocument,
  type SurfaceSlot,
  type SurfaceSlotSpec,
  type SurfacePack,
} from "./theme/surfaceEngine";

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
  applyMioThemeToDocument,
  type ThemePresetId,
  type ColorMode,
  type SurfaceStyle,
  type MioPalette,
  type ThemePresetDefinition,
} from "./theme/presets";

export {
  M3_VARIANT_OPTIONS,
  generateM3Palette,
  previewM3Swatches,
  type M3SchemeVariant,
  type SavedCustomTheme,
} from "./theme/m3Generator";
export { initKeyboardNavFocusGuard } from "./theme/focusRing";
export { scheduleGpuCompositorWarmup } from "./theme/gpuWarmup";

export { Surface, surfaceSlotClass } from "./components/Surface";
export { CardGroup, type CardGroupProps } from "./components/CardGroup";
export { ListRow, type ListRowProps } from "./components/ListRow";
export { EntityCard } from "./components/EntityCard";
export { EntityIcon, type EntityIconShape, type EntityBrandType } from "./components/EntityIcon";
export {
  Button,
  PRIMARY_BTN_CLS,
  GHOST_BTN_CLS,
  DANGER_BTN_CLS,
  DANGER_SOLID_BTN_CLS,
  type ButtonProps,
  type ButtonVariant,
  type ButtonSize,
} from "./components/Button";
export {
  FIELD_CLS,
  FieldLabel,
  TextInput,
  TextArea,
  Select,
  SwitchRow,
  StatusBanner,
} from "./components/FormControls";
export { ModalDialog } from "./components/ModalDialog";
export { ConfirmDialog, type ConfirmDialogProps } from "./components/ConfirmDialog";
export { Popover } from "./components/Popover";
export { ToastHost, showToast, dismissToast, type ToastTone, type ToastItem } from "./components/ToastHost";
export { SegmentedPill, type SegmentedOption } from "./components/SegmentedPill";
export { MasterDetailLayout, type MasterDetailLayoutProps } from "./components/MasterDetailLayout";
export { DetailPanelHeader, type DetailPanelHeaderProps } from "./components/DetailPanelHeader";
export { SettingsSubTabs, type SettingsSubTabsProps } from "./components/SettingsSubTabs";
export {
  SettingsCreateActionProvider,
  useSettingsCreateAction,
  type SettingsCreateActionPayload,
} from "./components/SettingsActionContext";
export { TactileSwitch } from "./components/TactileSwitch";
export { EmptyState } from "./components/EmptyState";
export { IconButton } from "./components/IconButton";
export { ErrorBoundary } from "./components/ErrorBoundary";
export { ContentReveal, type ContentRevealProps } from "./components/ContentReveal";
export { ResizeHandle } from "./components/ResizeHandle";
export {
  ColumnResizeHandles,
  type ColumnResizeHandlesProps,
} from "./components/ColumnResizeHandles";
export { AppIcons, type AppIconName } from "./icons/AppIcons";
export {
  ModelBrandIcon,
  modelFallbackLetter,
  resolveModelBrandAsset,
} from "./icons/ModelBrandIcon";
export { resolveProviderBrandAsset, type ProviderBrandAsset } from "./icons/providerBrandAssets";
