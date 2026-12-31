import type { StylePackChrome } from "../../../core/stylePack";
import { MonolithDesktopShell } from "../MonolithDesktopShell";
import { NeumorphismLockscreenShell } from "./NeumorphismLockscreenShell";
import { NeumorphismMobileShell } from "./NeumorphismMobileShell";
import { NeumorphismWindowControls } from "./NeumorphismWindowControls";

export {
  MonolithDesktopShell,
  NeumorphismLockscreenShell,
  NeumorphismMobileShell,
  NeumorphismWindowControls,
};

/**
 * 纯新拟态（`mio_neumorphism`）4 / 4 全量原生外壳覆写表（100% 独立原生实现、模块级冻结稳定引用）。
 */
export const NEUMORPHISM_CHROME: Required<StylePackChrome> = Object.freeze({
  DesktopShell: MonolithDesktopShell,
  MobileShell: NeumorphismMobileShell,
  LockscreenShell: NeumorphismLockscreenShell,
  WindowControls: NeumorphismWindowControls,
});
