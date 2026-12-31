import type { StylePackControls } from "../../../../core/stylePack";
import {
  BrutalistBadge,
  BrutalistButton,
  BrutalistButtonLabel,
  BrutalistIconButton,
} from "./BrutalistActionControls";
import {
  BrutalistCardGroup,
  BrutalistEntityCard,
  BrutalistListRow,
  BrutalistModalDialog,
  BrutalistOptionRow,
} from "./BrutalistContainerControls";
import {
  BrutalistNumberField,
  BrutalistSelect,
  BrutalistTextArea,
  BrutalistTextInput,
} from "./BrutalistInputControls";
import {
  BrutalistCheckbox,
  BrutalistChoiceChip,
  BrutalistSegmentedPill,
  BrutalistSettingsSubTabs,
  BrutalistSlider,
  BrutalistTactileSwitch,
} from "./BrutalistSelectionControls";

export {
  BrutalistBadge,
  BrutalistButton,
  BrutalistButtonLabel,
  BrutalistCardGroup,
  BrutalistCheckbox,
  BrutalistChoiceChip,
  BrutalistEntityCard,
  BrutalistIconButton,
  BrutalistListRow,
  BrutalistModalDialog,
  BrutalistNumberField,
  BrutalistOptionRow,
  BrutalistSegmentedPill,
  BrutalistSelect,
  BrutalistSettingsSubTabs,
  BrutalistSlider,
  BrutalistTactileSwitch,
  BrutalistTextArea,
  BrutalistTextInput,
};

/**
 * 粗野主义（`dev_brutalist`）19 / 19 全量原生基础控件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const BRUTALIST_CONTROLS: Required<StylePackControls> = Object.freeze({
  Button: BrutalistButton,
  ButtonLabel: BrutalistButtonLabel,
  IconButton: BrutalistIconButton,
  Badge: BrutalistBadge,
  TactileSwitch: BrutalistTactileSwitch,
  ChoiceChip: BrutalistChoiceChip,
  SegmentedPill: BrutalistSegmentedPill,
  CardGroup: BrutalistCardGroup,
  EntityCard: BrutalistEntityCard,
  ListRow: BrutalistListRow,
  OptionRow: BrutalistOptionRow,
  ModalDialog: BrutalistModalDialog,
  SettingsSubTabs: BrutalistSettingsSubTabs,
  TextInput: BrutalistTextInput,
  TextArea: BrutalistTextArea,
  NumberField: BrutalistNumberField,
  Select: BrutalistSelect,
  Checkbox: BrutalistCheckbox,
  Slider: BrutalistSlider,
});
