import type { StylePackChrome } from "../../../../core/stylePack";
import { EinkDesktopShell } from "./EinkDesktopShell";
import { EinkLockscreenShell } from "./EinkLockscreenShell";
import { EinkMobileShell } from "./EinkMobileShell";
import { EinkWindowControls } from "./EinkWindowControls";

export {
  EinkDesktopShell,
  EinkLockscreenShell,
  EinkMobileShell,
  EinkWindowControls,
};

/**
 * 电子墨水屏（`dev_eink`）4 / 4 全量原生外壳覆写表（模块级冻结稳定引用）。
 */
export const EINK_CHROME: Required<StylePackChrome> = Object.freeze({
  DesktopShell: EinkDesktopShell,
  MobileShell: EinkMobileShell,
  LockscreenShell: EinkLockscreenShell,
  WindowControls: EinkWindowControls,
});
