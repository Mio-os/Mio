import type { AppIconComponent, AppIconKey } from "../../../../icons/AppIcons";
import { createBrutalistIcon, type BrutalistIconSpec } from "./brutalistIconFactory";
import { BRUTALIST_ICON_PATHS_APP } from "./brutalistIconPathsApp";
import { BRUTALIST_ICON_PATHS_CHAT } from "./brutalistIconPathsChat";
import { BRUTALIST_ICON_PATHS_NAV } from "./brutalistIconPathsNav";

const ALL_BRUTALIST_ICON_SPECS = {
  ...BRUTALIST_ICON_PATHS_NAV,
  ...BRUTALIST_ICON_PATHS_APP,
  ...BRUTALIST_ICON_PATHS_CHAT,
} as const satisfies Record<AppIconKey, BrutalistIconSpec>;

type AssertAllBrutalistIconsPresent = Exclude<
  AppIconKey,
  keyof typeof ALL_BRUTALIST_ICON_SPECS
> extends never
  ? true
  : never;
const _ASSERT_ALL_BRUTALIST_ICONS_PRESENT: AssertAllBrutalistIconsPresent = true;
void _ASSERT_ALL_BRUTALIST_ICONS_PRESENT;

const built = {} as Record<AppIconKey, AppIconComponent>;
for (const [key, spec] of Object.entries(ALL_BRUTALIST_ICON_SPECS) as [
  AppIconKey,
  BrutalistIconSpec,
][]) {
  built[key] = createBrutalistIcon(key, spec);
}

/**
 * 粗野主义（`dev_brutalist`）106 / 106 全量原生工业粗几何图标包：
 * 模块级冻结稳定引用，100% 纯内联 SVG，零第三方库依赖、零默认回落。
 */
export const BRUTALIST_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(built);
