import type { CSSProperties } from "react";
import {
  DefaultDesktopShell,
  DefaultMobileShell,
  useActiveStylePack,
} from "@/designsystem";
import { useShellFrameModel, type ShellFrameProps } from "./useShellFrameModel";

const MOBILE_HOST_STAGE_VARS = {
  "--mio-top-bar-inset": "0px",
} as CSSProperties;

/**
 * 桌面与移动双外壳 Headless 派发宿主（归属 `shell/` 层，严格 OCP，零具体外壳分支）：
 * - 统一收集 store、窗口流体度量、Tauri 窗口控制与移动端输入焦点键盘避让状态，组装纯 `ShellFrameModel`；
 * - 移动端（`< 768px`）由宿主边界统一置零 `--mio-top-bar-inset: 0px` 并委托 `activePack.chrome?.MobileShell ?? DefaultMobileShell`；
 * - 桌面端委托 `activePack.chrome?.DesktopShell ?? DefaultDesktopShell`（中性默认壳，零具体风格绑定）。
 */
export function ShellFrameHost(props: Omit<ShellFrameProps, "chrome">) {
  const activePack = useActiveStylePack();
  const model = useShellFrameModel(props, activePack);

  if (model.isMobile) {
    const MobileShell = activePack.chrome?.MobileShell ?? DefaultMobileShell;
    return (
      <div
        data-mobile-shell-host=""
        style={MOBILE_HOST_STAGE_VARS}
        className="h-full w-full"
      >
        <MobileShell {...model} />
      </div>
    );
  }

  const DesktopShell = activePack.chrome?.DesktopShell ?? DefaultDesktopShell;
  return <DesktopShell {...model} />;
}
