import type { AppIconComponent, AppIconKey } from "../../../icons/AppIcons";
import { createM3eIcon, type M3eIconSpec } from "./m3eIconFactory";
import { M3E_ICON_PATHS_APP } from "./m3eIconPathsApp";
import { M3E_ICON_PATHS_CHAT } from "./m3eIconPathsChat";
import { M3E_ICON_PATHS_NAV } from "./m3eIconPathsNav";

const ALL_M3E_ICON_SPECS = {
  ...M3E_ICON_PATHS_NAV,
  ...M3E_ICON_PATHS_APP,
  ...M3E_ICON_PATHS_CHAT,
} as const satisfies Record<AppIconKey, M3eIconSpec>;

type AssertAllM3eIconsPresent = Exclude<
  AppIconKey,
  keyof typeof ALL_M3E_ICON_SPECS
> extends never
  ? true
  : never;
const _ASSERT_ALL_M3E_ICONS_PRESENT: AssertAllM3eIconsPresent = true;
void _ASSERT_ALL_M3E_ICONS_PRESENT;

const built = {} as Record<AppIconKey, AppIconComponent>;
for (const [key, spec] of Object.entries(ALL_M3E_ICON_SPECS) as [AppIconKey, M3eIconSpec][]) {
  built[key] = createM3eIcon(key, spec);
}

/**
 * Material 3 Expressive（`mio_m3e`）106 / 106 全量原生 Material Symbols Rounded 图标包：
 * 模块级冻结稳定引用，100% 原生纯内联 SVG 实现、零默认回落。
 */
export const M3E_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(built);
