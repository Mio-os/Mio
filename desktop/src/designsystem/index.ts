/**
 * Mio 桌面端设计系统唯一派发总出口（对齐安卓 `client:designsystem`）：
 * 颜色、材质槽、文字墨水渐变、图标与公共基础组件由此统一对外暴露。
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

export { Surface, surfaceSlotClass } from "./components/Surface";
export { CardGroup, type CardGroupProps } from "./components/CardGroup";
export { ListRow, type ListRowProps } from "./components/ListRow";
export { EntityCard } from "./components/EntityCard";
export { EntityIcon } from "./components/EntityIcon";
export { ModalDialog } from "./components/ModalDialog";
export { Popover } from "./components/Popover";
export { SegmentedPill } from "./components/SegmentedPill";
export { TactileSwitch } from "./components/TactileSwitch";
export { EmptyState } from "./components/EmptyState";
export { IconButton } from "./components/IconButton";
export { ErrorBoundary } from "./components/ErrorBoundary";
export { ResizeHandle } from "./components/ResizeHandle";
export { DesktopFolderFrame } from "./components/DesktopFolderFrame";
export { AppIcons, type AppIconName } from "./icons/AppIcons";
export { ModelBrandIcon } from "./icons/ModelBrandIcon";
