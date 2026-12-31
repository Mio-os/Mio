import type { ComponentType } from "react";
import type { StatusDotProps } from "../components/Badge";
import type { ConfirmDialogProps } from "../components/ConfirmDialog";
import type { DetailPanelHeaderProps } from "../components/DetailPanelHeader";
import type { EntityIconProps } from "../components/EntityIcon";
import type {
  FieldLabelProps,
  SettingRowProps,
  StatusBannerProps,
  SwitchRowProps,
} from "../components/FormComposites";
import type { InteractiveSurfaceCardProps } from "../components/InteractiveSurfaceCard";
import type {
  MenuDividerProps,
  MenuSubHeaderProps,
  OptionSectionHeaderProps,
} from "../components/OptionRow";
import type { PopoverProps } from "../components/Popover";
import type { ShimmerBoxProps } from "../components/ShimmerBox";
import type { ToastHostSlotProps } from "../components/ToastHost";

/**
 * 必填系统级复合组件（A 类）Renderer 契约（精确 15 槽，100% 编译期强制非可选，零 L2A 默认实现回退）。
 */
export interface StylePackComposites {
  readonly Popover: ComponentType<PopoverProps>;
  readonly ToastHost: ComponentType<ToastHostSlotProps>;
  readonly ConfirmDialog: ComponentType<ConfirmDialogProps>;
  readonly DetailPanelHeader: ComponentType<DetailPanelHeaderProps>;
  readonly InteractiveSurfaceCard: ComponentType<InteractiveSurfaceCardProps>;
  readonly EntityIcon: ComponentType<EntityIconProps>;
  readonly FieldLabel: ComponentType<FieldLabelProps>;
  readonly SettingRow: ComponentType<SettingRowProps>;
  readonly SwitchRow: ComponentType<SwitchRowProps>;
  readonly StatusBanner: ComponentType<StatusBannerProps>;
  readonly StatusDot: ComponentType<StatusDotProps>;
  readonly OptionSectionHeader: ComponentType<OptionSectionHeaderProps>;
  readonly MenuDivider: ComponentType<MenuDividerProps>;
  readonly MenuSubHeader: ComponentType<MenuSubHeaderProps>;
  readonly ShimmerBox: ComponentType<ShimmerBoxProps>;
}

/** 运行时权威 15 槽键名常量（供校验器与静态门禁单源消费）。 */
export const STYLE_PACK_COMPOSITE_KEYS = Object.freeze([
  "Popover",
  "ToastHost",
  "ConfirmDialog",
  "DetailPanelHeader",
  "InteractiveSurfaceCard",
  "EntityIcon",
  "FieldLabel",
  "SettingRow",
  "SwitchRow",
  "StatusBanner",
  "StatusDot",
  "OptionSectionHeader",
  "MenuDivider",
  "MenuSubHeader",
  "ShimmerBox",
] as const satisfies readonly (keyof StylePackComposites)[]);

export type StylePackCompositeKey = (typeof STYLE_PACK_COMPOSITE_KEYS)[number];

type AssertAllCompositeKeysListed = Exclude<
  keyof StylePackComposites,
  StylePackCompositeKey
> extends never
  ? true
  : never;
const _ASSERT_ALL_COMPOSITE_KEYS_LISTED: AssertAllCompositeKeysListed = true;
void _ASSERT_ALL_COMPOSITE_KEYS_LISTED;
