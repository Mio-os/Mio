import type { StylePackControls } from "../../../core/stylePack";
import {
  NeumorphismBadge,
  NeumorphismButton,
  NeumorphismButtonLabel,
  NeumorphismIconButton,
} from "./NeumorphismActionControls";
import {
  NeumorphismCardGroup,
  NeumorphismEntityCard,
  NeumorphismListRow,
  NeumorphismModalDialog,
  NeumorphismOptionRow,
} from "./NeumorphismContainerControls";
import {
  NeumorphismNumberField,
  NeumorphismSelect,
  NeumorphismTextArea,
  NeumorphismTextInput,
} from "./NeumorphismInputControls";
import {
  NeumorphismCheckbox,
  NeumorphismChoiceChip,
  NeumorphismSegmentedPill,
  NeumorphismSettingsSubTabs,
  NeumorphismSlider,
  NeumorphismTactileSwitch,
} from "./NeumorphismSelectionControls";

export {
  NeumorphismBadge,
  NeumorphismButton,
  NeumorphismButtonLabel,
  NeumorphismCardGroup,
  NeumorphismCheckbox,
  NeumorphismChoiceChip,
  NeumorphismEntityCard,
  NeumorphismIconButton,
  NeumorphismListRow,
  NeumorphismModalDialog,
  NeumorphismNumberField,
  NeumorphismOptionRow,
  NeumorphismSegmentedPill,
  NeumorphismSelect,
  NeumorphismSettingsSubTabs,
  NeumorphismSlider,
  NeumorphismTactileSwitch,
  NeumorphismTextArea,
  NeumorphismTextInput,
};

/**
 * 纯新拟态（`mio_neumorphism`）19 / 19 全量原生基础控件覆写表（零默认回落、模块级冻结稳定引用）。
 */
export const NEUMORPHISM_CONTROLS: Required<StylePackControls> = Object.freeze({
  Button: NeumorphismButton,
  ButtonLabel: NeumorphismButtonLabel,
  IconButton: NeumorphismIconButton,
  Badge: NeumorphismBadge,
  TactileSwitch: NeumorphismTactileSwitch,
  ChoiceChip: NeumorphismChoiceChip,
  SegmentedPill: NeumorphismSegmentedPill,
  CardGroup: NeumorphismCardGroup,
  EntityCard: NeumorphismEntityCard,
  ListRow: NeumorphismListRow,
  OptionRow: NeumorphismOptionRow,
  ModalDialog: NeumorphismModalDialog,
  SettingsSubTabs: NeumorphismSettingsSubTabs,
  TextInput: NeumorphismTextInput,
  TextArea: NeumorphismTextArea,
  NumberField: NeumorphismNumberField,
  Select: NeumorphismSelect,
  Checkbox: NeumorphismCheckbox,
  Slider: NeumorphismSlider,
});
