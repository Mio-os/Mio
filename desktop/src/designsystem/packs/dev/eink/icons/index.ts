import type { AppIconComponent, AppIconKey } from "../../../../icons/AppIcons";
import { createEinkIcon, type EinkIconSpec } from "./einkIconFactory";
import { EINK_ICON_PATHS_APP } from "./einkIconPathsApp";
import { EINK_ICON_PATHS_CHAT } from "./einkIconPathsChat";
import { EINK_ICON_PATHS_NAV } from "./einkIconPathsNav";

const ALL_EINK_ICON_SPECS = {
  ...EINK_ICON_PATHS_NAV,
  ...EINK_ICON_PATHS_APP,
  ...EINK_ICON_PATHS_CHAT,
} as const satisfies Record<AppIconKey, EinkIconSpec>;

type AssertAllEinkIconsPresent = Exclude<
  AppIconKey,
  keyof typeof ALL_EINK_ICON_SPECS
> extends never
  ? true
  : never;
const _ASSERT_ALL_EINK_ICONS_PRESENT: AssertAllEinkIconsPresent = true;
void _ASSERT_ALL_EINK_ICONS_PRESENT;

const built = {} as Record<AppIconKey, AppIconComponent>;
for (const [key, spec] of Object.entries(ALL_EINK_ICON_SPECS) as [AppIconKey, EinkIconSpec][]) {
  built[key] = createEinkIcon(key, spec);
}

/**
 * 电子墨水屏（`dev_eink`）106 / 106 全量原生锐利墨水细线图标包：
 * 模块级冻结稳定引用，100% 纯内联 SVG，零第三方库依赖、零默认回落。
 */
export const EINK_ICON_PACK: Readonly<Record<AppIconKey, AppIconComponent>> = Object.freeze(built);
