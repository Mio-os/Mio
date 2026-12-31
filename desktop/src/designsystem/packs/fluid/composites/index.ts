import type { StylePackComposites } from "../../../core/stylePackComposites";
import {
  FluidDetailPanelHeader,
  FluidEntityIcon,
  FluidInteractiveSurfaceCard,
  FluidShimmerBox,
} from "./FluidCardComposites";
import {
  FluidFieldLabel,
  FluidMenuDivider,
  FluidMenuSubHeader,
  FluidOptionSectionHeader,
  FluidSettingRow,
  FluidStatusBanner,
  FluidStatusDot,
  FluidSwitchRow,
} from "./FluidFormAndMenuComposites";
import {
  FluidConfirmDialog,
  FluidPopover,
  FluidToastHost,
} from "./FluidOverlayComposites";

export {
  FluidConfirmDialog,
  FluidDetailPanelHeader,
  FluidEntityIcon,
  FluidFieldLabel,
  FluidInteractiveSurfaceCard,
  FluidMenuDivider,
  FluidMenuSubHeader,
  FluidOptionSectionHeader,
  FluidPopover,
  FluidSettingRow,
  FluidShimmerBox,
  FluidStatusBanner,
  FluidStatusDot,
  FluidSwitchRow,
  FluidToastHost,
};

/**
 * Mio 流体画框（`mio_fluid`）15 / 15 全量原生复合组件覆写表（零 `Default*`、零派发壳循环依赖、模块级冻结稳定引用）。
 */
export const FLUID_COMPOSITES: Required<StylePackComposites> = Object.freeze({
  Popover: FluidPopover,
  ToastHost: FluidToastHost,
  ConfirmDialog: FluidConfirmDialog,
  DetailPanelHeader: FluidDetailPanelHeader,
  InteractiveSurfaceCard: FluidInteractiveSurfaceCard,
  EntityIcon: FluidEntityIcon,
  FieldLabel: FluidFieldLabel,
  SettingRow: FluidSettingRow,
  SwitchRow: FluidSwitchRow,
  StatusBanner: FluidStatusBanner,
  StatusDot: FluidStatusDot,
  OptionSectionHeader: FluidOptionSectionHeader,
  MenuDivider: FluidMenuDivider,
  MenuSubHeader: FluidMenuSubHeader,
  ShimmerBox: FluidShimmerBox,
});
