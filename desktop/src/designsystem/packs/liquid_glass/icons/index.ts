import type { AppIconComponent, AppIconKey } from "../../../icons/AppIcons";
import { createLiquidGlassIcon, type LiquidGlassIconSpec } from "./liquidGlassIconFactory";
import { LIQUID_GLASS_ICON_PATHS_APP } from "./liquidGlassIconPathsApp";
import { LIQUID_GLASS_ICON_PATHS_CHAT } from "./liquidGlassIconPathsChat";
import { LIQUID_GLASS_ICON_PATHS_NAV } from "./liquidGlassIconPathsNav";

const ALL_LIQUID_GLASS_ICON_SPECS = {
  ...LIQUID_GLASS_ICON_PATHS_NAV,
  ...LIQUID_GLASS_ICON_PATHS_APP,
  ...LIQUID_GLASS_ICON_PATHS_CHAT,
} as const satisfies Record<AppIconKey, LiquidGlassIconSpec>;

type AssertAllLiquidGlassIconsPresent = Exclude<
  AppIconKey,
  keyof typeof ALL_LIQUID_GLASS_ICON_SPECS
> extends never
  ? true
  : never;
const _ASSERT_ALL_LIQUID_GLASS_ICONS_PRESENT: AssertAllLiquidGlassIconsPresent = true;
void _ASSERT_ALL_LIQUID_GLASS_ICONS_PRESENT;

const built = {} as Record<AppIconKey, AppIconComponent>;
for (const [key, spec] of Object.entries(ALL_LIQUID_GLASS_ICON_SPECS) as [
  AppIconKey,
  LiquidGlassIconSpec,
][]) {
  built[key] = createLiquidGlassIcon(key, spec);
}

/**
 * 液态玻璃（`mio_liquid_glass`）106 / 106 全量原生 1.6px SF 光学细线图标包：
 * 模块级冻结稳定引用，100% 原生纯内联 SVG 实现、零默认回落。
 */
export const LIQUID_GLASS_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(built);
