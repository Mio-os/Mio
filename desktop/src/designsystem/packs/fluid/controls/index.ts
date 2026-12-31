import type { StylePackControls } from "../../../core/stylePack";
import {
  FluidBadge,
  FluidButton,
  FluidButtonLabel,
  FluidIconButton,
} from "./FluidActionControls";
import {
  FluidCardGroup,
  FluidEntityCard,
  FluidListRow,
  FluidModalDialog,
  FluidOptionRow,
} from "./FluidContainerControls";
import {
  FluidNumberField,
  FluidSelect,
  FluidTextArea,
  FluidTextInput,
} from "./FluidInputControls";
import {
  FluidCheckbox,
  FluidChoiceChip,
  FluidSegmentedPill,
  FluidSettingsSubTabs,
  FluidSlider,
  FluidTactileSwitch,
} from "./FluidSelectionControls";

export {
  FluidBadge,
  FluidButton,
  FluidButtonLabel,
  FluidCardGroup,
  FluidCheckbox,
  FluidChoiceChip,
  FluidEntityCard,
  FluidIconButton,
  FluidListRow,
  FluidModalDialog,
  FluidNumberField,
  FluidOptionRow,
  FluidSegmentedPill,
  FluidSelect,
  FluidSettingsSubTabs,
  FluidSlider,
  FluidTactileSwitch,
  FluidTextArea,
  FluidTextInput,
};

/**
 * Mio 流体画框（`mio_fluid`）19 / 19 全量原生基础控件覆写表（零 `Default*`、模块级冻结稳定引用）。
 */
export const FLUID_CONTROLS: Required<StylePackControls> = Object.freeze({
  Button: FluidButton,
  ButtonLabel: FluidButtonLabel,
  IconButton: FluidIconButton,
  Badge: FluidBadge,
  TactileSwitch: FluidTactileSwitch,
  ChoiceChip: FluidChoiceChip,
  SegmentedPill: FluidSegmentedPill,
  CardGroup: FluidCardGroup,
  EntityCard: FluidEntityCard,
  ListRow: FluidListRow,
  OptionRow: FluidOptionRow,
  ModalDialog: FluidModalDialog,
  SettingsSubTabs: FluidSettingsSubTabs,
  TextInput: FluidTextInput,
  TextArea: FluidTextArea,
  NumberField: FluidNumberField,
  Select: FluidSelect,
  Checkbox: FluidCheckbox,
  Slider: FluidSlider,
});
