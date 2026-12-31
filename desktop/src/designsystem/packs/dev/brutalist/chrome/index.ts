import type { StylePackChrome } from "../../../../core/stylePack";
import { BrutalistDesktopShell } from "./BrutalistDesktopShell";
import { BrutalistLockscreenShell } from "./BrutalistLockscreenShell";
import { BrutalistMobileShell } from "./BrutalistMobileShell";
import { BrutalistWindowControls } from "./BrutalistWindowControls";

export {
  BrutalistDesktopShell,
  BrutalistLockscreenShell,
  BrutalistMobileShell,
  BrutalistWindowControls,
};

/**
 * 粗野主义（`dev_brutalist`）4 / 4 全量原生外壳覆写表（模块级冻结稳定引用）。
 */
export const BRUTALIST_CHROME: Required<StylePackChrome> = Object.freeze({
  DesktopShell: BrutalistDesktopShell,
  MobileShell: BrutalistMobileShell,
  LockscreenShell: BrutalistLockscreenShell,
  WindowControls: BrutalistWindowControls,
});
