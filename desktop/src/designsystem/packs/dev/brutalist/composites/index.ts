import type { StylePackComposites } from "../../../../core/stylePackComposites";
import {
  BrutalistDetailPanelHeader,
  BrutalistEntityIcon,
  BrutalistInteractiveSurfaceCard,
  BrutalistShimmerBox,
} from "./BrutalistCardComposites";
import {
  BrutalistFieldLabel,
  BrutalistMenuDivider,
  BrutalistMenuSubHeader,
  BrutalistOptionSectionHeader,
  BrutalistSettingRow,
  BrutalistStatusBanner,
  BrutalistStatusDot,
  BrutalistSwitchRow,
} from "./BrutalistFormAndMenuComposites";
import {
  BrutalistConfirmDialog,
  BrutalistPopover,
  BrutalistToastHost,
} from "./BrutalistOverlayComposites";

export {
  BrutalistConfirmDialog,
  BrutalistDetailPanelHeader,
  BrutalistEntityIcon,
  BrutalistFieldLabel,
  BrutalistInteractiveSurfaceCard,
  BrutalistMenuDivider,
  BrutalistMenuSubHeader,
  BrutalistOptionSectionHeader,
  BrutalistPopover,
  BrutalistSettingRow,
  BrutalistShimmerBox,
  BrutalistStatusBanner,
  BrutalistStatusDot,
  BrutalistSwitchRow,
  BrutalistToastHost,
};

/**
 * 粗野主义（`dev_brutalist`）15 / 15 全量原生复合组件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const BRUTALIST_COMPOSITES: Required<StylePackComposites> = Object.freeze({
  Popover: BrutalistPopover,
  ToastHost: BrutalistToastHost,
  ConfirmDialog: BrutalistConfirmDialog,
  DetailPanelHeader: BrutalistDetailPanelHeader,
  InteractiveSurfaceCard: BrutalistInteractiveSurfaceCard,
  EntityIcon: BrutalistEntityIcon,
  FieldLabel: BrutalistFieldLabel,
  SettingRow: BrutalistSettingRow,
  SwitchRow: BrutalistSwitchRow,
  StatusBanner: BrutalistStatusBanner,
  StatusDot: BrutalistStatusDot,
  OptionSectionHeader: BrutalistOptionSectionHeader,
  MenuDivider: BrutalistMenuDivider,
  MenuSubHeader: BrutalistMenuSubHeader,
  ShimmerBox: BrutalistShimmerBox,
});
