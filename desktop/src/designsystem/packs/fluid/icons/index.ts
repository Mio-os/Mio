import type { AppIconComponent, AppIconKey } from "../../../icons/AppIcons";
import { createFluidIcon, type FluidIconSpec } from "./fluidIconFactory";
import { FLUID_ICON_PATHS_APP } from "./fluidIconPathsApp";
import { FLUID_ICON_PATHS_CHAT } from "./fluidIconPathsChat";
import { FLUID_ICON_PATHS_NAV } from "./fluidIconPathsNav";

const ALL_FLUID_ICON_SPECS = {
  ...FLUID_ICON_PATHS_NAV,
  ...FLUID_ICON_PATHS_APP,
  ...FLUID_ICON_PATHS_CHAT,
} as const satisfies Record<AppIconKey, FluidIconSpec>;

type AssertAllFluidIconsPresent = Exclude<
  AppIconKey,
  keyof typeof ALL_FLUID_ICON_SPECS
> extends never
  ? true
  : never;
const _ASSERT_ALL_FLUID_ICONS_PRESENT: AssertAllFluidIconsPresent = true;
void _ASSERT_ALL_FLUID_ICONS_PRESENT;

const built = {} as Record<AppIconKey, AppIconComponent>;
for (const [key, spec] of Object.entries(ALL_FLUID_ICON_SPECS) as [AppIconKey, FluidIconSpec][]) {
  built[key] = createFluidIcon(key, spec);
}

/**
 * Mio 流体画框（`mio_fluid`）106 / 106 全量原生人文圆端柔线图标包：
 * 模块级冻结稳定引用，100% 原生纯内联 SVG 实现、零第三方图标库依赖、零默认回落。
 */
export const FLUID_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(built);
