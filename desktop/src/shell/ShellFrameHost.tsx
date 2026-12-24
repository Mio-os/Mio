import { useSyncExternalStore, type ComponentType } from "react";
import {
  getAllStyleKits,
  resolveStyleKit,
  subscribeStyleKitRegistry,
  type ShellVariant,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { DesktopFloatingIslandsFrame } from "./DesktopFloatingIslandsFrame";
import { DesktopFolderFrame, type ShellFrameProps } from "./DesktopFolderFrame";
import { DesktopMonolithFrame } from "./DesktopMonolithFrame";
import { MobileShellFrame } from "./MobileShellFrame";

const SHELL_FRAME_REGISTRY: Record<ShellVariant, ComponentType<ShellFrameProps>> = {
  folder_frame: DesktopFolderFrame,
  monolith_slab: DesktopMonolithFrame,
  floating_islands: DesktopFloatingIslandsFrame,
};

/**
 * 桌面与移动 Web 双外壳骨相派发器（归属 `shell/` 层，守住 `designsystem/` 零逆向依赖红线）：
 * - 窄屏移动视口（`< 768px`）自动派发 `MobileShellFrame`（底部悬浮胶囊导航 + 精简顶栏 + 全屏主题底）；
 * - 常规/宽屏视口根据当前激活的 `StyleKit.shellVariant` 从注册表派发桌面画框外壳。
 */
export function ShellFrameHost(props: Omit<ShellFrameProps, "chrome">) {
  const styleKitId = useThemeStore((s) => s.styleKitId);
  useSyncExternalStore(subscribeStyleKitRegistry, getAllStyleKits, getAllStyleKits);
  const kit = resolveStyleKit(styleKitId);
  if (props.fluid?.isMobile) {
    return <MobileShellFrame {...props} chrome={kit.chrome} />;
  }
  const Frame = SHELL_FRAME_REGISTRY[kit.shellVariant];
  return <Frame {...props} chrome={kit.chrome} />;
}
