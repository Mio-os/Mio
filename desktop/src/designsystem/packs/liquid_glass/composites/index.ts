import type { StylePackComposites } from "../../../core/stylePackComposites";
import {
  LiquidGlassDetailPanelHeader,
  LiquidGlassEntityIcon,
  LiquidGlassInteractiveSurfaceCard,
  LiquidGlassShimmerBox,
} from "./LiquidGlassCardComposites";
import {
  LiquidGlassFieldLabel,
  LiquidGlassMenuDivider,
  LiquidGlassMenuSubHeader,
  LiquidGlassOptionSectionHeader,
  LiquidGlassSettingRow,
  LiquidGlassStatusBanner,
  LiquidGlassStatusDot,
  LiquidGlassSwitchRow,
} from "./LiquidGlassFormAndMenuComposites";
import {
  LiquidGlassConfirmDialog,
  LiquidGlassPopover,
  LiquidGlassToastHost,
} from "./LiquidGlassOverlayComposites";

export {
  LiquidGlassConfirmDialog,
  LiquidGlassDetailPanelHeader,
  LiquidGlassEntityIcon,
  LiquidGlassFieldLabel,
  LiquidGlassInteractiveSurfaceCard,
  LiquidGlassMenuDivider,
  LiquidGlassMenuSubHeader,
  LiquidGlassOptionSectionHeader,
  LiquidGlassPopover,
  LiquidGlassSettingRow,
  LiquidGlassShimmerBox,
  LiquidGlassStatusBanner,
  LiquidGlassStatusDot,
  LiquidGlassSwitchRow,
  LiquidGlassToastHost,
};

/**
 * 液态玻璃（`mio_liquid_glass`）15 / 15 全量原生复合组件覆写表（零 `Default*`、零派发壳循环依赖、模块级冻结稳定引用）。
 */
export const LIQUID_GLASS_COMPOSITES: Required<StylePackComposites> = Object.freeze({
  Popover: LiquidGlassPopover,
  ToastHost: LiquidGlassToastHost,
  ConfirmDialog: LiquidGlassConfirmDialog,
  DetailPanelHeader: LiquidGlassDetailPanelHeader,
  InteractiveSurfaceCard: LiquidGlassInteractiveSurfaceCard,
  EntityIcon: LiquidGlassEntityIcon,
  FieldLabel: LiquidGlassFieldLabel,
  SettingRow: LiquidGlassSettingRow,
  SwitchRow: LiquidGlassSwitchRow,
  StatusBanner: LiquidGlassStatusBanner,
  StatusDot: LiquidGlassStatusDot,
  OptionSectionHeader: LiquidGlassOptionSectionHeader,
  MenuDivider: LiquidGlassMenuDivider,
  MenuSubHeader: LiquidGlassMenuSubHeader,
  ShimmerBox: LiquidGlassShimmerBox,
});
