import type { StylePackControls } from "../../../../core/stylePack";
import {
  EinkBadge,
  EinkButton,
  EinkButtonLabel,
  EinkIconButton,
} from "./EinkActionControls";
import {
  EinkCardGroup,
  EinkEntityCard,
  EinkListRow,
  EinkModalDialog,
  EinkOptionRow,
} from "./EinkContainerControls";
import {
  EinkNumberField,
  EinkSelect,
  EinkTextArea,
  EinkTextInput,
} from "./EinkInputControls";
import {
  EinkCheckbox,
  EinkChoiceChip,
  EinkSegmentedPill,
  EinkSettingsSubTabs,
  EinkSlider,
  EinkTactileSwitch,
} from "./EinkSelectionControls";

export {
  EinkBadge,
  EinkButton,
  EinkButtonLabel,
  EinkCardGroup,
  EinkCheckbox,
  EinkChoiceChip,
  EinkEntityCard,
  EinkIconButton,
  EinkListRow,
  EinkModalDialog,
  EinkNumberField,
  EinkOptionRow,
  EinkSegmentedPill,
  EinkSelect,
  EinkSettingsSubTabs,
  EinkSlider,
  EinkTactileSwitch,
  EinkTextArea,
  EinkTextInput,
};

/**
 * 电子墨水屏（`dev_eink`）19 / 19 全量原生基础控件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const EINK_CONTROLS: Required<StylePackControls> = Object.freeze({
  Button: EinkButton,
  ButtonLabel: EinkButtonLabel,
  IconButton: EinkIconButton,
  Badge: EinkBadge,
  TactileSwitch: EinkTactileSwitch,
  ChoiceChip: EinkChoiceChip,
  SegmentedPill: EinkSegmentedPill,
  CardGroup: EinkCardGroup,
  EntityCard: EinkEntityCard,
  ListRow: EinkListRow,
  OptionRow: EinkOptionRow,
  ModalDialog: EinkModalDialog,
  SettingsSubTabs: EinkSettingsSubTabs,
  TextInput: EinkTextInput,
  TextArea: EinkTextArea,
  NumberField: EinkNumberField,
  Select: EinkSelect,
  Checkbox: EinkCheckbox,
  Slider: EinkSlider,
});
