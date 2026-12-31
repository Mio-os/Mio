import type { StylePackComposites } from "../../../../core/stylePackComposites";
import {
  EinkDetailPanelHeader,
  EinkEntityIcon,
  EinkInteractiveSurfaceCard,
  EinkShimmerBox,
} from "./EinkCardComposites";
import {
  EinkFieldLabel,
  EinkMenuDivider,
  EinkMenuSubHeader,
  EinkOptionSectionHeader,
  EinkSettingRow,
  EinkStatusBanner,
  EinkStatusDot,
  EinkSwitchRow,
} from "./EinkFormAndMenuComposites";
import {
  EinkConfirmDialog,
  EinkPopover,
  EinkToastHost,
} from "./EinkOverlayComposites";

export {
  EinkConfirmDialog,
  EinkDetailPanelHeader,
  EinkEntityIcon,
  EinkFieldLabel,
  EinkInteractiveSurfaceCard,
  EinkMenuDivider,
  EinkMenuSubHeader,
  EinkOptionSectionHeader,
  EinkPopover,
  EinkSettingRow,
  EinkShimmerBox,
  EinkStatusBanner,
  EinkStatusDot,
  EinkSwitchRow,
  EinkToastHost,
};

/**
 * 电子墨水屏（`dev_eink`）15 / 15 全量原生复合组件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const EINK_COMPOSITES: Required<StylePackComposites> = Object.freeze({
  Popover: EinkPopover,
  ToastHost: EinkToastHost,
  ConfirmDialog: EinkConfirmDialog,
  DetailPanelHeader: EinkDetailPanelHeader,
  InteractiveSurfaceCard: EinkInteractiveSurfaceCard,
  EntityIcon: EinkEntityIcon,
  FieldLabel: EinkFieldLabel,
  SettingRow: EinkSettingRow,
  SwitchRow: EinkSwitchRow,
  StatusBanner: EinkStatusBanner,
  StatusDot: EinkStatusDot,
  OptionSectionHeader: EinkOptionSectionHeader,
  MenuDivider: EinkMenuDivider,
  MenuSubHeader: EinkMenuSubHeader,
  ShimmerBox: EinkShimmerBox,
});
