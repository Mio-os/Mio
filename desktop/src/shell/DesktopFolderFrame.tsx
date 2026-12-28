import { FluidDesktopShell, useActiveStylePack } from "@/designsystem";
import { useShellFrameModel, type ShellFrameProps } from "./useShellFrameModel";

export type { ShellFrameProps };

/**
 * 流体画框桌面外壳 Headless 适配器：组装纯 `ShellFrameModel` 并委派 `designsystem` 中的 `FluidDesktopShell`。
 */
export function DesktopFolderFrame(props: ShellFrameProps) {
  const activePack = useActiveStylePack();
  const model = useShellFrameModel(props, activePack, { forceMobile: false });
  return <FluidDesktopShell {...model} />;
}
