import type { ComponentType } from "react";
import { resolveStyleKit, type ShellVariant } from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { DesktopFolderFrame, type ShellFrameProps } from "./DesktopFolderFrame";

const SHELL_FRAME_REGISTRY: Record<ShellVariant, ComponentType<ShellFrameProps>> = {
  folder_frame: DesktopFolderFrame,
};

/**
 * 桌面端外壳骨相派发器（归属 `shell/` 层，守住 `designsystem/` 零逆向依赖红线）：
 * 根据当前激活的 `StyleKit.shellVariant` 从注册表派发对应窗口外壳，并注入骨相几何参数 `chrome`。
 */
export function ShellFrameHost(props: Omit<ShellFrameProps, "chrome">) {
  const styleKitId = useThemeStore((s) => s.styleKitId);
  const kit = resolveStyleKit(styleKitId);
  const Frame = SHELL_FRAME_REGISTRY[kit.shellVariant];
  return <Frame {...props} chrome={kit.chrome} />;
}
