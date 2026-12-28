import { DefaultMobileShell, useActiveStylePack } from "@/designsystem";
import { useShellFrameModel, type ShellFrameProps } from "./useShellFrameModel";

/**
 * 移动端 Web 外壳 Headless 适配器：组装纯 `ShellFrameModel`（含 180ms 键盘避让）并委派 `DefaultMobileShell`。
 */
export function MobileShellFrame(props: ShellFrameProps) {
  const activePack = useActiveStylePack();
  const model = useShellFrameModel(props, activePack, { forceMobile: true });
  return <DefaultMobileShell {...model} />;
}
