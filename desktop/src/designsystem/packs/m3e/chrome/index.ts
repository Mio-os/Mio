import type { StylePackChrome } from "../../../core/stylePack";
import { M3eDesktopShell } from "./M3eDesktopShell";
import { M3eLockscreenShell } from "./M3eLockscreenShell";
import { M3eMobileShell } from "./M3eMobileShell";
import { M3eWindowControls } from "./M3eWindowControls";

export { M3eDesktopShell, M3eLockscreenShell, M3eMobileShell, M3eWindowControls };

/**
 * Material 3 Expressive（`mio_m3e`）4 / 4 全量原生外壳覆写表（100% 独立原生实现、模块级冻结稳定引用）。
 */
export const M3E_CHROME: Required<StylePackChrome> = Object.freeze({
  DesktopShell: M3eDesktopShell,
  MobileShell: M3eMobileShell,
  LockscreenShell: M3eLockscreenShell,
  WindowControls: M3eWindowControls,
});
