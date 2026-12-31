import type { ComponentType, SVGProps } from "react";
import { useStylePackIcon } from "../core/stylePackContext";
import { APP_ICON_KEYS, type AppIconKey, type AppIconName } from "./appIconKeys";

export { APP_ICON_KEYS, type AppIconKey, type AppIconName };

/** 全站图标组件统一 Props 契约（兼容标准 SVGProps 与尺寸/描边参数）。 */
export interface AppIconSlotProps extends SVGProps<SVGSVGElement> {
  size?: string | number;
  strokeWidth?: string | number;
  absoluteStrokeWidth?: boolean;
}

export type AppIconComponent = ComponentType<AppIconSlotProps>;

function createIconSlot(key: AppIconKey): AppIconComponent {
  function AppIconSlot(props: AppIconSlotProps) {
    const ActiveIcon = useStylePackIcon(key);
    return <ActiveIcon {...props} />;
  }
  AppIconSlot.displayName = `AppIcons.${key}`;
  return AppIconSlot;
}

const BUILT_APP_ICONS = {} as Record<AppIconKey, AppIconComponent>;
for (const key of APP_ICON_KEYS) {
  BUILT_APP_ICONS[key] = createIconSlot(key);
}

/**
 * 全站唯一图标纯派发出口：
 * - 106 个槽位在模块加载期一次性预建固定函数引用（严禁动态 JS Proxy），100% 保活 `React.memo` 与模块级表；
 * - 渲染期直读当前激活 `StylePack.iconPack[key]`，零 L2A 默认图标回退。
 */
export const AppIcons: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(BUILT_APP_ICONS);
