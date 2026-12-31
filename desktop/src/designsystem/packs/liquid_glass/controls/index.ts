import type { StylePackControls } from "../../../core/stylePack";
import {
  LiquidGlassBadge,
  LiquidGlassButton,
  LiquidGlassButtonLabel,
  LiquidGlassIconButton,
} from "./LiquidGlassActionControls";
import {
  LiquidGlassCardGroup,
  LiquidGlassEntityCard,
  LiquidGlassListRow,
  LiquidGlassModalDialog,
  LiquidGlassOptionRow,
} from "./LiquidGlassContainerControls";
import {
  LiquidGlassNumberField,
  LiquidGlassSelect,
  LiquidGlassTextArea,
  LiquidGlassTextInput,
} from "./LiquidGlassInputControls";
import {
  LiquidGlassCheckbox,
  LiquidGlassChoiceChip,
  LiquidGlassSegmentedPill,
  LiquidGlassSettingsSubTabs,
  LiquidGlassSlider,
  LiquidGlassTactileSwitch,
} from "./LiquidGlassSelectionControls";

export {
  LiquidGlassBadge,
  LiquidGlassButton,
  LiquidGlassButtonLabel,
  LiquidGlassCardGroup,
  LiquidGlassCheckbox,
  LiquidGlassChoiceChip,
  LiquidGlassEntityCard,
  LiquidGlassIconButton,
  LiquidGlassListRow,
  LiquidGlassModalDialog,
  LiquidGlassNumberField,
  LiquidGlassOptionRow,
  LiquidGlassSegmentedPill,
  LiquidGlassSelect,
  LiquidGlassSettingsSubTabs,
  LiquidGlassSlider,
  LiquidGlassTactileSwitch,
  LiquidGlassTextArea,
  LiquidGlassTextInput,
};

/**
 * 液态玻璃（`mio_liquid_glass`）19 / 19 全量原生基础控件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const LIQUID_GLASS_CONTROLS: Required<StylePackControls> = Object.freeze({
  Button: LiquidGlassButton,
  ButtonLabel: LiquidGlassButtonLabel,
  IconButton: LiquidGlassIconButton,
  Badge: LiquidGlassBadge,
  TactileSwitch: LiquidGlassTactileSwitch,
  ChoiceChip: LiquidGlassChoiceChip,
  SegmentedPill: LiquidGlassSegmentedPill,
  CardGroup: LiquidGlassCardGroup,
  EntityCard: LiquidGlassEntityCard,
  ListRow: LiquidGlassListRow,
  OptionRow: LiquidGlassOptionRow,
  ModalDialog: LiquidGlassModalDialog,
  SettingsSubTabs: LiquidGlassSettingsSubTabs,
  TextInput: LiquidGlassTextInput,
  TextArea: LiquidGlassTextArea,
  NumberField: LiquidGlassNumberField,
  Select: LiquidGlassSelect,
  Checkbox: LiquidGlassCheckbox,
  Slider: LiquidGlassSlider,
});
