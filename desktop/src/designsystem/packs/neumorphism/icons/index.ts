import type { AppIconComponent, AppIconKey } from "../../../icons/AppIcons";
import { createNeumorphismIcon, type NeumorphismIconSpec } from "./neumorphismIconFactory";
import { NEUMORPHISM_ICON_PATHS_APP } from "./neumorphismIconPathsApp";
import { NEUMORPHISM_ICON_PATHS_CHAT } from "./neumorphismIconPathsChat";
import { NEUMORPHISM_ICON_PATHS_NAV } from "./neumorphismIconPathsNav";

const ALL_NEUMORPHISM_ICON_SPECS = {
  ...NEUMORPHISM_ICON_PATHS_NAV,
  ...NEUMORPHISM_ICON_PATHS_APP,
  ...NEUMORPHISM_ICON_PATHS_CHAT,
} as const satisfies Record<AppIconKey, NeumorphismIconSpec>;

type AssertAllNeumorphismIconsPresent = Exclude<
  AppIconKey,
  keyof typeof ALL_NEUMORPHISM_ICON_SPECS
> extends never
  ? true
  : never;
const _ASSERT_ALL_NEUMORPHISM_ICONS_PRESENT: AssertAllNeumorphismIconsPresent = true;
void _ASSERT_ALL_NEUMORPHISM_ICONS_PRESENT;

const built = {} as Record<AppIconKey, AppIconComponent>;
for (const [key, spec] of Object.entries(ALL_NEUMORPHISM_ICON_SPECS) as [
  AppIconKey,
  NeumorphismIconSpec,
][]) {
  built[key] = createNeumorphismIcon(key, spec);
}

/**
 * 纯新拟态（`mio_neumorphism`）106 / 106 全量原生 2.0px 浮雕线条图标包：
 * 模块级冻结稳定引用，100% 纯内联 SVG 实现、零外部图标库依赖与零默认回落。
 */
export const NEUMORPHISM_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(built);
