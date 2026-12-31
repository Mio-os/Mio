import type { StylePackComposites } from "../../../core/stylePackComposites";
import {
  NeumorphismDetailPanelHeader,
  NeumorphismEntityIcon,
  NeumorphismInteractiveSurfaceCard,
  NeumorphismShimmerBox,
} from "./NeumorphismCardComposites";
import {
  NeumorphismFieldLabel,
  NeumorphismMenuDivider,
  NeumorphismMenuSubHeader,
  NeumorphismOptionSectionHeader,
  NeumorphismSettingRow,
  NeumorphismStatusBanner,
  NeumorphismStatusDot,
  NeumorphismSwitchRow,
} from "./NeumorphismFormAndMenuComposites";
import {
  NeumorphismConfirmDialog,
  NeumorphismPopover,
  NeumorphismToastHost,
} from "./NeumorphismOverlayComposites";

export {
  NeumorphismConfirmDialog,
  NeumorphismDetailPanelHeader,
  NeumorphismEntityIcon,
  NeumorphismFieldLabel,
  NeumorphismInteractiveSurfaceCard,
  NeumorphismMenuDivider,
  NeumorphismMenuSubHeader,
  NeumorphismOptionSectionHeader,
  NeumorphismPopover,
  NeumorphismSettingRow,
  NeumorphismShimmerBox,
  NeumorphismStatusBanner,
  NeumorphismStatusDot,
  NeumorphismSwitchRow,
  NeumorphismToastHost,
};

/**
 * 纯新拟态（`mio_neumorphism`）15 / 15 全量原生复合组件覆写表（零默认回落、零派发壳循环依赖、模块级冻结稳定引用）。
 */
export const NEUMORPHISM_COMPOSITES: Required<StylePackComposites> = Object.freeze({
  Popover: NeumorphismPopover,
  ToastHost: NeumorphismToastHost,
  ConfirmDialog: NeumorphismConfirmDialog,
  DetailPanelHeader: NeumorphismDetailPanelHeader,
  InteractiveSurfaceCard: NeumorphismInteractiveSurfaceCard,
  EntityIcon: NeumorphismEntityIcon,
  FieldLabel: NeumorphismFieldLabel,
  SettingRow: NeumorphismSettingRow,
  SwitchRow: NeumorphismSwitchRow,
  StatusBanner: NeumorphismStatusBanner,
  StatusDot: NeumorphismStatusDot,
  OptionSectionHeader: NeumorphismOptionSectionHeader,
  MenuDivider: NeumorphismMenuDivider,
  MenuSubHeader: NeumorphismMenuSubHeader,
  ShimmerBox: NeumorphismShimmerBox,
});
