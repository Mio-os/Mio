import type { StylePackControls } from "../../../core/stylePack";
import { M3eBadge, M3eButton, M3eButtonLabel, M3eIconButton } from "./M3eActionControls";
import {
  M3eCardGroup,
  M3eEntityCard,
  M3eListRow,
  M3eModalDialog,
  M3eOptionRow,
} from "./M3eContainerControls";
import { M3eNumberField, M3eSelect, M3eTextArea, M3eTextInput } from "./M3eInputControls";
import {
  M3eCheckbox,
  M3eChoiceChip,
  M3eSegmentedPill,
  M3eSettingsSubTabs,
  M3eSlider,
  M3eTactileSwitch,
} from "./M3eSelectionControls";

export {
  M3eBadge,
  M3eButton,
  M3eButtonLabel,
  M3eCardGroup,
  M3eCheckbox,
  M3eChoiceChip,
  M3eEntityCard,
  M3eIconButton,
  M3eListRow,
  M3eModalDialog,
  M3eNumberField,
  M3eOptionRow,
  M3eSegmentedPill,
  M3eSelect,
  M3eSettingsSubTabs,
  M3eSlider,
  M3eTactileSwitch,
  M3eTextArea,
  M3eTextInput,
};

/**
 * Material 3 Expressive（`mio_m3e`）19 / 19 全量原生基础控件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const M3E_CONTROLS: Required<StylePackControls> = Object.freeze({
  Button: M3eButton,
  ButtonLabel: M3eButtonLabel,
  IconButton: M3eIconButton,
  Badge: M3eBadge,
  TactileSwitch: M3eTactileSwitch,
  ChoiceChip: M3eChoiceChip,
  SegmentedPill: M3eSegmentedPill,
  CardGroup: M3eCardGroup,
  EntityCard: M3eEntityCard,
  ListRow: M3eListRow,
  OptionRow: M3eOptionRow,
  ModalDialog: M3eModalDialog,
  SettingsSubTabs: M3eSettingsSubTabs,
  TextInput: M3eTextInput,
  TextArea: M3eTextArea,
  NumberField: M3eNumberField,
  Select: M3eSelect,
  Checkbox: M3eCheckbox,
  Slider: M3eSlider,
});
