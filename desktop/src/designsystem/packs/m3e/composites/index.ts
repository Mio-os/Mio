import type { StylePackComposites } from "../../../core/stylePackComposites";
import {
  M3eDetailPanelHeader,
  M3eEntityIcon,
  M3eInteractiveSurfaceCard,
  M3eShimmerBox,
} from "./M3eCardComposites";
import {
  M3eFieldLabel,
  M3eMenuDivider,
  M3eMenuSubHeader,
  M3eOptionSectionHeader,
  M3eSettingRow,
  M3eStatusBanner,
  M3eStatusDot,
  M3eSwitchRow,
} from "./M3eFormAndMenuComposites";
import { M3eConfirmDialog, M3ePopover, M3eToastHost } from "./M3eOverlayComposites";

export {
  M3eConfirmDialog,
  M3eDetailPanelHeader,
  M3eEntityIcon,
  M3eFieldLabel,
  M3eInteractiveSurfaceCard,
  M3eMenuDivider,
  M3eMenuSubHeader,
  M3eOptionSectionHeader,
  M3ePopover,
  M3eSettingRow,
  M3eShimmerBox,
  M3eStatusBanner,
  M3eStatusDot,
  M3eSwitchRow,
  M3eToastHost,
};

/**
 * Material 3 Expressive（`mio_m3e`）15 / 15 全量原生复合组件覆写表（零 `Default*`、零派发壳循环依赖、模块级冻结稳定引用）。
 */
export const M3E_COMPOSITES: Required<StylePackComposites> = Object.freeze({
  Popover: M3ePopover,
  ToastHost: M3eToastHost,
  ConfirmDialog: M3eConfirmDialog,
  DetailPanelHeader: M3eDetailPanelHeader,
  InteractiveSurfaceCard: M3eInteractiveSurfaceCard,
  EntityIcon: M3eEntityIcon,
  FieldLabel: M3eFieldLabel,
  SettingRow: M3eSettingRow,
  SwitchRow: M3eSwitchRow,
  StatusBanner: M3eStatusBanner,
  StatusDot: M3eStatusDot,
  OptionSectionHeader: M3eOptionSectionHeader,
  MenuDivider: M3eMenuDivider,
  MenuSubHeader: M3eMenuSubHeader,
  ShimmerBox: M3eShimmerBox,
});
