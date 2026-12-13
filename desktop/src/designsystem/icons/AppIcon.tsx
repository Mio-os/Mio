import type { SVGProps } from "react";
import { AppIcons, type AppIconName } from "./AppIcons";

export type AppIconSize = "xs" | "sm" | "md" | "lg" | "xl";

const ICON_SIZE_CLS: Record<AppIconSize, string> = {
  xs: "h-[var(--mio-icon-xs)] w-[var(--mio-icon-xs)]",
  sm: "h-[var(--mio-icon-sm)] w-[var(--mio-icon-sm)]",
  md: "h-[var(--mio-icon-md)] w-[var(--mio-icon-md)]",
  lg: "h-[var(--mio-icon-lg)] w-[var(--mio-icon-lg)]",
  xl: "h-[var(--mio-icon-xl)] w-[var(--mio-icon-xl)]",
};

export interface AppIconProps extends Omit<SVGProps<SVGSVGElement>, "name"> {
  name: AppIconName;
  size?: AppIconSize;
}

/**
 * 全站图标统一尺寸派发器：
 * 直接绑定 `--mio-icon-xs/sm/md/lg/xl` 变量，改一处图标刻度即可全局联动。
 */
export function AppIcon({ name, size = "sm", className = "", ...rest }: AppIconProps) {
  const Icon = AppIcons[name];
  return <Icon className={`shrink-0 ${ICON_SIZE_CLS[size]} ${className}`.trim()} {...rest} />;
}
