import type { ComponentType } from "react";
import {
  DefaultMobileShell,
  FloatingIslandsDesktopShell,
  FluidDesktopShell,
  MonolithDesktopShell,
  useActiveStylePack,
  type ShellFrameModel,
  type StylePack,
} from "@/designsystem";
import { useShellFrameModel, type ShellFrameProps } from "./useShellFrameModel";

function resolveDesktopShell(pack: StylePack): ComponentType<ShellFrameModel> {
  if (pack.chrome?.DesktopShell) return pack.chrome.DesktopShell;
  switch (pack.chromeMeta.shellVariant) {
    case "monolith_slab":
      return MonolithDesktopShell;
    case "floating_islands":
      return FloatingIslandsDesktopShell;
    default:
      return FluidDesktopShell;
  }
}

/**
 * 桌面与移动双外壳 Headless 派发宿主（归属 `shell/` 层，严守 `designsystem/` 零逆向依赖）：
 * - 统一收集 store、窗口流体度量、Tauri 窗口控制与移动端输入焦点键盘避让状态，组装纯 `ShellFrameModel`；
 * - 移动端（`< 768px`）委托 `activePack.chrome?.MobileShell ?? DefaultMobileShell`（不再绕过风格包）；
 * - 桌面端委托 `activePack.chrome?.DesktopShell ?? 默认桌面壳`。
 */
export function ShellFrameHost(props: Omit<ShellFrameProps, "chrome">) {
  const activePack = useActiveStylePack();
  const model = useShellFrameModel(props, activePack);

  if (model.isMobile) {
    const MobileShell = activePack.chrome?.MobileShell ?? DefaultMobileShell;
    return <MobileShell {...model} />;
  }

  const DesktopShell = resolveDesktopShell(activePack);
  return <DesktopShell {...model} />;
}
